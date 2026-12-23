'use strict';

/**
 * Kino TV Local Tizen Web Service (Node.js ES5 / Node 6+ compatible)
 * Corre localmente dentro del Samsung Smart TV en http://127.0.0.1:8787
 * - Resuelve fuentes en Español Latino: LaMovie, CineCalidad, Hackstore, VideoApp
 * - Extrae streams: Vimeos (XVSPlaybackGuard + X-XVS-Playback), VideoApp, Voe, VidHide/Filemoon/StreamWish, StreamTape
 * - Proxy HLS/MP4 en streaming con inyección de cabeceras (X-XVS-Playback, Origin, Referer, UA)
 *   para reproducción nativa por hardware con Samsung webapis.avplay
 */

var http = require('http');
var https = require('https');
var urlMod = require('url');
var zlib = require('zlib');
var crypto = require('crypto');

var PORT = 8787;
var HOST = '127.0.0.1';
var USER_AGENT = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36';

var httpAgent = new http.Agent({ keepAlive: true, maxSockets: 24 });
// Tizen 5.5 (2020) trae un almacén de CA antiguo (DST Root CA X3 expirado);
// desactivar verificación estricta aquí evita errores CERT_HAS_EXPIRED en Let's Encrypt / Cloudflare.
var httpsAgent = new https.Agent({ keepAlive: true, maxSockets: 24, rejectUnauthorized: false });

var server = null;
var startedAt = Date.now();
var lastErrors = [];

function recordError(tag, err) {
  var msg = '[' + tag + '] ' + (err && err.stack ? err.stack : String(err));
  lastErrors.push({ at: Date.now(), msg: msg.slice(0, 400) });
  if (lastErrors.length > 20) lastErrors.shift();
  try { console.error(msg); } catch (e) {}
}

process.on('uncaughtException', function (err) {
  recordError('uncaughtException', err);
});

function toBuffer(val, enc) {
  if (Buffer.isBuffer(val)) return val;
  if (typeof Buffer.from === 'function') {
    try { return enc ? Buffer.from(val, enc) : Buffer.from(val); } catch (e) {}
  }
  return enc ? new Buffer(val, enc) : new Buffer(val);
}

/* ============================================================================
 * TTL Cache simple
 * ========================================================================== */
function TtlCache(ttlMs, maxSize) {
  this.ttlMs = ttlMs;
  this.maxSize = maxSize || 200;
  this.map = Object.create(null);
  this.order = [];
}

TtlCache.prototype.get = function (key) {
  var entry = this.map[key];
  if (!entry) return null;
  if (Date.now() > entry.exp) {
    delete this.map[key];
    return null;
  }
  return entry.val;
};

TtlCache.prototype.set = function (key, val) {
  if (!this.map[key]) {
    this.order.push(key);
    while (this.order.length > this.maxSize) {
      var oldest = this.order.shift();
      delete this.map[oldest];
    }
  }
  this.map[key] = { val: val, exp: Date.now() + this.ttlMs };
};

TtlCache.prototype.del = function (key) {
  delete this.map[key];
};

TtlCache.prototype.clear = function () {
  this.map = Object.create(null);
  this.order = [];
};

var matchCache = new TtlCache(3 * 60 * 60 * 1000, 256);
var episodeIdCache = new TtlCache(2 * 60 * 60 * 1000, 512);
var hackPageCache = new TtlCache(3 * 60 * 60 * 1000, 256);
var candidatesCache = new TtlCache(45 * 60 * 1000, 200);
var streamCache = new TtlCache(25 * 60 * 1000, 96);
var proxySessions = new TtlCache(4 * 60 * 60 * 1000, 64);

/* ============================================================================
 * Utilidades Base64URL, HTTP y HTML
 * ========================================================================== */
function b64UrlEncode(str) {
  return toBuffer(String(str || ''), 'utf8')
    .toString('base64')
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
}

function b64UrlDecode(str) {
  var s = String(str || '').replace(/-/g, '+').replace(/_/g, '/');
  while (s.length % 4 !== 0) s += '=';
  return toBuffer(s, 'base64').toString('utf8');
}

function padBase64(input) {
  var t = String(input || '').trim();
  var rem = t.length % 4;
  if (rem === 0) return t;
  return t + '===='.slice(0, 4 - rem);
}

function originOf(rawUrl) {
  var m = String(rawUrl || '').match(/^(https?:\/\/[^\/]+)/i);
  return m ? m[1] : rawUrl;
}

function decodeHtmlEntities(raw) {
  return String(raw || '')
    .replace(/&amp;/g, '&')
    .replace(/&#038;/g, '&')
    .replace(/&#38;/g, '&')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&#8217;/g, "'")
    .replace(/&#8211;/g, '-')
    .replace(/&#8212;/g, '-');
}

var ACCENT_MAP = {
  'á': 'a', 'à': 'a', 'ä': 'a', 'â': 'a', 'ã': 'a', 'å': 'a',
  'é': 'e', 'è': 'e', 'ë': 'e', 'ê': 'e',
  'í': 'i', 'ì': 'i', 'ï': 'i', 'î': 'i',
  'ó': 'o', 'ò': 'o', 'ö': 'o', 'ô': 'o', 'õ': 'o',
  'ú': 'u', 'ù': 'u', 'ü': 'u', 'û': 'u',
  'ñ': 'n', 'ç': 'c', 'ý': 'y', 'ÿ': 'y'
};

function stripAccents(str) {
  var s = String(str || '').toLowerCase();
  var out = '';
  for (var i = 0; i < s.length; i++) {
    var ch = s.charAt(i);
    out += ACCENT_MAP[ch] || ch;
  }
  return out;
}

function httpRequest(opts, callback) {
  var method = opts.method || 'GET';
  var headers = {};
  var rawHeaders = opts.headers || {};
  var keys = Object.keys(rawHeaders);
  for (var i = 0; i < keys.length; i++) {
    headers[keys[i]] = rawHeaders[keys[i]];
  }
  if (!headers['User-Agent'] && !headers['user-agent']) {
    headers['User-Agent'] = USER_AGENT;
  }
  if (!headers['Accept-Encoding'] && !headers['accept-encoding']) {
    headers['Accept-Encoding'] = 'gzip, deflate';
  }

  var bodyBuf = null;
  if (opts.body !== undefined && opts.body !== null) {
    bodyBuf = Buffer.isBuffer(opts.body) ? opts.body : toBuffer(String(opts.body), 'utf8');
    headers['Content-Length'] = String(bodyBuf.length);
  }

  var timeoutMs = opts.timeout || 9000;
  var maxRedirects = opts.maxRedirects !== undefined ? opts.maxRedirects : 5;
  var currentUrl = opts.url;
  var finished = false;

  function done(err, resObj) {
    if (finished) return;
    finished = true;
    callback(err, resObj);
  }

  function attempt(targetUrl, redirectsLeft, reqMethod, reqBody) {
    var parsed;
    try {
      parsed = urlMod.parse(targetUrl);
    } catch (e) {
      return done(e);
    }
    var isHttps = parsed.protocol === 'https:';
    var lib = isHttps ? https : http;
    var reqHeaders = {};
    var hk = Object.keys(headers);
    for (var j = 0; j < hk.length; j++) {
      reqHeaders[hk[j]] = headers[hk[j]];
    }
    if (reqMethod === 'GET' && !reqBody) {
      delete reqHeaders['Content-Length'];
      delete reqHeaders['Content-Type'];
    }

    var reqOpts = {
      protocol: parsed.protocol,
      hostname: parsed.hostname,
      port: parsed.port || (isHttps ? 443 : 80),
      path: parsed.path || '/',
      method: reqMethod,
      headers: reqHeaders,
      agent: isHttps ? httpsAgent : httpAgent
    };
    if (isHttps) {
      reqOpts.rejectUnauthorized = false;
      reqOpts.servername = parsed.hostname;
    }

    var req = lib.request(reqOpts, function (res) {
      var status = res.statusCode || 0;
      if (status >= 300 && status < 400 && res.headers.location && redirectsLeft > 0) {
        res.resume();
        var nextUrl = urlMod.resolve(targetUrl, res.headers.location);
        var nextMethod = (status === 307 || status === 308) ? reqMethod : 'GET';
        var nextBody = (nextMethod === 'GET') ? null : reqBody;
        return attempt(nextUrl, redirectsLeft - 1, nextMethod, nextBody);
      }

      if (opts.probeOnly) {
        res.destroy();
        return done(null, { status: status, headers: res.headers, body: '', finalUrl: targetUrl });
      }

      var stream = res;
      var enc = String(res.headers['content-encoding'] || '').toLowerCase();
      if (enc === 'gzip') {
        stream = res.pipe(zlib.createGunzip());
      } else if (enc === 'deflate') {
        stream = res.pipe(zlib.createInflate());
      }

      var chunks = [];
      var totalLen = 0;
      var maxLen = opts.maxBytes || (4 * 1024 * 1024);

      stream.on('data', function (chunk) {
        totalLen += chunk.length;
        if (totalLen <= maxLen) {
          chunks.push(chunk);
        }
      });
      stream.on('end', function () {
        var buf = Buffer.concat(chunks);
        done(null, {
          status: status,
          headers: res.headers,
          body: buf.toString('utf8'),
          buffer: buf,
          finalUrl: targetUrl
        });
      });
      stream.on('error', function (err) {
        done(err);
      });
    });

    req.setTimeout(timeoutMs, function () {
      req.abort();
      done(new Error('timeout'));
    });
    req.on('error', function (err) {
      done(err);
    });

    if (reqBody) {
      req.write(reqBody);
    }
    req.end();
  }

  attempt(currentUrl, maxRedirects, method, bodyBuf);
}

/* ============================================================================
 * ProviderMatching (port 1:1 desde Kotlin)
 * ========================================================================== */
function normalizeTitle(raw) {
  var decoded = decodeHtmlEntities(raw);
  var noYear = decoded.replace(/\s*\(\d{4}\)\s*$/, '');
  return stripAccents(noYear)
    .replace(/&/g, ' ')
    .replace(/[^a-z0-9\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

function buildSearchTerms(query) {
  var raw = [];
  var es = String(query.titleEs || '').trim();
  var orig = String(query.originalTitle || '').trim();
  if (es) raw.push(es);
  if (orig) raw.push(orig);

  var pair = [es, orig];
  for (var i = 0; i < pair.length; i++) {
    var t = pair[i];
    if (!t) continue;
    var prefix = t.split(':')[0].split(' - ')[0].trim();
    if (prefix.length >= 3 && prefix !== t) raw.push(prefix);
  }

  var rev = [orig, es];
  for (var j = 0; j < rev.length; j++) {
    var t2 = rev[j];
    if (!t2) continue;
    if (t2.indexOf('&') !== -1 || /\sy\s/i.test(t2)) {
      var head = t2.split(/\s+(?:&|y|and)\s+/i)[0];
      if (head && head.trim().length >= 3) raw.push(head.trim());
    }
  }

  var out = [];
  var seen = Object.create(null);
  for (var k = 0; k < raw.length; k++) {
    var norm = normalizeTitle(raw[k]);
    if (norm && !seen[norm]) {
      seen[norm] = true;
      out.push(raw[k]);
      if (out.length >= 5) break;
    }
  }
  return out;
}

function extractYear(str) {
  if (!str) return null;
  var m = String(str).match(/\b(19\d{2}|20\d{2})\b/);
  return m ? parseInt(m[1], 10) : null;
}

function extractSequelNumber(norm) {
  if (!norm) return null;
  var tokens = norm.split(' ');
  for (var i = tokens.length - 1; i >= 0; i--) {
    var t = tokens[i];
    var prev = i > 0 ? tokens[i - 1] : '';
    if (t === '2' || t === 'ii') return 2;
    if (t === '3' || t === 'iii') return 3;
    if (t === '4' || t === 'iv') return 4;
    if (t === '5' || t === 'v') return 5;
    if (t === '6' || t === 'vi') return 6;
    if (prev === 'parte' || prev === 'part' || prev === 'capitulo' || prev === 'chapter' || prev === 'volumen' || prev === 'vol') {
      if (t === 'dos' || t === 'two') return 2;
      if (t === 'tres' || t === 'three') return 3;
      if (t === 'cuatro' || t === 'four') return 4;
    }
  }
  return null;
}

function uniqueTokens(str) {
  var parts = str.split(' ');
  var set = Object.create(null);
  var arr = [];
  for (var i = 0; i < parts.length; i++) {
    if (parts[i].length > 1 && !set[parts[i]]) {
      set[parts[i]] = true;
      arr.push(parts[i]);
    }
  }
  return { set: set, list: arr };
}

function scoreCandidate(candTitle, candOrigTitle, candYear, query) {
  var normEs = normalizeTitle(query.titleEs || '');
  var normOrig = normalizeTitle(query.originalTitle || '');
  var candNorm = normalizeTitle(candTitle || '');
  var candOrigNorm = candOrigTitle ? normalizeTitle(candOrigTitle) : '';

  var targets = [];
  if (normEs) targets.push(normEs);
  if (normOrig && normOrig !== normEs) targets.push(normOrig);

  var cands = [];
  if (candNorm) cands.push(candNorm);
  if (candOrigNorm && candOrigNorm !== candNorm) cands.push(candOrigNorm);

  var titleScore = 0;
  for (var i = 0; i < targets.length; i++) {
    for (var j = 0; j < cands.length; j++) {
      var target = targets[i];
      var cand = cands[j];
      var s = 0;
      if (cand === target) {
        s = 100;
      } else if (cand.indexOf(target + ' ') === 0 || target.indexOf(cand + ' ') === 0) {
        s = 80;
      } else if (cand.indexOf(target) !== -1 || target.indexOf(cand) !== -1) {
        s = 68;
      } else {
        var tTok = uniqueTokens(target);
        var cTok = uniqueTokens(cand);
        if (tTok.list.length > 0 && cTok.list.length > 0) {
          var inter = 0;
          var union = tTok.list.length;
          for (var u = 0; u < cTok.list.length; u++) {
            if (tTok.set[cTok.list[u]]) inter++;
            else union++;
          }
          s = Math.floor((inter / union) * 85);
        }
      }
      if (s > titleScore) titleScore = s;
    }
  }

  if (titleScore < 80 && normEs && normOrig && candNorm) {
    var combined = uniqueTokens(normEs + ' ' + normOrig);
    var cTok2 = uniqueTokens(candNorm);
    if (cTok2.list.length > 0 && combined.list.length > 0) {
      var matched = 0;
      for (var m = 0; m < cTok2.list.length; m++) {
        if (combined.set[cTok2.list[m]]) matched++;
      }
      var hybrid = Math.floor((matched / cTok2.list.length) * 85);
      if (hybrid > titleScore) titleScore = hybrid;
    }
  }

  var qSeq = extractSequelNumber(normEs) || extractSequelNumber(normOrig);
  var cSeq = extractSequelNumber(candNorm) || extractSequelNumber(candOrigNorm);
  if (qSeq !== null && cSeq !== null && qSeq !== cSeq) return 0;
  if ((qSeq !== null && qSeq > 1 && cSeq === null) || (cSeq !== null && cSeq > 1 && qSeq === null)) return 0;

  if (titleScore < 45) return 0;

  var qYear = query.year ? parseInt(query.year, 10) : null;
  var yearBonus = 0;
  if (qYear && candYear) {
    if (candYear === qYear) yearBonus = 40;
    else if (Math.abs(candYear - qYear) === 1) yearBonus = 15;
    else yearBonus = -60;
  }

  return Math.max(0, titleScore + yearBonus);
}

function isLatinoAudio(rawLang, allowBlank) {
  var norm = normalizeTitle(rawLang || '');
  if (!norm) return !!allowBlank;
  if (norm.indexOf('latino') !== -1 || norm.indexOf('lat') !== -1) return true;
  if (norm.indexOf('dual') !== -1 && norm.indexOf('castellano') === -1 && norm.indexOf('subtitulado') === -1) {
    return true;
  }
  return false;
}

/* ============================================================================
 * Proveedores: LaMovie, CineCalidad, Hackstore, VideoApp
 * ========================================================================== */
var PROVIDERS = {
  LAMOVIE: { id: 'LAMOVIE', displayName: 'LaMovie', priority: 0 },
  CINECALIDAD: { id: 'CINECALIDAD', displayName: 'CineCalidad', priority: 1 },
  HACKSTORE: { id: 'HACKSTORE', displayName: 'Hackstore', priority: 2 },
  VIDEOAPP: { id: 'VIDEOAPP', displayName: 'Directo TMDB', priority: 3 }
};

function hostLabelOf(embedUrl) {
  var l = String(embedUrl || '').toLowerCase();
  if (l.indexOf('vimeos') !== -1) return 'Vimeos';
  if (l.indexOf('videoapp') !== -1) return 'VideoApp';
  if (l.indexOf('voe') !== -1) return 'Voe';
  if (l.indexOf('vidhide') !== -1 || l.indexOf('dhtpre') !== -1) return 'VidHide';
  if (l.indexOf('filemoon') !== -1) return 'Filemoon';
  if (l.indexOf('streamwish') !== -1 || l.indexOf('wishembed') !== -1) return 'StreamWish';
  if (l.indexOf('streamtape') !== -1 || l.indexOf('strtape') !== -1) return 'StreamTape';
  return 'Servidor';
}

function makeCandidate(provInfo, serverName, embedUrl, referer, quality) {
  var cleanServer = String(serverName || '').trim() || hostLabelOf(embedUrl);
  var baseEmbed = String(embedUrl || '').split('?')[0];
  return {
    providerId: provInfo.id,
    providerName: provInfo.displayName,
    providerPriority: provInfo.priority,
    serverName: cleanServer,
    hostLabel: hostLabelOf(embedUrl),
    displayLabel: provInfo.displayName + ' · ' + cleanServer,
    embedUrl: embedUrl,
    referer: referer || '',
    quality: quality || 'HD',
    languageLabel: 'Latino',
    uniqueKey: provInfo.id + '|' + baseEmbed
  };
}

function getWpApiJson(base, path, params, cb) {
  var qs = [];
  var pKeys = Object.keys(params || {});
  for (var i = 0; i < pKeys.length; i++) {
    qs.push(encodeURIComponent(pKeys[i]) + '=' + encodeURIComponent(params[pKeys[i]]));
  }
  var fullUrl = base + path + (qs.length ? '?' + qs.join('&') : '');
  httpRequest({
    url: fullUrl,
    headers: {
      'Accept': 'application/json, text/plain, */*',
      'Referer': base + '/'
    },
    timeout: 7500
  }, function (err, res) {
    if (err || !res || res.status < 200 || res.status >= 300 || !res.body) {
      return cb(null);
    }
    try {
      var json = JSON.parse(res.body);
      if (json && json.error) return cb(null);
      return cb(json);
    } catch (e) {
      return cb(null);
    }
  });
}

function findWpfEmbeds(provInfo, baseUrls, query, cb) {
  var cacheKey = provInfo.id + ':' + query.mediaType + ':' + query.tmdbId;
  var cachedMatch = matchCache.get(cacheKey);

  function afterPostMatch(matched) {
    if (!matched) return cb([]);
    if (query.mediaType === 'TV') {
      resolveWpfEpisode(provInfo, matched.baseUrl, matched.postId, query.season, query.episode, function (epPostId) {
        if (!epPostId) return cb([]);
        fetchWpfPlayer(provInfo, matched.baseUrl, epPostId, cb);
      });
    } else {
      fetchWpfPlayer(provInfo, matched.baseUrl, matched.postId, cb);
    }
  }

  if (cachedMatch) {
    return afterPostMatch(cachedMatch);
  }

  var terms = buildSearchTerms(query);
  var expectedType = query.mediaType === 'MOVIE' ? 'movies' : 'tvshows';
  var baseIdx = 0;

  function tryNextBase() {
    if (baseIdx >= baseUrls.length) return afterPostMatch(null);
    var base = baseUrls[baseIdx++];
    var bestPost = null;
    var bestScore = 0;
    var termIdx = 0;

    function tryNextTerm() {
      if (termIdx >= terms.length || bestScore >= 120) {
        if (bestPost && bestScore >= 65) {
          matchCache.set(cacheKey, bestPost);
          return afterPostMatch(bestPost);
        }
        return tryNextBase();
      }
      var term = terms[termIdx++];
      getWpApiJson(base, '/wp-api/v1/search', { q: term, page: '1' }, function (json) {
        var posts = json && json.data && json.data.posts;
        if (Array.isArray(posts)) {
          for (var i = 0; i < posts.length; i++) {
            var p = posts[i];
            if (!p) continue;
            var postType = String(p.type || p.post_type || '').toLowerCase();
            if (postType && postType !== expectedType) continue;
            var pid = parseInt(p._id, 10) || 0;
            if (pid <= 0) continue;
            var title = String(p.title || '');
            var origTitle = p.original_title ? String(p.original_title) : null;
            var year = extractYear(p.release_date) || extractYear(title);
            var sc = scoreCandidate(title, origTitle, year, query);
            if (sc > bestScore) {
              bestScore = sc;
              bestPost = { baseUrl: base, postId: pid, title: title };
            }
          }
        }
        tryNextTerm();
      });
    }
    tryNextTerm();
  }
  tryNextBase();
}

function resolveWpfEpisode(provInfo, baseUrl, seriesId, season, episode, cb) {
  if (!season || !episode) return cb(null);
  var epKey = provInfo.id + ':' + seriesId + ':S' + season + 'E' + episode;
  var cached = episodeIdCache.get(epKey);
  if (cached) return cb(cached);

  var page = 1;
  function tryPage() {
    if (page > 3) return cb(null);
    var curPage = page++;
    getWpApiJson(baseUrl, '/wp-api/v1/single/episodes/list', {
      _id: String(seriesId),
      season: String(season),
      page: String(curPage),
      postsPerPage: '50'
    }, function (json) {
      var posts = json && json.data && json.data.posts;
      if (!Array.isArray(posts) || posts.length === 0) return cb(null);
      for (var i = 0; i < posts.length; i++) {
        var ep = posts[i];
        var epId = parseInt(ep && ep._id, 10) || 0;
        var epNum = parseInt(ep && ep.episode_number, 10) || -1;
        if (epId > 0 && epNum > 0) {
          episodeIdCache.set(provInfo.id + ':' + seriesId + ':S' + season + 'E' + epNum, epId);
        }
      }
      var found = episodeIdCache.get(epKey);
      if (found) return cb(found);
      if (posts.length < 50) return cb(null);
      tryPage();
    });
  }
  tryPage();
}

function fetchWpfPlayer(provInfo, baseUrl, postId, cb) {
  getWpApiJson(baseUrl, '/wp-api/v1/player', { postId: String(postId), demo: '0' }, function (json) {
    var embeds = json && json.data && json.data.embeds;
    if (!Array.isArray(embeds)) return cb([]);
    var out = [];
    for (var i = 0; i < embeds.length; i++) {
      var obj = embeds[i];
      if (!obj) continue;
      var u = String(obj.url || '').replace(/\\\//g, '/').trim();
      if (!/^https?:\/\//i.test(u)) continue;
      var lang = obj.language || obj.lang || obj.legacyLanguageLabel || '';
      if (!isLatinoAudio(lang, false)) continue;
      var srv = obj.server || obj.provider || 'Servidor';
      var qual = obj.quality || obj.qualityLabel || 'HD';
      out.push(makeCandidate(provInfo, srv, u, baseUrl + '/', qual));
    }
    cb(out);
  });
}

function findHackstoreEmbeds(query, cb) {
  var baseUrl = 'https://hackstore.is';
  var mediaKey = query.mediaType + ':' + query.tmdbId;

  function fetchHtml(targetUrl, referer, done) {
    httpRequest({
      url: targetUrl,
      headers: {
        'Referer': referer || (baseUrl + '/'),
        'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8'
      },
      timeout: 7500
    }, function (err, res) {
      if (err || !res || res.status < 200 || res.status >= 300) return done(null);
      done(res.body || '');
    });
  }

  function resolveMediaPage(done) {
    var cached = hackPageCache.get(mediaKey);
    if (cached) return done(cached);

    var expectedSeg = query.mediaType === 'MOVIE' ? '/peliculas/' : '/series/';
    var terms = buildSearchTerms(query);
    var bestUrl = null;
    var bestScore = 0;
    var idx = 0;
    var linkRe = new RegExp('href=["\'](https?://[^"\']*' + expectedSeg.replace(/\//g, '\\/') + '[^"\'/#?]+/?)["\']', 'gi');

    function nextTerm() {
      if (idx >= terms.length || bestScore >= 120) {
        if (bestScore >= 65 && bestUrl) {
          hackPageCache.set(mediaKey, bestUrl);
          return done(bestUrl);
        }
        return done(null);
      }
      var term = terms[idx++];
      fetchHtml(baseUrl + '/?s=' + encodeURIComponent(term), baseUrl + '/', function (html) {
        if (html) {
          var seen = Object.create(null);
          linkRe.lastIndex = 0;
          var m;
          while ((m = linkRe.exec(html)) !== null) {
            var u = m[1];
            if (seen[u]) continue;
            seen[u] = true;
            var slug = u.replace(/\/+$/, '').split('/').pop() || '';
            if (!slug || slug === 'peliculas' || slug === 'series' || slug.indexOf('peliculas-por') === 0) continue;
            var yr = extractYear(slug);
            var titleGuess = slug.replace(/-\d{4}$/, '').replace(/-/g, ' ');
            var sc = scoreCandidate(titleGuess, null, yr, query);
            if (sc > bestScore) {
              bestScore = sc;
              bestUrl = u;
            }
          }
        }
        nextTerm();
      });
    }
    nextTerm();
  }

  function resolveTargetPage(done) {
    resolveMediaPage(function (mediaPage) {
      if (!mediaPage) return done(null);
      if (query.mediaType === 'MOVIE') return done(mediaPage);
      if (!query.season || !query.episode) return done(null);

      var epKey = 'EP:' + query.tmdbId + ':S' + query.season + 'E' + query.episode;
      var cachedEp = hackPageCache.get(epKey);
      if (cachedEp) return done(cachedEp);

      fetchHtml(mediaPage, baseUrl + '/', function (seriesHtml) {
        if (!seriesHtml) return done(null);
        var suffix = '-' + query.season + 'x' + query.episode + '/';
        var epRe = /href=["'](https?:\/\/[^"']*\/episodio\/[^"']+)["']/gi;
        var m;
        var matched = null;
        while ((m = epRe.exec(seriesHtml)) !== null) {
          var norm = m[1].slice(-1) === '/' ? m[1] : (m[1] + '/');
          if (norm.toLowerCase().slice(-suffix.length) === suffix.toLowerCase()) {
            matched = m[1];
            break;
          }
        }
        if (matched) {
          hackPageCache.set(epKey, matched);
          return done(matched);
        }
        var seriesSlug = mediaPage.replace(/\/+$/, '').split('/').pop().replace(/-\d{4}$/, '');
        if (seriesSlug) {
          var guess = baseUrl + '/episodio/' + seriesSlug + '-' + query.season + 'x' + query.episode + '/';
          hackPageCache.set(epKey, guess);
          return done(guess);
        }
        done(null);
      });
    });
  }

  resolveTargetPage(function (pageUrl) {
    if (!pageUrl) return cb([]);
    fetchHtml(pageUrl, baseUrl + '/', function (html) {
      if (!html) return cb([]);
      var groupMatch = html.match(/<ul[^>]*data-source-group=["']latino["'][^>]*>([\s\S]*?)<\/ul>/i);
      if (!groupMatch) return cb([]);
      var block = groupMatch[1];
      var itemRe = /data-player-src=["']([^"']+)["'][^>]*>([\s\S]*?)<\/a>/gi;
      var rawItems = [];
      var m;
      while ((m = itemRe.exec(block)) !== null) {
        var rawSrc = decodeHtmlEntities(m[1]).trim();
        var rawLbl = m[2].replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
        var playUrl = /^https?:\/\//i.test(rawSrc) ? rawSrc : (rawSrc.charAt(0) === '/' ? baseUrl + rawSrc : baseUrl + '/' + rawSrc);
        rawItems.push({ playUrl: playUrl, label: rawLbl });
      }
      if (!rawItems.length) return cb([]);

      var out = [];
      var pending = rawItems.length;
      for (var i = 0; i < rawItems.length; i++) {
        (function (item) {
          fetchHtml(item.playUrl, pageUrl, function (body) {
            if (body) {
              var redir = body.match(/window\.location(?:\.href)?\s*=\s*['"](https?:\/\/[^'"]+)['"]/i);
              var ifr = !redir && body.match(/<iframe[^>]+src=["'](https?:\/\/[^"']+)["']/i);
              var resolved = (redir && redir[1]) || (ifr && ifr[1]);
              if (resolved) {
                var qm = item.label.match(/\b(4k|1080p|720p|full\s*hd|hd)\b/i);
                var qual = qm ? qm[1].toUpperCase() : 'HD';
                var srv = item.label.split(' ')[0] || 'Hackstore';
                out.push(makeCandidate(PROVIDERS.HACKSTORE, srv, resolved, pageUrl, qual));
              }
            }
            if (--pending === 0) cb(out);
          });
        })(rawItems[i]);
      }
    });
  });
}

function findVideoAppEmbeds(query, cb) {
  if (!query.tmdbId || query.tmdbId <= 0) return cb([]);
  var u = null;
  if (query.mediaType === 'MOVIE') {
    u = 'https://videoapp.zip/e/movie/' + query.tmdbId;
  } else if (query.season > 0 && query.episode > 0) {
    u = 'https://videoapp.zip/e/tv/' + query.tmdbId + '/' + query.season + '/' + query.episode;
  }
  if (!u) return cb([]);
  cb([makeCandidate(PROVIDERS.VIDEOAPP, 'VideoApp', u, 'https://lamovie.org/', '1080p')]);
}

/* ============================================================================
 * Extractores de Hosts (Vimeos, VideoApp, Voe, PackedHls, StreamTape)
 * ========================================================================== */
function encodeBase(num, base) {
  var chars = '0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ';
  if (num < base) return chars.charAt(num);
  return encodeBase(Math.floor(num / base), base) + chars.charAt(num % base);
}

function unpackDeanEdwards(html) {
  var re = /eval\(function\(p,a,c,k,e,[dr]\)\{[\s\S]*?\}\(\s*'((?:\\.|[^'])*)'\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*'((?:\\.|[^'])*)'\.split\('\|'\)/g;
  var out = '';
  var m;
  while ((m = re.exec(html)) !== null) {
    var payload = m[1];
    var radix = parseInt(m[2], 10) || 36;
    var symtab = m[4].split('|');
    var result = payload;
    for (var i = symtab.length - 1; i >= 0; i--) {
      if (symtab[i]) {
        var tok = encodeBase(i, radix);
        var tokRe = new RegExp('\\b' + tok.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '\\b', 'g');
        result = result.replace(tokRe, symtab[i].replace(/\$/g, '$$$$'));
      }
    }
    out += result + '\n';
  }
  return out;
}

function canHandleVimeos(u) { return String(u || '').toLowerCase().indexOf('vimeos.') !== -1; }
function canHandleVideoApp(u) { return String(u || '').toLowerCase().indexOf('videoapp.') !== -1; }
function canHandleVoe(u) {
  var l = String(u || '').toLowerCase();
  return l.indexOf('voe.') !== -1 || l.indexOf('voesx') !== -1 || l.indexOf('jilliandescribecompany') !== -1;
}
function canHandlePackedHls(u) {
  var l = String(u || '').toLowerCase();
  return l.indexOf('vidhide') !== -1 || l.indexOf('filemoon') !== -1 || l.indexOf('streamwish') !== -1 ||
    l.indexOf('wishembed') !== -1 || l.indexOf('dhtpre') !== -1 || l.indexOf('hglink') !== -1 ||
    l.indexOf('goodstream') !== -1 || l.indexOf('luluvdo') !== -1;
}
function canHandleStreamTape(u) {
  var l = String(u || '').toLowerCase();
  return l.indexOf('streamtape') !== -1 || l.indexOf('strtape') !== -1;
}

function isHostSupported(u) {
  return canHandleVimeos(u) || canHandleVideoApp(u) || canHandleVoe(u) || canHandlePackedHls(u) || canHandleStreamTape(u);
}

function hostPriority(u) {
  var l = String(u || '').toLowerCase();
  if (l.indexOf('vimeos.') !== -1) return 0;
  if (l.indexOf('videoapp.') !== -1) return 1;
  if (l.indexOf('voe.') !== -1) return 2;
  if (l.indexOf('vidhide') !== -1 || l.indexOf('filemoon') !== -1) return 3;
  if (l.indexOf('streamwish') !== -1) return 4;
  if (l.indexOf('streamtape') !== -1) return 5;
  return 6;
}

function normalizeDedupKey(u) {
  var clean = String(u || '').split('?')[0].replace(/\/+$/, '').toLowerCase();
  var m = clean.match(/vimeos\.[^\/]+\/embed-([a-z0-9]+)\.html/);
  return m ? ('vimeos:' + m[1]) : clean;
}

function extractVimeos(candidate, cb) {
  var embedUrl = candidate.embedUrl;
  if (embedUrl.toLowerCase().indexOf('?cf=') !== -1) {
    embedUrl = embedUrl.split('?')[0];
  }
  var origin = originOf(embedUrl);

  httpRequest({
    url: embedUrl,
    headers: {
      'Referer': candidate.referer || (origin + '/'),
      'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8'
    },
    timeout: 8000
  }, function (err, res) {
    if (err || !res || res.status < 200 || res.status >= 300) return cb(null);
    var firstHtml = res.body || '';

    function parsePlayerHtml(playerHtml) {
      var gm = playerHtml.match(/XVSPlaybackGuard\.create\(\s*(\{[\s\S]*?\})\s*\)/);
      if (gm && gm[1]) {
        try {
          var grant = JSON.parse(gm[1]);
          var masterUrl = String(grant.url || '').replace(/\\\//g, '/').trim();
          var credential = String(grant.credential || '').trim();
          if (/^https?:\/\//i.test(masterUrl)) {
            var hdrs = {
              'User-Agent': USER_AGENT,
              'Referer': origin + '/',
              'Origin': origin,
              'Accept': '*/*'
            };
            if (credential) hdrs['X-XVS-Playback'] = credential;
            return cb({
              candidate: candidate,
              streamUrl: masterUrl,
              headers: hdrs,
              isHls: masterUrl.toLowerCase().indexOf('.m3u8') !== -1,
              quality: candidate.quality || '1080p'
            });
          }
        } catch (e) {}
      }

      var unpacked = unpackDeanEdwards(playerHtml);
      var combined = unpacked + '\n' + playerHtml;
      var m1 = combined.match(/(https?:\/\/[^\s"'<>\\]+?\.m3u8[^\s"'<>\\]*)/);
      var m2 = !m1 && combined.match(/file\s*:\s*["'](https?:\/\/[^"']+\.(?:m3u8|mp4)[^"']*)["']/);
      var direct = (m1 && m1[1]) || (m2 && m2[1]);
      if (!direct) return cb(null);
      direct = direct.replace(/\\\//g, '/');
      cb({
        candidate: candidate,
        streamUrl: direct,
        headers: {
          'User-Agent': USER_AGENT,
          'Referer': origin + '/',
          'Origin': origin,
          'Accept': '*/*'
        },
        isHls: direct.toLowerCase().indexOf('.m3u8') !== -1,
        quality: candidate.quality || '1080p'
      });
    }

    if (firstHtml.toLowerCase().indexOf('id="playback"') !== -1 ||
        firstHtml.toLowerCase().indexOf('name="op" value="embed"') !== -1) {
      var formAct = firstHtml.match(/<form[^>]+action=["']([^"']+)["']/i);
      var postUrl = embedUrl;
      if (formAct && formAct[1]) {
        if (/^https?:\/\//i.test(formAct[1])) postUrl = formAct[1];
        else if (formAct[1].charAt(0) === '/') postUrl = origin + formAct[1];
        else postUrl = origin + '/' + formAct[1];
      }

      var pairs = [];
      var tagRe = /<input\b[^>]*>/gi;
      var tm;
      while ((tm = tagRe.exec(firstHtml)) !== null) {
        var tag = tm[0];
        var nm = tag.match(/name=["']([^"']+)["']/i);
        if (!nm) continue;
        var vl = tag.match(/value=["']([^"']*)["']/i);
        pairs.push(encodeURIComponent(nm[1]) + '=' + encodeURIComponent(vl ? vl[1] : ''));
      }
      if (pairs.length === 0) return parsePlayerHtml(firstHtml);

      httpRequest({
        url: postUrl,
        method: 'POST',
        body: pairs.join('&'),
        headers: {
          'Content-Type': 'application/x-www-form-urlencoded',
          'Referer': embedUrl,
          'Origin': origin,
          'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8'
        },
        timeout: 8000
      }, function (err2, res2) {
        if (err2 || !res2 || res2.status < 200 || res2.status >= 300) return cb(null);
        parsePlayerHtml(res2.body || '');
      });
    } else {
      parsePlayerHtml(firstHtml);
    }
  });
}

function extractVideoApp(candidate, cb) {
  httpRequest({
    url: candidate.embedUrl,
    headers: {
      'Referer': candidate.referer || 'https://lamovie.org/',
      'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8'
    },
    timeout: 8000
  }, function (err, res) {
    if (err || !res || res.status < 200 || res.status >= 300) return cb(null);
    var html = res.body || '';
    var m = html.match(/https:\/\/vimeos\.[a-z]+\/embed-[a-zA-Z0-9]+\.html[^"'\\\s<>]*/);
    if (!m) return cb(null);
    var cleanVimeos = m[0].replace(/\\\//g, '/').split('?')[0];
    var delegated = {
      providerId: candidate.providerId,
      providerName: candidate.providerName,
      providerPriority: candidate.providerPriority,
      serverName: candidate.serverName,
      hostLabel: 'Vimeos',
      displayLabel: candidate.displayLabel,
      embedUrl: cleanVimeos,
      referer: 'https://videoapp.zip/',
      quality: candidate.quality,
      languageLabel: candidate.languageLabel,
      uniqueKey: candidate.uniqueKey
    };
    extractVimeos(delegated, function (stream) {
      if (!stream) return cb(null);
      stream.candidate = candidate;
      cb(stream);
    });
  });
}

function decodeVoePayload(encoded) {
  try {
    var rot13 = '';
    for (var i = 0; i < encoded.length; i++) {
      var c = encoded.charCodeAt(i);
      if (c >= 97 && c <= 122) rot13 += String.fromCharCode(97 + ((c - 97 + 13) % 26));
      else if (c >= 65 && c <= 90) rot13 += String.fromCharCode(65 + ((c - 65 + 13) % 26));
      else rot13 += encoded.charAt(i);
    }
    var cleaned = rot13.replace(/(@\$|\^\^|~@|%\?|\*~|!!|#&)/g, '');
    var step1 = toBuffer(padBase64(cleaned), 'base64');
    var rev = '';
    for (var j = step1.length - 1; j >= 0; j--) {
      rev += String.fromCharCode((step1[j] - 3) & 0xFF);
    }
    return toBuffer(padBase64(rev), 'base64').toString('utf8');
  } catch (e) {
    return null;
  }
}

function extractVoe(candidate, cb) {
  var currentUrl = candidate.embedUrl;

  function fetchPage(u, ref, done) {
    httpRequest({
      url: u,
      headers: { 'Referer': ref || (originOf(u) + '/') },
      timeout: 8000
    }, function (err, res) {
      if (err || !res || res.status < 200 || res.status >= 300) return done(null);
      done(res.body || '');
    });
  }

  function finishWithHtml(html, finalUrl) {
    var streamUrl = null;
    var scriptRe = /<script[^>]*type=["']application\/json["'][^>]*>\s*\[\s*"([^"]+)"\s*\]\s*<\/script>/gi;
    var m;
    while ((m = scriptRe.exec(html)) !== null) {
      var dec = decodeVoePayload(m[1]);
      if (!dec) continue;
      try {
        var obj = JSON.parse(dec);
        var u = obj.source || obj.fallback || obj.direct_access_url || '';
        if (/^https?:\/\//i.test(u)) { streamUrl = u; break; }
      } catch (e) {}
    }
    if (!streamUrl) {
      var leg = html.match(/['"]hls['"]\s*:\s*['"]([^'"]+)['"]/);
      if (leg && leg[1]) {
        if (/^https?:\/\//i.test(leg[1])) streamUrl = leg[1];
        else {
          try {
            var d2 = toBuffer(padBase64(leg[1]), 'base64').toString('utf8');
            if (/^https?:\/\//i.test(d2)) streamUrl = d2;
          } catch (e) {}
        }
      }
    }
    if (!streamUrl) {
      var m3 = html.match(/(https?:\/\/[^\s"'<>\\]+?\.m3u8[^\s"'<>\\]*)/);
      if (m3) streamUrl = m3[1];
    }
    if (!streamUrl) return cb(null);

    var origin = originOf(finalUrl);
    var clean = streamUrl.replace(/\\\//g, '/');
    cb({
      candidate: candidate,
      streamUrl: clean,
      headers: {
        'User-Agent': USER_AGENT,
        'Referer': origin + '/',
        'Origin': origin,
        'Accept': '*/*'
      },
      isHls: clean.toLowerCase().indexOf('.m3u8') !== -1,
      quality: candidate.quality || '1080p'
    });
  }

  fetchPage(currentUrl, candidate.referer, function (html) {
    if (!html) return cb(null);
    var redir = html.match(/window\.location(?:\.href)?\s*=\s*['"](https?:\/\/[^'"]+)['"]/);
    if (redir && redir[1]) {
      fetchPage(redir[1], currentUrl, function (html2) {
        if (!html2) return cb(null);
        finishWithHtml(html2, redir[1]);
      });
    } else {
      finishWithHtml(html, currentUrl);
    }
  });
}

function extractPackedHls(candidate, cb) {
  httpRequest({
    url: candidate.embedUrl,
    headers: { 'Referer': candidate.referer || (originOf(candidate.embedUrl) + '/') },
    timeout: 8000
  }, function (err, res) {
    if (err || !res || res.status < 200 || res.status >= 300) return cb(null);
    var html = res.body || '';
    var combined = unpackDeanEdwards(html) + '\n' + html;
    var m1 = combined.match(/file\s*:\s*["'](https?:\/\/[^"']+\.(?:m3u8|mp4)[^"']*)["']/);
    var m2 = !m1 && combined.match(/(https?:\/\/[^\s"'<>\\]+?\.m3u8[^\s"'<>\\]*)/);
    var raw = (m1 && m1[1]) || (m2 && m2[1]);
    if (!raw) return cb(null);
    var clean = raw.replace(/\\\//g, '/');
    var origin = originOf(candidate.embedUrl);
    cb({
      candidate: candidate,
      streamUrl: clean,
      headers: {
        'User-Agent': USER_AGENT,
        'Referer': origin + '/',
        'Origin': origin,
        'Accept': '*/*'
      },
      isHls: clean.toLowerCase().indexOf('.m3u8') !== -1,
      quality: candidate.quality || '1080p'
    });
  });
}

function extractStreamTape(candidate, cb) {
  httpRequest({
    url: candidate.embedUrl,
    headers: { 'Referer': candidate.referer || 'https://streamtape.com/' },
    timeout: 8000
  }, function (err, res) {
    if (err || !res || res.status < 200 || res.status >= 300) return cb(null);
    var html = res.body || '';
    var m = html.match(/getElementById\(['"](?:norobotlink|ideoolink|robotlink)['"]\)\.innerHTML\s*=\s*['"]([^'"]+)['"]\s*\+\s*\(['"]([^'"]+)['"]\)\.substring\((\d+)\)(?:\.substring\((\d+)\))?/);
    var finalUrl = null;
    if (m) {
      var prefix = m[1];
      var tok = m[2].substring(parseInt(m[3], 10));
      if (m[4]) tok = tok.substring(parseInt(m[4], 10));
      var raw = prefix.indexOf('//') === 0 ? ('https:' + prefix + tok) : ('https://streamtape.com' + prefix + tok);
      finalUrl = raw.indexOf('&stream=') !== -1 ? raw : (raw + '&stream=1');
    } else {
      var fb = html.match(/['"](https?:\/\/[^'"]*?\/get_video\?id=[^'"]+)['"]/);
      if (fb) {
        finalUrl = fb[1].indexOf('&stream=') !== -1 ? fb[1] : (fb[1] + '&stream=1');
      }
    }
    if (!finalUrl) return cb(null);
    cb({
      candidate: candidate,
      streamUrl: finalUrl,
      headers: {
        'User-Agent': USER_AGENT,
        'Referer': candidate.embedUrl
      },
      isHls: false,
      quality: '720p'
    });
  });
}

function extractCandidateRaw(candidate, cb) {
  var u = candidate.embedUrl;
  if (canHandleVimeos(u)) return extractVimeos(candidate, cb);
  if (canHandleVideoApp(u)) return extractVideoApp(candidate, cb);
  if (canHandleVoe(u)) return extractVoe(candidate, cb);
  if (canHandlePackedHls(u)) return extractPackedHls(candidate, cb);
  if (canHandleStreamTape(u)) return extractStreamTape(candidate, cb);
  cb(null);
}

function probeStream(stream, cb) {
  var hdrs = {};
  var ks = Object.keys(stream.headers || {});
  for (var i = 0; i < ks.length; i++) hdrs[ks[i]] = stream.headers[ks[i]];
  hdrs['Range'] = 'bytes=0-128';
  httpRequest({
    url: stream.streamUrl,
    headers: hdrs,
    timeout: 4000,
    probeOnly: true
  }, function (err, res) {
    if (err) {
      return cb(String(err.message || '').indexOf('timeout') !== -1 ? 'TIMEOUT' : 'DEAD');
    }
    if (res && res.status >= 200 && res.status < 400) return cb('ALIVE');
    cb('DEAD');
  });
}

/* ============================================================================
 * Orquestador Paralelo (discover + resolveBest + proxy registration)
 * ========================================================================== */
function registerProxySession(stream) {
  var token = crypto.randomBytes(8).toString('hex');
  proxySessions.set(token, {
    streamUrl: stream.streamUrl,
    headers: stream.headers || {},
    isHls: !!stream.isHls
  });
  var proxyUrl = 'http://' + HOST + ':' + PORT + '/stream/' + token + (stream.isHls ? '/master.m3u8' : '/video.mp4');
  return {
    candidate: stream.candidate,
    streamUrl: stream.streamUrl,
    proxyUrl: proxyUrl,
    proxyToken: token,
    isHls: !!stream.isHls,
    quality: stream.quality || 'HD'
  };
}

function discoverCandidates(query, provFlags, forceRefresh, cb) {
  var cacheKey = query.mediaType + ':' + query.tmdbId + ':S' + (query.season || 0) + 'E' + (query.episode || 0);
  if (!forceRefresh) {
    var cached = candidatesCache.get(cacheKey);
    if (cached) return cb(cached);
  }

  var flags = provFlags || {};
  var tasks = [];
  if (flags.enableLaMovie !== false) {
    tasks.push(function (done) {
      findWpfEmbeds(PROVIDERS.LAMOVIE, ['https://lamovie.org', 'https://lamovie.la'], query, done);
    });
  }
  if (flags.enableCineCalidad !== false) {
    tasks.push(function (done) {
      findWpfEmbeds(PROVIDERS.CINECALIDAD, ['https://cinecalidad.org'], query, done);
    });
  }
  if (flags.enableHackstore !== false) {
    tasks.push(function (done) {
      findHackstoreEmbeds(query, done);
    });
  }
  if (flags.enableVideoAppFastPath !== false) {
    tasks.push(function (done) {
      findVideoAppEmbeds(query, done);
    });
  }
  if (tasks.length === 0) {
    tasks.push(function (done) { findVideoAppEmbeds(query, done); });
  }

  var collected = [];
  var pending = tasks.length;
  var finishedAll = false;

  function finishDiscover() {
    if (finishedAll) return;
    finishedAll = true;
    var supported = [];
    for (var i = 0; i < collected.length; i++) {
      if (isHostSupported(collected[i].embedUrl)) supported.push(collected[i]);
    }
    supported.sort(function (a, b) {
      var hp = hostPriority(a.embedUrl) - hostPriority(b.embedUrl);
      if (hp !== 0) return hp;
      return a.providerPriority - b.providerPriority;
    });
    var deduped = [];
    var seen = Object.create(null);
    for (var j = 0; j < supported.length; j++) {
      var dk = normalizeDedupKey(supported[j].embedUrl);
      if (!seen[dk]) {
        seen[dk] = true;
        deduped.push(supported[j]);
      }
    }
    if (deduped.length > 0) candidatesCache.set(cacheKey, deduped);
    cb(deduped);
  }

  var overallTimer = setTimeout(finishDiscover, 9000);

  for (var t = 0; t < tasks.length; t++) {
    (function (fn) {
      var taskDone = false;
      var tmr = setTimeout(function () {
        if (taskDone) return;
        taskDone = true;
        if (--pending === 0) { clearTimeout(overallTimer); finishDiscover(); }
      }, 8500);
      try {
        fn(function (list) {
          if (taskDone) return;
          taskDone = true;
          clearTimeout(tmr);
          if (Array.isArray(list)) {
            for (var k = 0; k < list.length; k++) collected.push(list[k]);
          }
          if (--pending === 0) { clearTimeout(overallTimer); finishDiscover(); }
        });
      } catch (e) {
        if (!taskDone) {
          taskDone = true;
          clearTimeout(tmr);
          if (--pending === 0) { clearTimeout(overallTimer); finishDiscover(); }
        }
      }
    })(tasks[t]);
  }
}

function resolveFirstAlive(candidates, cb) {
  if (!candidates || candidates.length === 0) return cb(null);

  for (var i = 0; i < candidates.length; i++) {
    var cached = streamCache.get(candidates[i].uniqueKey);
    if (cached) return cb(registerProxySession(cached));
  }

  var slice = candidates.slice(0, 6);
  var pending = slice.length;
  var resolved = false;
  var chosen = null;
  var chosenIdx = 999;
  var timeoutFallback = null;
  var graceTimer = null;

  function finish() {
    if (resolved) return;
    resolved = true;
    if (graceTimer) clearTimeout(graceTimer);
    var finalStream = chosen || timeoutFallback;
    cb(finalStream ? registerProxySession(finalStream) : null);
  }

  for (var idx = 0; idx < slice.length; idx++) {
    (function (index, cand) {
      var doneOne = false;
      var tmr = setTimeout(function () {
        if (doneOne) return;
        doneOne = true;
        if (--pending === 0) finish();
      }, 9500);

      extractCandidateRaw(cand, function (stream) {
        if (doneOne || resolved) { clearTimeout(tmr); return; }
        if (!stream) {
          doneOne = true;
          clearTimeout(tmr);
          if (--pending === 0) finish();
          return;
        }
        probeStream(stream, function (status) {
          if (doneOne || resolved) { clearTimeout(tmr); return; }
          doneOne = true;
          clearTimeout(tmr);
          if (status === 'ALIVE') {
            streamCache.set(cand.uniqueKey, stream);
            if (index < chosenIdx) {
              chosen = stream;
              chosenIdx = index;
            }
            if (chosenIdx === 0 || pending - 1 === 0) {
              pending--;
              return finish();
            }
            if (!graceTimer) {
              graceTimer = setTimeout(finish, 600);
            }
          } else if (status === 'TIMEOUT' && !timeoutFallback) {
            timeoutFallback = stream;
          }
          if (--pending === 0) finish();
        });
      });
    })(idx, slice[idx]);
  }
}

function resolveSingleCandidate(candidate, cb) {
  var cached = streamCache.get(candidate.uniqueKey);
  if (cached) {
    return probeStream(cached, function (st) {
      if (st === 'ALIVE') return cb(registerProxySession(cached));
      streamCache.del(candidate.uniqueKey);
      doExtract();
    });
  }
  doExtract();

  function doExtract() {
    extractCandidateRaw(candidate, function (stream) {
      if (!stream) return cb(null);
      probeStream(stream, function (st) {
        if (st === 'DEAD') return cb(null);
        if (st === 'ALIVE') streamCache.set(candidate.uniqueKey, stream);
        cb(registerProxySession(stream));
      });
    });
  }
}

/* ============================================================================
 * Reescritura de Manifiestos HLS + Proxy en Streaming
 * ========================================================================== */
function isSpanishAudioLine(line) {
  var l = line.toLowerCase();
  if (/language=["'](es|spa|es-419|es-mx|lat|es-la)["']/i.test(l)) return true;
  if (/name=["'][^"']*(espa|latin|es-419|mexico)[^"']*["']/i.test(l)) return true;
  return false;
}

function isCastellanoAudioLine(line) {
  var l = line.toLowerCase();
  if (/language=["']es-es["']/i.test(l)) return true;
  if (/name=["'][^"']*(castellano|spain|espana|españa)[^"']*["']/i.test(l)) return true;
  return false;
}

function extractGroupId(line) {
  var m = line.match(/GROUP-ID="([^"]+)"/i);
  return m ? m[1] : 'default';
}

function parseVariantMeta(streamInfLine) {
  var bwM = streamInfLine.match(/BANDWIDTH=(\d+)/i);
  var resM = streamInfLine.match(/RESOLUTION=(\d+)x(\d+)/i);
  var bw = bwM ? parseInt(bwM[1], 10) : 0;
  var w = resM ? parseInt(resM[1], 10) : 0;
  var h = resM ? parseInt(resM[2], 10) : 0;
  // Películas cinemascope (ej. 1920x800) son 1080p reales aunque la altura sin barras sea 800
  var effH = Math.max(h, Math.round((w * 9) / 16));
  var label = 'HD';
  if (effH >= 2000) label = '4K';
  else if (effH >= 1000) label = '1080p';
  else if (effH >= 680) label = '720p';
  else if (effH >= 440) label = '480p';
  else if (effH > 0) label = '360p';
  else if (bw >= 2000000) label = '1080p';
  else if (bw >= 1000000) label = '720p';
  return { bandwidth: bw, width: w, height: h, effectiveHeight: effH, label: label };
}

function rewriteHlsPlaylist(content, baseUrl, token, session, qualityParam) {
  var lines = String(content || '').split(/\r?\n/);
  var proxyBase = 'http://' + HOST + ':' + PORT + '/stream/' + token;

  // 1. Inspeccionar pistas de audio y detectar la pista Español Latino (y su ID a1/a2/a3 en nginx-vod)
  var spanishByGroup = Object.create(null);
  var spanishAudioId = null;
  var hasMuxedVodVariants = false;
  var isMaster = false;

  for (var a = 0; a < lines.length; a++) {
    var l = lines[a].trim();
    if (l.indexOf('#EXT-X-STREAM-INF:') === 0) {
      isMaster = true;
    } else if (l.indexOf('#EXT-X-MEDIA:') === 0 && /TYPE=AUDIO/i.test(l)) {
      isMaster = true;
      var gid = extractGroupId(l);
      if (isSpanishAudioLine(l)) {
        var isCast = isCastellanoAudioLine(l);
        if (!spanishByGroup[gid] || (spanishByGroup[gid].isCast && !isCast)) {
          spanishByGroup[gid] = { lineIndex: a, isCast: isCast };
          var uriM = l.match(/URI="([^"]+)"/i);
          if (uriM && uriM[1]) {
            var idM = uriM[1].match(/index-(a\d+)\.m3u8/i);
            if (idM) spanishAudioId = idM[1];
          }
        }
      }
    } else if (l && l.charAt(0) !== '#' && /index-v\d+-a\d+\.m3u8/i.test(l)) {
      hasMuxedVodVariants = true;
    }
  }

  var rewriteToMuxedSpanish = !!(hasMuxedVodVariants && spanishAudioId);

  // 2. Si es master playlist, extraer variantes para ordenarlas de MAYOR a MENOR calidad
  //    y evitar que Samsung AVPlay comience o caiga a resoluciones bajas (266p/360p)
  if (isMaster) {
    var headerLines = [];
    var variantBlocks = [];
    var footerLines = [];

    for (var i = 0; i < lines.length; i++) {
      var line = lines[i];
      var trimmed = line.trim();
      if (!trimmed) continue;

      if (trimmed.indexOf('#EXT-X-MEDIA:') === 0 && /TYPE=AUDIO/i.test(trimmed)) {
        if (rewriteToMuxedSpanish) continue;
        var curGid = extractGroupId(trimmed);
        if (spanishByGroup[curGid]) {
          if (spanishByGroup[curGid].lineIndex !== i) continue;
          var modMedia = line
            .replace(/DEFAULT=(YES|NO)/gi, 'DEFAULT=YES')
            .replace(/AUTOSELECT=(YES|NO)/gi, 'AUTOSELECT=YES');
          if (!/DEFAULT=/i.test(modMedia)) modMedia += ',DEFAULT=YES';
          if (!/AUTOSELECT=/i.test(modMedia)) modMedia += ',AUTOSELECT=YES';
          modMedia = modMedia.replace(/URI="([^"]+)"/g, function (_full, uriVal) {
            var absM = urlMod.resolve(baseUrl, uriVal);
            return 'URI="' + proxyBase + '/playlist.m3u8?u=' + b64UrlEncode(absM) + '"';
          });
          headerLines.push(modMedia);
        } else {
          var modOther = line.replace(/URI="([^"]+)"/g, function (_full, uriVal) {
            var absO = urlMod.resolve(baseUrl, uriVal);
            var isPlO = /\.m3u8(\?|$)/i.test(absO);
            return 'URI="' + proxyBase + (isPlO ? '/playlist.m3u8?u=' : '/seg?u=') + b64UrlEncode(absO) + '"';
          });
          headerLines.push(modOther);
        }
        continue;
      }

      if (trimmed.indexOf('#EXT-X-STREAM-INF:') === 0) {
        var infLine = line;
        if (rewriteToMuxedSpanish) {
          infLine = infLine.replace(/,AUDIO="[^"]*"/gi, '').replace(/AUDIO="[^"]*",/gi, '');
        }
        // Buscar la siguiente línea no vacía con la URL de la variante
        var j = i + 1;
        while (j < lines.length && !lines[j].trim()) j++;
        if (j < lines.length) {
          var rawUrl = lines[j].trim();
          if (rewriteToMuxedSpanish) {
            rawUrl = rawUrl.replace(/index-v(\d+)-a\d+\.m3u8/i, 'index-v$1-' + spanishAudioId + '.m3u8');
          }
          var absV = urlMod.resolve(baseUrl, rawUrl);
          var meta = parseVariantMeta(infLine);
          variantBlocks.push({
            inf: infLine,
            url: proxyBase + '/playlist.m3u8?u=' + b64UrlEncode(absV),
            meta: meta
          });
          i = j;
        }
        continue;
      }

      if (trimmed.indexOf('#EXT-X-I-FRAME-STREAM-INF:') === 0) {
        var modIf = line.replace(/URI="([^"]+)"/g, function (_full, uriVal) {
          var tv = rewriteToMuxedSpanish
            ? uriVal.replace(/(index|iframes)-v(\d+)-a\d+\.m3u8/i, '$1-v$2-' + spanishAudioId + '.m3u8')
            : uriVal;
          var absIf = urlMod.resolve(baseUrl, tv);
          return 'URI="' + proxyBase + '/playlist.m3u8?u=' + b64UrlEncode(absIf) + '"';
        });
        footerLines.push(modIf);
        continue;
      }

      if (trimmed.indexOf('URI="') !== -1) {
        line = line.replace(/URI="([^"]+)"/g, function (_full, uriVal) {
          var absU = urlMod.resolve(baseUrl, uriVal);
          var isPlU = /\.m3u8(\?|$)/i.test(absU);
          return 'URI="' + proxyBase + (isPlU ? '/playlist.m3u8?u=' : '/seg?u=') + b64UrlEncode(absU) + '"';
        });
      }
      headerLines.push(line);
    }

    // Ordenar variantes de MAYOR calidad (1080p/4K) a MENOR
    variantBlocks.sort(function (x, y) {
      if (y.meta.effectiveHeight !== x.meta.effectiveHeight) {
        return y.meta.effectiveHeight - x.meta.effectiveHeight;
      }
      return y.meta.bandwidth - x.meta.bandwidth;
    });

    // Guardar lista de calidades disponibles en la sesión para el selector de Calidad del OSD
    if (session && variantBlocks.length > 0) {
      var list = [];
      for (var v = 0; v < variantBlocks.length; v++) {
        var vm = variantBlocks[v].meta;
        list.push({
          index: v,
          label: vm.label,
          resolution: (vm.width && vm.height) ? (vm.width + 'x' + vm.height) : vm.label,
          bandwidth: vm.bandwidth,
          effectiveHeight: vm.effectiveHeight
        });
      }
      session.variants = list;
    }

    // Seleccionar variantes a exponer según parámetro ?q= (por defecto: 'max' / HD sin 266p/360p)
    var qMode = String(qualityParam || 'hd').toLowerCase();
    var chosen = variantBlocks;
    if (variantBlocks.length > 1) {
      if (qMode === 'max') {
        chosen = [variantBlocks[0]];
      } else if (/^\d+$/.test(qMode)) {
        var idx = parseInt(qMode, 10);
        if (idx >= 0 && idx < variantBlocks.length) chosen = [variantBlocks[idx]];
      } else if (qMode === 'hd') {
        // Mantener solo variantes HD (>= 680p efectiva) para que AVPlay arranque en 1080p y nunca caiga a 266p/360p
        var hdOnly = [];
        for (var h = 0; h < variantBlocks.length; h++) {
          if (variantBlocks[h].meta.effectiveHeight >= 680) hdOnly.push(variantBlocks[h]);
        }
        chosen = hdOnly.length > 0 ? hdOnly : [variantBlocks[0]];
      }
    }

    var masterOut = [];
    for (var hl = 0; hl < headerLines.length; hl++) masterOut.push(headerLines[hl]);
    for (var vb = 0; vb < chosen.length; vb++) {
      masterOut.push(chosen[vb].inf);
      masterOut.push(chosen[vb].url);
    }
    for (var fl = 0; fl < footerLines.length; fl++) masterOut.push(footerLines[fl]);
    return masterOut.join('\n');
  }

  // 3. Playlist de segmentos (variant m3u8)
  var out = [];
  for (var s = 0; s < lines.length; s++) {
    var sLine = lines[s];
    var sTrim = sLine.trim();
    if (!sTrim) {
      out.push(sLine);
      continue;
    }
    if (sTrim.charAt(0) === '#') {
      if (sLine.indexOf('URI="') !== -1) {
        sLine = sLine.replace(/URI="([^"]+)"/g, function (_full, uriVal) {
          var abs = urlMod.resolve(baseUrl, uriVal);
          var isPl = /\.m3u8(\?|$)/i.test(abs);
          return 'URI="' + proxyBase + (isPl ? '/playlist.m3u8?u=' : '/seg?u=') + b64UrlEncode(abs) + '"';
        });
      }
      out.push(sLine);
    } else {
      var absSeg = urlMod.resolve(baseUrl, sTrim);
      var isPlSeg = /\.m3u8(\?|$)/i.test(absSeg);
      out.push(proxyBase + (isPlSeg ? '/playlist.m3u8?u=' : '/seg?u=') + b64UrlEncode(absSeg));
    }
  }
  return out.join('\n');
}

function pipeUpstreamMedia(targetUrl, sessionHeaders, clientReq, clientRes, redirectsLeft) {
  var parsed;
  try {
    parsed = urlMod.parse(targetUrl);
  } catch (e) {
    clientRes.writeHead(400);
    return clientRes.end('Bad URL');
  }

  var isHttps = parsed.protocol === 'https:';
  var lib = isHttps ? https : http;
  var reqHeaders = {};
  var hk = Object.keys(sessionHeaders || {});
  for (var i = 0; i < hk.length; i++) {
    reqHeaders[hk[i]] = sessionHeaders[hk[i]];
  }
  if (!reqHeaders['User-Agent']) reqHeaders['User-Agent'] = USER_AGENT;
  if (clientReq.headers.range) {
    reqHeaders['Range'] = clientReq.headers.range;
  }

  var reqOpts = {
    protocol: parsed.protocol,
    hostname: parsed.hostname,
    port: parsed.port || (isHttps ? 443 : 80),
    path: parsed.path || '/',
    method: clientReq.method === 'HEAD' ? 'HEAD' : 'GET',
    headers: reqHeaders,
    agent: isHttps ? httpsAgent : httpAgent
  };
  if (isHttps) {
    reqOpts.rejectUnauthorized = false;
    reqOpts.servername = parsed.hostname;
  }

  var upReq = lib.request(reqOpts, function (upRes) {
    var status = upRes.statusCode || 502;
    if (status >= 300 && status < 400 && upRes.headers.location && redirectsLeft > 0) {
      upRes.resume();
      var nextUrl = urlMod.resolve(targetUrl, upRes.headers.location);
      return pipeUpstreamMedia(nextUrl, sessionHeaders, clientReq, clientRes, redirectsLeft - 1);
    }

    var outHeaders = {
      'Access-Control-Allow-Origin': '*',
      'Cache-Control': 'no-cache'
    };
    var passthrough = ['content-type', 'content-length', 'content-range', 'accept-ranges'];
    for (var j = 0; j < passthrough.length; j++) {
      var h = passthrough[j];
      if (upRes.headers[h]) outHeaders[h] = upRes.headers[h];
    }
    if (!outHeaders['content-type']) {
      outHeaders['content-type'] = 'application/octet-stream';
    }

    clientRes.writeHead(status, outHeaders);
    if (clientReq.method === 'HEAD') {
      upRes.resume();
      return clientRes.end();
    }
    upRes.pipe(clientRes);
  });

  upReq.setTimeout(20000, function () {
    upReq.abort();
    if (!clientRes.headersSent) {
      clientRes.writeHead(504);
      clientRes.end('Upstream timeout');
    }
  });

  upReq.on('error', function () {
    if (!clientRes.headersSent) {
      clientRes.writeHead(502);
      clientRes.end('Upstream error');
    }
  });

  clientReq.on('close', function () {
    upReq.abort();
  });

  upReq.end();
}

/* ============================================================================
 * Servidor HTTP Local (127.0.0.1:8787)
 * ========================================================================== */
function sendJson(res, status, obj) {
  var body = JSON.stringify(obj);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Headers': '*',
    'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
    'Cache-Control': 'no-store'
  });
  res.end(body);
}

function readJsonBody(req, cb) {
  var chunks = [];
  req.on('data', function (c) { chunks.push(c); });
  req.on('end', function () {
    try {
      var raw = Buffer.concat(chunks).toString('utf8');
      cb(null, raw ? JSON.parse(raw) : {});
    } catch (e) {
      cb(e);
    }
  });
  req.on('error', function (e) { cb(e); });
}

function handleRequest(req, res) {
  if (req.method === 'OPTIONS') {
    res.writeHead(204, {
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Headers': '*',
      'Access-Control-Allow-Methods': 'GET, POST, OPTIONS'
    });
    return res.end();
  }

  var parsed = urlMod.parse(req.url || '/', true);
  var pathname = parsed.pathname || '/';
  var qs = parsed.query || {};

  // 1. Healthcheck
  if (pathname === '/api/health') {
    return sendJson(res, 200, {
      ok: true,
      node: process.version,
      uptimeMs: Date.now() - startedAt,
      errors: lastErrors.slice(-5)
    });
  }

  // 2. TMDB Proxy fallback (evita errores de SSL en Tizen 5.5)
  if (pathname === '/api/tmdb') {
    var tmdbPath = String(qs.path || '').replace(/^\/+/, '');
    var tmdbKey = String(qs.key || '').trim();
    if (!tmdbPath || !tmdbKey) return sendJson(res, 400, { error: 'missing_params' });

    var isBearer = tmdbKey.indexOf('eyJ') === 0;
    var extra = [];
    var qKeys = Object.keys(qs);
    for (var i = 0; i < qKeys.length; i++) {
      var k = qKeys[i];
      if (k === 'path' || k === 'key') continue;
      extra.push(encodeURIComponent(k) + '=' + encodeURIComponent(qs[k]));
    }
    if (!isBearer) extra.push('api_key=' + encodeURIComponent(tmdbKey));
    var tmdbUrl = 'https://api.themoviedb.org/3/' + tmdbPath + (extra.length ? '?' + extra.join('&') : '');
    var tmdbHeaders = { 'Accept': 'application/json' };
    if (isBearer) tmdbHeaders['Authorization'] = 'Bearer ' + tmdbKey;

    return httpRequest({ url: tmdbUrl, headers: tmdbHeaders, timeout: 10000 }, function (err, r) {
      if (err || !r) return sendJson(res, 502, { error: err ? err.message : 'tmdb_failed' });
      res.writeHead(r.status, {
        'Content-Type': 'application/json; charset=utf-8',
        'Access-Control-Allow-Origin': '*'
      });
      res.end(r.body);
    });
  }

  // 3. Descubrir candidatos sin extraer
  if (pathname === '/api/candidates' && req.method === 'POST') {
    return readJsonBody(req, function (err, body) {
      if (err) return sendJson(res, 400, { error: 'invalid_json' });
      discoverCandidates(body.query || body, body.providers, !!body.forceRefresh, function (candidates) {
        sendJson(res, 200, { candidates: candidates });
      });
    });
  }

  // 4. Descubrir + resolver mejor stream disponible
  if (pathname === '/api/resolve' && req.method === 'POST') {
    return readJsonBody(req, function (err, body) {
      if (err) return sendJson(res, 400, { error: 'invalid_json' });
      var query = body.query || body;
      var excluded = Object.create(null);
      var exList = body.excludedKeys || [];
      for (var e = 0; e < exList.length; e++) excluded[exList[e]] = true;

      discoverCandidates(query, body.providers, !!body.forceRefresh, function (allCandidates) {
        var filtered = [];
        for (var j = 0; j < allCandidates.length; j++) {
          if (!excluded[allCandidates[j].uniqueKey]) filtered.push(allCandidates[j]);
        }
        resolveFirstAlive(filtered, function (bestStream) {
          sendJson(res, 200, {
            candidates: allCandidates,
            bestStream: bestStream
          });
        });
      });
    });
  }

  // 5. Extraer un candidato específico (selección manual o failover)
  if (pathname === '/api/extract' && req.method === 'POST') {
    return readJsonBody(req, function (err, body) {
      if (err || !body || !body.candidate) return sendJson(res, 400, { error: 'missing_candidate' });
      resolveSingleCandidate(body.candidate, function (stream) {
        sendJson(res, 200, { stream: stream });
      });
    });
  }

  // 6. Invalidar / limpiar caché
  if (pathname === '/api/cache/clear' && req.method === 'POST') {
    candidatesCache.clear();
    streamCache.clear();
    return sendJson(res, 200, { ok: true });
  }

  // 7. Proxy HLS y MP4: /stream/:token/(master.m3u8|playlist.m3u8|seg|video.mp4|variants)
  var streamMatch = pathname.match(/^\/stream\/([a-f0-9]+)\/(master\.m3u8|playlist\.m3u8|seg|video\.mp4|variants)$/);
  if (streamMatch) {
    var token = streamMatch[1];
    var action = streamMatch[2];
    var session = proxySessions.get(token);
    if (!session) {
      res.writeHead(404, { 'Access-Control-Allow-Origin': '*' });
      return res.end('Session expired');
    }

    if (action === 'variants') {
      return sendJson(res, 200, { variants: session.variants || [] });
    }

    if (action === 'master.m3u8' || action === 'playlist.m3u8') {
      var targetPl = action === 'master.m3u8' ? session.streamUrl : b64UrlDecode(qs.u);
      if (!targetPl) {
        res.writeHead(400);
        return res.end('Missing playlist URL');
      }
      return httpRequest({
        url: targetPl,
        headers: session.headers,
        timeout: 12000
      }, function (err, r) {
        if (err || !r || r.status < 200 || r.status >= 400) {
          res.writeHead(502, { 'Access-Control-Allow-Origin': '*' });
          return res.end('Playlist fetch failed');
        }
        var rewritten = rewriteHlsPlaylist(r.body, r.finalUrl || targetPl, token, session, action === 'master.m3u8' ? qs.q : null);
        res.writeHead(200, {
          'Content-Type': 'application/vnd.apple.mpegurl',
          'Access-Control-Allow-Origin': '*',
          'Cache-Control': 'no-cache'
        });
        res.end(rewritten);
      });
    }

    if (action === 'seg' || action === 'video.mp4') {
      var mediaUrl = action === 'video.mp4' ? session.streamUrl : b64UrlDecode(qs.u);
      if (!mediaUrl) {
        res.writeHead(400);
        return res.end('Missing segment URL');
      }
      return pipeUpstreamMedia(mediaUrl, session.headers, req, res, 5);
    }
  }

  sendJson(res, 404, { error: 'not_found' });
}

function startServer() {
  if (server) return;
  server = http.createServer(function (req, res) {
    try {
      handleRequest(req, res);
    } catch (err) {
      recordError('handleRequest', err);
      if (!res.headersSent) {
        sendJson(res, 500, { error: String(err && err.message ? err.message : err) });
      }
    }
  });
  server.on('error', function (err) {
    console.error('[KinoService] Server error:', err.message);
  });
  server.listen(PORT, HOST, function () {
    console.log('[KinoService] Listening on http://' + HOST + ':' + PORT + ' (Node ' + process.version + ')');
  });
}

function stopServer() {
  if (server) {
    try { server.close(); } catch (e) {}
    server = null;
  }
}

/* Tizen Web Service lifecycle hooks */
module.exports.onStart = function () {
  startServer();
};

module.exports.onRequest = function () {
  startServer();
};

module.exports.onExit = function () {
  stopServer();
};

if (typeof require !== 'undefined' && require.main === module) {
  startServer();
}

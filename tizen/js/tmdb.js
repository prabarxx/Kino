/* ============================================================================
 * Kino TV — Cliente TMDB es-MX (port fiel de TmdbClient.kt)
 * Con fallback automático al proxy local (127.0.0.1:8787/api/tmdb) para Tizen 5.5
 * ========================================================================== */
(function (window) {
  'use strict';

  var BASE_URL = 'https://api.themoviedb.org/3';
  var IMAGE_BASE = 'https://image.tmdb.org/t/p';
  var LANGUAGE = 'es-MX';
  var CURATED_MOVIE_LANGS = 'en|es|ko|ja|fr';
  var CURATED_TV_LANGS = 'en|es|ko|ja';
  var CURATED_TV_LANG_SET = { en: true, es: true, ko: true, ja: true };
  var BANNED_TV_GENRES = { 10762: true, 10763: true, 10764: true, 10766: true, 10767: true };

  var GENRE_OPTIONS = [
    { name: 'Acción', movieGenreId: 28, tvGenreId: 10759 },
    { name: 'Aventura', movieGenreId: 12, tvGenreId: 10759 },
    { name: 'Animación', movieGenreId: 16, tvGenreId: 16 },
    { name: 'Comedia', movieGenreId: 35, tvGenreId: 35 },
    { name: 'Crimen', movieGenreId: 80, tvGenreId: 80 },
    { name: 'Documental', movieGenreId: 99, tvGenreId: 99 },
    { name: 'Drama', movieGenreId: 18, tvGenreId: 18 },
    { name: 'Familia', movieGenreId: 10751, tvGenreId: 10751 },
    { name: 'Fantasía', movieGenreId: 14, tvGenreId: 10765 },
    { name: 'Historia', movieGenreId: 36, tvGenreId: null },
    { name: 'Terror', movieGenreId: 27, tvGenreId: null },
    { name: 'Misterio', movieGenreId: 9648, tvGenreId: 9648 },
    { name: 'Romance', movieGenreId: 10749, tvGenreId: null },
    { name: 'Ciencia Ficción', movieGenreId: 878, tvGenreId: 10765 },
    { name: 'Suspenso', movieGenreId: 53, tvGenreId: null },
    { name: 'Bélica', movieGenreId: 10752, tvGenreId: 10768 }
  ];

  var ID_TO_SPANISH = {
    28: 'Acción', 12: 'Aventura', 16: 'Animación', 35: 'Comedia', 80: 'Crimen',
    99: 'Documental', 18: 'Drama', 10751: 'Familia', 14: 'Fantasía', 36: 'Historia',
    27: 'Terror', 10402: 'Música', 9648: 'Misterio', 10749: 'Romance',
    878: 'Ciencia Ficción', 10770: 'TV Movie', 53: 'Suspenso', 10752: 'Bélica',
    37: 'Western', 10759: 'Acción y Aventura', 10762: 'Infantil', 10763: 'Noticias',
    10764: 'Reality', 10765: 'Sci-Fi y Fantasía', 10766: 'Novela', 10767: 'Talk Show',
    10768: 'Guerra y Política'
  };

  var SORT_OPTIONS = [
    { id: 'POPULAR', label: 'Populares', movieParam: 'popularity.desc', tvParam: 'popularity.desc' },
    { id: 'TOP_RATED', label: 'Mejor nota', movieParam: 'vote_average.desc', tvParam: 'vote_average.desc' },
    { id: 'RECENT', label: 'Estrenos', movieParam: 'primary_release_date.desc', tvParam: 'first_air_date.desc' }
  ];

  var detailsCache = Object.create(null);
  var seasonCache = Object.create(null);
  var preferProxy = false;

  function pad2(n) { return n < 10 ? ('0' + n) : String(n); }
  function dateIso(offsetDays) {
    var d = new Date(Date.now() - (offsetDays || 0) * 86400000);
    return d.getFullYear() + '-' + pad2(d.getMonth() + 1) + '-' + pad2(d.getDate());
  }

  function imageUrl(path, size) {
    var clean = String(path || '').trim();
    if (!clean || clean === 'null') return null;
    if (clean.indexOf('http') === 0) return clean;
    return IMAGE_BASE + '/' + (size || 'w500') + clean;
  }

  function buildQs(params) {
    var parts = [];
    var keys = Object.keys(params || {});
    for (var i = 0; i < keys.length; i++) {
      var val = params[keys[i]];
      if (val !== undefined && val !== null && val !== '') {
        parts.push(encodeURIComponent(keys[i]) + '=' + encodeURIComponent(String(val)));
      }
    }
    return parts.join('&');
  }

  function xhrJson(url, headers) {
    return new Promise(function (resolve, reject) {
      var xhr = new XMLHttpRequest();
      xhr.open('GET', url, true);
      xhr.timeout = 12000;
      var keys = Object.keys(headers || {});
      for (var i = 0; i < keys.length; i++) {
        xhr.setRequestHeader(keys[i], headers[keys[i]]);
      }
      xhr.onload = function () {
        if (xhr.status >= 200 && xhr.status < 300) {
          try {
            resolve(JSON.parse(xhr.responseText));
          } catch (e) {
            reject(new Error('Respuesta JSON inválida de TMDB'));
          }
        } else {
          reject(new Error('TMDB HTTP ' + xhr.status));
        }
      };
      xhr.onerror = function () { reject(new Error('Error de red con TMDB')); };
      xhr.ontimeout = function () { reject(new Error('Tiempo agotado con TMDB')); };
      xhr.send();
    });
  }

  function getJson(path, params) {
    var key = window.KinoStore.getEffectiveTmdbKey();
    if (!key) {
      return Promise.reject(new Error('TMDB_KEY_MISSING'));
    }

    var allParams = { language: LANGUAGE };
    var pKeys = Object.keys(params || {});
    for (var i = 0; i < pKeys.length; i++) allParams[pKeys[i]] = params[pKeys[i]];

    var isBearer = key.indexOf('eyJ') === 0;
    var directParams = {};
    var aKeys = Object.keys(allParams);
    for (var j = 0; j < aKeys.length; j++) directParams[aKeys[j]] = allParams[aKeys[j]];
    if (!isBearer) directParams.api_key = key;

    var directUrl = BASE_URL + '/' + path + '?' + buildQs(directParams);
    var directHeaders = { 'Accept': 'application/json' };
    if (isBearer) directHeaders['Authorization'] = 'Bearer ' + key;

    var svcBase = (window.KINO_CONFIG && window.KINO_CONFIG.SERVICE_URL) || 'http://127.0.0.1:8787';
    var proxyParams = { path: path, key: key };
    for (var k = 0; k < aKeys.length; k++) proxyParams[aKeys[k]] = allParams[aKeys[k]];
    var proxyUrl = svcBase + '/api/tmdb?' + buildQs(proxyParams);

    if (preferProxy) {
      return xhrJson(proxyUrl, { 'Accept': 'application/json' }).catch(function () {
        preferProxy = false;
        return xhrJson(directUrl, directHeaders);
      });
    }

    return xhrJson(directUrl, directHeaders).catch(function (err) {
      return xhrJson(proxyUrl, { 'Accept': 'application/json' }).then(function (data) {
        preferProxy = true;
        return data;
      }).catch(function () {
        throw err;
      });
    });
  }

  function namesForGenreIds(ids) {
    var out = [];
    var seen = Object.create(null);
    if (!Array.isArray(ids)) return out;
    for (var i = 0; i < ids.length; i++) {
      var name = ID_TO_SPANISH[ids[i]];
      if (name && !seen[name]) {
        seen[name] = true;
        out.push(name);
      }
    }
    return out;
  }

  function parseMediaList(arr, opts) {
    if (!Array.isArray(arr)) return [];
    opts = opts || {};
    var out = [];
    for (var i = 0; i < arr.length; i++) {
      var obj = arr[i];
      if (!obj) continue;
      var mtRaw = String(obj.media_type || '').toLowerCase();
      var mediaType;
      if (mtRaw === 'movie') mediaType = 'MOVIE';
      else if (mtRaw === 'tv') mediaType = 'TV';
      else if (mtRaw === 'person') continue;
      else mediaType = opts.defaultType || (obj.title ? 'MOVIE' : 'TV');

      var id = parseInt(obj.id, 10) || 0;
      if (id <= 0) continue;

      if (opts.allowedOriginalLanguages) {
        var origLang = String(obj.original_language || '').toLowerCase();
        if (!opts.allowedOriginalLanguages[origLang]) continue;
      }
      if (opts.minVoteCount && (obj.vote_count || 0) < opts.minVoteCount) continue;

      var poster = imageUrl(obj.poster_path, 'w500');
      var backdrop = imageUrl(obj.backdrop_path, 'w1280');
      if (!poster && !backdrop) continue;

      var title = mediaType === 'MOVIE'
        ? (obj.title || obj.original_title || '')
        : (obj.name || obj.original_name || '');
      if (!title) continue;

      var originalTitle = mediaType === 'MOVIE'
        ? (obj.original_title || title)
        : (obj.original_name || title);
      var dateStr = mediaType === 'MOVIE' ? (obj.release_date || '') : (obj.first_air_date || '');
      var year = dateStr.length >= 4 ? parseInt(dateStr.slice(0, 4), 10) : null;
      if (isNaN(year)) year = null;

      var gIds = obj.genre_ids || [];
      if (opts.excludedGenreIds) {
        var banned = false;
        for (var g = 0; g < gIds.length; g++) {
          if (opts.excludedGenreIds[gIds[g]]) { banned = true; break; }
        }
        if (banned) continue;
      }

      var rating = (obj.vote_average && obj.vote_average > 0) ? Number(obj.vote_average) : null;

      out.push({
        id: id,
        mediaType: mediaType,
        mediaKey: mediaType + ':' + id,
        title: title,
        originalTitle: originalTitle,
        overview: obj.overview || '',
        posterUrl: poster,
        backdropUrl: backdrop,
        year: year,
        rating: rating,
        formattedRating: rating ? rating.toFixed(1) : null,
        genreNames: namesForGenreIds(gIds),
        popularity: obj.popularity || 0
      });
    }
    return out;
  }

  function interleave(first, second) {
    var out = [];
    var seen = Object.create(null);
    var max = Math.max(first.length, second.length);
    for (var i = 0; i < max; i++) {
      if (i < first.length && !seen[first[i].mediaKey]) {
        seen[first[i].mediaKey] = true;
        out.push(first[i]);
      }
      if (i < second.length && !seen[second[i].mediaKey]) {
        seen[second[i].mediaKey] = true;
        out.push(second[i]);
      }
    }
    return out;
  }

  function parseNameArray(arr) {
    if (!Array.isArray(arr)) return [];
    var out = [];
    for (var i = 0; i < arr.length; i++) {
      var n = arr[i] && arr[i].name ? String(arr[i].name).trim() : '';
      if (n) out.push(n);
    }
    return out;
  }

  function localizedStatus(status) {
    var l = String(status || '').toLowerCase();
    if (l === 'released') return 'Estrenada';
    if (l === 'returning series') return 'En emisión';
    if (l === 'ended') return 'Finalizada';
    if (l === 'canceled') return 'Cancelada';
    if (l === 'in production') return 'En producción';
    if (l === 'planned') return 'Próximamente';
    return status || '';
  }

  function formatRuntime(mins) {
    if (!mins || mins <= 0) return null;
    var h = Math.floor(mins / 60);
    var m = mins % 60;
    return h > 0 ? (h + 'h ' + m + 'm') : (m + ' min');
  }

  var KinoTmdb = {
    GENRE_OPTIONS: GENRE_OPTIONS,
    SORT_OPTIONS: SORT_OPTIONS,
    imageUrl: imageUrl,

    fetchRecentHdMovies: function (page) {
      var today = dateIso(0);
      var yearAgo = dateIso(365);
      return getJson('discover/movie', {
        page: page || 1,
        sort_by: 'popularity.desc',
        include_adult: 'false',
        with_original_language: CURATED_MOVIE_LANGS,
        with_release_type: '4|5',
        'release_date.lte': today,
        'primary_release_date.gte': yearAgo,
        'primary_release_date.lte': today,
        'vote_count.gte': '80',
        'vote_average.gte': '5.5'
      }).then(function (json) {
        return parseMediaList(json.results, { defaultType: 'MOVIE' });
      });
    },

    fetchTrendingTv: function (page) {
      return getJson('trending/tv/week', { page: page || 1 }).then(function (json) {
        return parseMediaList(json.results, {
          defaultType: 'TV',
          allowedOriginalLanguages: CURATED_TV_LANG_SET,
          excludedGenreIds: BANNED_TV_GENRES,
          minVoteCount: 30
        });
      });
    },

    fetchTrending: function () {
      return Promise.all([
        this.fetchRecentHdMovies(1).catch(function () { return []; }),
        this.fetchTrendingTv(1).catch(function () { return []; })
      ]).then(function (pair) {
        return interleave(pair[0].slice(0, 7), pair[1].slice(0, 5)).slice(0, 10);
      });
    },

    fetchPopular: function (page, scope) {
      var today = dateIso(0);
      page = page || 1;
      scope = scope || 'ALL';
      if (scope === 'MOVIE') {
        return getJson('discover/movie', {
          page: page,
          sort_by: 'popularity.desc',
          include_adult: 'false',
          with_original_language: CURATED_MOVIE_LANGS,
          with_release_type: '4|5',
          'release_date.lte': today,
          'primary_release_date.gte': '2015-01-01',
          'vote_count.gte': '250',
          'vote_average.gte': '6.2'
        }).then(function (json) {
          return parseMediaList(json.results, { defaultType: 'MOVIE' });
        });
      }
      if (scope === 'TV') {
        return getJson('discover/tv', {
          page: page,
          sort_by: 'popularity.desc',
          include_adult: 'false',
          with_original_language: CURATED_TV_LANGS,
          without_genres: '10762,10763,10764,10766,10767,16',
          'first_air_date.gte': '2012-01-01',
          'first_air_date.lte': today,
          'vote_count.gte': '300',
          'vote_average.gte': '7.0'
        }).then(function (json) {
          return parseMediaList(json.results, { defaultType: 'TV' });
        });
      }
      return Promise.all([
        this.fetchPopular(page, 'MOVIE').catch(function () { return []; }),
        this.fetchPopular(page, 'TV').catch(function () { return []; })
      ]).then(function (pair) {
        return interleave(pair[0], pair[1]);
      });
    },

    searchOrDiscover: function (opts) {
      opts = opts || {};
      var query = String(opts.query || '').trim();
      var scope = opts.scope || 'ALL';
      var genre = opts.genre || null;
      var sortId = opts.sort || 'POPULAR';
      var page = opts.page || 1;
      var sortOpt = SORT_OPTIONS[0];
      for (var i = 0; i < SORT_OPTIONS.length; i++) {
        if (SORT_OPTIONS[i].id === sortId) { sortOpt = SORT_OPTIONS[i]; break; }
      }

      if (query) {
        var ep = scope === 'MOVIE' ? 'search/movie' : (scope === 'TV' ? 'search/tv' : 'search/multi');
        return getJson(ep, { query: query, page: page, include_adult: 'false' }).then(function (json) {
          var items = parseMediaList(json.results, {
            defaultType: scope === 'MOVIE' ? 'MOVIE' : (scope === 'TV' ? 'TV' : null)
          });
          if (genre) {
            items = items.filter(function (it) {
              return it.genreNames.some(function (g) {
                return g.toLowerCase().indexOf(genre.name.toLowerCase()) !== -1;
              });
            });
          }
          if (sortId === 'TOP_RATED') items.sort(function (a, b) { return (b.rating || 0) - (a.rating || 0); });
          else if (sortId === 'RECENT') items.sort(function (a, b) { return (b.year || 0) - (a.year || 0); });
          else items.sort(function (a, b) { return (b.popularity || 0) - (a.popularity || 0); });
          return items;
        });
      }

      var today = dateIso(0);
      var minVotes = sortId === 'TOP_RATED' ? '350' : '100';

      function fetchMovies() {
        var p = {
          page: page,
          include_adult: 'false',
          'vote_count.gte': minVotes,
          sort_by: sortOpt.movieParam,
          with_original_language: CURATED_MOVIE_LANGS,
          with_release_type: '4|5',
          'release_date.lte': today
        };
        if (genre && genre.movieGenreId) p.with_genres = String(genre.movieGenreId);
        return getJson('discover/movie', p).then(function (j) {
          return parseMediaList(j.results, { defaultType: 'MOVIE' });
        });
      }

      function fetchTv() {
        var p = {
          page: page,
          include_adult: 'false',
          'vote_count.gte': minVotes,
          sort_by: sortOpt.tvParam,
          with_original_language: CURATED_TV_LANGS,
          without_genres: '10762,10763,10764,10766,10767',
          'first_air_date.lte': today
        };
        if (genre && genre.tvGenreId) p.with_genres = String(genre.tvGenreId);
        return getJson('discover/tv', p).then(function (j) {
          return parseMediaList(j.results, { defaultType: 'TV' });
        });
      }

      if (scope === 'MOVIE') return fetchMovies();
      if (scope === 'TV') return fetchTv();

      var wantM = !genre || !!genre.movieGenreId;
      var wantT = !genre || !!genre.tvGenreId;
      return Promise.all([
        wantM ? fetchMovies().catch(function () { return []; }) : Promise.resolve([]),
        wantT ? fetchTv().catch(function () { return []; }) : Promise.resolve([])
      ]).then(function (pair) {
        return interleave(pair[0], pair[1]);
      });
    },

    getMediaDetails: function (tmdbId, mediaType) {
      var cacheKey = mediaType + ':' + tmdbId;
      var cached = detailsCache[cacheKey];
      if (cached && Date.now() < cached.exp) {
        return Promise.resolve(cached.val);
      }

      var path = (mediaType === 'MOVIE' ? 'movie/' : 'tv/') + tmdbId;
      return getJson(path, { append_to_response: 'credits,recommendations,external_ids' }).then(function (json) {
        var title = mediaType === 'MOVIE'
          ? (json.title || json.original_title || '')
          : (json.name || json.original_name || '');
        var originalTitle = mediaType === 'MOVIE'
          ? (json.original_title || title)
          : (json.original_name || title);
        var relDate = mediaType === 'MOVIE' ? (json.release_date || null) : (json.first_air_date || null);
        var year = relDate && relDate.length >= 4 ? parseInt(relDate.slice(0, 4), 10) : null;
        if (isNaN(year)) year = null;

        var genres = parseNameArray(json.genres);
        var studios = parseNameArray(json.production_companies);
        if (!studios.length) studios = parseNameArray(json.networks);

        var runtime = null;
        if (mediaType === 'MOVIE') {
          runtime = json.runtime > 0 ? json.runtime : null;
        } else if (Array.isArray(json.episode_run_time) && json.episode_run_time.length > 0) {
          runtime = json.episode_run_time[0] > 0 ? json.episode_run_time[0] : null;
        }

        var rating = json.vote_average > 0 ? Number(json.vote_average) : null;
        var item = {
          id: tmdbId,
          mediaType: mediaType,
          mediaKey: mediaType + ':' + tmdbId,
          title: title,
          originalTitle: originalTitle,
          overview: json.overview || '',
          posterUrl: imageUrl(json.poster_path, 'w500'),
          backdropUrl: imageUrl(json.backdrop_path, 'w1280'),
          year: year,
          rating: rating,
          formattedRating: rating ? rating.toFixed(1) : null,
          genreNames: genres,
          popularity: json.popularity || 0
        };

        var seasons = [];
        if (mediaType === 'TV' && Array.isArray(json.seasons)) {
          for (var s = 0; s < json.seasons.length; s++) {
            var so = json.seasons[s];
            if (!so || so.season_number <= 0 || so.episode_count <= 0) continue;
            seasons.push({
              seasonNumber: so.season_number,
              name: so.name || ('Temporada ' + so.season_number),
              episodeCount: so.episode_count,
              airYear: so.air_date ? parseInt(so.air_date.slice(0, 4), 10) : null,
              posterUrl: imageUrl(so.poster_path, 'w342')
            });
          }
          seasons.sort(function (a, b) { return a.seasonNumber - b.seasonNumber; });
        }

        var cast = [];
        var rawCast = (json.credits && json.credits.cast) || [];
        for (var c = 0; c < Math.min(rawCast.length, 14); c++) {
          if (!rawCast[c] || !rawCast[c].name) continue;
          cast.push({
            id: rawCast[c].id || c,
            name: rawCast[c].name,
            character: rawCast[c].character || '',
            profileUrl: imageUrl(rawCast[c].profile_path, 'w185')
          });
        }

        var recommendations = parseMediaList(
          json.recommendations && json.recommendations.results,
          { defaultType: mediaType }
        ).slice(0, 14);

        var colObj = json.belongs_to_collection;
        var colPromise = (colObj && colObj.id)
          ? getJson('collection/' + colObj.id).then(function (cj) {
              var parts = parseMediaList(cj.parts, { defaultType: 'MOVIE' });
              parts.sort(function (a, b) { return (a.year || 9999) - (b.year || 9999); });
              return { name: colObj.name || cj.name || null, parts: parts };
            }).catch(function () { return { name: null, parts: [] }; })
          : Promise.resolve({ name: null, parts: [] });

        return colPromise.then(function (col) {
          var details = {
            item: item,
            tagline: json.tagline || '',
            status: localizedStatus(json.status),
            runtimeMinutes: runtime,
            formattedRuntime: formatRuntime(runtime),
            releaseDate: relDate,
            genres: genres,
            studios: studios,
            voteCount: json.vote_count || 0,
            numberOfSeasons: json.number_of_seasons || seasons.length,
            numberOfEpisodes: json.number_of_episodes || 0,
            seasons: seasons,
            collectionName: col.name,
            collectionParts: col.parts,
            cast: cast,
            recommendations: recommendations
          };
          detailsCache[cacheKey] = { val: details, exp: Date.now() + 30 * 60 * 1000 };
          return details;
        });
      });
    },

    getSeasonEpisodes: function (tvId, seasonNumber) {
      var cacheKey = tvId + ':' + seasonNumber;
      var cached = seasonCache[cacheKey];
      if (cached && Date.now() < cached.exp) {
        return Promise.resolve(cached.val);
      }

      return getJson('tv/' + tvId + '/season/' + seasonNumber).then(function (json) {
        var arr = json.episodes || [];
        var out = [];
        for (var i = 0; i < arr.length; i++) {
          var o = arr[i];
          if (!o || !o.episode_number || o.episode_number <= 0) continue;
          out.push({
            seasonNumber: o.season_number || seasonNumber,
            episodeNumber: o.episode_number,
            name: o.name || ('Episodio ' + o.episode_number),
            overview: o.overview || '',
            stillUrl: imageUrl(o.still_path, 'w500'),
            runtimeMinutes: o.runtime > 0 ? o.runtime : null,
            airDate: o.air_date || null,
            rating: o.vote_average > 0 ? Number(o.vote_average) : null
          });
        }
        seasonCache[cacheKey] = { val: out, exp: Date.now() + 30 * 60 * 1000 };
        return out;
      });
    }
  };

  window.KinoTmdb = KinoTmdb;
})(window);

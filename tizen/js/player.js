/* ============================================================================
 * Kino TV — Reproductor Nativo Hardware Samsung AVPlay + Fallback HTML5
 * - Inyección transparente vía proxy local 127.0.0.1:8787 (X-XVS-Playback/Origin)
 * - Selección estricta de pista de audio Español Latino y subtítulos desactivados
 * - Failover automático entre servidores, selector manual, episodios, auto-siguiente
 * ========================================================================== */
(function (window) {
  'use strict';

  var ASPECT_MODES = [
    { id: 'PLAYER_DISPLAY_MODE_LETTER_BOX', label: 'Ajustar', cssFit: 'contain' },
    { id: 'PLAYER_DISPLAY_MODE_FULL_SCREEN', label: 'Rellenar', cssFit: 'cover' },
    { id: 'PLAYER_DISPLAY_MODE_AUTO_ASPECT_RATIO', label: 'Auto', cssFit: 'contain' }
  ];

  var overlayEl, loadingEl, loadingTitleEl, loadingSubEl;
  var errorEl, errorTitleEl, errorMsgEl;
  var osdEl, osdTitleEl, osdSubEl, osdProvBadge, osdQualBadge, osdAudioBadge;
  var osdTimeCur, osdTimeDur, osdProgFill, osdProgBuf, osdProgThumb, osdSeekToast;
  var btnPlay, btnSkip, btnAspect, btnEpisodes, btnNext;
  var autoNextBanner, autoNextSecEl, autoNextTitleEl;
  var html5Video;

  var isActive = false;
  var useAvPlay = false;
  var isPlaying = false;
  var isPrepared = false;
  var osdVisible = true;
  var osdHideTimer = null;
  var saveProgressTimer = null;
  var seekDebounceTimer = null;
  var seekToastTimer = null;
  var autoNextTimer = null;
  var autoNextRemaining = 0;
  var pendingSeekTargetMs = null;

  var currentMedia = null;
  var currentSeason = 0;
  var currentEpisode = 0;
  var seasonEpisodes = [];
  var candidates = [];
  var activeStream = null;
  var triedKeys = Object.create(null);
  var resumeSeekMs = 0;
  var currentPosMs = 0;
  var durationMs = 0;
  var aspectIdx = 0;
  var audioTracks = [];
  var selectedAudioIdx = -1;
  var audioAppliedForStream = false;
  var selectedQualityMode = 'max'; // 'max' = máxima resolución fija (1080p), 'hd' = Auto HD, o índice numérico
  var onExitCallback = null;
  var openModalFn = null;
  var closeModalFn = null;
  var isModalOpenFn = null;

  function $(id) { return document.getElementById(id); }

  function formatMs(ms) {
    var totalSec = Math.max(0, Math.floor((ms || 0) / 1000));
    var h = Math.floor(totalSec / 3600);
    var m = Math.floor((totalSec % 3600) / 60);
    var s = totalSec % 60;
    var mm = m < 10 ? ('0' + m) : String(m);
    var ss = s < 10 ? ('0' + s) : String(s);
    return h > 0 ? (h + ':' + mm + ':' + ss) : (mm + ':' + ss);
  }

  function servicePost(path, payload) {
    var base = (window.KINO_CONFIG && window.KINO_CONFIG.SERVICE_URL) || 'http://127.0.0.1:8787';
    return new Promise(function (resolve, reject) {
      var xhr = new XMLHttpRequest();
      xhr.open('POST', base + path, true);
      xhr.timeout = 22000;
      xhr.setRequestHeader('Content-Type', 'application/json');
      xhr.onload = function () {
        if (xhr.status >= 200 && xhr.status < 300) {
          try { resolve(JSON.parse(xhr.responseText)); }
          catch (e) { reject(new Error('JSON inválido del servicio')); }
        } else {
          reject(new Error('Servicio HTTP ' + xhr.status));
        }
      };
      xhr.onerror = function () { reject(new Error('Servicio local Kino no disponible')); };
      xhr.ontimeout = function () { reject(new Error('Tiempo agotado buscando servidores')); };
      xhr.send(JSON.stringify(payload));
    });
  }

  function getNextEpisode() {
    if (!currentMedia || currentMedia.mediaType !== 'TV') return null;
    for (var i = 0; i < seasonEpisodes.length; i++) {
      var ep = seasonEpisodes[i];
      if (ep.seasonNumber === currentSeason && ep.episodeNumber === currentEpisode + 1) {
        return ep;
      }
    }
    return null;
  }

  function updateTimeUi(posMs, durMs) {
    var displayPos = pendingSeekTargetMs !== null ? pendingSeekTargetMs : posMs;
    osdTimeCur.textContent = formatMs(displayPos);
    osdTimeDur.textContent = formatMs(durMs);
    var pct = durMs > 0 ? Math.min(100, Math.max(0, (displayPos / durMs) * 100)) : 0;
    osdProgFill.style.width = pct + '%';
    osdProgThumb.style.left = pct + '%';
  }

  function updatePlayButton() {
    btnPlay.innerHTML = isPlaying ? '&#9646;&#9646; Pausar' : '&#9654; Reproducir';
  }

  function showOsd(keepOpen) {
    osdVisible = true;
    osdEl.classList.remove('osd-hidden');
    if (osdHideTimer) clearTimeout(osdHideTimer);
    if (!keepOpen && isPlaying && !isModalOpenFn()) {
      osdHideTimer = setTimeout(function () {
        if (isPlaying && !isModalOpenFn() && errorEl.classList.contains('hidden')) {
          osdVisible = false;
          osdEl.classList.add('osd-hidden');
        }
      }, 5000);
    }
  }

  function showSeekToast(text) {
    osdSeekToast.textContent = text;
    osdSeekToast.classList.remove('hidden');
    if (seekToastTimer) clearTimeout(seekToastTimer);
    seekToastTimer = setTimeout(function () {
      osdSeekToast.classList.add('hidden');
    }, 1300);
  }

  function setLoading(show, subText) {
    if (show) {
      loadingTitleEl.textContent = currentMedia ? currentMedia.title : 'Cargando...';
      loadingSubEl.textContent = subText || 'Buscando servidores en Español Latino...';
      loadingEl.classList.remove('hidden');
      errorEl.classList.add('hidden');
    } else {
      loadingEl.classList.add('hidden');
    }
  }

  function showError(msg) {
    setLoading(false);
    errorTitleEl.textContent = 'No se pudo reproducir';
    errorMsgEl.textContent = msg || 'No encontramos un servidor activo en Español Latino para este título.';
    errorEl.classList.remove('hidden');
    window.KinoNav.setScope(errorEl);
    window.KinoNav.focusFirstIn(errorEl);
  }

  function cancelAutoNext() {
    if (autoNextTimer) {
      clearInterval(autoNextTimer);
      autoNextTimer = null;
    }
    autoNextBanner.classList.add('hidden');
  }

  function startAutoNextCountdown() {
    var nextEp = getNextEpisode();
    if (!nextEp || !window.KinoStore.getSettings().autoPlayNext) return;
    if (autoNextTimer) return;
    autoNextRemaining = 10;
    autoNextSecEl.textContent = String(autoNextRemaining);
    autoNextTitleEl.textContent = 'T' + nextEp.seasonNumber + ' · E' + nextEp.episodeNumber + ' — ' + nextEp.name;
    autoNextBanner.classList.remove('hidden');
    window.KinoNav.setScope(autoNextBanner);
    window.KinoNav.focusFirstIn(autoNextBanner);

    autoNextTimer = setInterval(function () {
      autoNextRemaining--;
      autoNextSecEl.textContent = String(Math.max(0, autoNextRemaining));
      if (autoNextRemaining <= 0) {
        cancelAutoNext();
        playEpisode(nextEp.seasonNumber, nextEp.episodeNumber);
      }
    }, 1000);
  }

  function persistProgressNow() {
    if (!currentMedia || currentPosMs < 5000) return;
    window.KinoStore.saveProgress(currentMedia, currentSeason, currentEpisode, currentPosMs, durationMs);
  }

  /* ---- Selección estricta de pista de audio Español Latino en AVPlay ---- */
  function isSpanishTrack(info) {
    var str = (String(info.language || '') + ' ' + String(info.name || '')).toLowerCase();
    return str.indexOf('es') !== -1 || str.indexOf('spa') !== -1 || str.indexOf('latin') !== -1 || str.indexOf('espa') !== -1;
  }

  function isCastellanoOnly(info) {
    var str = (String(info.language || '') + ' ' + String(info.name || '')).toLowerCase();
    return str.indexOf('es-es') !== -1 || str.indexOf('castellano') !== -1 || str.indexOf('spain') !== -1;
  }

  function detectAndSelectLatinoAudio(retriesLeft) {
    if (!useAvPlay || !isActive) {
      osdAudioBadge.textContent = 'Audio: Latino';
      return;
    }
    var state = '';
    try { state = window.webapis.avplay.getState(); } catch (e) {}
    if (state !== 'PLAYING') {
      if ((retriesLeft || 0) > 0) {
        setTimeout(function () { detectAndSelectLatinoAudio(retriesLeft - 1); }, 350);
      }
      return;
    }

    audioTracks = [];
    selectedAudioIdx = -1;
    try {
      var tracks = window.webapis.avplay.getTotalTrackInfo() || [];
      var bestEs = null;
      var fallbackEs = null;
      for (var i = 0; i < tracks.length; i++) {
        var t = tracks[i];
        if (t.type !== 'AUDIO') continue;
        var extra = {};
        try { extra = JSON.parse(t.extra_info || '{}'); } catch (e) {}
        var entry = {
          index: parseInt(t.index, 10),
          language: extra.language || '',
          name: extra.name || extra.language || ('Pista ' + (audioTracks.length + 1)),
          channels: extra.channels || ''
        };
        audioTracks.push(entry);
        if (isSpanishTrack(entry)) {
          if (!isCastellanoOnly(entry) && !bestEs) bestEs = entry;
          else if (!fallbackEs) fallbackEs = entry;
        }
      }
      var target = bestEs || fallbackEs || (audioTracks.length > 0 ? audioTracks[0] : null);
      if (target) {
        selectedAudioIdx = target.index;
        if (audioTracks.length > 1) {
          try { window.webapis.avplay.setSelectTrack('AUDIO', target.index); } catch (e) {}
        }
        audioAppliedForStream = true;
        osdAudioBadge.textContent = 'Audio: ' + (target.language ? target.language.toUpperCase() : 'Latino');
      } else if ((retriesLeft || 0) > 0) {
        setTimeout(function () { detectAndSelectLatinoAudio(retriesLeft - 1); }, 400);
        return;
      } else {
        osdAudioBadge.textContent = 'Audio: Latino';
      }
      // Subtítulos desactivados por defecto (como Kino Android)
      try { window.webapis.avplay.setSilentSubtitle(true); } catch (e) {}
    } catch (e) {
      osdAudioBadge.textContent = 'Audio: Latino';
    }
  }

  /* ---- Stop / Cleanup del motor activo ---- */
  function stopPlaybackEngine() {
    isPrepared = false;
    isPlaying = false;
    pendingSeekTargetMs = null;
    if (seekDebounceTimer) { clearTimeout(seekDebounceTimer); seekDebounceTimer = null; }
    if (useAvPlay) {
      try {
        var st = window.webapis.avplay.getState();
        if (st && st !== 'NONE' && st !== 'IDLE') {
          window.webapis.avplay.stop();
        }
        window.webapis.avplay.close();
      } catch (e) {}
    } else if (html5Video) {
      try {
        html5Video.pause();
        html5Video.removeAttribute('src');
        html5Video.load();
      } catch (e) {}
    }
  }

  /* ---- Inicio de reproducción de un ResolvedStream ---- */
  function serviceGet(path) {
    var base = (window.KINO_CONFIG && window.KINO_CONFIG.SERVICE_URL) || 'http://127.0.0.1:8787';
    return new Promise(function (resolve, reject) {
      var xhr = new XMLHttpRequest();
      xhr.open('GET', base + path, true);
      xhr.timeout = 8000;
      xhr.onload = function () {
        if (xhr.status >= 200 && xhr.status < 300) {
          try { resolve(JSON.parse(xhr.responseText)); }
          catch (e) { reject(e); }
        } else {
          reject(new Error('HTTP ' + xhr.status));
        }
      };
      xhr.onerror = function () { reject(new Error('Error servicio')); };
      xhr.ontimeout = function () { reject(new Error('Timeout')); };
      xhr.send();
    });
  }

  function updateResolutionBadge() {
    if (!useAvPlay || !isPrepared) return;
    try {
      var info = window.webapis.avplay.getCurrentStreamInfo() || [];
      for (var i = 0; i < info.length; i++) {
        if (info[i].type === 'VIDEO') {
          var ex = {};
          try { ex = JSON.parse(info[i].extra_info || '{}'); } catch (e) {}
          var w = parseInt(ex.Width || ex.width, 10) || 0;
          var h = parseInt(ex.Height || ex.height, 10) || 0;
          if (w > 0 && h > 0) {
            var effH = Math.max(h, Math.round((w * 9) / 16));
            var lbl = effH >= 2000 ? '4K' : (effH >= 1000 ? '1080p' : (effH >= 680 ? '720p' : (effH >= 440 ? '480p' : (h + 'p'))));
            osdQualBadge.textContent = lbl + ' (' + w + 'x' + h + ')';
            return;
          }
        }
      }
    } catch (e) {}
  }

  function buildPlaybackUrl(stream) {
    var baseUrl = stream.proxyUrl || stream.streamUrl;
    if (stream.isHls && baseUrl.indexOf('/master.m3u8') !== -1) {
      return baseUrl + '?q=' + encodeURIComponent(selectedQualityMode || 'max');
    }
    return baseUrl;
  }

  function startStreamPlayback(stream) {
    activeStream = stream;
    if (stream.candidate && stream.candidate.uniqueKey) {
      triedKeys[stream.candidate.uniqueKey] = true;
    }

    osdProvBadge.textContent = (stream.candidate && stream.candidate.displayLabel) || 'Español Latino';
    osdQualBadge.textContent = selectedQualityMode === 'max' ? 'Máxima (1080p)' : (stream.quality || 'HD');
    setLoading(true, 'Conectando con ' + osdProvBadge.textContent + '...');

    stopPlaybackEngine();

    var url = buildPlaybackUrl(stream);

    if (useAvPlay) {
      try {
        window.webapis.avplay.open(url);
        window.webapis.avplay.setDisplayRect(0, 0, 1920, 1080);
        try {
          window.webapis.avplay.setStreamingProperty('ADAPTIVE_INFO', 'STARTBITRATE=HIGHEST|SKIPBITRATE=LOWEST|FIXED_MAX_RESOLUTION=3840X2160');
        } catch (e) {}
        try {
          window.webapis.avplay.setDisplayMethod(ASPECT_MODES[aspectIdx].id);
        } catch (e) {}
        try {
          window.webapis.avplay.setTimeoutForBuffering(20);
        } catch (e) {}

        window.webapis.avplay.setListener({
          onbufferingstart: function () {
            if (!isPrepared) return;
            setLoading(true, 'Almacenando en búfer...');
          },
          onbufferingprogress: function (pct) {
            if (!loadingEl.classList.contains('hidden')) {
              loadingSubEl.textContent = 'Cargando búfer... ' + pct + '%';
            }
          },
          onbufferingcomplete: function () {
            setLoading(false);
            if (!audioAppliedForStream) {
              detectAndSelectLatinoAudio(3);
            }
          },
          oncurrentplaytime: function (ms) {
            currentPosMs = ms || 0;
            if (!durationMs) {
              try { durationMs = window.webapis.avplay.getDuration() || 0; } catch (e) {}
            }
            updateTimeUi(currentPosMs, durationMs);
            if (durationMs > 0 && durationMs - currentPosMs <= 12000 && currentMedia && currentMedia.mediaType === 'TV') {
              startAutoNextCountdown();
            }
          },
          onevent: function () {},
          onerror: function (errType) {
            console.error('[KinoPlayer] AVPlay error:', errType);
            handlePlaybackFailure('Error de reproducción (' + errType + ')');
          },
          onstreamcompleted: function () {
            persistProgressNow();
            isPlaying = false;
            updatePlayButton();
            var nextEp = getNextEpisode();
            if (nextEp && window.KinoStore.getSettings().autoPlayNext) {
              startAutoNextCountdown();
            } else {
              showOsd(true);
            }
          }
        });

        window.webapis.avplay.prepareAsync(function () {
          isPrepared = true;
          audioAppliedForStream = false;
          try { durationMs = window.webapis.avplay.getDuration() || 0; } catch (e) { durationMs = 0; }
          setLoading(false);
          if (resumeSeekMs > 5000 && (!durationMs || resumeSeekMs < durationMs - 15000)) {
            var seekTarget = resumeSeekMs;
            resumeSeekMs = 0;
            try { window.webapis.avplay.seekTo(seekTarget); } catch (e) {}
          }
          try {
            window.webapis.avplay.play();
            isPlaying = true;
          } catch (e) {
            handlePlaybackFailure('No se pudo iniciar AVPlay');
            return;
          }
          // Samsung AVPlay exige estado PLAYING para setSelectTrack('AUDIO', ...)
          setTimeout(function () {
            detectAndSelectLatinoAudio(5);
            updateResolutionBadge();
          }, 350);
          setTimeout(updateResolutionBadge, 1800);
          updatePlayButton();
          updateTimeUi(currentPosMs, durationMs);
          showOsd(false);
          window.KinoNav.setScope(osdEl);
          window.KinoNav.setFocus(btnPlay);
        }, function (err) {
          console.error('[KinoPlayer] prepareAsync error:', err);
          handlePlaybackFailure('El servidor rechazó la reproducción');
        });
      } catch (e) {
        console.error('[KinoPlayer] AVPlay exception:', e);
        handlePlaybackFailure(e.message || 'Error al abrir el video');
      }
    } else {
      // Fallback HTML5 para navegador de escritorio
      html5Video.style.objectFit = ASPECT_MODES[aspectIdx].cssFit;
      html5Video.src = url;
      html5Video.play().then(function () {
        isPrepared = true;
        isPlaying = true;
        setLoading(false);
        updatePlayButton();
        showOsd(false);
      }).catch(function () {
        handlePlaybackFailure('El navegador no soporta este stream HLS directamente (en la TV usa AVPlay)');
      });
    }
  }

  function handlePlaybackFailure(reason) {
    if (!isActive) return;
    // Failover automático al siguiente candidato no probado
    var nextCand = null;
    for (var i = 0; i < candidates.length; i++) {
      if (!triedKeys[candidates[i].uniqueKey]) {
        nextCand = candidates[i];
        break;
      }
    }
    if (nextCand) {
      triedKeys[nextCand.uniqueKey] = true;
      setLoading(true, 'Cambiando automáticamente a ' + nextCand.displayLabel + '...');
      servicePost('/api/extract', { candidate: nextCand }).then(function (res) {
        if (!isActive) return;
        if (res && res.stream) {
          startStreamPlayback(res.stream);
        } else {
          handlePlaybackFailure('Servidor ' + nextCand.displayLabel + ' caído');
        }
      }).catch(function () {
        if (isActive) handlePlaybackFailure('Error de conexión con el servicio local');
      });
    } else {
      showError(reason || 'Ningún servidor en Español Latino respondió. Intenta elegir otro o reintentar.');
    }
  }

  function resolveAndPlay(forceRefresh) {
    setLoading(true, 'Buscando servidores en Español Latino...');
    var query = {
      tmdbId: currentMedia.id,
      mediaType: currentMedia.mediaType,
      titleEs: currentMedia.title,
      originalTitle: currentMedia.originalTitle || currentMedia.title,
      year: currentMedia.year || null,
      season: currentSeason,
      episode: currentEpisode
    };

    servicePost('/api/resolve', {
      query: query,
      providers: window.KinoStore.getProviderFlags(),
      forceRefresh: !!forceRefresh
    }).then(function (res) {
      if (!isActive) return;
      candidates = (res && res.candidates) || [];
      if (res && res.bestStream) {
        startStreamPlayback(res.bestStream);
      } else if (candidates.length > 0) {
        handlePlaybackFailure('Probando servidores alternativos...');
      } else {
        showError('No se encontraron enlaces en Español Latino para "' + currentMedia.title + '".');
      }
    }).catch(function (err) {
      if (!isActive) return;
      showError(err.message || 'No se pudo contactar al servicio local de Kino.');
    });
  }

  function togglePlayPause() {
    if (!isPrepared) return;
    if (useAvPlay) {
      try {
        if (isPlaying) {
          window.webapis.avplay.pause();
          isPlaying = false;
          persistProgressNow();
        } else {
          window.webapis.avplay.play();
          isPlaying = true;
        }
      } catch (e) {}
    } else {
      if (html5Video.paused) { html5Video.play(); isPlaying = true; }
      else { html5Video.pause(); isPlaying = false; }
    }
    updatePlayButton();
    showOsd(!isPlaying);
  }

  function seekByDelta(deltaMs) {
    if (!isPrepared) return;
    var base = pendingSeekTargetMs !== null ? pendingSeekTargetMs : currentPosMs;
    var target = Math.max(0, base + deltaMs);
    if (durationMs > 0) target = Math.min(durationMs - 2000, target);
    pendingSeekTargetMs = target;

    var diffSec = Math.round(deltaMs / 1000);
    showSeekToast((diffSec > 0 ? '+' : '') + diffSec + 's  ·  ' + formatMs(target));
    updateTimeUi(currentPosMs, durationMs);
    showOsd(false);

    if (seekDebounceTimer) clearTimeout(seekDebounceTimer);
    seekDebounceTimer = setTimeout(function () {
      var commitMs = pendingSeekTargetMs;
      pendingSeekTargetMs = null;
      if (commitMs === null || !isPrepared) return;
      if (useAvPlay) {
        try {
          window.webapis.avplay.seekTo(Math.floor(commitMs));
          currentPosMs = commitMs;
        } catch (e) {}
      } else {
        html5Video.currentTime = commitMs / 1000;
        currentPosMs = commitMs;
      }
    }, 380);
  }

  function cycleAspectMode() {
    aspectIdx = (aspectIdx + 1) % ASPECT_MODES.length;
    var mode = ASPECT_MODES[aspectIdx];
    btnAspect.innerHTML = '&#9974; ' + mode.label;
    if (useAvPlay) {
      try { window.webapis.avplay.setDisplayMethod(mode.id); } catch (e) {}
    } else {
      html5Video.style.objectFit = mode.cssFit;
    }
    showSeekToast('Pantalla: ' + mode.label);
  }

  function openServersModal() {
    if (!openModalFn) return;
    var items = [];
    if (candidates.length === 0) {
      items.push({ title: 'No hay servidores cargados', sub: 'Pulsa Volver y Reintentar', badge: '', onClick: function () { closeModalFn(); } });
    } else {
      for (var i = 0; i < candidates.length; i++) {
        (function (cand) {
          var isCur = activeStream && activeStream.candidate && activeStream.candidate.uniqueKey === cand.uniqueKey;
          items.push({
            title: cand.displayLabel,
            sub: cand.hostLabel + ' · ' + cand.languageLabel,
            badge: isCur ? 'ACTIVO' : cand.quality,
            active: !!isCur,
            onClick: function () {
              closeModalFn();
              resumeSeekMs = currentPosMs;
              setLoading(true, 'Cambiando a ' + cand.displayLabel + '...');
              servicePost('/api/extract', { candidate: cand }).then(function (res) {
                if (!isActive) return;
                if (res && res.stream) {
                  startStreamPlayback(res.stream);
                } else {
                  showError('El servidor ' + cand.displayLabel + ' no respondió.');
                }
              }).catch(function () {
                if (isActive) showError('No se pudo extraer este servidor.');
              });
            }
          });
        })(candidates[i]);
      }
    }
    openModalFn('Servidores en Español Latino', items, function () {
      window.KinoNav.setScope(osdEl);
      window.KinoNav.setFocus($('btn-osd-servers'));
    });
  }

  function openQualityModal() {
    if (!openModalFn || !activeStream || !activeStream.proxyToken) return;
    serviceGet('/stream/' + activeStream.proxyToken + '/variants').then(function (data) {
      var variants = (data && data.variants) || [];
      var items = [
        {
          title: 'Máxima fija (recomendado)',
          sub: 'Bloquea la mejor resolución disponible (1080p / 4K)',
          badge: selectedQualityMode === 'max' ? 'ACTIVO' : 'MAX',
          active: selectedQualityMode === 'max',
          onClick: function () {
            closeModalFn();
            selectedQualityMode = 'max';
            resumeSeekMs = currentPosMs;
            startStreamPlayback(activeStream);
          }
        },
        {
          title: 'Auto HD (1080p / 720p)',
          sub: 'Adaptable entre calidades HD sin caer a 360p',
          badge: selectedQualityMode === 'hd' ? 'ACTIVO' : 'AUTO',
          active: selectedQualityMode === 'hd',
          onClick: function () {
            closeModalFn();
            selectedQualityMode = 'hd';
            resumeSeekMs = currentPosMs;
            startStreamPlayback(activeStream);
          }
        }
      ];
      for (var i = 0; i < variants.length; i++) {
        (function (v) {
          var modeStr = String(v.index);
          var isCur = selectedQualityMode === modeStr;
          var mbps = v.bandwidth ? ((v.bandwidth / 1000000).toFixed(1) + ' Mbps') : '';
          items.push({
            title: v.label + ' (' + v.resolution + ')',
            sub: mbps ? ('Bitrate aproximado: ' + mbps) : 'Resolución fija',
            badge: isCur ? 'ACTIVO' : v.label,
            active: isCur,
            onClick: function () {
              closeModalFn();
              selectedQualityMode = modeStr;
              resumeSeekMs = currentPosMs;
              startStreamPlayback(activeStream);
            }
          });
        })(variants[i]);
      }
      openModalFn('Calidad de Video', items, function () {
        window.KinoNav.setScope(osdEl);
        window.KinoNav.setFocus($('btn-osd-quality'));
      });
    }).catch(function () {
      openModalFn('Calidad de Video', [{
        title: 'Calidad única del servidor',
        sub: osdQualBadge.textContent || 'HD',
        badge: 'ACTIVO',
        active: true,
        onClick: function () { closeModalFn(); }
      }], function () {
        window.KinoNav.setScope(osdEl);
        window.KinoNav.setFocus($('btn-osd-quality'));
      });
    });
  }

  function openAudioModal() {
    if (!openModalFn) return;
    var items = [];
    if (audioTracks.length === 0) {
      items.push({
        title: 'Español Latino (Predeterminado)',
        sub: 'Pista única integrada en el stream',
        badge: 'ACTIVO',
        active: true,
        onClick: function () { closeModalFn(); }
      });
    } else {
      for (var i = 0; i < audioTracks.length; i++) {
        (function (tr) {
          var isCur = tr.index === selectedAudioIdx;
          items.push({
            title: tr.name + (tr.language ? (' (' + tr.language.toUpperCase() + ')') : ''),
            sub: tr.channels ? (tr.channels + ' canales') : 'Pista de audio',
            badge: isCur ? 'ACTIVO' : 'SELECCIONAR',
            active: isCur,
            onClick: function () {
              selectedAudioIdx = tr.index;
              if (useAvPlay) {
                try {
                  if (window.webapis.avplay.getState() === 'PAUSED') {
                    window.webapis.avplay.play();
                    isPlaying = true;
                    updatePlayButton();
                  }
                  window.webapis.avplay.setSelectTrack('AUDIO', tr.index);
                } catch (e) {}
              }
              osdAudioBadge.textContent = 'Audio: ' + (tr.language ? tr.language.toUpperCase() : tr.name);
              closeModalFn();
            }
          });
        })(audioTracks[i]);
      }
    }
    openModalFn('Pistas de Audio', items, function () {
      window.KinoNav.setScope(osdEl);
      window.KinoNav.setFocus($('btn-osd-audio'));
    });
  }

  function openEpisodesModal() {
    if (!openModalFn || !seasonEpisodes.length) return;
    var items = [];
    for (var i = 0; i < seasonEpisodes.length; i++) {
      (function (ep) {
        var isCur = ep.seasonNumber === currentSeason && ep.episodeNumber === currentEpisode;
        items.push({
          title: 'E' + ep.episodeNumber + ' · ' + ep.name,
          sub: ep.overview || ('Temporada ' + ep.seasonNumber),
          badge: isCur ? 'VIENDO' : (ep.runtimeMinutes ? (ep.runtimeMinutes + 'm') : ''),
          active: isCur,
          onClick: function () {
            closeModalFn();
            playEpisode(ep.seasonNumber, ep.episodeNumber);
          }
        });
      })(seasonEpisodes[i]);
    }
    openModalFn('Temporada ' + currentSeason + ' · Episodios', items, function () {
      window.KinoNav.setScope(osdEl);
      window.KinoNav.setFocus(btnEpisodes);
    });
  }

  function playEpisode(season, episode) {
    persistProgressNow();
    cancelAutoNext();
    currentSeason = season;
    currentEpisode = episode;
    triedKeys = Object.create(null);
    candidates = [];
    activeStream = null;
    currentPosMs = 0;
    durationMs = 0;
    resumeSeekMs = window.KinoStore.getResumePositionMs(currentMedia.id, 'TV', season, episode);
    updateHeaderLabels();
    resolveAndPlay(false);
  }

  function updateHeaderLabels() {
    osdTitleEl.textContent = currentMedia ? currentMedia.title : '';
    if (currentMedia && currentMedia.mediaType === 'TV' && currentSeason > 0) {
      var epTitle = '';
      for (var i = 0; i < seasonEpisodes.length; i++) {
        if (seasonEpisodes[i].seasonNumber === currentSeason && seasonEpisodes[i].episodeNumber === currentEpisode) {
          epTitle = seasonEpisodes[i].name;
          break;
        }
      }
      osdSubEl.textContent = 'Temporada ' + currentSeason + ' · Episodio ' + currentEpisode + (epTitle ? (' — ' + epTitle) : '');
      btnEpisodes.classList.remove('hidden');
      if (getNextEpisode()) btnNext.classList.remove('hidden');
      else btnNext.classList.add('hidden');
    } else {
      osdSubEl.textContent = (currentMedia && currentMedia.year) ? String(currentMedia.year) : 'Película';
      btnEpisodes.classList.add('hidden');
      btnNext.classList.add('hidden');
    }
    var skipSec = window.KinoStore.getSettings().skipSeconds || 85;
    btnSkip.textContent = '+' + skipSec + 's Intro';
  }

  function handlePlayerKey(code) {
    if (!isActive) return false;
    if (isModalOpenFn && isModalOpenFn()) return false;

    var K = window.KinoNav.KEYS;
    if (!errorEl.classList.contains('hidden') || !autoNextBanner.classList.contains('hidden')) {
      if (code === K.BACK || code === K.ESC || code === K.BACKSPACE) {
        if (!autoNextBanner.classList.contains('hidden')) {
          cancelAutoNext();
          window.KinoNav.setScope(osdEl);
          showOsd(false);
          return true;
        }
        close();
        return true;
      }
      return false;
    }

    if (code === K.PLAY_PAUSE) { togglePlayPause(); return true; }
    if (code === K.PLAY) { if (!isPlaying) togglePlayPause(); return true; }
    if (code === K.PAUSE) { if (isPlaying) togglePlayPause(); return true; }
    if (code === K.STOP) { close(); return true; }
    if (code === K.FF) { seekByDelta(30000); return true; }
    if (code === K.RW) { seekByDelta(-30000); return true; }

    if (code === K.BACK || code === K.ESC || code === K.BACKSPACE) {
      if (osdVisible && isPlaying) {
        osdVisible = false;
        osdEl.classList.add('osd-hidden');
        return true;
      }
      close();
      return true;
    }

    // Cuando el OSD está oculto: Left/Right hacen seek directo (-10s/+10s), OK pausa o muestra OSD
    if (!osdVisible) {
      if (code === K.LEFT) { seekByDelta(-10000); return true; }
      if (code === K.RIGHT) { seekByDelta(10000); return true; }
      if (code === K.UP || code === K.DOWN) {
        showOsd(false);
        window.KinoNav.setScope(osdEl);
        window.KinoNav.setFocus(btnPlay);
        return true;
      }
      if (code === K.ENTER) {
        togglePlayPause();
        window.KinoNav.setScope(osdEl);
        window.KinoNav.setFocus(btnPlay);
        return true;
      }
    } else {
      showOsd(false);
    }
    return false;
  }

  function open(opts) {
    currentMedia = opts.media;
    currentSeason = opts.season || 0;
    currentEpisode = opts.episode || 0;
    seasonEpisodes = opts.episodes || [];
    candidates = opts.initialCandidates || [];
    triedKeys = Object.create(null);
    activeStream = null;
    currentPosMs = 0;
    durationMs = 0;
    resumeSeekMs = opts.startPositionMs !== undefined
      ? opts.startPositionMs
      : window.KinoStore.getResumePositionMs(currentMedia.id, currentMedia.mediaType, currentSeason, currentEpisode);
    onExitCallback = opts.onExit || null;
    isActive = true;

    useAvPlay = !!(window.webapis && window.webapis.avplay);
    document.documentElement.classList.add(useAvPlay ? 'avplay-active' : 'html5-active');
    overlayEl.classList.remove('hidden');
    errorEl.classList.add('hidden');
    cancelAutoNext();
    updateHeaderLabels();
    updateTimeUi(0, 0);
    showOsd(true);

    window.KinoNav.setCustomKeyHandler(handlePlayerKey);
    window.KinoNav.setScope(osdEl);
    window.KinoNav.setFocus(btnPlay);

    if (saveProgressTimer) clearInterval(saveProgressTimer);
    saveProgressTimer = setInterval(persistProgressNow, 10000);

    if (opts.chosenCandidate) {
      setLoading(true, 'Conectando con ' + opts.chosenCandidate.displayLabel + '...');
      servicePost('/api/extract', { candidate: opts.chosenCandidate }).then(function (res) {
        if (!isActive) return;
        if (res && res.stream) startStreamPlayback(res.stream);
        else resolveAndPlay(false);
      }).catch(function () {
        if (isActive) resolveAndPlay(false);
      });
    } else {
      resolveAndPlay(false);
    }
  }

  function close() {
    if (!isActive) return;
    persistProgressNow();
    isActive = false;
    cancelAutoNext();
    if (saveProgressTimer) { clearInterval(saveProgressTimer); saveProgressTimer = null; }
    if (osdHideTimer) { clearTimeout(osdHideTimer); osdHideTimer = null; }
    stopPlaybackEngine();
    overlayEl.classList.add('hidden');
    document.documentElement.classList.remove('avplay-active');
    document.documentElement.classList.remove('html5-active');
    window.KinoNav.setCustomKeyHandler(null);
    window.KinoNav.setScope(null);
    if (onExitCallback) onExitCallback();
  }

  function init(hooks) {
    openModalFn = hooks.openModal;
    closeModalFn = hooks.closeModal;
    isModalOpenFn = hooks.isModalOpen;

    overlayEl = $('player-overlay');
    loadingEl = $('player-loading');
    loadingTitleEl = $('player-loading-title');
    loadingSubEl = $('player-loading-sub');
    errorEl = $('player-error');
    errorTitleEl = $('player-error-title');
    errorMsgEl = $('player-error-msg');
    osdEl = $('player-osd');
    osdTitleEl = $('osd-title');
    osdSubEl = $('osd-subtitle');
    osdProvBadge = $('osd-provider-badge');
    osdQualBadge = $('osd-quality-badge');
    osdAudioBadge = $('osd-audio-badge');
    osdTimeCur = $('osd-time-cur');
    osdTimeDur = $('osd-time-dur');
    osdProgFill = $('osd-progress-fill');
    osdProgBuf = $('osd-progress-buf');
    osdProgThumb = $('osd-progress-thumb');
    osdSeekToast = $('osd-seek-toast');
    btnPlay = $('btn-osd-play');
    btnSkip = $('btn-osd-skip');
    btnAspect = $('btn-osd-aspect');
    btnEpisodes = $('btn-osd-episodes');
    btnNext = $('btn-osd-next');
    autoNextBanner = $('auto-next-banner');
    autoNextSecEl = $('auto-next-sec');
    autoNextTitleEl = $('auto-next-title');
    html5Video = $('html5-player');

    btnPlay.onclick = togglePlayPause;
    $('btn-osd-rw').onclick = function () { seekByDelta(-10000); };
    $('btn-osd-ff').onclick = function () { seekByDelta(10000); };
    btnSkip.onclick = function () {
      var s = window.KinoStore.getSettings().skipSeconds || 85;
      seekByDelta(s * 1000);
    };
    $('btn-osd-servers').onclick = openServersModal;
    $('btn-osd-quality').onclick = openQualityModal;
    $('btn-osd-audio').onclick = openAudioModal;
    btnAspect.onclick = cycleAspectMode;
    btnEpisodes.onclick = openEpisodesModal;
    btnNext.onclick = function () {
      var nextEp = getNextEpisode();
      if (nextEp) playEpisode(nextEp.seasonNumber, nextEp.episodeNumber);
    };

    $('btn-error-retry').onclick = function () {
      triedKeys = Object.create(null);
      errorEl.classList.add('hidden');
      resolveAndPlay(true);
    };
    $('btn-error-servers').onclick = function () {
      errorEl.classList.add('hidden');
      openServersModal();
    };
    $('btn-error-close').onclick = close;

    $('btn-auto-next-now').onclick = function () {
      cancelAutoNext();
      var nextEp = getNextEpisode();
      if (nextEp) playEpisode(nextEp.seasonNumber, nextEp.episodeNumber);
    };
    $('btn-auto-next-cancel').onclick = function () {
      cancelAutoNext();
      window.KinoNav.setScope(osdEl);
      showOsd(false);
    };

    if (html5Video) {
      html5Video.addEventListener('timeupdate', function () {
        if (useAvPlay || !isActive) return;
        currentPosMs = Math.floor((html5Video.currentTime || 0) * 1000);
        durationMs = Math.floor((html5Video.duration || 0) * 1000);
        updateTimeUi(currentPosMs, durationMs);
      });
    }

    // Pausar AVPlay si el usuario presiona el botón Home / multitasking de la TV
    document.addEventListener('visibilitychange', function () {
      if (!isActive || !useAvPlay) return;
      try {
        if (document.hidden) {
          persistProgressNow();
          window.webapis.avplay.suspend();
        } else {
          window.webapis.avplay.restore();
        }
      } catch (e) {}
    });
  }

  window.KinoPlayer = {
    init: init,
    open: open,
    close: close,
    isActive: function () { return isActive; }
  };
})(window);

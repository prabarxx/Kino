/* ============================================================================
 * Kino TV — Persistencia local (Ajustes, Historial, Mi Lista, Episodios vistos)
 * Compatible con Chromium 69 (Tizen 5.5)
 * ========================================================================== */
(function (window) {
  'use strict';

  var KEYS = {
    SETTINGS: 'kino_tv_settings_v1',
    HISTORY: 'kino_tv_history_v1',
    WATCHED: 'kino_tv_watched_v1',
    WATCHLIST: 'kino_tv_watchlist_v1',
    SEARCHES: 'kino_tv_searches_v1'
  };

  var COLOR_PRESETS = [
    { id: 'morado', name: 'Morado', accent: '#6750A4', bright: '#a78bfa', soft: 'rgba(103,80,164,0.28)', glow: 'rgba(167,139,250,0.55)' },
    { id: 'celeste', name: 'Celeste', accent: '#2b7bbb', bright: '#7EBBED', soft: 'rgba(126,187,237,0.24)', glow: 'rgba(126,187,237,0.55)' },
    { id: 'indigo', name: 'Índigo', accent: '#3F51B5', bright: '#818cf8', soft: 'rgba(63,81,181,0.28)', glow: 'rgba(129,140,248,0.55)' },
    { id: 'esmeralda', name: 'Esmeralda', accent: '#2E7D32', bright: '#4ade80', soft: 'rgba(46,125,50,0.28)', glow: 'rgba(74,222,128,0.52)' },
    { id: 'sakura', name: 'Sakura', accent: '#E91E63', bright: '#f472b6', soft: 'rgba(233,30,99,0.26)', glow: 'rgba(244,114,182,0.55)' },
    { id: 'ambar', name: 'Ámbar', accent: '#F57C00', bright: '#fbbf24', soft: 'rgba(245,124,0,0.26)', glow: 'rgba(251,191,36,0.55)' },
    { id: 'carmesi', name: 'Carmesí', accent: '#C62828', bright: '#f87171', soft: 'rgba(198,40,40,0.28)', glow: 'rgba(248,113,113,0.55)' }
  ];

  var DEFAULT_SETTINGS = {
    colorPreset: 'morado',
    skipSeconds: 85,
    autoPlayNext: true,
    enableLaMovie: true,
    enableCineCalidad: true,
    enableHackstore: true,
    enableVideoAppFastPath: true,
    customTmdbApiKey: ''
  };

  function readJson(key, fallback) {
    try {
      var raw = window.localStorage.getItem(key);
      if (!raw) return fallback;
      var parsed = JSON.parse(raw);
      return parsed !== null && parsed !== undefined ? parsed : fallback;
    } catch (e) {
      return fallback;
    }
  }

  function writeJson(key, val) {
    try {
      window.localStorage.setItem(key, JSON.stringify(val));
    } catch (e) {}
  }

  function mergeObj(base, patch) {
    var out = {};
    var k1 = Object.keys(base);
    for (var i = 0; i < k1.length; i++) out[k1[i]] = base[k1[i]];
    var k2 = Object.keys(patch || {});
    for (var j = 0; j < k2.length; j++) out[k2[j]] = patch[k2[j]];
    return out;
  }

  var state = {
    settings: mergeObj(DEFAULT_SETTINGS, readJson(KEYS.SETTINGS, {})),
    history: readJson(KEYS.HISTORY, []),
    watched: readJson(KEYS.WATCHED, {}),
    watchlist: readJson(KEYS.WATCHLIST, []),
    searches: readJson(KEYS.SEARCHES, [])
  };

  function mediaKey(tmdbId, mediaType) {
    return String(mediaType).toUpperCase() + ':' + String(tmdbId);
  }

  function applyTheme() {
    var preset = COLOR_PRESETS[0];
    for (var i = 0; i < COLOR_PRESETS.length; i++) {
      if (COLOR_PRESETS[i].id === state.settings.colorPreset) {
        preset = COLOR_PRESETS[i];
        break;
      }
    }
    var root = document.documentElement;
    root.style.setProperty('--accent', preset.accent);
    root.style.setProperty('--accent-bright', preset.bright);
    root.style.setProperty('--accent-soft', preset.soft);
    root.style.setProperty('--accent-glow', preset.glow);
  }

  var KinoStore = {
    COLOR_PRESETS: COLOR_PRESETS,
    mediaKey: mediaKey,
    applyTheme: applyTheme,

    getSettings: function () {
      return state.settings;
    },

    updateSettings: function (patch) {
      state.settings = mergeObj(state.settings, patch);
      writeJson(KEYS.SETTINGS, state.settings);
      applyTheme();
      return state.settings;
    },

    getProviderFlags: function () {
      return {
        enableLaMovie: !!state.settings.enableLaMovie,
        enableCineCalidad: !!state.settings.enableCineCalidad,
        enableHackstore: !!state.settings.enableHackstore,
        enableVideoAppFastPath: !!state.settings.enableVideoAppFastPath
      };
    },

    getEffectiveTmdbKey: function () {
      var custom = String(state.settings.customTmdbApiKey || '').trim();
      if (custom) return custom;
      var def = String((window.KINO_CONFIG && window.KINO_CONFIG.DEFAULT_TMDB_API_KEY) || '').trim();
      if (!def || def === '__TMDB_API_KEY__') return '';
      return def;
    },

    getHistory: function () {
      return state.history.slice();
    },

    getProgress: function (tmdbId, mediaType) {
      var key = mediaKey(tmdbId, mediaType);
      for (var i = 0; i < state.history.length; i++) {
        if (state.history[i].mediaKey === key) return state.history[i];
      }
      return null;
    },

    getResumePositionMs: function (tmdbId, mediaType, season, episode) {
      var p = this.getProgress(tmdbId, mediaType);
      if (!p) return 0;
      if (mediaType === 'MOVIE' || (p.season === season && p.episode === episode)) {
        var frac = p.durationMs > 0 ? (p.positionMs / p.durationMs) : 0;
        return frac >= 0.94 ? 0 : (p.positionMs || 0);
      }
      return 0;
    },

    saveProgress: function (media, season, episode, positionMs, durationMs) {
      if (positionMs < 5000 && durationMs > 0) return;
      var key = mediaKey(media.id, media.mediaType);
      var entry = {
        mediaKey: key,
        tmdbId: media.id,
        mediaType: media.mediaType,
        title: media.title,
        originalTitle: media.originalTitle || media.title,
        posterUrl: media.posterUrl || null,
        backdropUrl: media.backdropUrl || null,
        year: media.year || null,
        season: season || 0,
        episode: episode || 0,
        positionMs: Math.max(0, Math.floor(positionMs || 0)),
        durationMs: Math.max(0, Math.floor(durationMs || 0)),
        updatedAt: Date.now()
      };
      var next = [entry];
      for (var i = 0; i < state.history.length; i++) {
        if (state.history[i].mediaKey !== key) next.push(state.history[i]);
        if (next.length >= 40) break;
      }
      state.history = next;
      writeJson(KEYS.HISTORY, state.history);

      if (media.mediaType === 'TV' && season > 0 && episode > 0 && durationMs > 0 && (positionMs / durationMs) >= 0.90) {
        this.markEpisodeWatched(media.id, season, episode, true);
      }
    },

    removeProgress: function (key) {
      state.history = state.history.filter(function (x) { return x.mediaKey !== key; });
      writeJson(KEYS.HISTORY, state.history);
    },

    clearHistory: function () {
      state.history = [];
      writeJson(KEYS.HISTORY, state.history);
    },

    isEpisodeWatched: function (tmdbId, season, episode) {
      var list = state.watched[String(tmdbId)];
      if (!list) return false;
      return list.indexOf('S' + season + 'E' + episode) !== -1;
    },

    markEpisodeWatched: function (tmdbId, season, episode, watched) {
      var idStr = String(tmdbId);
      var epKey = 'S' + season + 'E' + episode;
      var list = (state.watched[idStr] || []).slice();
      var idx = list.indexOf(epKey);
      if (watched && idx === -1) list.push(epKey);
      if (!watched && idx !== -1) list.splice(idx, 1);
      if (list.length === 0) delete state.watched[idStr];
      else state.watched[idStr] = list;
      writeJson(KEYS.WATCHED, state.watched);
    },

    getWatchlist: function () {
      return state.watchlist.slice();
    },

    isInWatchlist: function (tmdbId, mediaType) {
      var key = mediaKey(tmdbId, mediaType);
      for (var i = 0; i < state.watchlist.length; i++) {
        if (state.watchlist[i].mediaKey === key) return true;
      }
      return false;
    },

    toggleWatchlist: function (media) {
      var key = mediaKey(media.id, media.mediaType);
      var exists = this.isInWatchlist(media.id, media.mediaType);
      if (exists) {
        state.watchlist = state.watchlist.filter(function (x) { return x.mediaKey !== key; });
      } else {
        state.watchlist.unshift({
          mediaKey: key,
          tmdbId: media.id,
          id: media.id,
          mediaType: media.mediaType,
          title: media.title,
          originalTitle: media.originalTitle || media.title,
          posterUrl: media.posterUrl || null,
          backdropUrl: media.backdropUrl || null,
          year: media.year || null,
          rating: media.rating || null,
          addedAt: Date.now()
        });
      }
      writeJson(KEYS.WATCHLIST, state.watchlist);
      return !exists;
    },

    getRecentSearches: function () {
      return state.searches.slice();
    },

    addRecentSearch: function (q) {
      var trimmed = String(q || '').trim();
      if (trimmed.length < 2) return;
      var lower = trimmed.toLowerCase();
      var next = [trimmed];
      for (var i = 0; i < state.searches.length; i++) {
        if (state.searches[i].toLowerCase() !== lower) next.push(state.searches[i]);
        if (next.length >= 10) break;
      }
      state.searches = next;
      writeJson(KEYS.SEARCHES, state.searches);
    },

    clearRecentSearches: function () {
      state.searches = [];
      writeJson(KEYS.SEARCHES, []);
    }
  };

  applyTheme();
  window.KinoStore = KinoStore;
})(window);

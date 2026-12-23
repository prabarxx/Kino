/* ============================================================================
 * Kino TV — Aplicación Principal (AMOLED Material 3 estilo Yokan para Samsung TV)
 * ========================================================================== */
(function (window) {
  'use strict';

  var SERVICE_URL = (window.KINO_CONFIG && window.KINO_CONFIG.SERVICE_URL) || 'http://127.0.0.1:8787';
  var SERVICE_ID = (window.KINO_CONFIG && window.KINO_CONFIG.SERVICE_ID) || 'KinoTVApp1.KinoService';

  var viewRoot, mainViewport, servicePill, modalBackdrop, modalTitleEl, modalBodyEl, toastEl;

  var currentTab = 'home';
  var viewStack = [];
  var homeData = null;
  var heroIndex = 0;
  var heroTimer = null;
  var exitConfirmAt = 0;
  var toastTimer = null;
  var modalOpen = false;
  var modalOnClose = null;
  var serviceOnline = false;
  var serviceNodeVersion = '';

  var catalogState = {
    movies: { sort: 'POPULAR', genre: null, page: 1, items: [], hasMore: true },
    series: { sort: 'POPULAR', genre: null, page: 1, items: [], hasMore: true }
  };

  var searchState = {
    query: '',
    scope: 'ALL',
    items: [],
    loading: false,
    searched: false
  };

  var KB_ROWS = [
    ['1', '2', '3', '4', '5', '6', '7', '8', '9', '0', '⌫'],
    ['Q', 'W', 'E', 'R', 'T', 'Y', 'U', 'I', 'O', 'P'],
    ['A', 'S', 'D', 'F', 'G', 'H', 'J', 'K', 'L', 'Ñ'],
    ['Z', 'X', 'C', 'V', 'B', 'N', 'M', 'ESPACIO', 'LIMPIAR', 'BUSCAR']
  ];

  function $(id) { return document.getElementById(id); }

  function esc(str) {
    return String(str || '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function showToast(msg) {
    toastEl.textContent = msg;
    toastEl.classList.remove('hidden');
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(function () {
      toastEl.classList.add('hidden');
    }, 2800);
  }

  /* ============================================================================
   * Arranque y Monitoreo del Servicio Local Node.js (<tizen:service>)
   * ========================================================================== */
  function updateServiceBadge(status, label) {
    servicePill.className = 'service-pill ' + status;
    var lbl = servicePill.querySelector('.service-label');
    if (lbl) lbl.textContent = label;
  }

  function pingService() {
    return new Promise(function (resolve) {
      var xhr = new XMLHttpRequest();
      xhr.open('GET', SERVICE_URL + '/api/health', true);
      xhr.timeout = 2200;
      xhr.onload = function () {
        if (xhr.status === 200) {
          try {
            var d = JSON.parse(xhr.responseText);
            serviceOnline = true;
            serviceNodeVersion = d.node || '';
            updateServiceBadge('online', 'Motor activo');
            return resolve(true);
          } catch (e) {}
        }
        resolve(false);
      };
      xhr.onerror = function () { resolve(false); };
      xhr.ontimeout = function () { resolve(false); };
      xhr.send();
    });
  }

  function launchTizenService() {
    if (!window.tizen || !window.tizen.application) return;
    try {
      var pkgId = window.tizen.application.getCurrentApplication().appInfo.packageId;
      var targetId = pkgId ? (pkgId + '.KinoService') : SERVICE_ID;
      var appControl = new window.tizen.ApplicationControl('http://tizen.org/appcontrol/operation/service');
      window.tizen.application.launchAppControl(
        appControl,
        targetId,
        function () { console.log('[KinoTV] Servicio lanzado:', targetId); },
        function (err) { console.warn('[KinoTV] Error lanzando servicio:', err && err.message); }
      );
    } catch (e) {
      console.warn('[KinoTV] launchAppControl falló:', e);
    }
  }

  function ensureServiceRunning() {
    pingService().then(function (ok) {
      if (ok) return;
      updateServiceBadge('pending', 'Iniciando motor...');
      launchTizenService();
      var attempts = 0;
      var poll = setInterval(function () {
        attempts++;
        pingService().then(function (ready) {
          if (ready) {
            clearInterval(poll);
          } else if (attempts >= 12) {
            clearInterval(poll);
            serviceOnline = false;
            updateServiceBadge('offline', 'Motor sin conexión');
          }
        });
      }, 900);
    });
  }

  function servicePostJson(path, payload) {
    return new Promise(function (resolve, reject) {
      var xhr = new XMLHttpRequest();
      xhr.open('POST', SERVICE_URL + path, true);
      xhr.timeout = 18000;
      xhr.setRequestHeader('Content-Type', 'application/json');
      xhr.onload = function () {
        if (xhr.status >= 200 && xhr.status < 300) {
          try { resolve(JSON.parse(xhr.responseText)); } catch (e) { reject(e); }
        } else {
          reject(new Error('HTTP ' + xhr.status));
        }
      };
      xhr.onerror = function () { reject(new Error('Motor local no responde')); };
      xhr.ontimeout = function () { reject(new Error('Tiempo agotado')); };
      xhr.send(JSON.stringify(payload));
    });
  }

  /* ============================================================================
   * Modales (Servidores, Audio, Episodios)
   * ========================================================================== */
  function openModal(title, items, onClose) {
    modalOpen = true;
    modalOnClose = onClose || null;
    modalTitleEl.textContent = title;
    modalBodyEl.innerHTML = '';

    for (var i = 0; i < items.length; i++) {
      (function (item) {
        var btn = document.createElement('button');
        btn.className = 'modal-item focusable' + (item.active ? ' active' : '');
        btn.innerHTML =
          '<div>' +
            '<div class="modal-item-title">' + esc(item.title) + '</div>' +
            (item.sub ? '<div class="modal-item-sub">' + esc(item.sub) + '</div>' : '') +
          '</div>' +
          (item.badge ? '<span class="modal-badge">' + esc(item.badge) + '</span>' : '');
        btn.onclick = function () {
          if (item.onClick) item.onClick();
        };
        modalBodyEl.appendChild(btn);
      })(items[i]);
    }

    modalBackdrop.classList.remove('hidden');
    window.KinoNav.setScope(modalBackdrop);
    window.KinoNav.focusFirstIn(modalBodyEl);
  }

  function closeModal() {
    if (!modalOpen) return;
    modalOpen = false;
    modalBackdrop.classList.add('hidden');
    modalBodyEl.innerHTML = '';
    var cb = modalOnClose;
    modalOnClose = null;
    if (cb) {
      cb();
    } else if (!window.KinoPlayer.isActive()) {
      window.KinoNav.setScope(null);
      window.KinoNav.focusFirstIn(viewRoot);
    }
  }

  /* ============================================================================
   * Componentes de Tarjetas Reutilizables
   * ========================================================================== */
  function createPosterCard(item) {
    var el = document.createElement('div');
    el.className = 'poster-card focusable';
    el.setAttribute('tabindex', '0');
    var img = item.posterUrl || item.backdropUrl || '';
    var ratingHtml = item.formattedRating
      ? '<span class="poster-rating">&#9733; ' + esc(item.formattedRating) + '</span>'
      : '';
    var typeLabel = item.mediaType === 'TV' ? 'SERIE' : 'PELÍCULA';

    el.innerHTML =
      '<div class="poster-img-wrap">' +
        (img ? '<img class="poster-img" src="' + esc(img) + '" alt="" />' : '') +
        '<span class="poster-type">' + typeLabel + '</span>' +
        ratingHtml +
      '</div>' +
      '<div class="poster-info">' +
        '<div class="poster-title">' + esc(item.title) + '</div>' +
        '<div class="poster-year">' + esc(item.year || '') + '</div>' +
      '</div>';

    el.onclick = function () {
      openMediaDetails(item);
    };
    return el;
  }

  function createContinueCard(prog) {
    var el = document.createElement('div');
    el.className = 'continue-card focusable';
    var thumb = prog.backdropUrl || prog.posterUrl || '';
    var frac = prog.durationMs > 0 ? Math.min(100, Math.max(3, Math.round((prog.positionMs / prog.durationMs) * 100))) : 5;
    var badge = '';
    if (prog.mediaType === 'TV' && prog.season > 0 && prog.episode > 0) {
      badge = 'T' + prog.season + ' · E' + prog.episode;
    } else if (prog.durationMs > 0) {
      var minsLeft = Math.max(1, Math.floor((prog.durationMs - prog.positionMs) / 60000));
      badge = minsLeft + 'm restantes';
    } else {
      badge = 'Continuar';
    }

    el.innerHTML =
      '<div class="continue-thumb-wrap">' +
        (thumb ? '<img class="continue-thumb" src="' + esc(thumb) + '" alt="" />' : '') +
        '<span class="continue-badge">' + esc(badge) + '</span>' +
        '<div class="continue-bar-track"><div class="continue-bar-fill" style="width:' + frac + '%"></div></div>' +
      '</div>' +
      '<div class="continue-info">' +
        '<div class="continue-title">' + esc(prog.title) + '</div>' +
      '</div>';

    el.onclick = function () {
      resumeFromProgress(prog);
    };
    return el;
  }

  function buildShelf(title, subtitle, items, cardBuilder) {
    if (!items || items.length === 0) return null;
    var sec = document.createElement('section');
    sec.className = 'shelf-section';
    sec.innerHTML =
      '<div class="shelf-header">' +
        '<h2 class="shelf-title">' + esc(title) + '</h2>' +
        (subtitle ? '<span class="shelf-sub">' + esc(subtitle) + '</span>' : '') +
      '</div>' +
      '<div class="shelf-row"></div>';
    var row = sec.querySelector('.shelf-row');
    for (var i = 0; i < items.length; i++) {
      row.appendChild(cardBuilder(items[i]));
    }
    return sec;
  }

  /* ============================================================================
   * Navegación por Pestañas & Historial de Vistas
   * ========================================================================== */
  function setActiveNavItem(tab) {
    var items = document.querySelectorAll('#sidebar-nav .nav-item');
    for (var i = 0; i < items.length; i++) {
      if (items[i].getAttribute('data-nav') === tab) items[i].classList.add('active');
      else items[i].classList.remove('active');
    }
  }

  function navigateTab(tab) {
    stopHeroAutoRotate();
    currentTab = tab;
    viewStack = [];
    setActiveNavItem(tab);
    mainViewport.scrollTop = 0;

    if (tab === 'home') renderHome();
    else if (tab === 'movies') renderCatalog('movies');
    else if (tab === 'series') renderCatalog('series');
    else if (tab === 'search') renderSearch();
    else if (tab === 'watchlist') renderWatchlist();
    else if (tab === 'settings') renderSettings();
  }

  function handleBackPress() {
    if (modalOpen) {
      closeModal();
      return;
    }
    if (window.KinoPlayer.isActive()) {
      window.KinoPlayer.close();
      return;
    }
    if (viewStack.length > 0) {
      var prev = viewStack.pop();
      prev();
      return;
    }
    if (currentTab !== 'home') {
      navigateTab('home');
      var homeBtn = document.querySelector('#sidebar-nav .nav-item[data-nav="home"]');
      if (homeBtn) window.KinoNav.setFocus(homeBtn);
      return;
    }

    // En la pantalla raíz Inicio: doble pulsación en Volver para salir de la app
    var now = Date.now();
    if (now - exitConfirmAt < 2500) {
      if (window.tizen && window.tizen.application) {
        try { window.tizen.application.getCurrentApplication().exit(); } catch (e) {}
      }
    } else {
      exitConfirmAt = now;
      showToast('Presiona VOLVER otra vez para salir de Kino');
    }
  }

  /* ============================================================================
   * Vista 1: INICIO (Hero + Continuar viendo + Estrenos HD + Series + Populares)
   * ========================================================================== */
  function stopHeroAutoRotate() {
    if (heroTimer) { clearInterval(heroTimer); heroTimer = null; }
  }

  function renderHome() {
    if (!window.KinoStore.getEffectiveTmdbKey()) {
      viewRoot.innerHTML =
        '<div class="center-state">' +
          '<h2>Falta la API Key de TMDB</h2>' +
          '<p>Configura tu API Key gratuita de TMDB en Ajustes para cargar el catálogo en Español Latino.</p>' +
          '<button id="btn-go-settings" class="btn-primary focusable">Ir a Ajustes</button>' +
        '</div>';
      $('btn-go-settings').onclick = function () { navigateTab('settings'); };
      window.KinoNav.focusFirstIn(viewRoot);
      return;
    }

    if (!homeData) {
      viewRoot.innerHTML =
        '<div class="center-state">' +
          '<div class="spinner" style="margin:0 auto 24px auto;"></div>' +
          '<h2>Cargando catálogo en Español Latino...</h2>' +
          '<p>Conectando con TMDB (es-MX)</p>' +
        '</div>';

      Promise.all([
        window.KinoTmdb.fetchTrending(),
        window.KinoTmdb.fetchRecentHdMovies(1),
        window.KinoTmdb.fetchTrendingTv(1),
        window.KinoTmdb.fetchPopular(1, 'ALL'),
        window.KinoTmdb.searchOrDiscover({ scope: 'MOVIE', genre: window.KinoTmdb.GENRE_OPTIONS[0], sort: 'POPULAR', page: 1 }).catch(function () { return []; }),
        window.KinoTmdb.searchOrDiscover({ scope: 'MOVIE', genre: window.KinoTmdb.GENRE_OPTIONS[13], sort: 'POPULAR', page: 1 }).catch(function () { return []; })
      ]).then(function (res) {
        homeData = {
          trending: res[0] || [],
          recentHd: (res[1] || []).slice(0, 16),
          trendingTv: (res[2] || []).slice(0, 16),
          popular: (res[3] || []).slice(0, 20),
          action: (res[4] || []).slice(0, 16),
          scifi: (res[5] || []).slice(0, 16)
        };
        if (currentTab === 'home' && viewStack.length === 0) paintHome();
      }).catch(function (err) {
        viewRoot.innerHTML =
          '<div class="center-state">' +
            '<h2>No se pudo cargar el catálogo</h2>' +
            '<p>' + esc(err && err.message ? err.message : 'Verifica tu conexión a Internet') + '</p>' +
            '<button id="btn-retry-home" class="btn-primary focusable">Reintentar</button>' +
          '</div>';
        $('btn-retry-home').onclick = function () { homeData = null; renderHome(); };
        window.KinoNav.focusFirstIn(viewRoot);
      });
      return;
    }

    paintHome();
  }

  function paintHome() {
    viewRoot.innerHTML = '';

    // 1. Hero Carousel
    var trending = homeData.trending || [];
    if (trending.length > 0) {
      if (heroIndex >= trending.length) heroIndex = 0;
      var heroSection = document.createElement('section');
      heroSection.className = 'hero-section';
      heroSection.id = 'hero-section';
      viewRoot.appendChild(heroSection);
      paintHeroSlide(heroSection, trending);

      stopHeroAutoRotate();
      heroTimer = setInterval(function () {
        if (currentTab !== 'home' || viewStack.length > 0 || window.KinoPlayer.isActive() || modalOpen) return;
        // Solo rotar si el usuario no está enfocado justo en los botones del hero
        var cur = window.KinoNav.getCurrent();
        if (cur && heroSection.contains(cur)) return;
        heroIndex = (heroIndex + 1) % trending.length;
        paintHeroSlide(heroSection, trending);
      }, 9000);
    }

    // 2. Continuar viendo
    var history = window.KinoStore.getHistory();
    if (history.length > 0) {
      var cwShelf = buildShelf('Continuar viendo', history.length + ' títulos', history, createContinueCard);
      if (cwShelf) viewRoot.appendChild(cwShelf);
    }

    // 3. Estrenos en HD
    var s1 = buildShelf('Estrenos en HD', 'Digital & Blu-ray', homeData.recentHd, createPosterCard);
    if (s1) viewRoot.appendChild(s1);

    // 4. Series en tendencia
    var s2 = buildShelf('Series en tendencia', 'Esta semana', homeData.trendingTv, createPosterCard);
    if (s2) viewRoot.appendChild(s2);

    // 5. Populares en Kino
    var s3 = buildShelf('Populares en Kino', 'Películas y series', homeData.popular, createPosterCard);
    if (s3) viewRoot.appendChild(s3);

    // 6. Acción
    var s4 = buildShelf('Acción sin pausa', 'Películas destacadas', homeData.action, createPosterCard);
    if (s4) viewRoot.appendChild(s4);

    // 7. Ciencia Ficción
    var s5 = buildShelf('Ciencia Ficción', 'Mundos y futuros', homeData.scifi, createPosterCard);
    if (s5) viewRoot.appendChild(s5);

    window.KinoNav.focusFirstIn(viewRoot);
  }

  function paintHeroSlide(container, list) {
    var item = list[heroIndex];
    if (!item) return;
    var inList = window.KinoStore.isInWatchlist(item.id, item.mediaType);
    var metaParts = [];
    if (item.formattedRating) metaParts.push('<span class="star">&#9733;</span>' + esc(item.formattedRating));
    if (item.year) metaParts.push(esc(item.year));
    if (item.genreNames && item.genreNames.length) metaParts.push(esc(item.genreNames.slice(0, 3).join(' · ')));

    var dotsHtml = '';
    for (var i = 0; i < Math.min(list.length, 8); i++) {
      dotsHtml += '<span class="hero-dot' + (i === heroIndex ? ' active' : '') + '"></span>';
    }

    container.innerHTML =
      (item.backdropUrl ? '<img class="hero-backdrop" src="' + esc(item.backdropUrl) + '" alt="" />' : '') +
      '<div class="hero-gradient-left"></div>' +
      '<div class="hero-gradient-bottom"></div>' +
      '<div class="hero-content">' +
        '<div class="hero-kicker">' +
          '<span class="kicker-pill">' + (item.mediaType === 'TV' ? 'SERIE DESTACADA' : 'PELÍCULA DESTACADA') + '</span>' +
          '<span class="hero-meta-text">' + metaParts.join(' &nbsp;·&nbsp; ') + '</span>' +
        '</div>' +
        '<h1 class="hero-title">' + esc(item.title) + '</h1>' +
        '<p class="hero-overview">' + esc(item.overview || 'Disponible en Español Latino.') + '</p>' +
        '<div class="hero-actions">' +
          '<button id="btn-hero-play" class="btn-primary focusable">&#9654; Reproducir</button>' +
          '<button id="btn-hero-details" class="btn-secondary focusable">Más información</button>' +
          '<button id="btn-hero-list" class="btn-secondary focusable">' + (inList ? '&#10003; En Mi Lista' : '+ Mi Lista') + '</button>' +
          '<button id="btn-hero-next" class="btn-secondary focusable">Siguiente &#10095;</button>' +
        '</div>' +
      '</div>' +
      '<div class="hero-dots">' + dotsHtml + '</div>';

    $('btn-hero-play').onclick = function () {
      if (item.mediaType === 'TV') {
        openMediaDetails(item);
      } else {
        launchPlayerForMedia(item, 0, 0, []);
      }
    };
    $('btn-hero-details').onclick = function () { openMediaDetails(item); };
    $('btn-hero-list').onclick = function () {
      var added = window.KinoStore.toggleWatchlist(item);
      $('btn-hero-list').innerHTML = added ? '&#10003; En Mi Lista' : '+ Mi Lista';
      showToast(added ? 'Agregado a Mi Lista' : 'Quitado de Mi Lista');
    };
    $('btn-hero-next').onclick = function () {
      heroIndex = (heroIndex + 1) % list.length;
      paintHeroSlide(container, list);
      window.KinoNav.setFocus($('btn-hero-next'));
    };
  }

  /* ============================================================================
   * Vista 2 & 3: CATÁLOGO PELÍCULAS / SERIES
   * ========================================================================== */
  function renderCatalog(kind) {
    var st = catalogState[kind];
    var scope = kind === 'movies' ? 'MOVIE' : 'TV';
    var pageTitle = kind === 'movies' ? 'Películas' : 'Series';

    viewRoot.innerHTML =
      '<div class="page-header">' +
        '<h1 class="page-title">' + pageTitle + '</h1>' +
        '<div id="cat-sorts" class="filter-bar"></div>' +
        '<div id="cat-genres" class="filter-bar"></div>' +
      '</div>' +
      '<div id="cat-grid" class="catalog-grid"></div>' +
      '<div id="cat-more" class="load-more-wrap"></div>';

    var sortsEl = $('cat-sorts');
    for (var s = 0; s < window.KinoTmdb.SORT_OPTIONS.length; s++) {
      (function (opt) {
        var b = document.createElement('button');
        b.className = 'chip-btn focusable' + (st.sort === opt.id ? ' active' : '');
        b.textContent = opt.label;
        b.onclick = function () {
          st.sort = opt.id;
          st.page = 1;
          st.items = [];
          loadCatalogPage(kind, scope, true);
        };
        sortsEl.appendChild(b);
      })(window.KinoTmdb.SORT_OPTIONS[s]);
    }

    var genresEl = $('cat-genres');
    var allG = document.createElement('button');
    allG.className = 'chip-btn focusable' + (!st.genre ? ' active' : '');
    allG.textContent = 'Todos los géneros';
    allG.onclick = function () {
      st.genre = null;
      st.page = 1;
      st.items = [];
      loadCatalogPage(kind, scope, true);
    };
    genresEl.appendChild(allG);

    var opts = window.KinoTmdb.GENRE_OPTIONS;
    for (var g = 0; g < opts.length; g++) {
      var gOpt = opts[g];
      if (scope === 'MOVIE' && !gOpt.movieGenreId) continue;
      if (scope === 'TV' && !gOpt.tvGenreId) continue;
      (function (opt) {
        var b = document.createElement('button');
        b.className = 'chip-btn focusable' + (st.genre && st.genre.name === opt.name ? ' active' : '');
        b.textContent = opt.name;
        b.onclick = function () {
          st.genre = opt;
          st.page = 1;
          st.items = [];
          loadCatalogPage(kind, scope, true);
        };
        genresEl.appendChild(b);
      })(gOpt);
    }

    if (st.items.length > 0) {
      paintCatalogGrid(kind, scope);
      window.KinoNav.focusFirstIn($('cat-grid'));
    } else {
      loadCatalogPage(kind, scope, true);
    }
  }

  function loadCatalogPage(kind, scope, resetFocus) {
    var st = catalogState[kind];
    var gridEl = $('cat-grid');
    if (st.page === 1) {
      gridEl.innerHTML = '<div class="center-state" style="width:100%"><div class="spinner" style="margin:0 auto 18px auto;"></div><p>Cargando...</p></div>';
    }
    window.KinoTmdb.searchOrDiscover({
      scope: scope,
      genre: st.genre,
      sort: st.sort,
      page: st.page
    }).then(function (list) {
      if (currentTab !== kind || viewStack.length > 0) return;
      st.items = st.page === 1 ? list : st.items.concat(list);
      st.hasMore = list.length >= 12;
      paintCatalogGrid(kind, scope);
      if (resetFocus) {
        // Actualizar estados activos de los chips
        renderCatalogChipsState(kind);
        window.KinoNav.focusFirstIn($('cat-grid'));
      }
    }).catch(function () {
      gridEl.innerHTML = '<div class="center-state" style="width:100%"><h2>Error cargando catálogo</h2></div>';
    });
  }

  function renderCatalogChipsState(kind) {
    var st = catalogState[kind];
    var sortBtns = document.querySelectorAll('#cat-sorts .chip-btn');
    for (var i = 0; i < sortBtns.length; i++) {
      var lbl = sortBtns[i].textContent;
      var active = false;
      for (var s = 0; s < window.KinoTmdb.SORT_OPTIONS.length; s++) {
        if (window.KinoTmdb.SORT_OPTIONS[s].label === lbl && window.KinoTmdb.SORT_OPTIONS[s].id === st.sort) active = true;
      }
      if (active) sortBtns[i].classList.add('active'); else sortBtns[i].classList.remove('active');
    }
    var genreBtns = document.querySelectorAll('#cat-genres .chip-btn');
    for (var j = 0; j < genreBtns.length; j++) {
      var gl = genreBtns[j].textContent;
      var gAct = (!st.genre && gl === 'Todos los géneros') || (st.genre && st.genre.name === gl);
      if (gAct) genreBtns[j].classList.add('active'); else genreBtns[j].classList.remove('active');
    }
  }

  function paintCatalogGrid(kind, scope) {
    var st = catalogState[kind];
    var gridEl = $('cat-grid');
    var moreEl = $('cat-more');
    gridEl.innerHTML = '';
    for (var i = 0; i < st.items.length; i++) {
      gridEl.appendChild(createPosterCard(st.items[i]));
    }
    moreEl.innerHTML = '';
    if (st.hasMore) {
      var btn = document.createElement('button');
      btn.className = 'btn-secondary focusable';
      btn.textContent = 'Cargar más';
      btn.onclick = function () {
        st.page += 1;
        loadCatalogPage(kind, scope, false);
      };
      moreEl.appendChild(btn);
    }
  }

  /* ============================================================================
   * Vista 4: BUSCAR (Con teclado rápido en pantalla + IME Samsung TV)
   * ========================================================================== */
  function renderSearch() {
    viewRoot.innerHTML =
      '<div class="search-layout">' +
        '<h1 class="page-title">Buscar en Español Latino</h1>' +
        '<div class="search-top-row">' +
          '<input id="search-input" class="search-input-box focusable" type="text" placeholder="Escribe una película o serie..." value="' + esc(searchState.query) + '" />' +
          '<button id="btn-do-search" class="btn-primary focusable">Buscar</button>' +
        '</div>' +
        '<div id="search-scopes" class="filter-bar"></div>' +
        '<div id="tv-keyboard" class="tv-keyboard"></div>' +
        '<div id="search-recents" class="filter-bar"></div>' +
        '<div id="search-results" class="catalog-grid" style="padding-left:0;padding-right:0;"></div>' +
      '</div>';

    var inputEl = $('search-input');
    inputEl._onSubmit = function () {
      searchState.query = inputEl.value;
      executeSearch();
    };
    inputEl.oninput = function () {
      searchState.query = inputEl.value;
    };
    $('btn-do-search').onclick = function () {
      searchState.query = inputEl.value;
      executeSearch();
    };

    // Scope pills
    var scopes = [
      { id: 'ALL', label: 'Todo' },
      { id: 'MOVIE', label: 'Películas' },
      { id: 'TV', label: 'Series' }
    ];
    var scopeWrap = $('search-scopes');
    for (var s = 0; s < scopes.length; s++) {
      (function (sc) {
        var b = document.createElement('button');
        b.className = 'chip-btn focusable' + (searchState.scope === sc.id ? ' active' : '');
        b.textContent = sc.label;
        b.onclick = function () {
          searchState.scope = sc.id;
          renderSearch();
          if (searchState.query.trim()) executeSearch();
        };
        scopeWrap.appendChild(b);
      })(scopes[s]);
    }

    // Teclado TV en pantalla
    var kbEl = $('tv-keyboard');
    for (var r = 0; r < KB_ROWS.length; r++) {
      var rowDiv = document.createElement('div');
      rowDiv.className = 'kb-row';
      for (var c = 0; c < KB_ROWS[r].length; c++) {
        (function (key) {
          var kBtn = document.createElement('button');
          var cls = 'kb-key focusable';
          if (key === 'ESPACIO' || key === 'LIMPIAR' || key === '⌫') cls += ' wide';
          if (key === 'BUSCAR') cls += ' accent';
          kBtn.className = cls;
          kBtn.textContent = key;
          kBtn.onclick = function () {
            if (key === '⌫') {
              searchState.query = searchState.query.slice(0, -1);
            } else if (key === 'ESPACIO') {
              searchState.query += ' ';
            } else if (key === 'LIMPIAR') {
              searchState.query = '';
              searchState.items = [];
              searchState.searched = false;
              paintSearchResults();
            } else if (key === 'BUSCAR') {
              executeSearch();
              return;
            } else {
              searchState.query += key.toLowerCase();
            }
            inputEl.value = searchState.query;
          };
          rowDiv.appendChild(kBtn);
        })(KB_ROWS[r][c]);
      }
      kbEl.appendChild(rowDiv);
    }

    // Búsquedas recientes
    paintRecentSearches();
    paintSearchResults();
    window.KinoNav.focusFirstIn(kbEl);
  }

  function paintRecentSearches() {
    var wrap = $('search-recents');
    if (!wrap) return;
    wrap.innerHTML = '';
    var recents = window.KinoStore.getRecentSearches();
    if (!recents.length) return;
    for (var i = 0; i < recents.length; i++) {
      (function (term) {
        var b = document.createElement('button');
        b.className = 'chip-btn focusable';
        b.textContent = '↺ ' + term;
        b.onclick = function () {
          searchState.query = term;
          var inp = $('search-input');
          if (inp) inp.value = term;
          executeSearch();
        };
        wrap.appendChild(b);
      })(recents[i]);
    }
  }

  function executeSearch() {
    var q = String(searchState.query || '').trim();
    if (!q) {
      showToast('Escribe algo para buscar');
      return;
    }
    window.KinoStore.addRecentSearch(q);
    paintRecentSearches();
    searchState.loading = true;
    searchState.searched = true;
    var resEl = $('search-results');
    if (resEl) {
      resEl.innerHTML = '<div class="center-state" style="width:100%"><div class="spinner" style="margin:0 auto 18px auto;"></div><p>Buscando "' + esc(q) + '"...</p></div>';
    }
    window.KinoTmdb.searchOrDiscover({
      query: q,
      scope: searchState.scope,
      page: 1
    }).then(function (list) {
      searchState.loading = false;
      searchState.items = list || [];
      paintSearchResults();
      if (searchState.items.length > 0 && $('search-results')) {
        window.KinoNav.focusFirstIn($('search-results'));
      }
    }).catch(function () {
      searchState.loading = false;
      if (resEl) resEl.innerHTML = '<div class="center-state" style="width:100%"><h2>Error buscando en TMDB</h2></div>';
    });
  }

  function paintSearchResults() {
    var resEl = $('search-results');
    if (!resEl) return;
    resEl.innerHTML = '';
    if (!searchState.searched) return;
    if (!searchState.items.length) {
      resEl.innerHTML = '<div class="center-state" style="width:100%"><h2>Sin resultados para "' + esc(searchState.query) + '"</h2></div>';
      return;
    }
    for (var i = 0; i < searchState.items.length; i++) {
      resEl.appendChild(createPosterCard(searchState.items[i]));
    }
  }

  /* ============================================================================
   * Vista 5: MI LISTA
   * ========================================================================== */
  function renderWatchlist() {
    var list = window.KinoStore.getWatchlist();
    viewRoot.innerHTML =
      '<div class="page-header">' +
        '<h1 class="page-title">Mi Lista</h1>' +
      '</div>' +
      '<div id="wl-grid" class="catalog-grid"></div>';

    var grid = $('wl-grid');
    if (!list.length) {
      grid.innerHTML =
        '<div class="center-state" style="width:100%">' +
          '<h2>Tu lista está vacía</h2>' +
          '<p>Abre cualquier película o serie y presiona "+ Mi Lista" para guardarla aquí.</p>' +
        '</div>';
      return;
    }
    for (var i = 0; i < list.length; i++) {
      var it = list[i];
      grid.appendChild(createPosterCard({
        id: it.tmdbId || it.id,
        mediaType: it.mediaType,
        title: it.title,
        originalTitle: it.originalTitle,
        posterUrl: it.posterUrl,
        backdropUrl: it.backdropUrl,
        year: it.year,
        rating: it.rating,
        formattedRating: it.rating ? Number(it.rating).toFixed(1) : null
      }));
    }
    window.KinoNav.focusFirstIn(grid);
  }

  /* ============================================================================
   * Vista 6: DETALLES DE PELÍCULA / SERIE + TEMPORADAS Y EPISODIOS
   * ========================================================================== */
  function openMediaDetails(item) {
    stopHeroAutoRotate();
    var prevScroll = mainViewport.scrollTop;
    var snapshotTab = currentTab;
    viewStack.push(function () {
      if (snapshotTab === 'home') paintHome();
      else if (snapshotTab === 'movies') renderCatalog('movies');
      else if (snapshotTab === 'series') renderCatalog('series');
      else if (snapshotTab === 'search') renderSearch();
      else if (snapshotTab === 'watchlist') renderWatchlist();
      mainViewport.scrollTop = prevScroll;
    });

    mainViewport.scrollTop = 0;
    viewRoot.innerHTML =
      '<div class="center-state">' +
        '<div class="spinner" style="margin:0 auto 24px auto;"></div>' +
        '<h2>' + esc(item.title) + '</h2>' +
        '<p>Cargando ficha técnica...</p>' +
      '</div>';

    window.KinoTmdb.getMediaDetails(item.id, item.mediaType).then(function (details) {
      paintMediaDetails(details);
    }).catch(function (err) {
      viewRoot.innerHTML =
        '<div class="center-state">' +
          '<h2>Error cargando detalles</h2>' +
          '<p>' + esc(err && err.message ? err.message : 'Intenta nuevamente') + '</p>' +
          '<button id="btn-det-back" class="btn-primary focusable">Volver</button>' +
        '</div>';
      $('btn-det-back').onclick = handleBackPress;
      window.KinoNav.focusFirstIn(viewRoot);
    });
  }

  function paintMediaDetails(details) {
    var item = details.item;
    var prog = window.KinoStore.getProgress(item.id, item.mediaType);
    var inList = window.KinoStore.isInWatchlist(item.id, item.mediaType);
    var selectedSeason = (prog && prog.season > 0) ? prog.season : (details.seasons.length ? details.seasons[0].seasonNumber : 1);
    var currentSeasonEpisodes = [];

    var playLabel = '&#9654; Reproducir en Latino';
    if (prog && prog.positionMs > 10000) {
      if (item.mediaType === 'TV' && prog.season > 0 && prog.episode > 0) {
        playLabel = '&#9654; Continuar T' + prog.season + ' · E' + prog.episode;
      } else {
        playLabel = '&#9654; Continuar viendo';
      }
    } else if (item.mediaType === 'TV') {
      playLabel = '&#9654; Reproducir T1 · E1';
    }

    var pills = [];
    if (item.formattedRating) pills.push('<span class="meta-pill gold">&#9733; ' + esc(item.formattedRating) + '</span>');
    if (item.year) pills.push('<span class="meta-pill">' + esc(item.year) + '</span>');
    if (details.formattedRuntime) pills.push('<span class="meta-pill">' + esc(details.formattedRuntime) + '</span>');
    if (details.status) pills.push('<span class="meta-pill">' + esc(details.status) + '</span>');
    if (item.mediaType === 'TV' && details.numberOfSeasons > 0) {
      pills.push('<span class="meta-pill accent">' + details.numberOfSeasons + ' temporadas</span>');
    }
    pills.push('<span class="meta-pill accent">Audio Español Latino</span>');
    for (var g = 0; g < Math.min(details.genres.length, 4); g++) {
      pills.push('<span class="meta-pill">' + esc(details.genres[g]) + '</span>');
    }

    viewRoot.innerHTML =
      '<section class="details-hero">' +
        (item.backdropUrl ? '<img class="details-backdrop" src="' + esc(item.backdropUrl) + '" alt="" />' : '') +
        '<div class="details-scrim"></div>' +
        '<div class="details-main">' +
          (item.posterUrl ? '<img class="details-poster" src="' + esc(item.posterUrl) + '" alt="" />' : '') +
          '<div class="details-info">' +
            '<h1 class="details-title">' + esc(item.title) + '</h1>' +
            (details.tagline ? '<div class="details-tagline">“' + esc(details.tagline) + '”</div>' : '') +
            '<div class="details-pills">' + pills.join('') + '</div>' +
            '<p class="details-overview">' + esc(item.overview || 'Sin sinopsis disponible en español.') + '</p>' +
            '<div class="details-actions">' +
              '<button id="btn-det-play" class="btn-primary focusable">' + playLabel + '</button>' +
              '<button id="btn-det-servers" class="btn-secondary focusable">&#9889; Elegir servidor</button>' +
              '<button id="btn-det-list" class="btn-secondary focusable">' + (inList ? '&#10003; En Mi Lista' : '+ Mi Lista') + '</button>' +
              '<button id="btn-det-back-top" class="btn-secondary focusable">&#8592; Volver</button>' +
            '</div>' +
          '</div>' +
        '</div>' +
      '</section>' +
      '<div id="det-extra-sections"></div>';

    var extra = $('det-extra-sections');

    function startMainPlayback(chosenCandidate) {
      if (item.mediaType === 'TV') {
        var targetS = (prog && prog.season > 0) ? prog.season : selectedSeason;
        var targetE = (prog && prog.episode > 0) ? prog.episode : 1;
        if (currentSeasonEpisodes.length > 0 && targetS === selectedSeason) {
          launchPlayerForMedia(item, targetS, targetE, currentSeasonEpisodes, chosenCandidate);
        } else {
          window.KinoTmdb.getSeasonEpisodes(item.id, targetS).then(function (eps) {
            launchPlayerForMedia(item, targetS, targetE, eps || [], chosenCandidate);
          }).catch(function () {
            launchPlayerForMedia(item, targetS, targetE, [], chosenCandidate);
          });
        }
      } else {
        launchPlayerForMedia(item, 0, 0, [], chosenCandidate);
      }
    }

    $('btn-det-play').onclick = function () { startMainPlayback(null); };
    $('btn-det-back-top').onclick = handleBackPress;
    $('btn-det-list').onclick = function () {
      var added = window.KinoStore.toggleWatchlist(item);
      $('btn-det-list').innerHTML = added ? '&#10003; En Mi Lista' : '+ Mi Lista';
      showToast(added ? 'Agregado a Mi Lista' : 'Quitado de Mi Lista');
    };

    $('btn-det-servers').onclick = function () {
      var targetS = item.mediaType === 'TV' ? ((prog && prog.season > 0) ? prog.season : selectedSeason) : 0;
      var targetE = item.mediaType === 'TV' ? ((prog && prog.episode > 0) ? prog.episode : 1) : 0;
      showToast('Buscando servidores en Español Latino...');
      servicePostJson('/api/candidates', {
        query: {
          tmdbId: item.id,
          mediaType: item.mediaType,
          titleEs: item.title,
          originalTitle: item.originalTitle || item.title,
          year: item.year || null,
          season: targetS,
          episode: targetE
        },
        providers: window.KinoStore.getProviderFlags(),
        forceRefresh: false
      }).then(function (res) {
        var cands = (res && res.candidates) || [];
        if (!cands.length) {
          showToast('No se encontraron servidores en Español Latino');
          return;
        }
        var modalItems = [];
        for (var i = 0; i < cands.length; i++) {
          (function (c) {
            modalItems.push({
              title: c.displayLabel,
              sub: c.hostLabel + ' · Audio Español Latino',
              badge: c.quality,
              onClick: function () {
                closeModal();
                startMainPlayback(c);
              }
            });
          })(cands[i]);
        }
        openModal('Elegir servidor (' + cands.length + ')', modalItems, function () {
          window.KinoNav.setScope(null);
          window.KinoNav.setFocus($('btn-det-servers'));
        });
      }).catch(function () {
        showToast('Motor local no responde; intenta reproducir directamente');
      });
    };

    // Temporadas & Episodios (para Series)
    if (item.mediaType === 'TV' && details.seasons.length > 0) {
      var epSec = document.createElement('section');
      epSec.className = 'episodes-section';
      epSec.innerHTML =
        '<h2 class="shelf-title" style="margin-bottom:16px;">Temporadas y Episodios</h2>' +
        '<div id="season-tabs" class="season-tabs"></div>' +
        '<div id="episodes-list" class="episodes-list"></div>';
      extra.appendChild(epSec);

      var tabsEl = $('season-tabs');
      var epsEl = $('episodes-list');

      function loadSeason(seasonNum) {
        selectedSeason = seasonNum;
        var tabBtns = tabsEl.querySelectorAll('.chip-btn');
        for (var t = 0; t < tabBtns.length; t++) {
          var sn = parseInt(tabBtns[t].getAttribute('data-season'), 10);
          if (sn === seasonNum) tabBtns[t].classList.add('active');
          else tabBtns[t].classList.remove('active');
        }
        epsEl.innerHTML = '<p style="color:var(--text-muted);font-size:18px;">Cargando episodios...</p>';
        window.KinoTmdb.getSeasonEpisodes(item.id, seasonNum).then(function (eps) {
          currentSeasonEpisodes = eps || [];
          epsEl.innerHTML = '';
          for (var e = 0; e < currentSeasonEpisodes.length; e++) {
            (function (ep) {
              var watched = window.KinoStore.isEpisodeWatched(item.id, ep.seasonNumber, ep.episodeNumber);
              var card = document.createElement('div');
              card.className = 'episode-card focusable';
              card.innerHTML =
                '<div class="episode-still-wrap">' +
                  (ep.stillUrl ? '<img class="episode-still" src="' + esc(ep.stillUrl) + '" alt="" />' : '') +
                  (watched ? '<span class="episode-watched-badge">&#10003; VISTO</span>' : '') +
                '</div>' +
                '<div class="episode-body">' +
                  '<div class="episode-num">EPISODIO ' + ep.episodeNumber + (ep.runtimeMinutes ? (' · ' + ep.runtimeMinutes + ' min') : '') + '</div>' +
                  '<div class="episode-name">' + esc(ep.name) + '</div>' +
                  '<div class="episode-desc">' + esc(ep.overview || 'Sin descripción.') + '</div>' +
                '</div>';
              card.onclick = function () {
                launchPlayerForMedia(item, ep.seasonNumber, ep.episodeNumber, currentSeasonEpisodes, null);
              };
              epsEl.appendChild(card);
            })(currentSeasonEpisodes[e]);
          }
        }).catch(function () {
          epsEl.innerHTML = '<p style="color:var(--text-muted);">Error cargando episodios.</p>';
        });
      }

      for (var s = 0; s < details.seasons.length; s++) {
        (function (sn) {
          var b = document.createElement('button');
          b.className = 'chip-btn focusable' + (sn.seasonNumber === selectedSeason ? ' active' : '');
          b.setAttribute('data-season', String(sn.seasonNumber));
          b.textContent = sn.name;
          b.onclick = function () { loadSeason(sn.seasonNumber); };
          tabsEl.appendChild(b);
        })(details.seasons[s]);
      }
      loadSeason(selectedSeason);
    }

    // Colección / Saga
    if (details.collectionParts && details.collectionParts.length > 1) {
      var colShelf = buildShelf(details.collectionName || 'Saga completa', details.collectionParts.length + ' películas', details.collectionParts, createPosterCard);
      if (colShelf) extra.appendChild(colShelf);
    }

    // Reparto
    if (details.cast && details.cast.length > 0) {
      var castSec = document.createElement('section');
      castSec.className = 'shelf-section';
      castSec.innerHTML = '<div class="shelf-header"><h2 class="shelf-title">Reparto</h2></div><div class="shelf-row"></div>';
      var castRow = castSec.querySelector('.shelf-row');
      for (var c = 0; c < details.cast.length; c++) {
        var cm = details.cast[c];
        var cc = document.createElement('div');
        cc.className = 'cast-card';
        cc.innerHTML =
          (cm.profileUrl ? '<img class="cast-avatar" src="' + esc(cm.profileUrl) + '" alt="" />' : '<div class="cast-avatar"></div>') +
          '<div class="cast-name">' + esc(cm.name) + '</div>' +
          '<div class="cast-role">' + esc(cm.character) + '</div>';
        castRow.appendChild(cc);
      }
      extra.appendChild(castSec);
    }

    // Recomendaciones
    if (details.recommendations && details.recommendations.length > 0) {
      var recShelf = buildShelf('Títulos similares', '', details.recommendations, createPosterCard);
      if (recShelf) extra.appendChild(recShelf);
    }

    window.KinoNav.setFocus($('btn-det-play'));
  }

  function resumeFromProgress(prog) {
    var media = {
      id: prog.tmdbId,
      mediaType: prog.mediaType,
      title: prog.title,
      originalTitle: prog.originalTitle || prog.title,
      posterUrl: prog.posterUrl,
      backdropUrl: prog.backdropUrl,
      year: prog.year
    };
    if (prog.mediaType === 'TV' && prog.season > 0) {
      window.KinoTmdb.getSeasonEpisodes(prog.tmdbId, prog.season).then(function (eps) {
        launchPlayerForMedia(media, prog.season, prog.episode || 1, eps || [], null);
      }).catch(function () {
        launchPlayerForMedia(media, prog.season, prog.episode || 1, [], null);
      });
    } else {
      launchPlayerForMedia(media, 0, 0, [], null);
    }
  }

  function launchPlayerForMedia(media, season, episode, episodes, chosenCandidate) {
    var prevFocus = window.KinoNav.getCurrent();
    window.KinoPlayer.open({
      media: media,
      season: season || 0,
      episode: episode || 0,
      episodes: episodes || [],
      chosenCandidate: chosenCandidate || null,
      onExit: function () {
        if (currentTab === 'home' && viewStack.length === 0 && homeData) {
          paintHome();
        } else if (prevFocus && prevFocus.isConnected) {
          window.KinoNav.setFocus(prevFocus);
        } else {
          window.KinoNav.focusFirstIn(viewRoot);
        }
      }
    });
  }

  /* ============================================================================
   * Vista 7: AJUSTES
   * ========================================================================== */
  function renderSettings() {
    var st = window.KinoStore.getSettings();
    var skipChoices = [60, 85, 90, 120];
    var curKey = window.KinoStore.getEffectiveTmdbKey();
    var keyHint = curKey ? ('Configurada (' + curKey.slice(0, 6) + '••••)') : 'Sin configurar';

    viewRoot.innerHTML =
      '<div class="settings-wrap">' +
        '<h1 class="page-title">Ajustes de Kino TV</h1>' +

        '<div class="settings-card">' +
          '<div class="settings-card-title">Color de acento (Material 3 AMOLED)</div>' +
          '<div id="set-colors" class="color-presets"></div>' +
        '</div>' +

        '<div class="settings-card">' +
          '<div class="settings-card-title">Proveedores en Español Latino</div>' +
          '<div id="set-prov-lamovie" class="settings-row focusable"><div><div class="settings-row-title">LaMovie</div><div class="settings-row-sub">lamovie.org / lamovie.la · Vimeos & VideoApp</div></div><span class="toggle-pill ' + (st.enableLaMovie ? 'on' : '') + '">' + (st.enableLaMovie ? 'ACTIVO' : 'OFF') + '</span></div>' +
          '<div id="set-prov-cinecalidad" class="settings-row focusable"><div><div class="settings-row-title">CineCalidad</div><div class="settings-row-sub">cinecalidad.org · Audio Latino HD</div></div><span class="toggle-pill ' + (st.enableCineCalidad ? 'on' : '') + '">' + (st.enableCineCalidad ? 'ACTIVO' : 'OFF') + '</span></div>' +
          '<div id="set-prov-hackstore" class="settings-row focusable"><div><div class="settings-row-title">Hackstore</div><div class="settings-row-sub">hackstore.is · Espejos Latino adicionales</div></div><span class="toggle-pill ' + (st.enableHackstore ? 'on' : '') + '">' + (st.enableHackstore ? 'ACTIVO' : 'OFF') + '</span></div>' +
          '<div id="set-prov-videoapp" class="settings-row focusable"><div><div class="settings-row-title">Ruta rápida por TMDB ID</div><div class="settings-row-sub">videoapp.zip · Coincidencia exacta por ID</div></div><span class="toggle-pill ' + (st.enableVideoAppFastPath ? 'on' : '') + '">' + (st.enableVideoAppFastPath ? 'ACTIVO' : 'OFF') + '</span></div>' +
        '</div>' +

        '<div class="settings-card">' +
          '<div class="settings-card-title">Reproducción y Catálogo</div>' +
          '<div id="set-skip" class="settings-row focusable"><div><div class="settings-row-title">Salto rápido de intro</div><div class="settings-row-sub">Pulsa OK para cambiar duración</div></div><span class="toggle-pill on">+' + st.skipSeconds + 's</span></div>' +
          '<div id="set-autonext" class="settings-row focusable"><div><div class="settings-row-title">Auto-siguiente episodio</div><div class="settings-row-sub">Cuenta regresiva al terminar un capítulo</div></div><span class="toggle-pill ' + (st.autoPlayNext ? 'on' : '') + '">' + (st.autoPlayNext ? 'ACTIVO' : 'OFF') + '</span></div>' +
          '<div id="set-service" class="settings-row focusable"><div><div class="settings-row-title">Motor local de streaming (127.0.0.1:8787)</div><div class="settings-row-sub">' + (serviceOnline ? ('Conectado · Node ' + serviceNodeVersion) : 'Desconectado — pulsa OK para reiniciar') + '</div></div><span class="toggle-pill ' + (serviceOnline ? 'on' : '') + '">' + (serviceOnline ? 'ONLINE' : 'REINTENTAR') + '</span></div>' +
          '<div id="set-clear-cache" class="settings-row focusable"><div><div class="settings-row-title">Limpiar caché de servidores</div><div class="settings-row-sub">Fuerza a buscar enlaces frescos en todos los sitios</div></div><span class="toggle-pill">LIMPIAR</span></div>' +
          '<div id="set-clear-history" class="settings-row focusable"><div><div class="settings-row-title">Borrar historial de "Continuar viendo"</div><div class="settings-row-sub">TMDB Key: ' + esc(keyHint) + ' · Versión ' + esc((window.KINO_CONFIG && window.KINO_CONFIG.APP_VERSION) || '1.0.0') + '</div></div><span class="toggle-pill">BORRAR</span></div>' +
        '</div>' +
      '</div>';

    var colorsWrap = $('set-colors');
    for (var i = 0; i < window.KinoStore.COLOR_PRESETS.length; i++) {
      (function (preset) {
        var btn = document.createElement('button');
        btn.className = 'color-preset-btn focusable' + (st.colorPreset === preset.id ? ' active' : '');
        btn.innerHTML = '<span class="color-swatch" style="background:' + preset.accent + '"></span>' + esc(preset.name);
        btn.onclick = function () {
          window.KinoStore.updateSettings({ colorPreset: preset.id });
          renderSettings();
          showToast('Tema ' + preset.name + ' aplicado');
        };
        colorsWrap.appendChild(btn);
      })(window.KinoStore.COLOR_PRESETS[i]);
    }

    $('set-prov-lamovie').onclick = function () { window.KinoStore.updateSettings({ enableLaMovie: !st.enableLaMovie }); renderSettings(); };
    $('set-prov-cinecalidad').onclick = function () { window.KinoStore.updateSettings({ enableCineCalidad: !st.enableCineCalidad }); renderSettings(); };
    $('set-prov-hackstore').onclick = function () { window.KinoStore.updateSettings({ enableHackstore: !st.enableHackstore }); renderSettings(); };
    $('set-prov-videoapp').onclick = function () { window.KinoStore.updateSettings({ enableVideoAppFastPath: !st.enableVideoAppFastPath }); renderSettings(); };
    $('set-autonext').onclick = function () { window.KinoStore.updateSettings({ autoPlayNext: !st.autoPlayNext }); renderSettings(); };
    $('set-skip').onclick = function () {
      var idx = skipChoices.indexOf(st.skipSeconds);
      var nextVal = skipChoices[(idx + 1) % skipChoices.length];
      window.KinoStore.updateSettings({ skipSeconds: nextVal });
      renderSettings();
    };
    $('set-service').onclick = function () {
      ensureServiceRunning();
      showToast('Verificando motor local Kino...');
      setTimeout(function () { if (currentTab === 'settings') renderSettings(); }, 1500);
    };
    $('set-clear-cache').onclick = function () {
      servicePostJson('/api/cache/clear', {}).then(function () {
        showToast('Caché de servidores limpiada');
      }).catch(function () {
        showToast('No se pudo contactar al motor local');
      });
    };
    $('set-clear-history').onclick = function () {
      window.KinoStore.clearHistory();
      showToast('Historial borrado');
    };

    window.KinoNav.focusFirstIn(viewRoot);
  }

  /* ============================================================================
   * Arranque de la App
   * ========================================================================== */
  function bootstrap() {
    viewRoot = $('view-root');
    mainViewport = $('main-viewport');
    servicePill = $('service-pill');
    modalBackdrop = $('modal-backdrop');
    modalTitleEl = $('modal-title');
    modalBodyEl = $('modal-body');
    toastEl = $('toast');

    window.KinoNav.init();
    window.KinoNav.setBackHandler(handleBackPress);
    window.KinoPlayer.init({
      openModal: openModal,
      closeModal: closeModal,
      isModalOpen: function () { return modalOpen; }
    });

    var navBtns = document.querySelectorAll('#sidebar-nav .nav-item');
    for (var i = 0; i < navBtns.length; i++) {
      (function (btn) {
        btn.onclick = function () {
          navigateTab(btn.getAttribute('data-nav'));
        };
      })(navBtns[i]);
    }

    ensureServiceRunning();
    navigateTab('home');
  }

  window.addEventListener('DOMContentLoaded', bootstrap, false);
})(window);

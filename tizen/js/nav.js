/* ============================================================================
 * Kino TV — Motor de Navegación Espacial para Control Remoto Samsung Smart TV
 * ========================================================================== */
(function (window) {
  'use strict';

  var KEYS = {
    LEFT: 37,
    UP: 38,
    RIGHT: 39,
    DOWN: 40,
    ENTER: 13,
    BACK: 10009,
    ESC: 27,
    BACKSPACE: 8,
    PLAY: 415,
    PAUSE: 19,
    PLAY_PAUSE: 10252,
    STOP: 413,
    FF: 417,
    RW: 412,
    RED: 403,
    GREEN: 404,
    YELLOW: 405,
    BLUE: 406
  };

  var currentEl = null;
  var scopeRoot = null;
  var customKeyHandler = null;
  var backHandler = null;

  function registerSamsungKeys() {
    if (!window.tizen || !window.tizen.tvinputdevice) return;
    var keyNames = [
      'MediaPlay', 'MediaPause', 'MediaPlayPause', 'MediaStop',
      'MediaFastForward', 'MediaRewind',
      'ColorF0Red', 'ColorF1Green', 'ColorF2Yellow', 'ColorF3Blue'
    ];
    try {
      if (typeof window.tizen.tvinputdevice.registerKeyBatch === 'function') {
        window.tizen.tvinputdevice.registerKeyBatch(keyNames);
      } else {
        for (var i = 0; i < keyNames.length; i++) {
          try { window.tizen.tvinputdevice.registerKey(keyNames[i]); } catch (e) {}
        }
      }
    } catch (e) {}
  }

  function isVisible(el) {
    if (!el || !el.isConnected) return false;
    if (el.disabled) return false;
    var rect = el.getBoundingClientRect();
    return rect.width > 0 && rect.height > 0;
  }

  function getFocusableList() {
    var root = scopeRoot || document.getElementById('app-shell');
    if (!root) return [];
    var nodes = root.querySelectorAll('.focusable');
    var list = [];
    for (var i = 0; i < nodes.length; i++) {
      if (isVisible(nodes[i])) list.push(nodes[i]);
    }
    return list;
  }

  function ensureInView(el) {
    if (!el) return;
    // Scroll horizontal rail smoothly
    var shelf = el.closest ? el.closest('.shelf-row') : null;
    if (shelf) {
      var sRect = shelf.getBoundingClientRect();
      var eRect = el.getBoundingClientRect();
      if (eRect.left < sRect.left + 32) {
        shelf.scrollLeft -= (sRect.left + 48 - eRect.left);
      } else if (eRect.right > sRect.right - 64) {
        shelf.scrollLeft += (eRect.right - sRect.right + 80);
      }
    }

    // Scroll main viewport vertically
    var vp = document.getElementById('main-viewport');
    if (vp && vp.contains(el)) {
      var vRect = vp.getBoundingClientRect();
      var r = el.getBoundingClientRect();
      var topPad = 140;
      var botPad = 140;
      if (r.top < vRect.top + topPad) {
        vp.scrollTop -= (vRect.top + topPad - r.top);
      } else if (r.bottom > vRect.bottom - botPad) {
        vp.scrollTop += (r.bottom - (vRect.bottom - botPad));
      }
    }

    // Scroll modal body if inside modal
    var modalBody = document.getElementById('modal-body');
    if (modalBody && modalBody.contains(el)) {
      var mRect = modalBody.getBoundingClientRect();
      var er = el.getBoundingClientRect();
      if (er.top < mRect.top + 20) modalBody.scrollTop -= (mRect.top + 20 - er.top);
      else if (er.bottom > mRect.bottom - 20) modalBody.scrollTop += (er.bottom - mRect.bottom + 20);
    }
  }

  function setFocus(el) {
    if (currentEl && currentEl !== el) {
      currentEl.classList.remove('focused');
      if (currentEl.tagName === 'INPUT' && document.activeElement === currentEl) {
        try { currentEl.blur(); } catch (e) {}
      }
    }
    currentEl = el || null;
    if (currentEl) {
      currentEl.classList.add('focused');
      ensureInView(currentEl);
    }
  }

  function findNext(dir) {
    var list = getFocusableList();
    if (!list.length) return null;
    if (!currentEl || !isVisible(currentEl) || (scopeRoot && !scopeRoot.contains(currentEl))) {
      return list[0];
    }

    // Atajo cómodo: dentro de una fila horizontal (.shelf-row), Left/Right sigue el orden exacto de la fila
    var curShelf = currentEl.closest ? currentEl.closest('.shelf-row') : null;
    if (curShelf && (dir === 'left' || dir === 'right')) {
      var rowItems = curShelf.querySelectorAll('.focusable');
      var rowVisible = [];
      for (var r = 0; r < rowItems.length; r++) {
        if (isVisible(rowItems[r])) rowVisible.push(rowItems[r]);
      }
      var idx = rowVisible.indexOf(currentEl);
      if (dir === 'right' && idx !== -1 && idx + 1 < rowVisible.length) {
        return rowVisible[idx + 1];
      }
      if (dir === 'left' && idx > 0) {
        return rowVisible[idx - 1];
      }
      // Si estamos en el primer elemento de la fila y pulsamos izquierda, saltar al sidebar activo
      if (dir === 'left' && idx === 0 && !scopeRoot) {
        var activeNav = document.querySelector('#sidebar-nav .nav-item.active') || document.querySelector('#sidebar-nav .nav-item');
        if (activeNav && isVisible(activeNav)) return activeNav;
      }
    }

    // Si estamos en el sidebar y pulsamos derecha, entrar al primer elemento visible del contenido principal
    var sidebar = document.getElementById('sidebar');
    if (dir === 'right' && !scopeRoot && sidebar && sidebar.contains(currentEl)) {
      var vp = document.getElementById('main-viewport');
      if (vp) {
        var vpFocus = vp.querySelectorAll('.focusable');
        var vpRect = vp.getBoundingClientRect();
        var bestEntry = null;
        var bestEntryDist = 1e9;
        var curR = currentEl.getBoundingClientRect();
        var curCy = curR.top + curR.height / 2;
        for (var v = 0; v < vpFocus.length; v++) {
          var cand = vpFocus[v];
          if (!isVisible(cand)) continue;
          var cr = cand.getBoundingClientRect();
          if (cr.bottom < vpRect.top || cr.top > vpRect.bottom) continue;
          var d = Math.abs((cr.top + cr.height / 2) - curCy) + cr.left * 0.4;
          if (d < bestEntryDist) {
            bestEntryDist = d;
            bestEntry = cand;
          }
        }
        if (bestEntry) return bestEntry;
        for (var v2 = 0; v2 < vpFocus.length; v2++) {
          if (isVisible(vpFocus[v2])) return vpFocus[v2];
        }
      }
    }

    var rect = currentEl.getBoundingClientRect();
    var cx = rect.left + rect.width / 2;
    var cy = rect.top + rect.height / 2;
    var best = null;
    var bestScore = Infinity;

    for (var i = 0; i < list.length; i++) {
      var el = list[i];
      if (el === currentEl) continue;
      // Si estamos en el sidebar, Up/Down se queda dentro del sidebar
      if (!scopeRoot && sidebar && sidebar.contains(currentEl) && (dir === 'up' || dir === 'down')) {
        if (!sidebar.contains(el)) continue;
      }

      var b = el.getBoundingClientRect();
      var bx = b.left + b.width / 2;
      var by = b.top + b.height / 2;
      var dx = bx - cx;
      var dy = by - cy;

      if (dir === 'left' && dx >= -4) continue;
      if (dir === 'right' && dx <= 4) continue;
      if (dir === 'up' && dy >= -4) continue;
      if (dir === 'down' && dy <= 4) continue;

      var primary = (dir === 'left' || dir === 'right') ? Math.abs(dx) : Math.abs(dy);
      var secondary = (dir === 'left' || dir === 'right') ? Math.abs(dy) : Math.abs(dx);

      // Penalizar elementos fuera del eje principal para navegación predecible en cuadrículas
      var penalty = secondary * 2.6;
      // Si hay solapamiento en el eje perpendicular, bonificar mucho
      var overlap = (dir === 'left' || dir === 'right')
        ? (Math.min(rect.bottom, b.bottom) - Math.max(rect.top, b.top))
        : (Math.min(rect.right, b.right) - Math.max(rect.left, b.left));
      if (overlap > 0) penalty = secondary * 0.65;

      var score = primary + penalty;
      if (score < bestScore) {
        bestScore = score;
        best = el;
      }
    }
    return best;
  }

  function handleKeyDown(e) {
    var code = e.keyCode || e.which;

    // Permitir escritura libre cuando el usuario abrió el teclado IME en un <input>
    if (document.activeElement && document.activeElement.tagName === 'INPUT') {
      if (code === KEYS.ENTER) {
        e.preventDefault();
        document.activeElement.blur();
        if (typeof document.activeElement._onSubmit === 'function') {
          document.activeElement._onSubmit();
        }
        return;
      }
      if (code === KEYS.BACK || code === KEYS.ESC) {
        e.preventDefault();
        document.activeElement.blur();
        return;
      }
      if (code === KEYS.DOWN || code === KEYS.UP) {
        document.activeElement.blur();
      } else {
        return;
      }
    }

    if (customKeyHandler) {
      var consumed = customKeyHandler(code, e);
      if (consumed) {
        e.preventDefault();
        return;
      }
    }

    if (code === KEYS.LEFT) {
      e.preventDefault();
      var nl = findNext('left');
      if (nl) setFocus(nl);
    } else if (code === KEYS.RIGHT) {
      e.preventDefault();
      var nr = findNext('right');
      if (nr) setFocus(nr);
    } else if (code === KEYS.UP) {
      e.preventDefault();
      var nu = findNext('up');
      if (nu) setFocus(nu);
    } else if (code === KEYS.DOWN) {
      e.preventDefault();
      var nd = findNext('down');
      if (nd) setFocus(nd);
    } else if (code === KEYS.ENTER) {
      e.preventDefault();
      if (currentEl) {
        if (currentEl.tagName === 'INPUT') {
          currentEl.focus();
        } else {
          currentEl.click();
        }
      }
    } else if (code === KEYS.BACK || code === KEYS.ESC || code === KEYS.BACKSPACE) {
      e.preventDefault();
      if (backHandler) backHandler();
    }
  }

  window.addEventListener('keydown', handleKeyDown, false);
  // Soporte opcional de puntero / ratón para pruebas rápidas
  window.addEventListener('mouseover', function (e) {
    var target = e.target && e.target.closest ? e.target.closest('.focusable') : null;
    if (target && isVisible(target) && (!scopeRoot || scopeRoot.contains(target))) {
      setFocus(target);
    }
  }, false);

  window.KinoNav = {
    KEYS: KEYS,
    init: registerSamsungKeys,
    setFocus: setFocus,
    getCurrent: function () { return currentEl; },
    setScope: function (rootEl) { scopeRoot = rootEl || null; },
    setCustomKeyHandler: function (fn) { customKeyHandler = fn || null; },
    setBackHandler: function (fn) { backHandler = fn || null; },
    focusFirstIn: function (container) {
      if (!container) return;
      var nodes = container.querySelectorAll('.focusable');
      for (var i = 0; i < nodes.length; i++) {
        if (isVisible(nodes[i])) {
          setFocus(nodes[i]);
          return nodes[i];
        }
      }
      return null;
    }
  };
})(window);

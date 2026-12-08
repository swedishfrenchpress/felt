// The Tulip theme on the website: the tulip at the bottom left of the screen
// turns it on and off. On, the page is the hero alone in the app's Tulip look,
// over archive film of a tulip field. The film is fetched the first time the
// tulip is reached for.
//
// The prototype holds four versions of the change, read from data-variant on
// the root (grow-tuned, grow, dissolve, print). Only one would ship.
(function () {
  var root = document.documentElement;
  var btn = document.getElementById("tulip-toggle");
  var film = document.getElementById("tulip-film");
  if (!btn || !film) return;
  var video = film.querySelector("video");
  var canvas = film.querySelector("canvas");
  var still = window.matchMedia("(prefers-reduced-motion: reduce)");
  var BUD = "M18 14C17 33 23 44 32 44C41 44 47 33 46 14L39.5 21L32 8L24.5 21Z";
  var PETAL = "#e0568b", INK = "#f5f5f7";
  var EASE = "cubic-bezier(0.23, 1, 0.32, 1)";
  var on = false, busy = false;
  var savedY = 0;      // where the page was scrolled when the theme came on
  var flight = null;   // the view transition in the air, if any
  // How long the circle takes to open and to close. Leaving is the quicker.
  var IRIS = { "grow": { open: 1000, close: 820 }, "grow-tuned": { open: 900, close: 520 } };
  var themeColor = document.querySelector('meta[name="theme-color"]');
  var themeColorOff = themeColor ? themeColor.getAttribute("content") : "";

  function variant() { return root.dataset.variant || "dissolve"; }

  // ── The icon's tulip face: the nine by nine grid as buds, the f in pink.
  (function () {
    var sprite = document.querySelector("svg.sprite");
    if (!sprite) return;
    var NS = "http://www.w3.org/2000/svg";
    var sym = document.createElementNS(NS, "symbol");
    sym.id = "felt-icon-tulip";
    sym.setAttribute("viewBox", "0 0 1024 1024");
    var s = '<rect width="1024" height="1024" fill="#000"/><g fill="#fff" fill-opacity=".16">';
    for (var r = 0; r < 9; r++) for (var c = 0; c < 9; c++) {
      s += '<path d="' + BUD + '" transform="translate(' + (106.4 + 86 * c) + " " + (117.9 + 86 * r) + ') scale(1.925)"/>';
    }
    s += '</g><g fill="' + PETAL + '"><rect x="386.4" y="214.4" width="79.1" height="595.1" rx="22.2"/><rect x="386.4" y="214.4" width="337.1" height="79.1" rx="22.2"/><rect x="644.4" y="214.4" width="79.1" height="165.1" rx="22.2"/><rect x="300.4" y="386.4" width="251.1" height="79.1" rx="22.2"/></g>';
    sym.innerHTML = s;
    sprite.appendChild(sym);
    [].forEach.call(document.querySelectorAll("svg.icon"), function (svg) {
      var use = document.createElementNS(NS, "use");
      use.setAttribute("href", "#felt-icon-tulip");
      use.setAttribute("class", "tulip-face");
      svg.appendChild(use);
    });
  })();

  // ── The film
  var warmed = false;
  function warm() {
    if (warmed) return;
    warmed = true;
    video.preload = "auto";
    video.load();
  }
  ["pointerenter", "touchstart", "focus"].forEach(function (e) { btn.addEventListener(e, warm, { passive: true }); });

  function play() {
    warm();
    if (still.matches) return;
    var p = video.play();
    if (p && p.catch) p.catch(function () {});
  }

  // ── Print: the film as a two-ink halftone, white with a trace of pink on
  // black, slightly out of register (the app's Riso print, at page size).
  var print = (function () {
    var ctx = canvas.getContext("2d");
    var sample = document.createElement("canvas");
    var SW = 168, SH = 126, ZOOM = 1.6;
    sample.width = SW; sample.height = SH;
    var sctx = sample.getContext("2d", { willReadFrequently: true });
    var poster = new Image();
    var running = false, raf = 0, last = 0, w = 0, h = 0;

    function size() {
      var dpr = Math.min(window.devicePixelRatio || 1, 2);
      w = canvas.clientWidth; h = canvas.clientHeight;
      if (canvas.width !== Math.round(w * dpr)) canvas.width = Math.round(w * dpr);
      if (canvas.height !== Math.round(h * dpr)) canvas.height = Math.round(h * dpr);
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    }

    function draw() {
      size();
      if (!w || !h) return;
      var src = video.readyState >= 2 ? video : (poster.complete && poster.naturalWidth ? poster : null);
      ctx.clearRect(0, 0, w, h);
      if (!src) return;
      var sw = src.videoWidth || src.naturalWidth, sh = src.videoHeight || src.naturalHeight;
      // Cover the page with a part of the frame, close enough that each bloom
      // is many dots wide: the flowers in its lower right.
      var va = w / h, fa = sw / sh, cw = sw, ch = sh;
      if (va > fa) ch = sw / va; else cw = sh * va;
      cw /= ZOOM; ch /= ZOOM;
      sctx.drawImage(src, (sw - cw) * 0.66, (sh - ch) * 0.74, cw, ch, 0, 0, SW, SH);
      var d = sctx.getImageData(0, 0, SW, SH).data;

      var p = Math.max(7, Math.min(11, w / 130));
      var diag = Math.sqrt(w * w + h * h), n = Math.ceil(diag / p / 2) + 1;
      // The print is quieter behind the words and full toward the page's edges.
      var cx = w / 2, cy = h * 0.46, rx = Math.min(w * 0.45, 580), ry = h * 0.4;
      function ink(angle, ox, oy, color, alpha, value, gain) {
        var co = Math.cos(angle), si = Math.sin(angle);
        ctx.beginPath();
        for (var i = -n; i <= n; i++) for (var j = -n; j <= n; j++) {
          var x = w / 2 + (i * co - j * si) * p + ox, y = h / 2 + (i * si + j * co) * p + oy;
          if (x < -p || y < -p || x > w + p || y > h + p) continue;
          var u = Math.min(SW - 1, Math.max(0, (x / w * SW) | 0)), v = Math.min(SH - 1, Math.max(0, (y / h * SH) | 0));
          var k = (v * SW + u) * 4;
          var val = value(d[k], d[k + 1], d[k + 2]);
          if (val <= 0.015) continue;
          var ex = (x - cx) / rx, ey = (y - cy) / ry, e = Math.sqrt(ex * ex + ey * ey);
          var t = Math.min(1, Math.max(0, (e - 0.7) / 0.75));
          var top = Math.min(1, Math.max(0, (y - 26) / 110)); // nothing behind the notice's line
          var m = (0.32 + 0.68 * t * t * (3 - 2 * t)) * top * top * (3 - 2 * top);
          var rad = gain * p * Math.sqrt(Math.min(1, val)) * m;
          if (rad < 0.9) continue; // no specks: a dot is there or it is not
          ctx.moveTo(x + rad, y);
          ctx.arc(x, y, rad, 0, 6.2832);
        }
        ctx.globalAlpha = alpha;
        ctx.fillStyle = color;
        ctx.fill();
      }
      // Pink where the film is pink (the blooms), white by its brightness.
      // Both inks are thin, so the page's words stay the brightest thing on it.
      ink(1.309, 2, 1.4, PETAL, 0.62, function (r, g) { return (r - g - 10) / 64; }, 0.56);
      ink(0.262, 0, 0, INK, 0.42, function (r, g, b) {
        var l = ((0.299 * r + 0.587 * g + 0.114 * b) / 255 - 0.13) / 0.5;
        return l > 0 ? l * Math.sqrt(l) : 0;
      }, 0.6);
      ctx.globalAlpha = 1;
    }

    function tick(now) {
      if (!running) return;
      raf = requestAnimationFrame(tick);
      if (now - last < 66) return; // the film runs at half speed: 15 prints a second is all it has
      last = now;
      draw();
    }

    return {
      start: function () {
        if (!poster.src) { poster.onload = draw; poster.src = video.getAttribute("poster"); }
        draw();
        if (running || still.matches) return;
        running = true;
        raf = requestAnimationFrame(tick);
      },
      stop: function () { running = false; cancelAnimationFrame(raf); },
      draw: draw
    };
  })();
  video.addEventListener("loadeddata", function () { if (on && variant() === "print") print.draw(); });
  window.addEventListener("resize", function () { if (on && variant() === "print") print.draw(); });

  function syncFilm() {
    if (on && variant() === "print") print.start(); else print.stop();
  }

  // ── The state itself: what is on the page, and where it is scrolled.
  function apply(next) {
    if (next) savedY = window.scrollY;
    on = next;
    root.classList.toggle("tulip", on);
    btn.setAttribute("aria-pressed", String(on));
    // On, the hero is the whole page. Off, the page is back where it was left.
    window.scrollTo({ top: on ? 0 : savedY, behavior: "instant" });
    window.dispatchEvent(new Event("scroll"));
    if (on) play(); else video.pause();
    syncFilm();
    // The browser's own bar follows the top of the page: white for the notice's band, black without it.
    if (themeColor) themeColor.setAttribute("content", on ? "#000000" : themeColorOff);
    try { history.replaceState(null, "", on ? "#tulip" : location.pathname + location.search); } catch (e) {}
  }

  // Grow and Dissolve: one view transition, with the tulip as its own layer
  // over it. `plain` is the short fade (Reduce Motion, or asked for from the
  // keyboard). `from` is the radius to start at when a change is turned back.
  function viaViewTransition(next, plain, from) {
    var kind = still.matches || plain ? "fade" : next ? "in" : "out";
    var r = btn.getBoundingClientRect(), x = r.left + r.width / 2, y = r.top + r.height / 2;
    var far = Math.max(x, window.innerWidth - x), tall = Math.max(y, window.innerHeight - y);
    var reach = Math.sqrt(far * far + tall * tall), feather = Math.max(90, reach * 0.16), max = reach + feather;
    root.style.setProperty("--iris-x", x + "px");
    root.style.setProperty("--iris-y", y + "px");
    root.style.setProperty("--iris-feather", feather + "px");
    root.style.setProperty("--iris-max", max + "px");
    var times = IRIS[variant()];
    if (times) {
      // Turned back part way, it has less far to go, so it takes less time.
      var share = from == null ? 1 : next ? (max - from) / max : from / max;
      root.style.setProperty("--iris-ms", Math.round((next ? times.open : times.close) * Math.max(0.5, share)) + "ms");
    }
    if (from == null) root.style.removeProperty("--iris-from"); else root.style.setProperty("--iris-from", from + "px");
    root.dataset.vt = kind;
    var mine = flight = { next: next, kind: kind, vt: document.startViewTransition(function () { apply(next); }) };
    mine.vt.finished.then(land, land);
    mine.vt.ready.catch(function () {}); // turned back or skipped: nothing to report
    function land() {
      if (flight !== mine) return; // another change has taken over
      flight = null;
      busy = false;
      delete root.dataset.vt;
    }
  }

  // Turn the change in the air back, from where the circle has got to.
  function turnBack(plain) {
    var f = flight, at = null;
    if (f.kind !== "fade" && IRIS[variant()]) {
      at = parseFloat(getComputedStyle(root, f.next ? "::view-transition-new(root)" : "::view-transition-old(root)").getPropertyValue("--iris"));
      if (!isFinite(at)) at = null;
    }
    f.vt.skipTransition();
    btn.setAttribute("aria-pressed", String(!f.next));
    viaViewTransition(!f.next, plain, at);
  }

  // Print: the vault's cells pass over the page from the tulip, turn to buds
  // (or back to cells), and leave the other page behind them.
  function viaCells(next, done) {
    var c = document.createElement("canvas");
    c.className = "tulip-wipe";
    document.body.appendChild(c);
    var dpr = Math.min(window.devicePixelRatio || 1, 2), w = window.innerWidth, h = window.innerHeight;
    c.width = Math.round(w * dpr); c.height = Math.round(h * dpr);
    var ctx = c.getContext("2d");
    ctx.scale(dpr, dpr);
    var pitch = Math.max(30, Math.min(52, w / 26));
    var cols = Math.ceil(w / pitch), rows = Math.ceil(h / pitch);
    var offX = (w - cols * pitch) / 2, offY = h - rows * pitch;
    var spot = btn.getBoundingClientRect(), o = { x: spot.left + spot.width / 2, y: spot.top + spot.height / 2 }, cells = [], far = 0;
    for (var r = 0; r < rows; r++) for (var q = 0; q < cols; q++) {
      var x = offX + (q + 0.5) * pitch, y = offY + (r + 0.5) * pitch;
      var dist = Math.sqrt((x - o.x) * (x - o.x) + (y - o.y) * (y - o.y));
      far = Math.max(far, dist);
      cells.push({ x: x, y: y, d: dist });
    }
    var SPREAD = 300, GROW = 220, HOLD = 150, TURN = 200, LEAVE = 260;
    var covered = SPREAD + GROW, leaving = covered + HOLD, total = leaving + SPREAD + LEAVE;
    var bud = new Path2D(BUD), side = pitch * 0.62, swapped = false, t0 = performance.now();
    function out(t) { t = Math.min(1, Math.max(0, t)); return 1 - Math.pow(1 - t, 3); }

    function square(x, y, s) {
      var k = side * s, rad = k * 0.28;
      ctx.beginPath();
      ctx.roundRect(x - k / 2, y - k / 2, k, k, rad);
      ctx.fill();
    }
    function flower(x, y, s) {
      var k = side * 1.3 / 36 * s;
      ctx.save();
      ctx.translate(x - 32 * k, y - 26 * k);
      ctx.scale(k, k);
      ctx.fill(bud);
      ctx.restore();
    }

    function frame(now) {
      var t = now - t0;
      if (!swapped && t >= covered) { swapped = true; swap(); }
      ctx.clearRect(0, 0, w, h);
      for (var i = 0; i < cells.length; i++) {
        var cell = cells[i], lag = cell.d / far * SPREAD;
        var a = out((t - lag) / GROW);                       // arriving
        var z = out((t - leaving - lag) / LEAVE);            // leaving
        var show = a * (1 - z);
        if (show <= 0.002) continue;
        var turn = out((t - covered + 60 - lag * 0.4) / TURN); // one drawing giving way to the other
        var budness = next ? turn : 1 - turn;
        ctx.globalAlpha = show;
        ctx.fillStyle = "#000";
        ctx.fillRect(cell.x - pitch / 2 - 0.5, cell.y - pitch / 2 - 0.5, pitch + 1, pitch + 1);
        var s = 0.6 + 0.4 * show;
        if (budness < 1) { ctx.globalAlpha = show * 0.22 * (1 - budness); ctx.fillStyle = INK; square(cell.x, cell.y, s); }
        if (budness > 0) { ctx.globalAlpha = show * 0.5 * budness; ctx.fillStyle = PETAL; flower(cell.x, cell.y, s); }
      }
      ctx.globalAlpha = 1;
      if (t < total) requestAnimationFrame(frame); else { c.remove(); done(); }
    }

    function swap() { apply(next); }
    requestAnimationFrame(frame);
  }

  // No view transitions here: fade the page out, change it, fade it in.
  function viaFade(next, done) {
    var body = document.body;
    if (!body.animate) { apply(next); done(); return; }
    body.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 160, easing: EASE }).onfinish = function () {
      apply(next);
      body.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 320, easing: EASE }).onfinish = done;
    };
  }

  // One tap on the tulip, or its key. `plain` asks for the short fade.
  function toggle(plain) {
    if (flight) { turnBack(plain); return; }
    if (busy) return; // Print's cells cannot be turned back
    go(!on, plain);
  }

  function go(next, plain) {
    busy = true;
    // The tulip answers at once, whatever the page does next.
    btn.setAttribute("aria-pressed", String(next));
    if (next) {
      warm();
      root.classList.add("tulip-arriving");
      setTimeout(function () { root.classList.remove("tulip-arriving"); }, 2400);
    }
    var done = function () { busy = false; };
    if (variant() === "print" && !plain && !still.matches) viaCells(next, done);
    else if (document.startViewTransition) viaViewTransition(next, plain, null);
    else viaFade(next, done);
  }

  // A click with no pointer behind it (detail 0) came from the keyboard, like
  // Escape: the page's other controls treat it the same way.
  btn.addEventListener("click", function (e) { toggle(e.detail === 0); });
  // While the page is changing, the browser hands every tap to the root. One
  // that lands where the tulip is still counts, so the change can be turned back.
  document.addEventListener("click", function (e) {
    if (!flight || e.target !== root) return;
    var r = btn.getBoundingClientRect();
    if (e.clientX >= r.left && e.clientX <= r.right && e.clientY >= r.top && e.clientY <= r.bottom) toggle(false);
  });
  document.addEventListener("keydown", function (e) {
    if (e.key !== "Escape") return;
    if (flight ? flight.next : on && !busy) { toggle(true); btn.focus({ preventScroll: true }); }
  });

  // A link to #tulip opens the page in the theme.
  if (location.hash === "#tulip") apply(true);

  // For the prototype's picker only.
  window.feltTulip = {
    isOn: function () { return on; },
    isBusy: function () { return busy; },
    set: function (next, animate) {
      if (busy || next === on) return;
      if (animate) go(next, false); else apply(next);
    },
    refresh: syncFilm
  };
})();

// The Tulip theme. A tulip fixed in the bottom left corner of the screen
// turns the whole site into the app's Tulip look and back. Every page stays
// as it is; its pictures change. The cells they are drawn in become buds, a
// cell that lights as found opens into a pink bloom, a connector that lights
// is a stem's green, and on the home page archive film of a tulip field lies
// under the title. Switching themes runs as live CSS transitions across the
// notice band, icon, asterisk, slot dots and film so every surface stays
// interruptible while videos keep playing. Keyboard toggling switches
// immediately, and Reduce Motion keeps a quiet opacity fade with the film on
// its still. The choice is kept for the next page and the next visit, and a
// link to #tulip opens a page in the theme.
//
// This script runs before the pages' own drawings, which make their SVG cells
// with window.feltCell so the theme can reshape them.
(function () {
  var root = document.documentElement;
  var NS = "http://www.w3.org/2000/svg";
  // Each page's head sets the class before first paint, from the saved
  // choice or #tulip, so the page never shows the other look first.
  var on = root.classList.contains("tulip");

  // ── felt's cells in SVG. Off, a rounded square. On, the app's tulip shapes
  // on their 64 point square: a bud 1.2 times the cell's height, and, for a
  // cell lit as found (class "go"), a bloom's three petals, a little smaller
  // so its neighbours stay apart. As in the app's Tulip.cell and bloomCell,
  // but for the bud's height: the app's is 1.3, where its cells have wider
  // gaps. At 1.2 a bud's tip stays clear of the bud above it on tighter grids.
  // All three petals run the same way round, so where they overlap they
  // fill, rather than cancel into a hole, and a small wedge fills the notch
  // where the side petals meet under the middle one.
  var BUD = [["M", 18, 14], ["C", 17, 33, 23, 44, 32, 44], ["C", 41, 44, 47, 33, 46, 14], ["L", 39.5, 21], ["L", 32, 8], ["L", 24.5, 21], ["Z"]];
  var BLOOM = [
    ["M", 32, 46], ["C", 20, 46, 12, 36, 11, 16], ["C", 20, 20, 28, 30, 32, 46], ["Z"],
    ["M", 32, 46], ["C", 36, 30, 44, 20, 53, 16], ["C", 52, 36, 44, 46, 32, 46], ["Z"],
    ["M", 24, 44], ["C", 22, 30, 26, 16, 32, 7], ["C", 38, 16, 42, 30, 40, 44], ["Z"],
    ["M", 28, 44], ["L", 36, 44], ["L", 32, 46.5], ["Z"]
  ];
  function r2(v) { return Math.round(v * 100) / 100; }
  function trace(cmds, s, tx, ty) {
    return cmds.map(function (c) {
      var out = c[0];
      for (var i = 1; i < c.length; i++) out += (i > 1 ? " " : "") + r2((i % 2 ? tx : ty) + c[i] * s);
      return out;
    }).join("");
  }
  function square(x, y, w, r) {
    var a = " A" + r2(r) + " " + r2(r) + " 0 0 1 ";
    return "M" + r2(x + r) + " " + r2(y) + "H" + r2(x + w - r) + a + r2(x + w) + " " + r2(y + r) +
      "V" + r2(y + w - r) + a + r2(x + w - r) + " " + r2(y + w) + "H" + r2(x + r) + a + r2(x) + " " + r2(y + w - r) +
      "V" + r2(y + r) + a + r2(x + r) + " " + r2(y) + "Z";
  }
  var cells = [];
  function shape(el) {
    var g = el._cell, d;
    if (!g) return;
    var cx = g[0] + g[2] / 2, cy = g[1] + g[2] / 2, s;
    if (!on) d = square(g[0], g[1], g[2], g[3]);
    else if (el.classList.contains("go")) { s = g[2] * 1.05 / 36; d = trace(BLOOM, s, cx - 32 * s, cy - 26.5 * s); }
    else { s = g[2] * 1.2 / 36; d = trace(BUD, s, cx - 32 * s, cy - 26 * s); }
    if (el._d !== d) { el._d = d; el.setAttribute("d", d); }
  }
  function cell(x, y, w, r, cls) {
    var p = document.createElementNS(NS, "path");
    p._cell = [x, y, w, r];
    p.setAttribute("class", cls || "");
    cells.push(p);
    shape(p);
    return p;
  }
  // One cell at x, y (its top left corner), w wide, corners of radius r.
  window.feltCell = function (svg, x, y, w, r, cls) { var p = cell(x, y, w, r, cls); svg.appendChild(p); return p; };
  // In the theme a cell opens into a bloom when it lights, so its shape
  // follows its class. Off, the shape never changes, and nothing watches.
  var watch = window.MutationObserver && new MutationObserver(function (list) {
    for (var i = 0; i < list.length; i++) if (list[i].target._cell) shape(list[i].target);
  });
  function follow() {
    if (!watch) return;
    if (on) watch.observe(document.body || root, { attributes: true, attributeFilter: ["class"], subtree: true });
    else watch.disconnect();
  }

  var btn = document.getElementById("tulip-toggle");
  // The film is on the home page only.
  var film = document.getElementById("tulip-film");
  var video = film && film.querySelector("video");
  if (!btn) return;
  var still = window.matchMedia("(prefers-reduced-motion: reduce)");
  var themeColor = document.querySelector('meta[name="theme-color"]');
  // The page's own colour, kept aside by the head when the page opened in the theme.
  var themeColorOff = themeColor ? themeColor.getAttribute("data-off") || themeColor.getAttribute("content") : "";

  // The icon's tulip face: its nine by nine grid as buds, its f in pink.
  function face() {
    var sprite = document.querySelector("svg.sprite");
    if (!sprite) return;
    var sym = document.createElementNS(NS, "symbol");
    sym.id = "felt-icon-tulip";
    sym.setAttribute("viewBox", "0 0 1024 1024");
    var s = '<rect width="1024" height="1024" fill="#000"/><g fill="#fff" fill-opacity=".16">';
    for (var r = 0; r < 9; r++) for (var c = 0; c < 9; c++) {
      s += '<path d="M18 14C17 33 23 44 32 44C41 44 47 33 46 14L39.5 21L32 8L24.5 21Z" transform="translate(' + (106.4 + 86 * c) + " " + (117.9 + 86 * r) + ') scale(1.925)"/>';
    }
    s += '</g><g fill="#e0568b"><rect x="386.4" y="214.4" width="79.1" height="595.1" rx="22.2"/><rect x="386.4" y="214.4" width="337.1" height="79.1" rx="22.2"/><rect x="644.4" y="214.4" width="79.1" height="165.1" rx="22.2"/><rect x="300.4" y="386.4" width="251.1" height="79.1" rx="22.2"/></g>';
    sym.innerHTML = s;
    sprite.appendChild(sym);
    [].forEach.call(document.querySelectorAll("svg.icon"), function (svg) {
      var use = document.createElementNS(NS, "use");
      use.setAttribute("href", "#felt-icon-tulip");
      use.setAttribute("class", "tulip-face");
      svg.appendChild(use);
    });
  }

  // Nothing of the theme's film or icon is fetched or drawn until the tulip
  // is reached for, or the theme is already on: then the icon's face and the
  // film's still, and, once a pointer is on the tulip, the film itself.
  var warmed = false, fetching = false;
  function warm(withFilm) {
    if (!warmed) {
      warmed = true;
      face();
      if (!video) return;
      var seen = function () { film.classList.add("ready"); };
      var poster = new Image();
      poster.onload = seen;
      poster.src = video.dataset.poster;
      video.poster = video.dataset.poster;
      video.addEventListener("loadeddata", seen);
    }
    if (video && withFilm && !fetching && !still.matches) {
      fetching = true;
      video.preload = "auto";
      video.load();
    }
  }
  ["pointerenter", "touchstart"].forEach(function (e) { btn.addEventListener(e, function () { warm(true); }, { passive: true }); });
  btn.addEventListener("focus", function () { warm(false); });

  var pauseTimer = 0;
  function cancelPause() {
    if (pauseTimer) { clearTimeout(pauseTimer); pauseTimer = 0; }
  }
  function stopFilm(immediate) {
    cancelPause();
    if (!video) return;
    if (immediate || still.matches) { video.pause(); return; }
    pauseTimer = setTimeout(function () {
      pauseTimer = 0;
      if (!on) video.pause();
    }, 300);
  }
  if (film && video) {
    film.addEventListener("transitionend", function (e) {
      if (e.target === film && e.propertyName === "opacity" && !on) {
        cancelPause();
        video.pause();
      }
    });
  }

  function play() {
    cancelPause();
    warm(true);
    if (!video || still.matches) return; // the still stands in for the film
    var p = video.play();
    if (p && p.catch) p.catch(function () {});
  }

  // Everything that follows the theme, apart from the class itself.
  function settle(immediate) {
    btn.setAttribute("aria-pressed", String(on));
    cells.forEach(shape);
    follow();
    if (on) play(); else stopFilm(immediate);
    // The browser's own bar follows the top of the page: white for the default notice band, tulip pink in the Tulip theme.
    if (themeColor) themeColor.setAttribute("content", on ? "#e0568b" : themeColorOff);
    // Drawings outside SVG (the felt mark's canvas) repaint on this.
    document.dispatchEvent(new Event("felttheme"));
  }

  // The state itself.
  function apply(next, instant) {
    if (instant) root.classList.add("tulip-instant");
    on = next;
    root.classList.toggle("tulip", on);
    settle(instant);
    if (instant) {
      void root.offsetWidth;
      root.classList.remove("tulip-instant");
    }
    try { localStorage.setItem("felt-theme", on ? "tulip" : "blocks"); } catch (e) {}
    if (!on && location.hash === "#tulip") {
      try { history.replaceState(null, "", location.pathname + location.search); } catch (e) {}
    }
  }

  // One tap on the tulip, or its key. Keyboard switches immediately with no animation.
  function toggle(instant) {
    var next = !on;
    if (next) warm(true);
    apply(next, instant);
  }

  // A click with no pointer behind it (detail 0) came from the keyboard: switch at once.
  btn.addEventListener("click", function (e) { toggle(e.detail === 0); });

  // A page that opens in the theme shows the tulip already in bloom, without
  // playing its opening.
  if (on) {
    try { localStorage.setItem("felt-theme", "tulip"); } catch (e) {}
    btn.classList.add("instant");
    settle(true);
    requestAnimationFrame(function () { requestAnimationFrame(function () { btn.classList.remove("instant"); }); });
  }
})();

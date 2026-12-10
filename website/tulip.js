// The Tulip theme. A tulip fixed in the bottom left corner of the screen
// turns the whole site into the app's Tulip look and back. Every page stays
// as it is; its pictures change. The cells they are drawn in become buds, a
// cell that lights as found opens into a pink bloom, a connector that lights
// is a stem's green, and on the home page archive film of a tulip field lies
// under the title. The other look opens out of the tulip in a soft circle and closes
// back into it, and a tap part way turns the change back from where the
// circle has got to. From the keyboard, and with Reduce Motion, the change is
// one short fade. The choice is kept for the next page and the next visit,
// and a link to #tulip opens a page in the theme.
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
  // gaps. At 1.3 a bud's tip would reach the bud above it in the site's
  // tightest picture, the SHRINCS chains.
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
  // The cells drawn in the page's own markup become the same.
  [].forEach.call(document.querySelectorAll("svg.sv rect.c"), function (n) {
    var w = +n.getAttribute("width");
    n.parentNode.replaceChild(cell(+n.getAttribute("x"), +n.getAttribute("y"), w, +n.getAttribute("rx") || w * 0.28, n.getAttribute("class")), n);
  });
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
  var EASE = "cubic-bezier(0.23, 1, 0.32, 1)";
  var OPEN = 900, CLOSE = 520; // the circle's times; leaving is the quicker
  var flight = null;   // the view transition in the air, if any
  var fading = false;  // the plain fade, where there are no view transitions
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

  function play() {
    warm(true);
    if (!video || still.matches) return; // the still stands in for the film
    var p = video.play();
    if (p && p.catch) p.catch(function () {});
  }

  // Everything that follows the theme, apart from the class itself.
  function settle() {
    btn.setAttribute("aria-pressed", String(on));
    cells.forEach(shape);
    follow();
    if (on) play(); else if (video) video.pause();
    // The browser's own bar follows the top of the page: white for the notice's band, black without it.
    if (themeColor) themeColor.setAttribute("content", on ? "#000000" : themeColorOff);
    // Drawings outside SVG (the felt mark's canvas) repaint on this.
    document.dispatchEvent(new Event("felttheme"));
  }

  // The state itself. The film's field makes the title's section taller in
  // the theme, so a reader already past it is kept where they were reading.
  function apply(next) {
    var hero = document.querySelector(".hero");
    var y = window.scrollY, h0 = hero ? hero.offsetHeight : 0;
    var past = hero && y > hero.offsetTop + h0;
    root.style.overflowAnchor = "none";
    on = next;
    root.classList.toggle("tulip", on);
    if (past) window.scrollTo({ top: y + hero.offsetHeight - h0, behavior: "instant" });
    root.style.overflowAnchor = "";
    settle();
    try { localStorage.setItem("felt-theme", on ? "tulip" : "blocks"); } catch (e) {}
    if (!on && location.hash === "#tulip") {
      try { history.replaceState(null, "", location.pathname + location.search); } catch (e) {}
    }
  }

  // One view transition, with the tulip as its own layer over it. `plain` is
  // the short fade. `from` is the radius to start at when a change is turned back.
  function change(next, plain, from) {
    var kind = still.matches || plain ? "fade" : next ? "in" : "out";
    var r = btn.getBoundingClientRect(), x = r.left + r.width / 2, y = r.top + r.height / 2;
    var far = Math.max(x, innerWidth - x), tall = Math.max(y, innerHeight - y);
    var reach = Math.sqrt(far * far + tall * tall), feather = Math.max(90, reach * 0.16), max = reach + feather;
    // Turned back part way, the circle has less far to go, so it takes less time.
    var share = from == null ? 1 : next ? (max - from) / max : from / max;
    root.style.setProperty("--iris-x", x + "px");
    root.style.setProperty("--iris-y", y + "px");
    root.style.setProperty("--iris-feather", feather + "px");
    root.style.setProperty("--iris-max", max + "px");
    root.style.setProperty("--iris-ms", Math.round((next ? OPEN : CLOSE) * Math.max(0.5, share)) + "ms");
    if (from == null) root.style.removeProperty("--iris-from"); else root.style.setProperty("--iris-from", from + "px");
    root.dataset.tulip = kind;
    var mine = flight = { next: next, kind: kind, vt: document.startViewTransition(function () { apply(next); }) };
    mine.vt.finished.then(land, land);
    mine.vt.ready.catch(function () {}); // turned back or skipped: nothing to report
    function land() {
      if (flight !== mine) return; // another change has taken over
      flight = null;
      delete root.dataset.tulip;
    }
  }

  // Turn the change in the air back, from where the circle has got to.
  function turnBack(plain) {
    var f = flight, at = null;
    if (f.kind !== "fade") {
      at = parseFloat(getComputedStyle(root, f.next ? "::view-transition-new(root)" : "::view-transition-old(root)").getPropertyValue("--iris"));
      if (!isFinite(at)) at = null;
    }
    f.vt.skipTransition();
    btn.setAttribute("aria-pressed", String(!f.next));
    change(!f.next, plain, at);
  }

  // No view transitions here: fade the page out, change it, fade it in.
  function viaFade(next) {
    var body = document.body;
    if (!body.animate) { apply(next); return; }
    fading = true;
    body.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 160, easing: EASE }).onfinish = function () {
      apply(next);
      body.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 320, easing: EASE }).onfinish = function () { fading = false; };
    };
  }

  // One tap on the tulip, or its key. `plain` asks for the short fade.
  function toggle(plain) {
    if (flight) { turnBack(plain); return; }
    if (fading) return;
    var next = !on;
    btn.setAttribute("aria-pressed", String(next)); // the tulip answers at once, whatever the page does next
    if (next) warm(true);
    if (document.startViewTransition) change(next, plain, null); else viaFade(next);
  }

  // A click with no pointer behind it (detail 0) came from the keyboard: the
  // story's pills treat it the same way.
  btn.addEventListener("click", function (e) { toggle(e.detail === 0); });
  // While the page is changing, the browser hands every tap to the root. One
  // that lands where the tulip is still counts, so the change can be turned back.
  document.addEventListener("click", function (e) {
    if (!flight || e.target !== root) return;
    var r = btn.getBoundingClientRect();
    if (e.clientX >= r.left && e.clientX <= r.right && e.clientY >= r.top && e.clientY <= r.bottom) toggle(false);
  });

  // A page that opens in the theme shows the tulip already in bloom, without
  // playing its opening.
  if (on) {
    try { localStorage.setItem("felt-theme", "tulip"); } catch (e) {}
    btn.classList.add("instant");
    settle();
    requestAnimationFrame(function () { requestAnimationFrame(function () { btn.classList.remove("instant"); }); });
  }
})();

// The Tulip theme. A tulip fixed in the bottom left corner of the screen
// turns the page into the app's Tulip look and back: the hero alone, over
// archive film of a tulip field. The other page opens out of the tulip in a
// soft circle and closes back into it, and a tap part way turns the change
// back from where the circle has got to. From the keyboard, and with Reduce
// Motion, the change is one short fade. A link to #tulip opens the page in
// the theme.
(function () {
  var root = document.documentElement;
  var btn = document.getElementById("tulip-toggle");
  var film = document.getElementById("tulip-film");
  var video = film && film.querySelector("video");
  if (!btn || !video) return;
  var still = window.matchMedia("(prefers-reduced-motion: reduce)");
  var EASE = "cubic-bezier(0.23, 1, 0.32, 1)";
  var OPEN = 900, CLOSE = 520; // the circle's times; leaving is the quicker
  var on = false;
  var flight = null;   // the view transition in the air, if any
  var fading = false;  // the plain fade, where there are no view transitions
  var savedY = 0, savedHash = "";
  var themeColor = document.querySelector('meta[name="theme-color"]');
  var themeColorOff = themeColor ? themeColor.getAttribute("content") : "";

  // The icon's tulip face: its nine by nine grid as buds, its f in pink.
  function face() {
    var sprite = document.querySelector("svg.sprite");
    if (!sprite) return;
    var NS = "http://www.w3.org/2000/svg";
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

  // Nothing of the theme is fetched or drawn until the tulip is reached
  // for: then the icon's face and the film's still, and, once a pointer is
  // on the tulip, the film itself.
  var warmed = false, fetching = false;
  function warm(withFilm) {
    if (!warmed) {
      warmed = true;
      face();
      var seen = function () { film.classList.add("ready"); };
      var poster = new Image();
      poster.onload = seen;
      poster.src = video.dataset.poster;
      video.poster = video.dataset.poster;
      video.addEventListener("loadeddata", seen);
    }
    if (withFilm && !fetching && !still.matches) {
      fetching = true;
      video.preload = "auto";
      video.load();
    }
  }
  ["pointerenter", "touchstart"].forEach(function (e) { btn.addEventListener(e, function () { warm(true); }, { passive: true }); });
  btn.addEventListener("focus", function () { warm(false); });

  function play() {
    warm(true);
    if (still.matches) return; // the still stands in for the film
    var p = video.play();
    if (p && p.catch) p.catch(function () {});
  }

  // The state itself: what is on the page, and where it is scrolled.
  function apply(next) {
    if (next) {
      savedY = window.scrollY;
      savedHash = location.hash === "#tulip" ? "" : location.hash;
    }
    on = next;
    root.classList.toggle("tulip", on);
    btn.setAttribute("aria-pressed", String(on));
    // On, the hero is the whole page. Off, the page is back where it was left.
    window.scrollTo({ top: on ? 0 : savedY, behavior: "instant" });
    dispatchEvent(new Event("scroll"));
    if (on) play(); else video.pause();
    // The browser's own bar follows the top of the page: white for the notice's band, black without it.
    if (themeColor) themeColor.setAttribute("content", on ? "#000000" : themeColorOff);
    try { history.replaceState(null, "", on ? "#tulip" : location.pathname + location.search + savedHash); } catch (e) {}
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

  // A click with no pointer behind it (detail 0) came from the keyboard, like
  // Escape: the story's pills treat it the same way.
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
    if (flight ? flight.next : on && !fading) { toggle(true); btn.focus({ preventScroll: true }); }
  });

  if (location.hash === "#tulip") apply(true);
})();

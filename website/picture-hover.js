// Picture cards: hovering a link marked data-picture="img/links/x.webp" shows a
// picture of where it goes. The picture hangs off the cursor: it trails it,
// swings as it moves sideways, and arcs out of the cursor point on the way in
// and back into it on the way out. Mouse and keyboard only: touch devices never
// load a picture.
//
// Two cases get a still card instead, sitting over the middle of the link:
// keyboard focus, which shows and hides it at once, and reduced motion, which
// fades it.
//
// A plain-script port of the portfolio's picture-hover.tsx, same numbers.
(function () {
  var WIDTH = 300;
  var HEIGHT = 200;
  // Space between the picture and the link being hovered.
  var GAP = 14;
  // Never closer than this to the edge of the window.
  var EDGE = 24;
  // The card rests at a slight angle, a different one for each picture, in
  // degrees. Swapping pictures eases it from one angle to the next.
  var TILTS = [-4, 3, -2, 5, -3, 2, -5, 4];
  // Coming off a link waits this long before putting the card away, so
  // crossing the gap to the next link swaps the picture instead of dropping it.
  var LINGER_MS = 150;

  // The trail. Follow rates are per second: tight when the pointer is slow,
  // loose once it reaches FAST_POINTER px/s, so quick moves leave the card behind.
  var FOLLOW_TIGHT = 50;
  var FOLLOW_LOOSE = 8;
  var FAST_POINTER = 2000;
  // The swing. Sideways speed tips the card up to MAX_LEAN degrees and a
  // lightly damped spring rights it again.
  var LEAN_PER_SPEED = 0.012;
  var MAX_LEAN = 14;
  var SWING_STIFFNESS = 320;
  var SWING_DAMPING = 16;
  // The arc. The card leaves the cursor point small and turned, and bows out
  // sideways and upwards on its way to rest.
  var START_SCALE = 0.1;
  var START_TURN = 8;
  var BOW_SIDE = 72;
  var BOW_LIFT = 32;

  // A spring described the way it is judged by eye: how long it seems to take,
  // and how far it overshoots (0 for none).
  function spring(duration, bounce) {
    var root = (2 * Math.PI) / (duration * 1.2);
    return { stiffness: root * root, damping: 2 * (1 - bounce) * root };
  }
  // Out with a little bounce; back in twice as fast and without one, so the
  // card is never in the way of what the reader moved on to.
  var POP = spring(0.4, 0.24);
  var TUCK = spring(0.2, 0);
  // Longest step a spring is advanced by in one go, in seconds.
  var SPRING_SLICE = 0.004;

  function clamp(value, min, max) { return Math.max(min, Math.min(max, value)); }

  var hoverQuery = window.matchMedia("(hover: hover) and (pointer: fine)");
  var stillQuery = window.matchMedia("(prefers-reduced-motion: reduce)");

  var m = {
    shown: false, gone: true, pinned: false, keys: false, fade: false,
    frame: 0, time: 0, linger: 0,
    to: { x: 0, y: 0 }, previous: { x: 0, y: 0 }, x: 0, y: 0, pace: 0,
    hang: -1, origin: { x: 0, y: 0 }, angle: 0, spin: 0,
    out: 0, outSpeed: 0, side: 1, lift: 0
  };

  var card = null, arc, swing, stack, images = {}, order = [];

  // Built only where a pointer can hover, so touch devices never fetch a picture.
  function build() {
    if (card) return;
    var sources = [];
    document.querySelectorAll("[data-picture]").forEach(function (el) {
      var src = el.getAttribute("data-picture");
      if (src && sources.indexOf(src) === -1) sources.push(src);
    });
    if (!sources.length) return;
    order = sources;

    card = document.createElement("div");
    card.className = "picture-card";
    card.setAttribute("aria-hidden", "true");
    card.style.width = WIDTH + "px";
    card.style.height = HEIGHT + "px";
    arc = document.createElement("div");
    arc.className = "picture-card-arc";
    swing = document.createElement("div");
    swing.className = "picture-card-swing";
    stack = document.createElement("div");
    stack.className = "picture-card-stack";
    stack.style.width = WIDTH + "px";
    stack.style.height = HEIGHT + "px";

    // Every picture is fetched up front, so none arrives late.
    sources.forEach(function (src) {
      var img = document.createElement("img");
      img.className = "picture-card-picture";
      img.style.maxWidth = WIDTH + "px";
      img.style.maxHeight = HEIGHT + "px";
      img.alt = "";
      img.decoding = "async";
      img.setAttribute("fetchpriority", "low");
      img.draggable = false;
      // Marks the picture as arrived, so a late one eases in instead of cutting in.
      img.addEventListener("load", function () { img.setAttribute("data-loaded", ""); });
      img.src = src;
      images[src] = img;
      stack.appendChild(img);
    });

    swing.appendChild(stack);
    arc.appendChild(swing);
    card.appendChild(arc);
    document.body.appendChild(card);
  }

  function setActive(src) {
    for (var key in images) images[key].toggleAttribute("data-active", key === src);
    var i = Math.max(0, order.indexOf(src));
    stack.style.rotate = TILTS[i % TILTS.length] + "deg";
  }

  function setSwapping(on) { if (stack) stack.toggleAttribute("data-swapping", on); }

  function paint() {
    if (!card) return;
    // Tucked, the card's centre sits on the point it hangs from.
    var t = m.pinned ? 1 : m.out;
    var bow = Math.sin(t * Math.PI);
    var x = (m.origin.x - WIDTH / 2) * (1 - t) - bow * BOW_SIDE * m.side;
    var y = (m.origin.y - HEIGHT / 2) * (1 - t) - bow * m.lift;
    var turn = -START_TURN * m.side * (1 - t);

    card.setAttribute("data-side", m.hang < 0 ? "above" : "below");
    card.style.transform = "translate3d(" + m.x + "px, " + m.y + "px, 0)";
    arc.style.transform = "translate3d(" + x + "px, " + y + "px, 0) rotate(" + turn + "deg)";
    swing.style.transformOrigin = m.origin.x + "px " + m.origin.y + "px";
    swing.style.transform = "rotate(" + m.angle + "deg)";
    stack.toggleAttribute("data-fade", m.fade);
    stack.style.transform = "scale(" + (START_SCALE + (1 - START_SCALE) * t) + ")";
    stack.style.opacity = String(clamp(m.out, 0, 1));
  }

  function tick(now) {
    var dt = Math.min(1 / 30, (now - m.time) / 1000);
    var goal = m.shown ? 1 : 0;
    m.time = now;

    if (dt > 0) {
      // Trail the pointer, more loosely the faster it travels.
      var travelled = Math.hypot(m.to.x - m.previous.x, m.to.y - m.previous.y);
      m.previous = { x: m.to.x, y: m.to.y };
      m.pace += (travelled / dt - m.pace) * (1 - Math.exp(-12 * dt));
      var rate = FOLLOW_TIGHT - (FOLLOW_TIGHT - FOLLOW_LOOSE) * Math.min(1, m.pace / FAST_POINTER);
      var pull = 1 - Math.exp(-rate * dt);
      var stepX = (m.to.x - m.x) * pull;
      m.x += stepX;
      m.y += (m.to.y - m.y) * pull;

      // Swing: sideways travel tips the card, the spring rights it.
      var lean = clamp(m.hang * (stepX / dt) * LEAN_PER_SPEED, -MAX_LEAN, MAX_LEAN);
      var pop = m.shown ? POP : TUCK;

      // Springs advance in slices of 4ms at most, so they bounce the same on a
      // 60Hz screen as on a 120Hz one.
      var slices = Math.ceil(dt / SPRING_SLICE);
      var slice = dt / slices;
      for (var i = 0; i < slices; i++) {
        m.spin += (SWING_STIFFNESS * (lean - m.angle) - SWING_DAMPING * m.spin) * slice;
        m.angle += m.spin * slice;
        m.outSpeed += (pop.stiffness * (goal - m.out) - pop.damping * m.outSpeed) * slice;
        m.out += m.outSpeed * slice;
      }
    }

    // Once the card has faded out there is nothing left worth animating.
    var gone = !m.shown && m.out <= 0.01;
    var still = gone ||
      (Math.abs(m.to.x - m.x) + Math.abs(m.to.y - m.y) < 0.1 &&
        Math.abs(m.angle) + Math.abs(m.spin) < 0.01 &&
        Math.abs(goal - m.out) + Math.abs(m.outSpeed) < 0.001);
    if (still) {
      m.x = m.to.x; m.y = m.to.y; m.pace = 0; m.angle = 0; m.spin = 0;
      m.out = goal; m.outSpeed = 0; m.gone = !m.shown;
      if (!m.shown) setSwapping(false);
    }
    paint();
    m.frame = still ? 0 : requestAnimationFrame(tick);
  }

  function run() {
    if (m.frame) return;
    m.time = performance.now();
    m.frame = requestAnimationFrame(tick);
  }

  // The box being pointed at. A link in prose can wrap, so take the line the
  // pointer is on instead of the block around every line.
  function boxAt(el, x, y) {
    var lines = el.getClientRects();
    for (var i = 0; i < lines.length; i++) {
      var l = lines[i];
      if (x >= l.left && x <= l.right && y >= l.top && y <= l.bottom) return l;
    }
    return el.getBoundingClientRect();
  }

  function show(el, pointerX, pointerY, keys) {
    var src = el.getAttribute("data-picture");
    if (!src || !card) return;
    clearTimeout(m.linger);
    m.linger = 0;

    var calm = stillQuery.matches;
    var pinned = keys || calm;
    var box = boxAt(el, pointerX, pointerY);
    // A pinned card sits over the middle of the link, wherever the pointer is.
    var fromX = pinned ? box.left + box.width / 2 : pointerX;
    var fromY = pinned ? box.top + box.height / 2 : pointerY;
    // Above the link when there is room, below it otherwise. The sticky
    // banner covers the top of the window, so room is counted from under it.
    var top = EDGE + (parseFloat(getComputedStyle(document.documentElement).getPropertyValue("--banner-h")) || 0);
    var above = box.top >= HEIGHT + GAP + top;
    var x = clamp(fromX - WIDTH / 2, EDGE, window.innerWidth - WIDTH - EDGE);
    var y = clamp(
      above ? fromY - box.height / 2 - GAP - HEIGHT : fromY + box.height / 2 + GAP,
      top,
      window.innerHeight - HEIGHT - EDGE
    );

    m.to = { x: x, y: y };
    m.hang = above ? -1 : 1;
    m.origin = { x: fromX - x, y: fromY - y };

    // Nothing on screen, or nothing allowed to move: start in place instead of
    // travelling over from wherever the card last was.
    if (m.gone || pinned) {
      m.x = x; m.y = y; m.previous = { x: x, y: y }; m.pace = 0; m.angle = 0; m.spin = 0;
    }
    if (m.gone) {
      m.side = fromX < box.left + box.width / 2 ? 1 : -1;
      // Only lift as far as there is room above the card.
      m.lift = clamp(y - top / 2, 0, BOW_LIFT);
    }

    // The keyboard swaps pictures at once; the mouse cross-fades them.
    if (m.shown && m.keys !== keys) setSwapping(!keys);
    m.gone = false; m.pinned = pinned; m.keys = keys; m.fade = calm && !keys;

    setActive(src);
    if (!m.shown) {
      m.shown = true;
      // Pictures cross-fade while the card is on screen, but the first one must
      // already be in place when the card pops in.
      requestAnimationFrame(function () { if (m.shown) setSwapping(!m.keys); });
    }

    if (pinned) {
      cancelAnimationFrame(m.frame);
      m.frame = 0; m.out = 1; m.outSpeed = 0;
      paint();
    } else {
      run();
    }
  }

  // Put the card away. `instant` is for the keyboard, which never animates.
  function hide(instant) {
    clearTimeout(m.linger);
    m.linger = 0;
    if (!m.shown) return;
    m.shown = false;

    if (instant || m.pinned) {
      cancelAnimationFrame(m.frame);
      m.frame = 0; m.out = 0; m.outSpeed = 0; m.angle = 0; m.spin = 0; m.pace = 0;
      m.gone = true; m.fade = m.fade && !instant;
      setSwapping(false);
      paint();
    } else {
      run();
    }
  }

  function leave() {
    if (m.shown && !m.linger) m.linger = setTimeout(function () { hide(false); }, LINGER_MS);
  }

  function pictured(target) {
    return target && target.closest ? target.closest("[data-picture]") : null;
  }

  function start() {
    if (!hoverQuery.matches) return;
    build();
  }
  start();
  hoverQuery.addEventListener("change", start);

  document.addEventListener("pointermove", function (event) {
    if (event.pointerType === "touch" || !card) return;
    var el = pictured(event.target);
    if (el) show(el, event.clientX, event.clientY, false);
    else leave();
  }, { passive: true });
  document.documentElement.addEventListener("pointerleave", function () { hide(false); });
  document.addEventListener("pointercancel", function () { hide(false); });

  document.addEventListener("focusin", function (event) {
    if (!card) return;
    var el = pictured(event.target);
    if (!el || !event.target.matches(":focus-visible")) return;
    var line = el.getClientRects()[0] || el.getBoundingClientRect();
    show(el, line.left + line.width / 2, line.top + line.height / 2, true);
  });
  document.addEventListener("focusout", leave);

  // The card is pinned to the cursor, so anything that moves the page under it
  // puts it away.
  function dismiss() { hide(false); }
  // Except a card shown by the keyboard: tabbing to a link off screen scrolls
  // to it, so the card follows its link instead of vanishing as it arrives.
  var refocus = 0;
  function onScroll() {
    var el = m.keys && m.shown ? pictured(document.activeElement) : null;
    if (!el) { dismiss(); return; }
    cancelAnimationFrame(refocus);
    refocus = requestAnimationFrame(function () {
      var line = el.getClientRects()[0] || el.getBoundingClientRect();
      show(el, line.left + line.width / 2, line.top + line.height / 2, true);
    });
  }
  window.addEventListener("scroll", onScroll, { capture: true, passive: true });
  window.addEventListener("resize", dismiss);
  window.addEventListener("blur", dismiss);
  window.addEventListener("keydown", function (event) { if (event.key === "Escape") hide(true); });
})();

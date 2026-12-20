// SHRINCS on SHRINCSnet in one picture, drawn in cells: the wallet (the
// Squared f) on the left and its SHRINCSnet address on the right, a
// Pay-to-Merkle-Root tree with two leaves, the SHRINCS key (left) and the
// P-521 key (right), each on the same nine by nine field as the vault's
// picture. A light carries the bitcoin into the address (Receive). To spend,
// the SHRINCS leaf lights in SHRINCSnet's cyan and its path climbs to the
// root, the way the signature goes, and the light carries the bitcoin back
// (Spend). The P-521 leaf is never used, so it stays held back. It plays
// while on screen; with Reduce Motion it holds still on the spend.
// Used by the home page and /shrincs, after tulip.js (window.feltCell).
(function () {
  var still = window.matchMedia("(prefers-reduced-motion: reduce)");
  var EMPTY = 0.085, GHOST = 0.36, LIT = 0.94;
  var PITCH = 24, SIDE = 18, TREE_COL = 16;
  var F = { 1: [3, 4, 5, 6], 2: [3, 6], 3: [2, 3, 4], 4: [3], 5: [3], 6: [3], 7: [3] };
  // The SHRINCS leaf's path to the root, from the leaf up, as the signature
  // climbs it; the branch to the P-521 leaf; the P-521 leaf.
  var CLIMB = [[4, 2], [3, 2], [2, 2], [2, 3], [2, 4], [1, 4], [0, 4], [0, 3], [0, 5]];
  var BRANCH = { 2: [5, 6], 3: [6], 4: [6] };
  function leafA(r, c) { return r >= 5 && r <= 7 && c >= 1 && c <= 3; }
  function leafB(r, c) { return r >= 5 && r <= 7 && c >= 5 && c <= 7; }
  // One trip, in seconds: the light leaves the wallet and arrives in the
  // address, the SHRINCS leaf lights and its path climbs to the root, the
  // light returns and is home, and the picture resets.
  var TRIP = 6.2, LEAVE = 0.2, ARRIVE = 1.2, SPEND = 2.4, ROOT = 3.3, RETURN = 4, HOME = 5, RESET = 5.6;

  function clamp(x) { return Math.max(0, Math.min(1, x)); }
  function ramp(t, t0, d) { var x = clamp((t - t0) / d); return 1 - Math.pow(1 - x, 3); }
  function inOut(x) { x = clamp(x); return x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2; }
  function mix(a, b, k) { return a + (b - a) * k; }
  function has(map, r, c) { return (map[r] || []).indexOf(c) >= 0; }
  function set(n, o) {
    o = Math.round(o * 1000) / 1000;
    if (n._o !== o) { n._o = o; n.style.opacity = o; }
  }
  function lights(n, on) { if (n._go !== on) { n._go = on; n.classList.toggle("go", on); } }

  [].slice.call(document.querySelectorAll('.doors-pic[data-pic="shrincs"]')).forEach(function (svg) {
    var box = svg.closest(".doors");
    var doors = [].slice.call(box.querySelectorAll(".door"));
    var steps = [].slice.call(box.querySelectorAll(".doors-steps li"));

    function cell(x, y) { return window.feltCell(svg, x, y, SIDE, 4.86, "pc cy"); }
    function grid(col, row, cols, rows) {
      var cells = [], list = [];
      for (var r = 0; r < rows; r++) {
        cells[r] = [];
        for (var c = 0; c < cols; c++) {
          var n = cell((col + c) * PITCH, (row + r) * PITCH);
          n._r = r; n._c = c;
          cells[r][c] = n; list.push(n);
        }
      }
      return { cells: cells, list: list };
    }
    var wallet = grid(0, 0, 9, 9);
    var track = grid(9, 4, 7, 1);
    var tree = grid(TREE_COL, 0, 9, 9);

    var letter = wallet.list.filter(function (n) { return has(F, n._r, n._c); });
    letter.forEach(function (n) { n.classList.add("f"); });
    var climb = CLIMB.map(function (p) { return tree.cells[p[0]][p[1]]; });
    tree.list.forEach(function (n) {
      var r = n._r, c = n._c;
      n._k = leafA(r, c) ? "a" : leafB(r, c) ? "b" : has(BRANCH, r, c) ? "branch" : climb.indexOf(n) >= 0 ? "path" : "";
    });
    // The light's way: out of the f's stem along the middle row into the
    // tree's stem, above the SHRINCS leaf; and back.
    var out = wallet.cells[4].slice(3).concat(track.list, tree.cells[4].slice(0, 3));
    var back = out.slice().reverse();
    var all = wallet.list.concat(track.list, tree.list);

    function comet(path, head, gain) {
      for (var i = 0; i < path.length; i++) {
        var d = head - i, b = d < 0 ? clamp(1 + d) : clamp(1 - d / 5);
        path[i]._x = Math.max(path[i]._x || 0, b * gain * 0.98);
      }
    }
    // `level` 0 (no bitcoin) to 1 (holding it); `leaf` 0 to 1 the SHRINCS
    // leaf lit; `climbed` how many cells of its path to the root are lit.
    function drawTree(level, leaf, climbed) {
      var on = mix(GHOST, LIT, level);
      tree.list.forEach(function (n) {
        var o = EMPTY, go = false;
        if (n._k === "a") { o = on; go = leaf > 0.5; }
        else if (n._k === "path") { var i = climb.indexOf(n); o = on; go = i < climbed; }
        else if (n._k === "b" || n._k === "branch") o = GHOST;
        set(n, Math.max(o, n._x || 0));
        lights(n, go);
      });
    }
    // The wallet only brightens as the bitcoin comes back: unlike the vault,
    // nothing here was received, so its f never lights as found.
    function drawWallet(level) {
      var on = mix(GHOST, LIT, level);
      wallet.list.forEach(function (n) { set(n, Math.max(has(F, n._r, n._c) ? on : EMPTY, n._x || 0)); });
    }

    var shownStep = -1, shownIn = null;
    function draw(time) {
      var t = time % TRIP, last = out.length - 1;
      all.forEach(function (n) { n._x = 0; });
      if (t >= LEAVE && t < ARRIVE + 0.4) comet(out, inOut((t - LEAVE) / (ARRIVE - LEAVE)) * last, 1 - ramp(t, ARRIVE, 0.35));
      if (t >= RETURN && t < HOME + 0.4) comet(back, inOut((t - RETURN) / (HOME - RETURN)) * last, 1 - ramp(t, HOME, 0.35));
      drawWallet(Math.max(1 - ramp(t, LEAVE + 0.1, 0.5), ramp(t, HOME - 0.05, 0.3)));
      track.list.forEach(function (n) { set(n, Math.max(EMPTY, n._x || 0)); });
      var held = ramp(t, ARRIVE - 0.05, 0.3) * (1 - ramp(t, RETURN, 0.5));
      // The signature's cyan goes out as the light leaves the address, so it
      // fades with the tree rather than lingering, dimmed, after it.
      var spent = t >= SPEND && t < RETURN;
      drawTree(held, spent ? 1 : 0, spent ? Math.min(climb.length, Math.floor((t - SPEND - 0.2) / ((ROOT - SPEND - 0.2) / climb.length)) + 1) : 0);

      var step = t < SPEND ? 0 : 1, inAddress = t >= ARRIVE && t < HOME;
      if (step !== shownStep || inAddress !== shownIn) {
        shownStep = step; shownIn = inAddress;
        doors.forEach(function (d, j) { d.classList.toggle("on", j === (inAddress ? 1 : 0)); });
        steps.forEach(function (li, j) { li.classList.toggle("on", j === step); });
      }
    }
    // The spend, held: the wallet and the address lit, the SHRINCS leaf and
    // its whole path to the root in cyan.
    function renderStill() {
      all.forEach(function (n) { n._x = 0; });
      drawWallet(1);
      track.list.forEach(function (n) { set(n, EMPTY); });
      drawTree(1, 1, climb.length);
    }

    var time = 0, last = 0, raf = 0, onScreen = false;
    function frame(now) {
      raf = 0;
      if (still.matches) return;
      time += Math.max(0, Math.min(0.1, (now - last) / 1000)); last = now;
      draw(time);
      if (onScreen && !document.hidden) raf = requestAnimationFrame(frame);
    }
    function run() { if (!raf && !still.matches) { last = performance.now(); raf = requestAnimationFrame(frame); } }
    function syncMode() {
      if (still.matches) {
        if (raf) { cancelAnimationFrame(raf); raf = 0; }
        box.classList.add("is-still");
        renderStill();
      } else {
        box.classList.remove("is-still");
        draw(time);
        if (onScreen && !document.hidden) run();
      }
    }
    document.addEventListener("visibilitychange", function () { if (!document.hidden && onScreen) run(); });
    if (still.addEventListener) still.addEventListener("change", syncMode);
    syncMode();
    if ("IntersectionObserver" in window) {
      new IntersectionObserver(function (e) { onScreen = e[0].isIntersecting; if (onScreen) run(); }, { threshold: 0.15 }).observe(svg);
    } else { onScreen = true; run(); }
  });
})();

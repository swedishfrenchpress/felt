// Prototype harness: the variant picker. A variant here is a way the page
// changes, so switching keeps the page as it is (wallet or tulip) and swaps the
// version at once. Replay goes back to the wallet page and plays the change.
(function () {
  var root = document.documentElement;
  var variants = ["grow-tuned", "grow", "dissolve", "print"];
  var picker = document.querySelector(".proto-picker");
  var highlight = picker.querySelector(".proto-picker-highlight");
  var items = [].slice.call(picker.querySelectorAll(".proto-picker-item:not(.proto-picker-replay)"));
  var replayButton = picker.querySelector(".proto-picker-replay");
  var current = 0;

  function moveHighlight() {
    var el = items[current];
    highlight.style.width = el.offsetWidth + "px";
    highlight.style.transform = "translateX(" + el.offsetLeft + "px)";
  }

  function mount(i) {
    root.dataset.variant = variants[i];
    if (window.feltTulip) window.feltTulip.refresh();
  }

  function setActive(i) {
    if (i < 0 || i >= variants.length) return;
    if (window.feltTulip && window.feltTulip.isBusy()) return;
    current = i;
    items.forEach(function (el, j) {
      el.toggleAttribute("data-active", j === i);
      if (j === i) el.setAttribute("aria-current", "true");
      else el.removeAttribute("aria-current");
    });
    moveHighlight();
    try {
      var url = new URL(location);
      url.searchParams.set("v", i + 1);
      history.replaceState(null, "", url);
    } catch (e) {}
    mount(i);
  }

  function replay() {
    var t = window.feltTulip;
    if (!t || t.isBusy()) return;
    if (t.isOn()) t.set(false, false);
    setTimeout(function () { t.set(true, true); }, 450);
  }

  items.forEach(function (el, i) { el.addEventListener("click", function () { setActive(i); }); });
  if (replayButton) replayButton.addEventListener("click", replay);
  window.addEventListener("resize", moveHighlight);

  document.addEventListener("keydown", function (e) {
    if (/^(INPUT|TEXTAREA|SELECT)$/.test(e.target.tagName) || e.target.isContentEditable) return;
    if (e.metaKey || e.ctrlKey || e.altKey) return;
    var num = parseInt(e.key, 10);
    if (num >= 1 && num <= variants.length) setActive(num - 1);
    else if (e.key === "ArrowRight") setActive((current + 1) % variants.length);
    else if (e.key === "ArrowLeft") setActive((current - 1 + variants.length) % variants.length);
    else if (e.key === "r" || e.key === "R") replay();
  });

  // The tulip sits bottom left; on a narrow screen the pill would cover it.
  function place() {
    if (window.innerWidth < 560) picker.setAttribute("data-position", "top");
    else picker.removeAttribute("data-position");
  }
  place();
  window.addEventListener("resize", place);

  var requested = parseInt(new URLSearchParams(location.search).get("v"), 10);
  setActive(requested >= 1 && requested <= variants.length ? requested - 1 : 0);
  // Enable the slide only after first paint, so load doesn't animate.
  requestAnimationFrame(function () { requestAnimationFrame(function () { picker.setAttribute("data-ready", ""); }); });
})();

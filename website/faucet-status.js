/* Live status cell beside the Faucet status link in the footer. Keeps its room
   before the answer lands so nothing shifts; fails quietly to down if the
   faucet cannot be reached. */
(function () {
  var links = document.querySelectorAll(".faucet-link");
  if (!links.length || !window.fetch) return;
  function apply(state) {
    var spoken = state === "up" ? "Faucet status, up" : state === "empty" ? "Faucet status, empty" : "Faucet status, down";
    for (var i = 0; i < links.length; i++) {
      links[i].setAttribute("data-state", state);
      links[i].setAttribute("aria-label", spoken);
    }
  }
  fetch("https://faucet.feltwallet.com/health", { cache: "no-store" })
    .then(function (r) { if (!r.ok) throw new Error(); return r.json(); })
    .then(function (d) {
      var s = d && d.status ? d.status : (d && d.available ? "up" : (d && d.esploraOk ? "empty" : "down"));
      apply(s === "up" || s === "empty" ? s : "down");
    })
    .catch(function () { apply("down"); });
})();

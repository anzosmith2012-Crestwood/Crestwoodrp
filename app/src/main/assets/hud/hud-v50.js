/* [v50] Mesure la hauteur reelle du clavier Crestwood et la publie dans --cw50-kbh,
   pour que la barre de chat et le fil de discussion se posent juste au-dessus du clavier,
   quelle que soit la taille de l'ecran. */
(function () {
  "use strict";
  var root = document.documentElement;
  var kb = null, ro = null;

  function measure() {
    if (!kb) return;
    var h = kb.offsetHeight || 0;
    var cs = window.getComputedStyle(kb);
    var bottom = parseFloat(cs.bottom) || 0;
    root.style.setProperty("--cw50-kbh", (h + bottom) + "px");
  }

  function attach() {
    kb = document.querySelector(".cw-kb");
    if (!kb) return false;
    if (window.ResizeObserver) {
      ro = new ResizeObserver(measure);
      ro.observe(kb);
    }
    new MutationObserver(measure).observe(document.body, { attributes: true, attributeFilter: ["class"] });
    window.addEventListener("resize", measure);
    window.addEventListener("orientationchange", function () { setTimeout(measure, 120); });
    measure();
    return true;
  }

  if (!attach()) {
    var tries = 0;
    var t = setInterval(function () {
      if (attach() || ++tries > 40) clearInterval(t);
    }, 250);
  }
})();

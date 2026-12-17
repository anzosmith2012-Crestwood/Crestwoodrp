/* [v30] Sonde de mesure du HUD (WebView).
   Toutes les 60 s, et seulement quand le HUD est affiche (page visible), ecrit UNE ligne dans
   crestwood_log.txt (dossier de l'appli) via AndroidHUD.onHudAction("perf:log", ...) :
     [HUD] {"dom":1834,"anim":2,"long":[3,210,95],"heap":24,"up":120}
       dom   = nombre d'elements de la page
       anim  = animations / transitions CSS en cours d'execution (doit etre 0-3 au repos)
       long  = [nombre, duree totale en ms, la plus longue en ms] des taches JS > 50 ms depuis la derniere ligne
       heap  = memoire JS utilisee (Mo)
       up    = secondes depuis le chargement de la page
   Aucune boucle requestAnimationFrame : la sonde ne force aucune image et ne coute rien entre deux lignes.
   Lire ces lignes a cote des lignes [Qualite] (FPS du jeu) pour savoir si le HUD pese vraiment. */
(function () {
  "use strict";
  var INTERVAL_MS = 60000;
  var longN = 0, longMs = 0, longMax = 0, observing = false;

  try {
    var po = new PerformanceObserver(function (list) {
      var e = list.getEntries();
      for (var i = 0; i < e.length; i++) {
        longN += 1;
        longMs += e[i].duration;
        if (e[i].duration > longMax) longMax = e[i].duration;
      }
    });
    po.observe({ entryTypes: ["longtask"] });
    observing = true;
  } catch (_) { /* WebView sans longtask : "long" vaudra null */ }

  function snapshot() {
    var anim = -1, heap = -1;
    try {
      anim = document.getAnimations().filter(function (a) { return a.playState === "running"; }).length;
    } catch (_) {}
    try { heap = Math.round(performance.memory.usedJSHeapSize / 1048576); } catch (_) {}
    var out = {
      dom: document.getElementsByTagName("*").length,
      anim: anim,
      long: observing ? [longN, Math.round(longMs), Math.round(longMax)] : null,
      heap: heap,
      up: Math.round(performance.now() / 1000)
    };
    longN = 0; longMs = 0; longMax = 0;
    return out;
  }

  function report() {
    if (document.hidden) return;   // HUD masque (panneau ouvert) : rien a mesurer
    try {
      var bridge = window.AndroidHUD;
      if (bridge && bridge.onHudAction) bridge.onHudAction("perf:log", JSON.stringify(snapshot()));
    } catch (_) {}
  }

  window.setInterval(report, INTERVAL_MS);
})();

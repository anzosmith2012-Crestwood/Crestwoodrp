/* Boutons tactiles de conduite Crestwood.
   Chaque bouton envoie "vehicle:control" {control, pressed} au Java (AndroidHUD.onHudAction),
   qui le transmet au moteur. Appui maintenu = actif ; plusieurs doigts en même temps possibles. */
(() => {
  "use strict";
  const root = document.querySelector(".hud-root");
  const buttons = Array.from(document.querySelectorAll("[data-tc-key]"));
  const tapButtons = Array.from(document.querySelectorAll("[data-tc-action]"));
  if (!buttons.length && !tapButtons.length) return;

  const down = new Map();          // key -> pointerId actuellement sur le bouton

  function send(control, pressed) {
    const payload = JSON.stringify({ control, pressed });
    try { window.AndroidHUD?.onHudAction?.("vehicle:control", payload); } catch (_) { /* ignore */ }
  }

  function press(btn, key, pointerId) {
    if (down.has(key)) return;
    down.set(key, pointerId);
    btn.classList.add("tc-down");
    send(key, true);
    if (navigator.vibrate) { try { navigator.vibrate(8); } catch (_) { /* ignore */ } }
  }

  function release(btn, key, pointerId) {
    if (down.get(key) !== pointerId) return;
    down.delete(key);
    btn.classList.remove("tc-down");
    send(key, false);
  }

  function isEditing() { return root?.classList.contains("hud-editing"); }

  buttons.forEach((btn) => {
    const key = btn.dataset.tcKey;
    btn.addEventListener("pointerdown", (e) => {
      if (isEditing()) return;                 // l'éditeur gère le déplacement
      e.preventDefault();
      try { btn.setPointerCapture(e.pointerId); } catch (_) { /* ignore */ }
      press(btn, key, e.pointerId);
    });
    const up = (e) => { release(btn, key, e.pointerId); };
    btn.addEventListener("pointerup", up);
    btn.addEventListener("pointercancel", up);
    btn.addEventListener("lostpointercapture", up);
    btn.addEventListener("contextmenu", (e) => e.preventDefault());
  });

  // Boutons "tap" (pas d'appui maintenu) : moteur
  tapButtons.forEach((btn) => {
    btn.addEventListener("pointerdown", (e) => {
      if (isEditing()) return;
      e.preventDefault();
      btn.classList.add("tc-down");
    });
    const end = () => btn.classList.remove("tc-down");
    btn.addEventListener("pointerup", (e) => {
      end();
      if (isEditing()) return;
      if (btn.dataset.tcAction === "engine") {
        try { window.AndroidHUD?.engineAction?.("toggle"); } catch (_) { /* ignore */ }
      }
    });
    btn.addEventListener("pointercancel", end);
    btn.addEventListener("contextmenu", (e) => e.preventDefault());
  });

  // Sécurité : on lâche tout si le HUD passe en arrière-plan, est rechargé, ou si on sort du véhicule.
  function releaseAll() {
    buttons.forEach((btn) => {
      const key = btn.dataset.tcKey;
      if (down.has(key)) { down.delete(key); btn.classList.remove("tc-down"); send(key, false); }
    });
  }
  document.addEventListener("visibilitychange", () => { if (document.hidden) releaseAll(); });
  window.addEventListener("pagehide", releaseAll);
  if (root) {
    let wasActive = root.classList.contains("vehicle-hud-active");
    new MutationObserver(() => {
      const now = root.classList.contains("vehicle-hud-active");
      if (wasActive !== now) releaseAll();   // monte ou descend : on lâche toutes les touches
      wasActive = now;
    }).observe(root, { attributes: true, attributeFilter: ["class"] });
  }
})();

/* [v48] Menu d'interaction rotatif (remplace l'ancien menu rapide sur le 3e bouton de la colonne).
   - toucher un bouton : ouvre l'action (meme pont que l'ancien menu : SampHud.menuAction)
   - glisser un doigt autour du cercle : la roue tourne, l'entree du haut s'affiche au centre
   - toucher le centre ou a cote : ferme */
(function () {
  "use strict";
  const ENTRIES = [
    { slot: "inventory", label: "Sac", svg: '<path d="M8 7V5.5a4 4 0 0 1 8 0V7"/><path d="M5 9.2A2.2 2.2 0 0 1 7.2 7h9.6A2.2 2.2 0 0 1 19 9.2V19a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2Z"/><path d="M9 13h6"/>' },
    { slot: "phone", label: "Téléphone", svg: '<rect x="7" y="2.5" width="10" height="19" rx="2"/><path d="M10.5 5h3M11 18.5h2"/>' },
    { slot: "anims", label: "Animations", svg: '<circle cx="12" cy="4.6" r="1.9"/><path d="M12 7.5v5.5l-3.2 7.5M12 13l3.2 7.5M6.5 10.5 12 9l5.5-2"/>' },
    { slot: "family", label: "Groupe", svg: '<circle cx="9" cy="8" r="3"/><circle cx="17" cy="9" r="2.4"/><path d="M3.5 20c.5-3.8 2.7-6 5.5-6s5 2.2 5.5 6M16 14.2c2.4.2 4 2.1 4.5 4.8"/>' },
    { slot: "papers", label: "Papiers", svg: '<rect x="2.5" y="5" width="19" height="14" rx="1.5"/><circle cx="8" cy="11" r="2.2"/><path d="M13.5 10h5M13.5 14h4"/>' },
    { slot: "cmd:/vmenu", label: "Véhicule", svg: '<path d="M4 16.5V12l2-5.2A1.8 1.8 0 0 1 7.7 5.5h8.6a1.8 1.8 0 0 1 1.7 1.3L20 12v4.5"/><path d="M3 12.5h18v4H3z"/><circle cx="7.5" cy="18.5" r="1.6"/><circle cx="16.5" cy="18.5" r="1.6"/>' },
    { slot: "map", label: "Carte", svg: '<path d="M9 4 3 6.5V20l6-2.5 6 2.5 6-2.5V4l-6 2.5Z"/><path d="M9 4v13.5M15 6.5V20"/>' },
    { slot: "jobs", label: "Travail", svg: '<rect x="3.5" y="7" width="17" height="12.5" rx="1.5"/><path d="M9 7V5.2A1.2 1.2 0 0 1 10.2 4h3.6A1.2 1.2 0 0 1 15 5.2V7M3.5 12.5h17"/>' }
  ];
  const STEP = 360 / ENTRIES.length;
  let root = null, ring = null, hub = null, items = [];
  let rot = 0, dragging = false, moved = false, startAng = 0, startRot = 0;

  function sync() { try { window.crestwoodSyncTouchBounds && window.crestwoodSyncTouchBounds(); } catch (_) {} }

  function build() {
    if (root) return;
    root = document.createElement("div");
    root.id = "cwRadial";
    root.setAttribute("role", "dialog");
    root.setAttribute("aria-label", "Menu d'interaction");
    ring = document.createElement("div");
    ring.className = "cwr-ring";
    ENTRIES.forEach((e, i) => {
      const b = document.createElement("button");
      b.type = "button";
      b.className = "cwr-item";
      b.dataset.i = String(i);
      b.setAttribute("aria-label", e.label);
      b.style.setProperty("--a", (i * STEP) + "deg");
      b.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true">' + e.svg + "</svg>";
      ring.appendChild(b);
      items.push(b);
    });
    hub = document.createElement("button");
    hub.type = "button";
    hub.className = "cwr-hub";
    hub.setAttribute("aria-label", "Fermer");
    ring.appendChild(hub);
    root.appendChild(ring);
    document.body.appendChild(root);

    root.addEventListener("pointerdown", onDown);
    root.addEventListener("pointermove", onMove);
    root.addEventListener("pointerup", onUp);
    root.addEventListener("pointercancel", onUp);
  }

  function centre() {
    const r = ring.getBoundingClientRect();
    return { x: r.left, y: r.top };
  }
  function angleAt(ev) {
    const c = centre();
    return Math.atan2(ev.clientY - c.y, ev.clientX - c.x) * 180 / Math.PI;
  }
  function setRot(v) {
    rot = v;
    ring.style.setProperty("--cwr-rot", rot + "deg");
  }
  /** entree actuellement en haut de la roue (celle dont l'angle + rotation est le plus proche de 0) */
  function topIndex() {
    let best = 0, bd = 1e9;
    ENTRIES.forEach((_, i) => {
      let a = ((i * STEP + rot) % 360 + 540) % 360 - 180;   // -180..180, 0 = en haut
      if (Math.abs(a) < bd) { bd = Math.abs(a); best = i; }
    });
    return best;
  }
  function refreshHub() {
    const e = ENTRIES[topIndex()];
    hub.innerHTML = e.label + "<small>Toucher pour fermer</small>";
    items.forEach((b, i) => b.classList.toggle("top", i === topIndex()));
  }

  function onDown(ev) {
    if (ev.target.closest(".cwr-item") || ev.target.closest(".cwr-hub")) {
      dragging = true; moved = false; startAng = angleAt(ev); startRot = rot;
      try { root.setPointerCapture(ev.pointerId); } catch (_) {}
      root.classList.remove("snap");
      root._down = ev.target.closest(".cwr-item");
      return;
    }
    dragging = true; moved = false; startAng = angleAt(ev); startRot = rot;
    root._down = null;
    try { root.setPointerCapture(ev.pointerId); } catch (_) {}
    root.classList.remove("snap");
  }
  function onMove(ev) {
    if (!dragging) return;
    let d = angleAt(ev) - startAng;
    if (d > 180) d -= 360; else if (d < -180) d += 360;
    if (Math.abs(d) > 6) moved = true;
    if (moved) { setRot(startRot + d); refreshHub(); }
  }
  function onUp(ev) {
    if (!dragging) return;
    dragging = false;
    try { root.releasePointerCapture(ev.pointerId); } catch (_) {}
    if (moved) {                                   // la roue s'aligne sur l'entree la plus proche
      root.classList.add("snap");
      setRot(Math.round(rot / STEP) * STEP);
      refreshHub();
      return;
    }
    const down = root._down;
    if (down) { choose(Number(down.dataset.i)); return; }
    if (ev.target.closest && ev.target.closest(".cwr-hub")) { close(); return; }
    close();                                       // toucher a cote : ferme
  }
  /* ---- sous-familles affichees a cote de la roue ---- */
  const FAMILIES = [
    ["Faction", [["mdt","MDT police"],["ems","Terminal EMS"],["fbi","Terminal FBI"],["armee","Commandement"],["gouvernement","Gouvernement"],["arsenal","Arsenal"],["vestiaire","Vestiaire"],["registre","Registre"],["qg","GPS vers le QG"],["talkie","Talkie-walkie"]]],
    ["Gang", [["qg","GPS vers le QG"],["talkie","Talkie-walkie"]]],
    ["Staff", [["adminpanel","Panneau admin"]]]
  ];
  let allowed = [], panel = null;
  const previous = window.cwSys;
  window.cwSys = (list) => { allowed = (list || "").split(",").filter(Boolean); if (previous) previous(list); };

  function visible(name, items) {
    if (name === "Gang" && !allowed.includes("gang")) return [];
    if (name === "Faction" && !allowed.includes("registre")) return [];
    return items.filter((it) => allowed.includes(it[0]));
  }
  function button(parent, text, onTap) {
    const b = document.createElement("button");
    b.type = "button";
    b.textContent = text;
    b.style.cssText = "display:block;width:100%;margin:0 0 5px;padding:8px 10px;border:0;border-radius:11px;background:rgba(22,23,26,.95);color:#fff;font:700 12px Montserrat,system-ui,sans-serif;text-align:left";
    b.addEventListener("click", onTap);
    parent.appendChild(b);
    return b;
  }
  function showFamilies() {
    hidePanel();
    panel = document.createElement("div");
    panel.style.cssText = "position:absolute;top:50%;transform:translateY(-50%);left:calc(50% + 34vh + 12px);display:flex;gap:6px;max-height:94vh";
    ["pointerdown", "pointerup"].forEach((t) => panel.addEventListener(t, (ev) => ev.stopPropagation()));
    const first = document.createElement("div"), second = document.createElement("div");
    first.style.width = "92px";
    second.style.cssText = "width:136px;overflow-y:auto;touch-action:pan-y";
    panel.append(first, second);
    const usable = FAMILIES.filter((f) => visible(f[0], f[1]).length);
    usable.forEach(([name, items]) => {
      const b = button(first, name + "  \u203a", () => {
        [...first.children].forEach((x) => (x.style.background = x === b ? "#2f6fe0" : "rgba(22,23,26,.95)"));
        second.textContent = "";
        visible(name, items).forEach(([slot, label]) => button(second, label, () => {
          close();
          try { window.SampHud && window.SampHud.menuAction("cmd:/" + slot); } catch (_) {}
        }));
      });
    });
    if (!usable.length) button(first, "Aucun groupe", () => {});
    root.appendChild(panel);
    window.setTimeout(sync, 30);
  }
  function hidePanel() { if (panel) { panel.remove(); panel = null; } }

  function choose(i) {
    const e = ENTRIES[i];
    if (e.slot === "family") { showFamilies(); return; }   // la roue reste ouverte
    close();
    try { window.SampHud && window.SampHud.menuAction && window.SampHud.menuAction(e.slot); } catch (_) {}
  }

  function open() {
    build();
    hidePanel();
    setRot(0);
    refreshHub();
    root.classList.remove("snap");
    root.classList.add("on");
    document.body.classList.add("cw-radial-open");
    window.setTimeout(sync, 30);
  }
  function close() {
    if (!root) return;
    hidePanel();
    root.classList.remove("on");
    document.body.classList.remove("cw-radial-open");
    window.setTimeout(sync, 30);
  }
  window.CwRadial = { open, close, isOpen: () => !!(root && root.classList.contains("on")) };

  // le 3e bouton de la colonne ouvre ce menu a la place de l'ancien menu rapide
  document.addEventListener("click", (ev) => {
    const btn = ev.target && ev.target.closest ? ev.target.closest(".quick-actions .corner-action") : null;
    if (!btn) return;
    if (document.querySelector(".hud-editing")) return;     // en mode edition du HUD : comportement normal
    ev.preventDefault();
    ev.stopPropagation();
    ev.stopImmediatePropagation();
    if (window.CwRadial.isOpen()) close(); else open();
  }, true);
})();

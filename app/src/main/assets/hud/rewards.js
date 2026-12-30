/* Récompense du jour : serveur -> CwBus {m:"rew"} ; HUD -> /rew claim | close | pv x y w h | pvoff */
(() => {
  "use strict";
  const send = (a) => { try { (window.SampHud || window.AndroidHUD)?.sendChatMessage?.("/rew " + a); } catch (_) {} };
  const sync = () => { try { window.crestwoodSyncTouchBounds?.(); } catch (_) {} };
  const svg = (p) => '<svg viewBox="0 0 24 24">' + p + "</svg>";
  const ICO = [
    svg('<rect x="3" y="6" width="18" height="12" rx="2"/><circle cx="12" cy="12" r="3"/>'),
    svg('<path d="M6 4h12l4 6-10 11L2 10zM2 10h20M8 10l4 11 4-11-4-6z"/>'),
    svg('<path d="M4 16v-4l2-5h12l2 5v4zM4 16v2h3v-2M17 16v2h3v-2"/>')
  ];
  const root = document.createElement("section");
  root.id = "cwRew";
  root.hidden = true;
  document.body.appendChild(root);
  let timer = 0;

  function photo() {
    clearTimeout(timer);
    timer = setTimeout(() => {
      const el = root.querySelector(".rw-hole");
      if (!el || root.hidden) return;
      const r = el.getBoundingClientRect();
      const k = (v, max) => Math.round((v / max) * 1000);
      send(["pv", k(r.left, innerWidth), k(r.top, innerHeight), k(r.width, innerWidth), k(r.height, innerHeight)].join(" "));
    }, 150);
  }
  function close() {
    clearTimeout(timer);
    root.hidden = true;
    send("close");
    sync();
  }
  function onData(d) {
    const day = Number(d.day) || 1, got = Number(d.got) || 0, q = d.q || [];
    const name = String(d.vname || "").replace(/[<>&"]/g, "");
    let tiles = "";
    for (let i = 0; i < 7; i++) {
      const type = i === 6 ? 2 : i % 2;
      const label = type === 2 ? name : type === 1 ? q[i] + " CrestCoins" : Number(q[i]).toLocaleString("fr-FR") + " $";
      const state = i + 1 < day || (i + 1 === day && got) ? "done" : i + 1 === day ? "on" : "";
      tiles += `<div class="rw-tile t${type} ${state}"><small>Jour ${i + 1}</small>${ICO[type]}<b>${label}</b></div>`;
    }
    root.innerHTML = `
      <div class="rw-head"><div><b>Récompense du jour</b><small>Reviens chaque jour pour garder ta série</small></div><button data-a="close" aria-label="Fermer">✕</button></div>
      <div class="rw-car"><div class="rw-hole"></div><div class="rw-cap"><small>Véhicule du jour 7</small><b>${name}</b></div></div>
      <div class="rw-body"><div class="rw-grid">${tiles}</div>
        <button class="rw-get" data-a="claim" ${got ? "disabled" : ""}>${got ? "Reviens demain" : "Récupérer"}</button></div>`;
    root.hidden = false;
    photo();
    setTimeout(sync, 30);
  }
  root.addEventListener("click", (e) => {
    const b = e.target.closest("[data-a]");
    if (!b || b.disabled) return;
    if (b.dataset.a === "close") return close();
    b.disabled = true;
    send("claim");
  });
  addEventListener("resize", () => { if (!root.hidden) photo(); });
  (window.CwBusExt = window.CwBusExt || {}).rew = onData;
})();

/* Crestwood v29 - ELECTRICIEN : intervention sur le lampadaire (page HTML)
   Couper le courant -> devisser la fermeture (4 vis) -> retirer l'ampoule -> choisir la bonne -> la visser
   -> raccorder les 3 fils -> revisser la fermeture -> retablir le courant -> valider.
   Serveur -> HUD : {"m":"bulb","on":1}   |   HUD -> serveur : /c23 bulb ok | quit | shock   (Job_BulbAction) */
(() => {
  "use strict";
  const send = (a) => { try { (window.SampHud || window.AndroidHUD)?.sendChatMessage?.("/c23 bulb " + a); } catch (_) {} };
  const sync = () => { try { window.crestwoodSyncTouchBounds && window.crestwoodSyncTouchBounds(); } catch (_) {} };
  let uid = 0;
  const bulb = (bad, lit) => {
    const k = "g" + (++uid);
    return `<svg viewBox="0 0 80 130" aria-hidden="true"><defs>
      <radialGradient id="${k}a" cx="40%" cy="35%" r="70%"><stop offset="0" stop-color="${lit ? "#fff7cf" : bad ? "#6b6f7a" : "#f4f8ff"}" stop-opacity="${lit ? 1 : bad ? .85 : .55}"/><stop offset="1" stop-color="${lit ? "#ffb52e" : bad ? "#262a33" : "#9fb4d6"}" stop-opacity="${lit ? .95 : bad ? .95 : .35}"/></radialGradient>
      <linearGradient id="${k}b" x1="0" x2="1"><stop offset="0" stop-color="#6b7380"/><stop offset=".45" stop-color="#e3e8f0"/><stop offset="1" stop-color="#5a6270"/></linearGradient></defs>
      <path d="M40 4C19 4 7 20 7 40c0 15 8 23 15 33 3 4 4 8 4 12v6h28v-6c0-4 1-8 4-12 7-10 15-18 15-33C73 20 61 4 40 4z" fill="url(#${k}a)" stroke="${lit ? "#ffe9a0" : "#cfd8e8"}" stroke-width="2"/>
      <ellipse cx="27" cy="26" rx="7" ry="13" fill="#fff" opacity="${bad ? .12 : .4}" transform="rotate(-18 27 26)"/>
      <path d="M33 90V58M47 90V58" stroke="${bad ? "#555" : "#c9a24a"}" stroke-width="2"/>
      <path d="${bad ? "M33 58l4-5 3 6 3-2M43 57l4 3" : "M33 58c2-8 4-8 6 0s4 8 6 0 2-2 2 0"}" fill="none" stroke="${lit ? "#fff" : bad ? "#777" : "#ffc83a"}" stroke-width="${lit ? 3.4 : 2.6}" stroke-linecap="round"/>
      ${bad ? '<path d="M52 12l-7 14 8 7-10 16-3 10" fill="none" stroke="#e8edf7" stroke-width="2" opacity=".85"/>' : ""}
      <rect x="25" y="91" width="30" height="30" rx="4" fill="url(#${k}b)" stroke="#3d4452" stroke-width="2"/>
      <path d="M25 99h30M25 106h30M25 113h30" stroke="#3d4452" stroke-width="2"/><path d="M33 121h14l-2 6H35z" fill="#8a929f" stroke="#3d4452" stroke-width="1.5"/></svg>`;
  };
  const root = document.createElement("section");
  root.id = "cwBulb"; root.className = "bu"; root.hidden = true;
  root.innerHTML = `
    <header class="bu-top"><span class="bu-badge">JOB ÉLECTRICIEN</span><h1>Intervention sur le lampadaire</h1><button type="button" class="bu-x" aria-label="Fermer">&#10005;</button></header>
    <div class="bu-main">
      <div class="bu-card bu-scene"><div class="bu-pole"></div>
        <div class="bu-head" id="buHead"><span class="bu-glow"></span><button type="button" class="bu-sock" id="buSock"></button>
          <div class="bu-cover" id="buCover"><button type="button" class="bu-screw bu-s0" data-s="0"></button><button type="button" class="bu-screw bu-s1" data-s="1"></button><button type="button" class="bu-screw bu-s2" data-s="2"></button><button type="button" class="bu-screw bu-s3" data-s="3"></button></div></div>
        <span class="bu-tag" id="buTag"></span></div>
      <div class="bu-card bu-right">
        <div class="bu-power"><span>Disjoncteur : <b id="buPw"></b></span><button type="button" class="bu-brk" id="buBrk"></button></div>
        <div class="bu-steps" id="buSteps"></div>
        <p class="bu-msg" id="buMsg"></p>
        <div class="bu-work" id="buWork"></div>
      </div>
    </div>`;
  document.body.appendChild(root);
  ["pointerdown", "touchstart", "mousedown"].forEach((e) => root.addEventListener(e, (ev) => ev.stopPropagation()));
  const $ = (s) => root.querySelector(s);
  const STEPS = [["power", "Courant"], ["unscrew", "Fermeture"], ["remove", "Retirer"], ["pick", "Choisir"], ["install", "Visser"], ["wire", "Fils"], ["close", "Refermer"], ["restore", "Courant"]];
  let st, tm = 0, msgOv = "", msgT = 0;

  function fresh() {
    const n = 4, good = Math.floor(Math.random() * n);
    st = { power: true, cover: "on", scr: [1, 1, 1, 1], bulb: "broken", picked: false, sel: null, wires: { phase: 0, neutre: 0, terre: 0 }, bulbs: Array.from({ length: n }, (_, i) => i !== good), finished: false };
  }
  const nw = () => Object.values(st.wires).filter(Boolean).length;
  function phase() {
    if (st.cover === "on") return st.power ? "power" : "unscrew";
    if (st.bulb === "broken") return "remove";
    if (!st.picked) return "pick";
    if (st.bulb === "removed") return "install";
    if (nw() < 3) return "wire";
    if (st.cover !== "done") return "close";
    if (!st.power) return "restore";
    return "done";
  }
  const TXT = {
    power: "Coupe d'abord le courant avec le disjoncteur, puis dévisse la fermeture.",
    unscrew: "Dévisse les 4 vis de la fermeture du lampadaire (touche chaque vis).",
    remove: "Touche l'ampoule grillée pour la retirer de la douille.",
    pick: "Choisis l'ampoule intacte : filament entier, verre sans fissure.",
    install: "Touche la douille vide pour visser l'ampoule neuve.",
    wire: "Raccorde les fils : touche un fil à gauche puis la borne de même couleur.",
    close: "Remets la fermeture et revisse les 4 vis.",
    restore: "Rétablis le courant avec le disjoncteur pour tester.",
    done: "Tout fonctionne ! Valide l'intervention."
  };
  function say(t) { msgOv = t; clearTimeout(msgT); msgT = setTimeout(() => { msgOv = ""; render(); }, 2600); render(); }
  function shock(why) {
    root.classList.remove("shock"); void root.offsetWidth; root.classList.add("shock");
    send("shock"); say("⚡ DÉCHARGE ! " + why + " Coupe le courant d'abord.");
  }
  const live = (why) => { if (st.power) { shock(why); return true; } return false; };

  function render() {
    const ph = phase();
    $("#buPw").textContent = st.power ? "SOUS TENSION (230 V)" : "HORS TENSION";
    $("#buPw").className = st.power ? "on" : "off";
    const b = $("#buBrk"); b.textContent = st.power ? "Couper le courant" : "Rétablir le courant"; b.className = "bu-brk " + (st.power ? "on" : "off");
    const idx = STEPS.findIndex((s) => s[0] === ph);
    $("#buSteps").innerHTML = STEPS.map((s, i) => `<i class="${ph === "done" || i < idx ? "ok" : i === idx ? "on" : ""}">${i + 1}. ${s[1]}</i>`).join("");
    $("#buMsg").textContent = msgOv || TXT[ph];
    // scene
    const cov = $("#buCover");
    cov.classList.toggle("off", st.cover === "off");
    cov.querySelectorAll(".bu-screw").forEach((s, i) => { s.classList.toggle("loose", !st.scr[i]); s.classList.toggle("pulse", (ph === "unscrew" && st.scr[i]) || (ph === "close" && !st.scr[i])); });
    const lit = st.bulb === "installed" && nw() === 3 && st.cover === "done" && st.power;
    $("#buHead").classList.toggle("lit", lit);
    $("#buSock").innerHTML = st.bulb === "broken" ? bulb(true, false) : st.bulb === "installed" ? bulb(false, lit) : "";
    $("#buSock").classList.toggle("hint", ph === "remove" || ph === "install");
    $("#buTag").textContent = st.bulb === "broken" ? "Ampoule grillée" : st.bulb === "removed" ? "Douille vide" : lit ? "Allumée (OK)" : "Ampoule neuve";
    // zone de travail
    const w = $("#buWork");
    if (ph === "pick") {
      w.innerHTML = `<div class="bu-tray">${st.bulbs.map((bad, i) => `<button type="button" class="bu-b${st.picked === i + 1 ? " gone" : ""}" data-i="${i}">${bulb(bad, false)}</button>`).join("")}</div>`;
    } else if (ph === "wire") {
      const L = [["phase", "Phase (L)"], ["neutre", "Neutre (N)"], ["terre", "Terre (PE)"]], R = [["neutre", "Borne N"], ["terre", "Borne PE"], ["phase", "Borne L"]];
      const t = (k, n, side) => `<button type="button" class="bu-term${st.wires[k] ? " con" : ""}${side === "s" && st.sel === k ? " sel" : ""}" data-${side}="${k}"><span class="bu-dot ${k}"></span>${n}</button>`;
      w.innerHTML = `<div class="bu-wires"><div class="bu-col">${L.map((x) => t(x[0], x[1], "s")).join("")}</div>
        <div class="bu-links">${L.map((x) => `<span class="${st.wires[x[0]] ? "ok" : ""}">${st.wires[x[0]] ? x[1].replace(/ \(.*/, "") + " ➔ OK" : "? ➔ ?"}</span>`).join("")}</div>
        <div class="bu-col">${R.map((x) => t(x[0], x[1], "d")).join("")}</div></div>`;
    } else if (ph === "done") {
      w.innerHTML = `<button type="button" class="bu-big" id="buOk">Valider l'intervention</button>`;
    } else w.innerHTML = `<div class="bu-hint">${ph === "power" || ph === "restore" ? "Utilise le bouton du disjoncteur ci-dessus." : ""}</div>`;
  }

  $("#buBrk").addEventListener("click", () => { st.power = !st.power; say(st.power ? "Courant rétabli." : "Secteur sécurisé. Tu peux intervenir."); });
  $("#buCover").addEventListener("click", (e) => {
    const s = e.target.closest(".bu-screw"); if (!s) return; const i = +s.dataset.s;
    if (st.cover === "on") {
      if (live("Tu as touché la fermeture sous tension.")) return;
      st.scr[i] = 0; if (st.scr.every((v) => !v)) { st.cover = "off"; say("Fermeture retirée."); } else render();
    } else if (st.cover === "back") {
      if (live("Tension présente pendant le vissage.")) return;
      st.scr[i] = 1; if (st.scr.every((v) => v)) { st.cover = "done"; say("Fermeture revissée."); } else render();
    } else say("Termine d'abord les étapes précédentes.");
  });
  $("#buSock").addEventListener("click", () => {
    const ph = phase();
    if (ph === "remove") { if (live("Douille sous tension.")) return; st.bulb = "removed"; render(); }
    else if (ph === "install") { if (live("Douille sous tension.")) return; st.bulb = "installed"; render(); }
    else say(ph === "power" || ph === "unscrew" ? "Ouvre d'abord la fermeture." : "Pas maintenant : " + TXT[ph]);
  });
  $("#buWork").addEventListener("click", (e) => {
    const bt = e.target.closest(".bu-b");
    if (bt) {
      const i = +bt.dataset.i;
      if (st.bulbs[i]) { bt.classList.add("shake"); say("Cette ampoule est cassée ! Essaie une autre."); return; }
      st.picked = i + 1; say("Ampoule choisie. Visse-la dans la douille."); return;
    }
    const s = e.target.closest("[data-s]"), d = e.target.closest("[data-d]");
    if (s) { if (live("Ne touche pas les fils sous 230 V.")) return; if (!st.wires[s.dataset.s]) { st.sel = s.dataset.s; render(); } return; }
    if (d) {
      if (live("Court-circuit sur le bornier.")) return;
      if (!st.sel) { say("Touche d'abord un fil à gauche."); return; }
      if (st.sel !== d.dataset.d) { st.sel = null; say("❌ Mauvaise borne ! Même couleur que le fil."); return; }
      st.wires[st.sel] = 1; st.sel = null;
      if (nw() === 3) { st.cover = "back"; st.scr = [0, 0, 0, 0]; say("Raccordement terminé. Remets la fermeture."); } else render();
      return;
    }
    if (e.target.closest("#buOk") && !st.finished) { st.finished = true; say("Intervention validée !"); clearTimeout(tm); tm = setTimeout(() => close("ok"), 1100); }
  });
  function open() { clearTimeout(tm); fresh(); msgOv = ""; render(); if (root.hidden) { root.hidden = false; requestAnimationFrame(() => root.classList.add("show")); } setTimeout(sync, 40); setTimeout(sync, 400); }
  function close(tell) { root.classList.remove("show"); clearTimeout(tm); tm = setTimeout(() => { root.hidden = true; sync(); }, 220); if (tell) send(tell); }
  $(".bu-x").addEventListener("click", () => close("quit"));
  (window.CwBusExt = window.CwBusExt || {}).bulb = function (x) { if (x && x.on) open(); else close(false); };
  window.CwBulb = { open, close };
})();

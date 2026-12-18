/*
 * Objectifs de mission Crestwood (haut droite du HUD).
 *
 * Le serveur envoie ShowPlayerDialog(9650, "@obj", JSON) ; SAMP.java appelle ObjTracker.set(json) :
 *   {"show":1,"t":"LIVREUR","s":"Tournée 2 · Niveau 1","l":[["Monte dans le camion",2],["Livre les colis 1/4",1],["Retourne au dépôt",0]]}
 *   {"show":0}                      -> masque le panneau
 *   état d'une étape : 0 à faire, 1 en cours, 2 terminée
 */
(function () {
  "use strict";

  const box = document.getElementById("objTracker");
  const title = document.getElementById("objTitle");
  const sub = document.getElementById("objSub");
  const list = document.getElementById("objList");
  const root = document.querySelector(".hud-root");
  if (!box || !title || !list) return;

  let last = [];          // étapes reçues au dernier envoi
  let hideTimer = 0;
  let swapTimer = 0;
  let shownKey = "";      // étape actuellement affichée (index + texte)

  function parse(raw) {
    if (raw && typeof raw === "object") return raw;
    try { return JSON.parse(String(raw || "{}")) || {}; } catch (_) { return {}; }
  }

  function hide() {
    box.classList.remove("on");
    root?.classList.remove("obj-on");
    window.clearTimeout(hideTimer);
    window.clearTimeout(swapTimer);
    hideTimer = window.setTimeout(() => { if (!box.classList.contains("on")) box.hidden = true; }, 260);
    last = [];
    shownKey = "";
  }

  // Une seule quête à la fois : la première étape "en cours", sinon la première "à faire",
  // sinon (tout est fini) la dernière.
  function currentIndex(rows) {
    let i = rows.findIndex((r) => r.st === 1);
    if (i < 0) i = rows.findIndex((r) => r.st === 0);
    return i < 0 ? rows.length - 1 : i;
  }

  function draw(text, done, animate) {
    list.replaceChildren();
    const li = document.createElement("li");
    li.className = (done ? "done " : "") + (animate ? "in" : "");
    const mark = document.createElement("i");
    const span = document.createElement("span");
    span.textContent = text;
    li.appendChild(mark);
    li.appendChild(span);
    list.appendChild(li);
  }

  function set(raw) {
    const d = parse(raw);
    if (!d || !Number(d.show) || !Array.isArray(d.l) || !d.l.length) { hide(); return; }
    window.clearTimeout(hideTimer);
    title.textContent = String(d.t || "Mission").slice(0, 40);
    if (sub) sub.textContent = String(d.s || "").slice(0, 60);
    const rows = d.l.slice(0, 8).map((row) => {
      const text = Array.isArray(row) ? row[0] : row && row.t;
      const st = Array.isArray(row) ? Number(row[1]) : Number(row && row.s);
      return { text: String(text || "").slice(0, 60), st: st === 2 ? 2 : st === 1 ? 1 : 0 };
    });
    const idx = currentIndex(rows);
    const cur = rows[idx];
    const key = idx + "|" + cur.text;
    const head = box.querySelector(".obj-head");
    if (head) head.dataset.count = (idx + (cur.st === 2 ? 1 : 0)) + "/" + rows.length;

    const prev = last;
    const prevIdx = prev.length ? currentIndex(prev) : -1;
    last = rows;
    box.hidden = false;
    root?.classList.add("obj-on");
    window.requestAnimationFrame(() => box.classList.add("on"));

    if (key === shownKey) return;                       // rien de neuf : on ne redessine pas
    window.clearTimeout(swapTimer);
    const advanced = shownKey && prev.length && prevIdx >= 0 && prevIdx !== idx && prev[prevIdx].st !== 2;
    if (advanced) {
      // la quête qui vient d'être finie s'affiche cochée un instant, puis la suivante arrive
      draw(prev[prevIdx].text, true, false);
      shownKey = key;
      swapTimer = window.setTimeout(() => draw(cur.text, cur.st === 2, true), 1100);
    } else {
      draw(cur.text, cur.st === 2, !!shownKey);
      shownKey = key;
    }
  }

  window.ObjTracker = { set, hide };
})();

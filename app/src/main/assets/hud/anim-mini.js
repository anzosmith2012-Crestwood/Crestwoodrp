/* =========================================================
   CRESTWOOD v22 - MINI PAGE DES ANIMATIONS (dans le HUD, a droite, sans WebView en plus)
   Le petit bouton d'animations l'ouvre / la ferme. Toucher une tuile = AndroidHUD.playAnim(<cle>) (client C++ CwAnim),
   "Arreter" = AndroidHUD.stopAnim(). Appui long sur une tuile = favori (garde sur le telephone).
   Catalogue = systeme crp_animationsv2 (MTA) : cles = commandes du config.lua.
   ========================================================= */
(() => {
  "use strict";
  const ANIMS = [
    ["ws1", "Style de marche par défaut", "ws"],
    ["ws2", "Style de marche par défaut 2", "ws"],
    ["ws3", "Est. andar Bebado", "ws"],
    ["ws4", "Est. andar Gordo", "ws"],
    ["ws5", "Est. andar Gordo 2", "ws"],
    ["ws6", "Est. andar Gang", "ws"],
    ["ws7", "Est. andar Idoso", "ws"],
    ["ws8", "Est. andar Idoso 2", "ws"],
    ["ws9", "Est. andar SWAT", "ws"],
    ["ws10", "Est. andar Feminino", "ws"],
    ["ws11", "Est. andar Feminino 2", "ws"],
    ["ws12", "Est. andar Feminino 3", "ws"],
    ["ws13", "Est. andar Feminino 4", "ws"],
    ["garrafa", "Garrafa", "ob"],
    ["buque", "Bouquet", "ob"],
    ["camera", "Appareil photo", "ob"],
    ["prancheta", "Prancheta", "ob"],
    ["maleta", "Maleta", "ob"],
    ["anotar", "Anotar", "ob"],
    ["microfone", "Microfone", "ob"],
    ["gtav1", "GTA V 1", "da"],
    ["gtav2", "GTA V 2", "da"],
    ["gtav3", "GTA V 3", "da"],
    ["gtav4", "GTA V 4", "da"],
    ["gtav5", "GTA V 5", "da"],
    ["gtav6", "GTA V 6", "da"],
    ["gtav7", "GTA V 7", "da"],
    ["gtav8", "GTA V 8", "da"],
    ["gtav9", "GTA V 9", "da"],
    ["gtav10", "GTA V 10", "da"],
    ["strip1", "Strip 1", "da"],
    ["strip2", "Strip 2", "da"],
    ["dance1", "Danse 1", "da"],
    ["dance2", "Danse 2", "da"],
    ["dance3", "Danse 3", "da"],
    ["dance4", "Danse 4", "da"],
    ["dance5", "Danse 5", "da"],
    ["dance6", "Danse 6", "da"],
    ["dance7", "Danse 7", "da"],
    ["dance8", "Danse 8", "da"],
    ["dance9", "Danse 9", "da"],
    ["dance10", "Danse 10", "da"],
    ["dance11", "Danse 11", "da"],
    ["dance12", "Danse 12", "da"],
    ["dance13", "Danse 13", "da"],
    ["dance14", "Danse 14", "da"],
    ["dance15", "Danse 15", "da"],
    ["dance16", "Danse 16", "da"],
    ["dance17", "Danse 17", "da"],
    ["dance18", "Danse 18", "da"],
    ["dance19", "Danse 19", "da"],
    ["dance20", "Danse 20", "da"],
    ["dance21", "Danse 21", "da"],
    ["dance22", "Danse 22", "da"],
    ["dance23", "Danse 23", "da"],
    ["dance24", "Danse 24", "da"],
    ["dance25", "Danse 25", "da"],
    ["dance26", "Danse 26", "da"],
    ["dance27", "Danse 27", "da"],
    ["dance28", "Danse 28", "da"],
    ["dance29", "Danse 29", "da"],
    ["dance30", "Danse 30", "da"],
    ["dance31", "Danse 31", "da"],
    ["dance32", "Danse 32", "da"],
    ["dance33", "Danse 33", "da"],
    ["dance34", "Danse 34", "da"],
    ["dance342", "Danse 35", "da"],
    ["pose1", "Pose 1", "li"],
    ["pose2", "Pose 2", "li"],
    ["pose3", "Pose 3", "li"],
    ["pose4", "Pose 4", "li"],
    ["pose5", "Pose 5", "li"],
    ["pose6", "Pose 6", "li"],
    ["pose7", "Pose 7", "li"],
    ["pose8", "Pose 8", "li"],
    ["pose9", "Pose 9", "li"],
    ["pose10", "Pose 10", "li"],
    ["pose11", "Pose 11", "li"],
    ["pose12", "Pose 12", "li"],
    ["pose13", "Pose 13", "li"],
    ["pose14", "Pose 14", "li"],
    ["pose15", "Pose 15", "li"],
    ["cm1", "Casal Masc", "li"],
    ["cf1", "Casal Fem", "li"],
    ["triste", "Triste", "li"],
    ["render", "Rendido", "li"],
    ["render2", "Rendido 2", "li"],
    ["render3", "Rendido 3", "li"],
    ["pensar", "Pensando", "li"],
    ["fumar", "Fumando", "li"],
    ["fumar2", "Fumando 2", "li"],
    ["fumar3", "Fumando 3", "li"],
    ["fumar4", "Fumando 4", "li"],
    ["esperar", "Esperando", "li"],
    ["esperar2", "Esperando 2", "li"],
    ["esperar3", "Esperando 3", "li"],
    ["comemorar", "Comemorando", "li"],
    ["comemorar2", "Comemorando 2", "li"],
    ["cansado", "Cansado", "li"],
    ["rir", "Rindo", "li"],
    ["rap1", "Rap 1", "li"],
    ["rap2", "Rap 2", "li"],
    ["rap3", "Rap 3", "li"],
    ["sejogar", "Se jogar", "li"],
    ["qualfoi", "Qual foi?", "li"],
    ["deitar", "Deitar", "li"],
    ["deitar2", "Allongé sur le ventre", "li"],
    ["ajoelhar", "Ajoelhar", "li"],
    ["massagem", "Massagear", "li"],
    ["podevim", "Viens ici", "li"],
    ["podevim2", "Pro lado", "li"],
    ["pare", "Pare", "li"],
    ["mw", "Moonwalk", "de"],
    ["mortal", "Mortal", "de"],
    ["mortal2", "Mortal 2", "de"],
    ["mortal3", "Mortal 3", "de"],
    ["mortal4", "Mortal 4", "de"],
    ["mortal5", "Mortal 5", "de"],
    ["mortal6", "Mortal 6", "de"],
    ["fazapose", "Fazer pose", "de"],
    ["continencia", "Salut militaire", "de"],
    ["conversar", "Conversando", "de"],
    ["conversar2", "Conversando 2", "de"],
    ["conversar3", "Conversando 3", "de"],
    ["empurrar", "Poussée", "de"],
    ["flexao", "Pompes", "de"],
    ["abdominal", "Abdominal", "de"],
    ["mostrar", "Mostrando", "de"],
    ["dedo", "Doigt d'honneur", "de"],
    ["lamentar", "Lamentando", "de"],
    ["alegrar", "Alegrando", "de"],
    ["alegrar2", "Alegrando 2", "de"],
    ["alegrar3", "Alegrando 3", "de"],
    ["corrida", "Iniciando Corrida", "de"],
    ["relaxar", "Relaxando", "de"],
    ["relaxar2", "Relaxando 2", "de"],
    ["chorar", "Chorando", "de"],
    ["aguardar", "Aguardando", "de"],
    ["apontar", "Apontando", "de"],
    ["sentar", "Sentar", "de"],
    ["sentar2", "Sentar 2", "de"],
    ["sentar3", "Sentar 3", "de"],
    ["sentar4", "Sentar 4", "de"],
    ["sentar5", "Sentar 5", "de"],
    ["sentar6", "Sentar 6", "de"],
    ["sentar7", "Sentar 7", "de"],
    ["sentar8", "Sentar 8", "de"],
    ["sentar9", "Sentar 9", "de"],
    ["sentar10", "Sentar 10", "de"],
    ["sentar11", "Sentar 11", "de"],
    ["sentar12", "Sentar 12", "de"],
    ["sentar13", "Sentar 13", "de"],
    ["sentar14", "Sentar 14", "de"],
    ["sentar15", "Sentar 15", "de"],
    ["sentar16", "Sentar 16", "de"],
    ["sentar17", "Sentar 17", "de"],
    ["punheta", "Punheta", "de"],
    ["mijar", "Mijando", "de"],
    ["vomitar", "Vomitar", "de"]
  ];
  const CATS = [["fav", "★"], ["ws", "Marche"], ["ob", "Objets"], ["da", "Danses"], ["li", "Cool"], ["de", "Sélection"]];
  const FKEY = "cwAnimFav";
  let fav = [], q = "";
  try { fav = JSON.parse(localStorage.getItem(FKEY) || "[]"); if (!Array.isArray(fav)) fav = []; } catch (_) { fav = []; }
  let cat = fav.length ? "fav" : "all", cur = "", lock = 0;

  const root = document.createElement("aside");
  root.className = "cw22-anim";
  root.id = "cwAnimMini";
  root.hidden = true;
  root.setAttribute("aria-label", "Animations");
  root.innerHTML = `
    <header><b>Animations</b><small id="cwAnimCur">Touche une animation</small>
      <button type="button" class="cw22-anim-x" aria-label="Fermer"><svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6 6 18"/></svg></button></header>
    <input class="cw22-anim-q" type="search" placeholder="Rechercher des animations..." autocomplete="off">
    <nav class="cw22-anim-cats"></nav>
    <div class="cw22-anim-grid"></div>
    <footer><button type="button" class="cw22-anim-stop">Arrêter l'animation</button><small>Appui long = favori ★</small></footer>`;
  document.body.appendChild(root);
  const cats = root.querySelector(".cw22-anim-cats"), grid = root.querySelector(".cw22-anim-grid"), curLbl = root.querySelector("#cwAnimCur");
  const sync = () => { try { window.crestwoodSyncTouchBounds && window.crestwoodSyncTouchBounds(); } catch (_) {} };
  const bridge = () => window.SampHud || window.AndroidHUD || null;
  function send(cmd) { try { bridge()?.sendChatMessage?.(cmd); } catch (_) {} }
  // [Crestwood] les animations sont jouees par l'APK (CwAnim, C++) : plus aucune commande envoyee au gamemode.
  function playNative(key) { try { if (window.AndroidHUD && window.AndroidHUD.playAnim) { window.AndroidHUD.playAnim(String(key)); return true; } } catch (_) {} return false; }
  function stopNative() { try { if (window.AndroidHUD && window.AndroidHUD.stopAnim) { window.AndroidHUD.stopAnim(); return true; } } catch (_) {} return false; }

  function renderCats() {
    cats.replaceChildren();
    CATS.forEach(([k, label]) => {
      const b = document.createElement("button");
      b.type = "button";
      b.className = (k === cat ? "on" : "") + (k === "fav" ? " star" : "");
      b.textContent = label;
      b.addEventListener("click", () => { cat = k; renderCats(); renderGrid(); });
      cats.appendChild(b);
    });
  }
  function renderGrid() {
    grid.replaceChildren();
    const list = ANIMS.filter((a) => (!q || a[1].toLowerCase().includes(q)) && (q || cat === "all" || (cat === "fav" ? fav.includes(a[0]) : a[2] === cat)));
    if (!list.length) { const p = document.createElement("p"); p.className = "cw22-anim-empty"; p.textContent = "Aucun favori : appui long sur une animation pour l'ajouter."; grid.appendChild(p); return; }
    list.forEach((a) => {
      const b = document.createElement("button");
      b.type = "button";
      b.className = "cw22-anim-tile" + (a[0] === cur ? " on" : "") + (fav.includes(a[0]) ? " fav" : "");
      b.dataset.k = a[0];
      b.textContent = a[1];   // [v22b] par noms, sans emojis
      grid.appendChild(b);
    });
  }
  // toucher = jouer ; appui long = favori
  let pressT = 0, longDone = false;
  grid.addEventListener("pointerdown", (e) => {
    const b = e.target.closest(".cw22-anim-tile"); if (!b) return;
    e.stopPropagation();
    longDone = false;
    clearTimeout(pressT);
    pressT = setTimeout(() => {
      longDone = true;
      const k = b.dataset.k, i = fav.indexOf(k);
      if (i >= 0) fav.splice(i, 1); else fav.unshift(k);
      try { localStorage.setItem(FKEY, JSON.stringify(fav.slice(0, 18))); } catch (_) {}
      try { navigator.vibrate && navigator.vibrate(18); } catch (_) {}
      renderGrid();
    }, 480);
  });
  grid.addEventListener("pointerup", (e) => {
    clearTimeout(pressT);
    const b = e.target.closest(".cw22-anim-tile"); if (!b || longDone) return;
    const now = Date.now(); if (now < lock) return; lock = now + 500;
    cur = b.dataset.k;
    const a = ANIMS.find((x) => x[0] === cur);
    curLbl.textContent = "En cours : " + (a ? a[1] : cur);
    playNative(cur);
    renderGrid();
  });
  grid.addEventListener("pointercancel", () => clearTimeout(pressT));
  root.querySelector(".cw22-anim-stop").addEventListener("click", () => { cur = ""; curLbl.textContent = "Touche une animation"; stopNative(); renderGrid(); });
  root.querySelector(".cw22-anim-q").addEventListener("input", (e) => { q = e.target.value.trim().toLowerCase(); renderGrid(); });
  root.querySelector(".cw22-anim-x").addEventListener("click", () => toggle(false));
  root.addEventListener("pointerdown", (e) => e.stopPropagation());

  function toggle(force) {
    const on = typeof force === "boolean" ? force : root.hidden;
    if (on) { renderCats(); renderGrid(); root.hidden = false; requestAnimationFrame(() => root.classList.add("show")); }
    else { root.classList.remove("show"); setTimeout(() => { root.hidden = true; sync(); }, 200); }
    document.querySelector(".animations-toggle-button")?.classList.toggle("on", on);
    setTimeout(sync, 30);
    return on;
  }
  window.CwAnim = { toggle, isOpen: () => !root.hidden };
})();

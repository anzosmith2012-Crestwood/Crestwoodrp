/* =========================================================
   CRESTWOOD - PANNEAU DES ANIMATIONS (v2, en français)
   Le bouton d'animations ouvre / ferme le panneau. Toucher une tuile = AndroidHUD.playAnim(<cle>) (client C++ CwAnim),
   "Arrêter" = AndroidHUD.stopAnim(). Étoile ou appui long = favori. Les 12 dernières animations jouées sont gardées.
   Catalogue = crp_animationsv2 : les clés sont les commandes du config.lua (ne pas les renommer).
   ========================================================= */
(() => {
  "use strict";
  // [cle, nom affiché, catégorie]
  const ANIMS = [
    ["ws1", "Marche par défaut", "ws"],
    ["ws2", "Marche par défaut 2", "ws"],
    ["ws3", "Marche ivre", "ws"],
    ["ws4", "Marche corpulente", "ws"],
    ["ws5", "Marche corpulente 2", "ws"],
    ["ws6", "Marche de gangster", "ws"],
    ["ws7", "Marche de vieux", "ws"],
    ["ws8", "Marche de vieux 2", "ws"],
    ["ws9", "Marche SWAT", "ws"],
    ["ws10", "Marche féminine", "ws"],
    ["ws11", "Marche féminine 2", "ws"],
    ["ws12", "Marche féminine 3", "ws"],
    ["ws13", "Marche féminine 4", "ws"],
    ["garrafa", "Bouteille", "ob"],
    ["buque", "Bouquet", "ob"],
    ["camera", "Appareil photo", "ob"],
    ["prancheta", "Planchette", "ob"],
    ["maleta", "Mallette", "ob"],
    ["anotar", "Prendre des notes", "ob"],
    ["microfone", "Micro", "ob"],
    ["gb1", "Danse Goiaba 1", "da"],
    ["gb2", "Danse Goiaba 2", "da"],
    ["gb3", "Danse Goiaba 3", "da"],
    ["gb4", "Danse Goiaba 4", "da"],
    ["gb5", "Danse Goiaba 5", "da"],
    ["gb6", "Danse Goiaba 6", "da"],
    ["gb7", "Danse Goiaba 7", "da"],
    ["gb8", "Danse Goiaba 8", "da"],
    ["gb9", "Danse Goiaba 9", "da"],
    ["gb10", "Danse Goiaba 10", "da"],
    ["gtav1", "Danse GTA V 1", "da"],
    ["gtav2", "Danse GTA V 2", "da"],
    ["gtav3", "Danse GTA V 3", "da"],
    ["gtav4", "Danse GTA V 4", "da"],
    ["gtav5", "Danse GTA V 5", "da"],
    ["gtav6", "Danse GTA V 6", "da"],
    ["gtav7", "Danse GTA V 7", "da"],
    ["gtav8", "Danse GTA V 8", "da"],
    ["gtav9", "Danse GTA V 9", "da"],
    ["gtav10", "Danse GTA V 10", "da"],
    ["strip1", "Strip-tease 1", "da"],
    ["strip2", "Strip-tease 2", "da"],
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
    ["mw", "Moonwalk", "da"],
    ["pose1", "Pose 1", "po"],
    ["pose2", "Pose 2", "po"],
    ["pose3", "Pose 3", "po"],
    ["pose4", "Pose 4", "po"],
    ["pose5", "Pose 5", "po"],
    ["pose6", "Pose 6", "po"],
    ["pose7", "Pose 7", "po"],
    ["pose8", "Pose 8", "po"],
    ["pose9", "Pose 9", "po"],
    ["pose10", "Pose 10", "po"],
    ["pose11", "Pose 11", "po"],
    ["pose12", "Pose 12", "po"],
    ["pose13", "Pose 13", "po"],
    ["pose14", "Pose 14", "po"],
    ["pose15", "Pose 15", "po"],
    ["cm1", "Couple (homme)", "po"],
    ["cf1", "Couple (femme)", "po"],
    ["fazapose", "Prendre la pose", "po"],
    ["deitar", "Allongé sur le dos", "as"],
    ["deitar2", "Allongé sur le ventre", "as"],
    ["ajoelhar", "S'agenouiller", "as"],
    ["relaxar", "Se détendre", "as"],
    ["relaxar2", "Se détendre 2", "as"],
    ["sentar", "Assis", "as"],
    ["sentar2", "Assis 2", "as"],
    ["sentar3", "Assis 3", "as"],
    ["sentar4", "Assis 4", "as"],
    ["sentar5", "Assis 5", "as"],
    ["sentar6", "Assis 6", "as"],
    ["sentar7", "Assis 7", "as"],
    ["sentar8", "Assis 8", "as"],
    ["sentar9", "Assis 9", "as"],
    ["sentar10", "Assis 10", "as"],
    ["sentar11", "Assis 11", "as"],
    ["sentar12", "Assis 12", "as"],
    ["sentar13", "Assis 13", "as"],
    ["sentar14", "Assis 14", "as"],
    ["sentar15", "Assis 15", "as"],
    ["sentar16", "Assis 16", "as"],
    ["sentar17", "Assis 17", "as"],
    ["render", "Se rendre", "ge"],
    ["render2", "Se rendre 2", "ge"],
    ["render3", "Se rendre 3", "ge"],
    ["esperar", "Attendre", "ge"],
    ["esperar2", "Attendre 2", "ge"],
    ["esperar3", "Attendre 3", "ge"],
    ["qualfoi", "Un problème ?", "ge"],
    ["podevim", "Viens ici", "ge"],
    ["podevim2", "Va sur le côté", "ge"],
    ["pare", "Stop", "ge"],
    ["continencia", "Salut militaire", "ge"],
    ["conversar", "Discuter", "ge"],
    ["conversar2", "Discuter 2", "ge"],
    ["conversar3", "Discuter 3", "ge"],
    ["empurrar", "Pousser", "ge"],
    ["mostrar", "Montrer", "ge"],
    ["dedo", "Doigt d'honneur", "ge"],
    ["aguardar", "Patienter", "ge"],
    ["apontar", "Menacer", "ge"],
    ["triste", "Triste", "em"],
    ["pensar", "Réfléchir", "em"],
    ["comemorar", "Célébrer", "em"],
    ["comemorar2", "Célébrer 2", "em"],
    ["cansado", "Fatigué", "em"],
    ["rir", "Rire", "em"],
    ["lamentar", "Se lamenter", "em"],
    ["alegrar", "Joie", "em"],
    ["alegrar2", "Joie 2", "em"],
    ["alegrar3", "Joie 3", "em"],
    ["chorar", "Pleurer", "em"],
    ["sejogar", "Se jeter au sol", "sp"],
    ["massagem", "Massage cardiaque", "sp"],
    ["mortal", "Acrobatie", "sp"],
    ["mortal2", "Acrobatie 2", "sp"],
    ["mortal3", "Acrobatie 3", "sp"],
    ["mortal4", "Acrobatie 4", "sp"],
    ["mortal5", "Acrobatie 5", "sp"],
    ["mortal6", "Acrobatie 6", "sp"],
    ["flexao", "Pompes", "sp"],
    ["abdominal", "Abdominaux", "sp"],
    ["corrida", "Départ de course", "sp"],
    ["fumar", "Fumer", "di"],
    ["fumar2", "Fumer 2", "di"],
    ["fumar3", "Fumer 3", "di"],
    ["fumar4", "Fumer 4", "di"],
    ["rap1", "Rap 1", "di"],
    ["rap2", "Rap 2", "di"],
    ["rap3", "Rap 3", "di"],
    ["punheta", "Masturbation", "di"],
    ["mijar", "Uriner", "di"],
    ["vomitar", "Vomir", "di"],
    ["cruzar", "Bras croisés", "po"],
    ["cruzar2", "Bras croisés 2", "po"],
    ["cruzar3", "Bras croisés 3", "po"],
    ["cruzar4", "Bras croisés 4", "po"],
    ["cint", "Main à la hanche", "po"],
    ["cint2", "Mains à la hanche 2", "po"],
    ["colete", "Mains au gilet", "po"],
    ["cont", "Salut militaire 2", "ge"],
    ["amem", "Amen", "ge"],
    ["parma", "Tenir une arme", "po"],
    ["parma2", "Tenir une arme 2", "po"],
    ["parma3", "Tenir un pistolet", "po"],
    ["xiu", "Chut", "ge"],
    ["pm", "Posture police", "po"],
    ["assovio", "Siffler", "ge"],
    ["pensativo", "Pensif", "po"],
    ["caixa", "Porter une caisse", "ob"],
    ["radinho", "Parler à la radio", "ob"],
    ["radinho2", "Parler à la radio 2", "ge"],
    ["placa", "Tenir une pancarte", "ob"],
    ["saco", "Sac poubelle", "ob"],
    ["guardachuva", "Parapluie", "ob"],
    ["prancha", "Planche de surf", "ob"],
    ["violao", "Guitare", "ob"],
    ["carrinho", "Chariot", "ob"],
    ["comprimentar", "Poignée de main", "ge"],
    ["conversando", "Conversation", "ge"],
    ["conversando2", "Conversation 2", "ge"],
    ["empurrao", "Bousculade", "ge"]
  ];
  const CATS = [
    ["fav", "★ Favoris"], ["rec", "Récents"], ["all", "Tout"], ["ws", "Marche"], ["ob", "Objets"], ["da", "Danses"],
    ["po", "Poses"], ["as", "Assis / Allongé"], ["ge", "Gestes"], ["em", "Émotions"], ["sp", "Sport"], ["di", "Divers"]
  ];
  // Pas encore gérées par le client : on prévient au lieu de ne rien faire.
  const unsupported = (k) => /^ws\d+$/.test(k);

  const FKEY = "cwAnimFav", RKEY = "cwAnimRecent", CKEY = "cwAnimCat";
  const load = (k) => { try { const v = JSON.parse(localStorage.getItem(k) || "[]"); return Array.isArray(v) ? v : []; } catch (_) { return []; } };
  const save = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch (_) {} };
  const norm = (s) => String(s).toLowerCase().normalize("NFD").replace(/[\u0300-\u036f]/g, "");

  let fav = load(FKEY), rec = load(RKEY), q = "", cur = "", lock = 0;
  let cat = "all";
  try { cat = localStorage.getItem(CKEY) || ""; } catch (_) {}
  if (!CATS.some((c) => c[0] === cat)) cat = fav.length ? "fav" : "all";
  const byKey = new Map(ANIMS.map((a) => [a[0], a]));

  const root = document.createElement("aside");
  root.className = "cwap";
  root.id = "cwAnimMini";          // utilisé par hud.js (zone tactile "animpanel")
  root.hidden = true;
  root.setAttribute("aria-label", "Animations");
  root.innerHTML = `
    <header class="cwap-head">
      <div class="cwap-title"><b>Animations</b><small class="cwap-status">Touche une animation pour la jouer</small></div>
      <button type="button" class="cwap-x" aria-label="Fermer"><svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6 6 18"/></svg></button>
    </header>
    <label class="cwap-search"><svg viewBox="0 0 24 24"><circle cx="11" cy="11" r="6.5"/><path d="M16 16l4.5 4.5"/></svg>
      <input type="search" placeholder="Rechercher (danse, fumer, assis…)" autocomplete="off" autocapitalize="off" spellcheck="false"></label>
    <nav class="cwap-cats" aria-label="Catégories"></nav>
    <div class="cwap-grid" role="list"></div>
    <footer class="cwap-foot"><button type="button" class="cwap-stop">Arrêter l'animation</button></footer>`;
  document.body.appendChild(root);
  const cats = root.querySelector(".cwap-cats"), grid = root.querySelector(".cwap-grid"), status = root.querySelector(".cwap-status");
  const input = root.querySelector(".cwap-search input");
  const sync = () => { try { window.crestwoodSyncTouchBounds && window.crestwoodSyncTouchBounds(); } catch (_) {} };

  // [Crestwood] les animations sont jouées par l'APK (CwAnim, C++) : aucune commande n'est envoyée au gamemode.
  const hasNative = () => !!(window.AndroidHUD && window.AndroidHUD.playAnim);
  function playNative(key) { try { if (hasNative()) { window.AndroidHUD.playAnim(String(key)); return true; } } catch (_) {} return false; }
  function stopNative() { try { if (window.AndroidHUD && window.AndroidHUD.stopAnim) { window.AndroidHUD.stopAnim(); return true; } } catch (_) {} return false; }
  const say = (t) => { status.textContent = t; };
  const idle = () => say("Touche une animation pour la jouer");

  function count(c) {
    if (c === "fav") return fav.filter((k) => byKey.has(k)).length;
    if (c === "rec") return rec.filter((k) => byKey.has(k)).length;
    if (c === "all") return ANIMS.length;
    return ANIMS.filter((a) => a[2] === c).length;
  }
  function renderCats() {
    cats.replaceChildren();
    CATS.forEach(([k, label]) => {
      const b = document.createElement("button");
      b.type = "button";
      b.className = "cwap-cat" + (k === cat && !q ? " on" : "");
      b.dataset.c = k;
      b.innerHTML = `<span></span><i>${count(k)}</i>`;
      b.firstChild.textContent = label;
      cats.appendChild(b);
    });
    const on = cats.querySelector(".on");
    if (on && on.scrollIntoView) { try { on.scrollIntoView({ block: "nearest", inline: "center" }); } catch (_) {} }
  }
  function listFor() {
    if (q) { const n = norm(q); return ANIMS.filter((a) => norm(a[1]).includes(n) || a[0].includes(n)); }
    if (cat === "fav") return fav.map((k) => byKey.get(k)).filter(Boolean);
    if (cat === "rec") return rec.map((k) => byKey.get(k)).filter(Boolean);
    if (cat === "all") return ANIMS;
    return ANIMS.filter((a) => a[2] === cat);
  }
  function emptyText() {
    if (q) return "Aucune animation ne correspond à « " + q + " ».";
    if (cat === "fav") return "Aucun favori. Touche l'étoile d'une animation pour l'ajouter.";
    if (cat === "rec") return "Rien de joué pour l'instant.";
    return "Aucune animation.";
  }
  function renderGrid() {
    grid.replaceChildren();
    const list = listFor();
    if (!list.length) { const p = document.createElement("p"); p.className = "cwap-empty"; p.textContent = emptyText(); grid.appendChild(p); return; }
    const frag = document.createDocumentFragment();
    list.forEach((a) => {
      const item = document.createElement("div");
      item.className = "cwap-tile" + (a[0] === cur ? " on" : "") + (unsupported(a[0]) ? " soon" : "");
      item.setAttribute("role", "listitem");
      item.dataset.k = a[0];
      const play = document.createElement("button");
      play.type = "button"; play.className = "cwap-play"; play.dataset.act = "play"; play.textContent = a[1];
      const star = document.createElement("button");
      star.type = "button"; star.className = "cwap-star" + (fav.includes(a[0]) ? " on" : ""); star.dataset.act = "fav";
      star.setAttribute("aria-label", "Favori"); star.setAttribute("aria-pressed", fav.includes(a[0]) ? "true" : "false");
      star.textContent = "★";
      item.append(play, star);
      frag.appendChild(item);
    });
    grid.appendChild(frag);
  }
  const refresh = () => { renderCats(); renderGrid(); };

  function toggleFav(k) {
    const i = fav.indexOf(k);
    if (i >= 0) fav.splice(i, 1); else fav.unshift(k);
    fav = fav.slice(0, 24); save(FKEY, fav);
    try { navigator.vibrate && navigator.vibrate(16); } catch (_) {}
    refresh();
  }
  function play(k) {
    const a = byKey.get(k); if (!a) return;
    const t = Date.now(); if (t < lock) return; lock = t + 450;
    if (unsupported(k)) { say(a[1] + " : bientôt disponible"); return; }
    if (!playNative(k)) { say("Animations indisponibles pour le moment"); return; }
    cur = k;
    rec = [k].concat(rec.filter((x) => x !== k)).slice(0, 12); save(RKEY, rec);
    say("En cours : " + a[1]);
    refresh();
  }

  // Toucher = jouer (sauf si le doigt a fait défiler la liste) ; étoile ou appui long = favori.
  let down = null, pressT = 0, longDone = false;
  grid.addEventListener("pointerdown", (e) => {
    const tile = e.target.closest(".cwap-tile"); if (!tile) return;
    e.stopPropagation();
    down = { x: e.clientX, y: e.clientY, k: tile.dataset.k, act: e.target.closest("[data-act]")?.dataset.act || "play" };
    longDone = false; clearTimeout(pressT);
    if (down.act === "play") pressT = setTimeout(() => { longDone = true; toggleFav(down.k); }, 520);
  });
  grid.addEventListener("pointermove", (e) => {
    if (down && Math.hypot(e.clientX - down.x, e.clientY - down.y) > 8) { clearTimeout(pressT); down = null; }
  });
  grid.addEventListener("pointerup", () => {
    clearTimeout(pressT);
    const d = down; down = null;
    if (!d || longDone) return;
    if (d.act === "fav") toggleFav(d.k); else play(d.k);
  });
  grid.addEventListener("pointercancel", () => { clearTimeout(pressT); down = null; });

  cats.addEventListener("click", (e) => {
    const b = e.target.closest(".cwap-cat"); if (!b) return;
    cat = b.dataset.c; q = ""; input.value = ""; try { localStorage.setItem(CKEY, cat); } catch (_) {}
    refresh(); grid.scrollTop = 0;
  });
  input.addEventListener("input", () => { q = input.value.trim(); refresh(); grid.scrollTop = 0; });
  root.querySelector(".cwap-stop").addEventListener("click", () => { cur = ""; idle(); stopNative(); renderGrid(); });
  root.querySelector(".cwap-x").addEventListener("click", () => toggle(false));
  root.addEventListener("pointerdown", (e) => e.stopPropagation());

  function toggle(force) {
    const on = typeof force === "boolean" ? force : root.hidden;
    if (on) { refresh(); root.hidden = false; requestAnimationFrame(() => root.classList.add("show")); }
    else { input.blur(); root.classList.remove("show"); setTimeout(() => { root.hidden = true; sync(); }, 200); }
    document.querySelector(".animations-toggle-button")?.classList.toggle("on", on);
    setTimeout(sync, 30);
    return on;
  }
  window.CwAnim = { toggle, isOpen: () => !root.hidden };
})();

/* =====================================================================
   Crestwood v18 · CLAVIER DE JEU + PHRASES ENREGISTRÉES (macros)
   - s'ouvre avec le chat (bouton chat près de la carte) à la place du clavier Android ;
   - AZERTY, majuscules, chiffres / accents, appui long sur e a u i o c = accent (é à ù î ô ç),
     appui long sur ⌫ = effacement continu ;
   - barre de phrases : toucher = envoyer tout de suite, maintenir = mettre dans la saisie pour la modifier,
     « + » = enregistrer le texte en cours, ✎ = mode suppression. Gardé sur le téléphone (localStorage).
   - touche ⌨ = clavier Android pour ce message (émojis, autres langues).
   hud.js appelle CwKb.open() / CwKb.close() depuis setChatComposer().
   ===================================================================== */
(() => {
  "use strict";
  const input = document.querySelector(".floating-chat-composer input");
  const form = document.querySelector(".floating-chat-composer");
  if (!input || !form) return;

  const KEY = "cw.kb.macros";
  const MAX_MACROS = 24;
  const MAX_LEN = 128;
  const DEFAULTS = ["Bonjour tout le monde !", "Merci beaucoup !", "/me ", "/do ", "J'arrive, 2 minutes.", "Bien reçu."];
  const ACCENT = { e: "é", a: "à", u: "ù", i: "î", o: "ô", c: "ç", E: "É", A: "À", U: "Ù", I: "Î", O: "Ô", C: "Ç" };
  const L1 = ["azertyuiop", "qsdfghjklm", "wxcvbn'"];
  const L2 = ["1234567890", "éèêàçùôî!?", "-_():;\"@"];

  let macros = [];
  try { macros = JSON.parse(window.localStorage.getItem(KEY) || "null"); } catch (_) { macros = null; }
  if (!Array.isArray(macros)) macros = DEFAULTS.slice();
  macros = macros.filter((m) => typeof m === "string" && m.trim()).slice(0, MAX_MACROS);

  let layer = 0, shift = 0, editMode = false, isOpen = false, nativeOnce = false;

  const kb = document.createElement("section");
  kb.className = "cw-kb";
  kb.id = "cwKb";
  kb.hidden = true;
  kb.setAttribute("aria-label", "Clavier Crestwood");
  kb.innerHTML = `
    <div class="cw-kb-macros">
      <span class="cw-kb-tag">PHRASES</span>
      <div class="cw-kb-chips" id="cwKbChips"></div>
      <button type="button" class="cw-kb-mbtn" data-kb="save" aria-label="Enregistrer la phrase">+</button>
      <button type="button" class="cw-kb-mbtn" data-kb="edit" aria-label="Gérer les phrases">✎</button>
      <button type="button" class="cw-kb-mbtn" data-kb="hide" aria-label="Fermer le chat">✕</button>
    </div>
    <div class="cw-kb-keys" id="cwKbKeys"></div>`;
  document.querySelector(".hud-root")?.appendChild(kb);
  const keys = kb.querySelector("#cwKbKeys");
  const chips = kb.querySelector("#cwKbChips");

  const save = () => { try { window.localStorage.setItem(KEY, JSON.stringify(macros)); } catch (_) {} };
  const buzz = (ms) => { if (navigator.vibrate) { try { navigator.vibrate(ms); } catch (_) {} } };
  const hold = (e) => { e.stopPropagation(); };

  function insert(txt) {
    const v = input.value;
    if (v.length + txt.length > MAX_LEN) return;
    input.value = v + txt;
    input.dispatchEvent(new Event("input", { bubbles: true }));
    input.scrollLeft = input.scrollWidth;
    if (shift === 1) { shift = 0; render(); }
  }
  function backspace() {
    const v = input.value;
    if (!v) return;
    input.value = Array.from(v).slice(0, -1).join("");
    input.dispatchEvent(new Event("input", { bubbles: true }));
  }
  function submit() {
    if (!input.value.trim()) return;
    if (typeof form.requestSubmit === "function") form.requestSubmit();
    else form.dispatchEvent(new Event("submit", { cancelable: true, bubbles: true }));
  }
  function sendText(t) {
    input.value = t;
    submit();
  }

  function keyBtn(label, cls, onTap, onLong) {
    const b = document.createElement("button");
    b.type = "button";
    b.className = "cw-kb-key" + (cls ? " " + cls : "");
    b.textContent = label;
    let t = 0, longDone = false, rep = 0;
    const clear = () => { window.clearTimeout(t); window.clearInterval(rep); b.classList.remove("down"); };
    b.addEventListener("pointerdown", (e) => {
      hold(e);
      e.preventDefault();
      longDone = false;
      b.classList.add("down");
      if (onLong) t = window.setTimeout(() => { longDone = true; onLong(b, (fn) => { rep = window.setInterval(fn, 60); }); }, 380);
    });
    b.addEventListener("pointerup", (e) => { hold(e); const wasLong = longDone; clear(); if (!wasLong) { buzz(8); onTap(b); } });
    b.addEventListener("pointerleave", clear);
    b.addEventListener("pointercancel", clear);
    b.addEventListener("touchstart", hold, { passive: true });
    b.addEventListener("click", (e) => { e.preventDefault(); e.stopPropagation(); });
    return b;
  }

  function row(cls) { const r = document.createElement("div"); r.className = "cw-kb-row" + (cls ? " " + cls : ""); keys.appendChild(r); return r; }

  function render() {
    keys.replaceChildren();
    const src = layer === 0 ? L1 : L2;
    src.forEach((line, i) => {
      const r = row("r" + i);
      if (i === 2) {
        if (layer === 0) r.appendChild(keyBtn(shift === 2 ? "⇪" : "⇧", "fn" + (shift ? " on" : ""), () => { shift = shift === 0 ? 1 : (shift === 1 ? 2 : 0); render(); }));
        else r.appendChild(keyBtn("=+", "fn", () => insert("+")));
      }
      Array.from(line).forEach((ch) => {
        const c = layer === 0 && shift ? ch.toUpperCase() : ch;
        const acc = ACCENT[c];
        r.appendChild(keyBtn(c, "", () => insert(c), acc ? (b) => { buzz(14); insert(acc); } : null));
      });
      if (i === 2) r.appendChild(keyBtn("⌫", "fn wide1", () => backspace(), (b, repeat) => { backspace(); repeat(backspace); }));
    });
    const r = row("r3");
    r.appendChild(keyBtn(layer === 0 ? "?123" : "ABC", "fn wide1", () => { layer = layer ? 0 : 1; render(); }));
    r.appendChild(keyBtn("/", "", () => insert("/")));
    r.appendChild(keyBtn(",", "", () => insert(",")));
    r.appendChild(keyBtn("espace", "space", () => insert(" ")));
    r.appendChild(keyBtn(".", "", () => insert(".")));
    r.appendChild(keyBtn("⌨", "fn", () => useAndroidKeyboard()));
    r.appendChild(keyBtn("ENVOYER", "send", () => submit()));
  }

  function renderChips() {
    chips.replaceChildren();
    kb.classList.toggle("editing", editMode);
    if (!macros.length) {
      const e = document.createElement("span");
      e.className = "cw-kb-empty";
      e.textContent = "Écris une phrase puis touche + pour l'enregistrer";
      chips.appendChild(e);
      return;
    }
    macros.forEach((m, i) => {
      const c = document.createElement("button");
      c.type = "button";
      c.className = "cw-kb-chip";
      c.textContent = m.length > 26 ? m.slice(0, 25) + "…" : m;
      c.title = m;
      let t = 0, longDone = false;
      c.addEventListener("pointerdown", (e) => {
        hold(e);
        longDone = false;
        if (editMode) return;
        t = window.setTimeout(() => { longDone = true; buzz(16); input.value = m; input.dispatchEvent(new Event("input", { bubbles: true })); }, 420);
      });
      const end = () => window.clearTimeout(t);
      c.addEventListener("pointerleave", end);
      c.addEventListener("pointercancel", end);
      c.addEventListener("click", (e) => {
        e.preventDefault(); e.stopPropagation(); end();
        if (editMode) { macros.splice(i, 1); save(); renderChips(); return; }
        if (longDone) return;
        buzz(10);
        // une phrase qui finit par un espace (ex. "/me ") se complète avant l'envoi
        if (/\s$/.test(m)) { input.value = m; input.dispatchEvent(new Event("input", { bubbles: true })); }
        else sendText(m);
      });
      chips.appendChild(c);
    });
  }

  kb.querySelectorAll(".cw-kb-mbtn").forEach((b) => {
    b.addEventListener("pointerdown", hold);
    b.addEventListener("click", (e) => {
      e.preventDefault(); e.stopPropagation();
      const a = b.dataset.kb;
      if (a === "save") {
        const v = input.value.trim().slice(0, MAX_LEN);
        if (!v) { flash("Écris d'abord la phrase à garder"); return; }
        if (!macros.includes(v)) { macros.unshift(v); macros = macros.slice(0, MAX_MACROS); save(); }
        editMode = false;
        renderChips();
        flash("Phrase enregistrée");
      } else if (a === "edit") {
        editMode = !editMode;
        renderChips();
        if (editMode) flash("Touche une phrase pour la supprimer");
      } else if (a === "hide") {
        window.CwHudChat?.close?.();
      }
    });
  });

  let flashT = 0;
  function flash(msg) {
    kb.dataset.flash = msg;
    kb.classList.add("flash");
    window.clearTimeout(flashT);
    flashT = window.setTimeout(() => kb.classList.remove("flash"), 1600);
  }

  function useAndroidKeyboard() {
    nativeOnce = true;
    close();
    input.readOnly = false;
    input.removeAttribute("inputmode");
    try { input.focus({ preventScroll: true }); } catch (_) { input.focus(); }
    window.SampHud?.showAndroidKeyboard?.();
  }

  function open() {
    if (nativeOnce) return false;          // ce message : clavier Android demandé
    isOpen = true;
    input.readOnly = true;
    input.setAttribute("inputmode", "none");
    input.blur();
    kb.hidden = false;
    document.body.classList.add("cw-kb-open");
    editMode = false;
    layer = 0; shift = 0;
    render();
    renderChips();
    window.setTimeout(() => window.crestwoodSyncTouchBounds?.(), 30);
    return true;
  }
  function close() {
    isOpen = false;
    kb.hidden = true;
    document.body.classList.remove("cw-kb-open");
    window.setTimeout(() => window.crestwoodSyncTouchBounds?.(), 30);
  }
  // le chat se ferme : on revient au clavier Crestwood pour le prochain message
  function reset() { nativeOnce = false; input.readOnly = false; input.removeAttribute("inputmode"); close(); }

  kb.addEventListener("pointerdown", hold);
  kb.addEventListener("touchstart", hold, { passive: true });
  window.CwKb = { open, close: reset, isOpen: () => isOpen, element: kb };
})();

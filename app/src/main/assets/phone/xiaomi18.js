/* =====================================================================
   XIAOMI 18 PRO MAX - couche comportement (HyperOS)
   - Hyper Island (camera selfie qui s'agrandit)
   - horloge d'ecran de verrouillage, bouton marche (verrouille / reveille)
   - navigation par gestes (barre en bas + balayage depuis les bords)
   - animations d'ouverture depuis l'icone, apparition de l'accueil
   - VERROUILLAGE PAR CODE : PIN 4 / 6 chiffres ou mot de passe, enregistre
     automatiquement (localStorage + sauvegarde Android via store.js)
   Charge APRES index.html / net.js / store.js. Ne modifie aucune donnee serveur.
   ===================================================================== */
(function () {
  "use strict";
  var $ = function (id) { return document.getElementById(id); };
  var scr = $("screen"), lockEl = $("lock"), homeEl = $("home");
  if (!scr || !lockEl || !homeEl) return;

  document.title = "Xiaomi 18 Pro Max";

  /* ------------------------------------------------------------ utilitaires */
  var LK = "cwPhoneLock.v1";      // reglage du verrouillage (miroite par store.js)
  var TK = "cwPhoneLockTry.v1";   // essais rates (reste local)
  var ls = {
    get: function (k) { try { return window.localStorage.getItem(k); } catch (e) { return null; } },
    set: function (k, v) { try { window.localStorage.setItem(k, v); } catch (e) { /* plein */ } },
    del: function (k) { try { window.localStorage.removeItem(k); } catch (e) { /* idem */ } }
  };
  function zoom() { return parseFloat(getComputedStyle(document.documentElement).getPropertyValue("--phone-zoom")) || 1; }
  function call(name) { var f = window[name]; if (typeof f === "function") { try { return f.apply(null, Array.prototype.slice.call(arguments, 1)); } catch (e) { /* ignore */ } } }

  var IC = {
    lock: '<svg viewBox="0 0 24 24"><rect x="5" y="10.5" width="14" height="10" rx="2.5"/><path d="M8 10.5V8a4 4 0 018 0v2.5"/></svg>',
    unlock: '<svg viewBox="0 0 24 24"><rect x="5" y="10.5" width="14" height="10" rx="2.5"/><path d="M8 10.5V8a4 4 0 017.6-1.700"/></svg>',
    check: '<svg viewBox="0 0 24 24"><path d="M5 12.500l4.500 4.500L19 7.500"/></svg>',
    x: '<svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg>',
    back: '<svg viewBox="0 0 24 24"><path d="M15 5l-7 7 7 7"/></svg>',
    del: '<svg viewBox="0 0 24 24"><path d="M21 5H9l-6 7 6 7h12a1 1 0 001-1V6a1 1 0 00-1-1z"/><path d="M13 10l4 4M17 10l-4 4"/></svg>',
    eye: '<svg viewBox="0 0 24 24"><path d="M2 12s3.600-7 10-7 10 7 10 7-3.600 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/></svg>',
    eyeOff: '<svg viewBox="0 0 24 24"><path d="M3 3l18 18M10.600 5.100A9.500 9.500 0 0112 5c6.400 0 10 7 10 7a17 17 0 01-3.200 4M6.300 6.300A17 17 0 002 12s3.600 7 10 7a9.600 9.600 0 004-.9"/><path d="M9.900 9.900a3 3 0 004.200 4.200"/></svg>'
  };

  /* ------------------------------------------------------------ Hyper Island */
  var island = document.querySelector(".island");
  var islT = 0;
  function ping(kind, text, ms) {
    if (!island) return;
    var box = island.querySelector(".isl");
    if (!box) { box = document.createElement("span"); box.className = "isl"; island.appendChild(box); }
    var icon = kind === "err" ? IC.x : kind === "ok" ? IC.check : kind === "unlock" ? IC.unlock : IC.lock;
    box.innerHTML = icon + "<span></span>";
    box.lastChild.textContent = text;
    island.classList.remove("ok", "err");
    if (kind === "ok" || kind === "unlock") island.classList.add("ok");
    if (kind === "err") { void island.offsetWidth; island.classList.add("err"); }
    island.classList.add("open");
    clearTimeout(islT);
    islT = setTimeout(function () { island.classList.remove("open", "ok", "err"); }, ms || 1800);
  }

  /* ------------------------------------------------------------ barre d'etat : 5G */
  (function () {
    var b = document.querySelector("#sbCell b");
    if (b) b.textContent = "5G";
    var orig = window.ccSync;
    if (typeof orig === "function") {
      window.ccSync = function () {
        var r = orig.apply(this, arguments);
        var t = $("ccDataTxt");
        if (t && typeof devSettings !== "undefined" && devSettings.mobile) t.textContent = "5G";
        return r;
      };
    }
    var head = document.querySelector(".ccHeadBtns");
    if (head && !head.querySelector(".ccLockBtn")) {
      var lb = document.createElement("div");
      lb.className = "ccRoundBtn ccLockBtn";
      lb.innerHTML = '<svg class="i"><use href="#i-lock"/></svg>';
      lb.onclick = function () { call("closeCC"); lockNow(); };
      head.insertBefore(lb, head.firstChild);
    }
  })();

  /* ------------------------------------------------------------ horloge d'ecran de verrouillage */
  var l18 = document.createElement("div");
  l18.className = "lock18";
  l18.innerHTML = '<img class="lockLogo" src="crestwood-logo.png" alt="Crestwood Roleplay"><div class="d"></div><div class="t"><span></span><span></span></div>';
  lockEl.appendChild(l18);
  function clock() {
    var d = new Date();
    var h = ("0" + d.getHours()).slice(-2), m = ("0" + d.getMinutes()).slice(-2);
    var sp = l18.querySelectorAll(".t span");
    if (sp[0].textContent !== h) sp[0].textContent = h;
    if (sp[1].textContent !== m) sp[1].textContent = m;
    var dt = d.toLocaleDateString("fr-FR", { weekday: "long", day: "numeric", month: "long" }); dt = dt.charAt(0).toUpperCase() + dt.slice(1);
    var de = l18.querySelector(".d");
    if (de.textContent !== dt) de.textContent = dt;
  }
  clock();
  setInterval(function () { if (!document.hidden) clock(); }, 1000);
  function replayLockAnim() {
    l18.style.animation = "none"; void l18.offsetWidth; l18.style.animation = "";
    var n = $("lockNotifs");
    if (n) Array.prototype.forEach.call(n.children, function (c) { c.style.animation = "none"; void c.offsetWidth; c.style.animation = ""; });
    scr.classList.remove("glare"); void scr.offsetWidth; scr.classList.add("glare");
  }

  /* ------------------------------------------------------------ stockage du code */
  function h53(str, seed) {
    var h1 = 0xdeadbeef ^ seed, h2 = 0x41c6ce57 ^ seed, ch;
    for (var i = 0; i < str.length; i++) {
      ch = str.charCodeAt(i);
      h1 = Math.imul(h1 ^ ch, 2654435761);
      h2 = Math.imul(h2 ^ ch, 1597334677);
    }
    h1 = Math.imul(h1 ^ (h1 >>> 16), 2246822507) ^ Math.imul(h2 ^ (h2 >>> 13), 3266489909);
    h2 = Math.imul(h2 ^ (h2 >>> 16), 2246822507) ^ Math.imul(h1 ^ (h1 >>> 13), 3266489909);
    return (4294967296 * (2097151 & h2) + (h1 >>> 0)).toString(36);
  }
  function hashPw(pw, salt) {
    var x = salt + ":" + pw;
    for (var i = 0; i < 1500; i++) x = h53(x, i & 7) + salt;
    return x;
  }
  function newSalt() { return Math.random().toString(36).slice(2, 10) + Date.now().toString(36); }
  function lockCfg() {
    try { var o = JSON.parse(ls.get(LK) || "null"); return o && o.h && o.s ? o : null; } catch (e) { return null; }
  }
  function persist() { try { if (window.CwPhoneStore && CwPhoneStore.save) CwPhoneStore.save(); } catch (e) { /* hors jeu */ } }
  function saveLock(type, n, pw) {
    var s = newSalt();
    ls.set(LK, JSON.stringify({ v: 1, t: type, n: n, s: s, h: hashPw(pw, s) }));
    ls.del(TK);
    persist();
  }
  function clearLock() {
    ls.set(LK, JSON.stringify({ v: 1, off: 1 }));   // marque "desactive" : empeche la restauration d'un ancien code
    ls.del(TK);
    persist();
  }
  function tryState() { try { return JSON.parse(ls.get(TK) || "{}") || {}; } catch (e) { return {}; } }
  function lockoutLeft() { return Math.max(0, Math.ceil(((tryState().until || 0) - Date.now()) / 1000)); }
  function verify(val) {
    var cfg = lockCfg();
    if (!cfg) return "ok";
    if (lockoutLeft() > 0) return "wait";
    if (hashPw(val, cfg.s) === cfg.h) { ls.del(TK); return "ok"; }
    var t = tryState();
    t.n = (t.n || 0) + 1;
    if (t.n >= 5) { t.lvl = (t.lvl || 0) + 1; t.until = Date.now() + 30000 * Math.pow(2, Math.min(3, t.lvl - 1)); t.n = 0; }
    ls.set(TK, JSON.stringify(t));
    return "bad";
  }

  /* ------------------------------------------------------------ pave de code (reutilisable) */
  var LETTERS = { 2: "ABC", 3: "DEF", 4: "GHI", 5: "JKL", 6: "MNO", 7: "PQRS", 8: "TUV", 9: "WXYZ" };
  function makePad(root) {
    var c = { mode: "pin", n: 4, val: "", busy: false, idle: "", onSubmit: null, timer: 0 };
    function q(s) { return root.querySelector(s); }
    function dots() {
      var d = root.querySelectorAll(".pinDots i");
      for (var i = 0; i < d.length; i++) d[i].classList.toggle("on", i < c.val.length);
    }
    function setSub(text, err) { var s = q(".pinSub"); if (!s) return; s.textContent = text || ""; s.classList.toggle("err", !!err); }
    function submit() {
      if (c.busy) return;
      var v = c.mode === "pwd" ? q(".pwField input").value : c.val;
      if (c.mode === "pwd" && !v) return;
      c.busy = true;
      setTimeout(function () { if (c.onSubmit) c.onSubmit(v); }, c.mode === "pwd" ? 0 : 130);
    }
    function press(k) {
      if (c.busy) return;
      if (q(".pinSub.err")) setSub(c.idle, false);
      if (k === "del") c.val = c.val.slice(0, -1);
      else if (c.val.length < c.n) c.val += k;
      dots();
      try { if (navigator.vibrate) navigator.vibrate(6); } catch (e) { /* ignore */ }
      if (c.val.length === c.n) submit();
    }
    c.render = function (mode, n, title, sub) {
      c.mode = mode; c.n = n || 4; c.val = ""; c.busy = false; c.idle = sub || "";
      var h = '<div class="pinTitle"></div><div class="pinSub"></div>';
      if (mode === "pin") {
        h += '<div class="pinDots">' + new Array(c.n + 1).join("<i></i>") + '</div><div class="pinPad">';
        for (var k = 1; k <= 9; k++) h += '<div class="pinKey" data-k="' + k + '">' + k + "<small>" + (LETTERS[k] || "") + "</small></div>";
        h += '<div class="pinKey ghost blank"></div><div class="pinKey" data-k="0">0<small></small></div>' +
             '<div class="pinKey ghost" data-k="del" aria-label="Effacer">' + IC.del + "</div></div>";
      } else {
        h += '<div class="pwBox"><div class="pwField"><input type="password" autocomplete="off" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="Mot de passe">' +
             '<div class="pwEye">' + IC.eye + '</div></div><div class="pwGo">Valider</div></div>';
      }
      root.innerHTML = h;
      q(".pinTitle").textContent = title || "";
      setSub(sub || "", false);
      if (mode === "pin") {
        Array.prototype.forEach.call(root.querySelectorAll("[data-k]"), function (el) {
          el.addEventListener("pointerdown", function (e) { e.preventDefault(); press(el.getAttribute("data-k")); });
        });
      } else {
        var inp = q(".pwField input");
        inp.addEventListener("keydown", function (e) { if (e.key === "Enter") { e.preventDefault(); submit(); } });
        inp.addEventListener("input", function () { if (q(".pinSub.err")) setSub(c.idle, false); });
        q(".pwGo").addEventListener("pointerdown", function (e) { e.preventDefault(); submit(); });
        var eye = q(".pwEye");
        eye.addEventListener("pointerdown", function (e) {
          e.preventDefault();
          var show = inp.type === "password";
          inp.type = show ? "text" : "password";
          eye.innerHTML = show ? IC.eyeOff : IC.eye;
        });
      }
    };
    c.focus = function () { var i = q(".pwField input"); if (i) setTimeout(function () { try { i.focus(); } catch (e) { /* ignore */ } }, 350); };
    c.fail = function (msg) {
      c.busy = true;
      var d = q(".pinDots") || q(".pwField");
      if (d) { d.classList.remove("shake"); void d.offsetWidth; d.classList.add("shake"); }
      setSub(msg, true);
      try { if (navigator.vibrate) navigator.vibrate([30, 40, 30]); } catch (e) { /* ignore */ }
      setTimeout(function () {
        if (d) d.classList.remove("shake");
        c.val = ""; dots();
        var i = q(".pwField input"); if (i) i.value = "";
        c.busy = false;
      }, 520);
    };
    c.disable = function (on) {
      var p = q(".pinPad") || q(".pwBox");
      if (p) p.classList.toggle("disabled", !!on);
    };
    /* compte a rebours apres trop d'essais rates */
    c.watch = function () {
      clearInterval(c.timer);
      function tick() {
        var left = lockoutLeft();
        if (left > 0) { c.disable(true); setSub("Trop d’essais. Réessaie dans " + left + " s", true); }
        else { c.disable(false); if (q(".pinSub.err")) setSub(c.idle, false); clearInterval(c.timer); c.timer = 0; }
      }
      tick();
      if (lockoutLeft() > 0) c.timer = setInterval(tick, 500);
    };
    c.stop = function () { clearInterval(c.timer); c.timer = 0; };
    return c;
  }

  /* ------------------------------------------------------------ ecran de verrouillage + code */
  var authed = false, pendingApp = null;
  var layer = document.createElement("div");
  layer.id = "pinLayer";
  layer.innerHTML = '<img class="pinLogo" src="crestwood-logo.png" alt="Crestwood Roleplay"><div class="pinLock"></div><div id="pinInner"></div><div class="pinCancel">Annuler</div>';
  lockEl.appendChild(layer);
  var lp = makePad($("pinInner"));
  var origUnlock = window.unlock;

  function setupHomeEnter() {
    var apps = homeEl.querySelectorAll(".app");
    Array.prototype.forEach.call(apps, function (a, i) { a.style.setProperty("--i", i); });
    homeEl.classList.add("enter");
    setTimeout(function () { homeEl.classList.remove("enter"); }, 1200);
  }
  function doUnlock() {
    authed = true;
    if (typeof origUnlock === "function") origUnlock();
    else { lockEl.classList.remove("active"); homeEl.classList.add("active"); }
    setupHomeEnter();
  }
  function hideLayer() { layer.classList.remove("show", "okk"); lockEl.classList.remove("pinning"); lp.stop(); var i = layer.querySelector("input"); if (i) i.blur(); }
  function showPin(pending) {
    var cfg = lockCfg();
    if (!cfg) { doUnlock(); return; }
    pendingApp = pending || null;
    lp.render(cfg.t === "pwd" ? "pwd" : "pin", cfg.n,
      cfg.t === "pwd" ? "Saisis ton mot de passe" : "Saisis ton code PIN", "Crestwood Mobile");
    layer.querySelector(".pinLock").innerHTML = IC.lock;
    layer.classList.remove("okk");
    void layer.offsetWidth;
    lockEl.classList.add("pinning");   // masque l'horloge et les notifications derriere le pave de code
    layer.classList.add("show");
    lp.watch();
    if (cfg.t === "pwd") lp.focus();
  }
  lp.onSubmit = function (val) {
    var r = verify(val);
    if (r === "ok") {
      layer.classList.add("okk");
      layer.querySelector(".pinLock").innerHTML = IC.unlock;
      ping("unlock", "Déverrouillé", 1400);
      setTimeout(function () {
        var p = pendingApp; pendingApp = null;
        doUnlock(); hideLayer();
        if (p) setTimeout(function () { window.openApp(p); }, 350);
      }, 430);
    } else if (r === "wait") {
      lp.fail("Patiente avant de réessayer");
      lp.watch();
    } else {
      lp.fail("Code incorrect");
      ping("err", "Code incorrect", 1400);
      if (lockoutLeft() > 0) setTimeout(function () { lp.watch(); }, 560);
    }
  };
  layer.querySelector(".pinCancel").addEventListener("pointerdown", function (e) { e.preventDefault(); pendingApp = null; hideLayer(); });

  /* le point d'entree : unlock() (appele par le glisser, le tap, les notifications) */
  window.unlock = function () {
    if (lockCfg() && !authed) { showPin(); return; }
    doUnlock();
  };

  function lockNow(silent) {
    call("closeCC"); call("hideRecents"); closeSheet();
    Array.prototype.forEach.call(document.querySelectorAll(".view"), function (v) { v.classList.remove("active"); });
    lockEl.classList.add("active");
    authed = false;
    hideLayer();
    replayLockAnim();
    if (!silent) ping("lock", "Verrouillé", 1300);
  }
  window.cwLockNow = lockNow;

  /* bouton marche : verrouille / reveille l'ecran */
  var pwr = document.querySelector(".pb2");
  if (pwr) {
    pwr.style.cursor = "pointer"; pwr.title = "Verrouiller / réveiller";
    pwr.addEventListener("click", function () {
      if (lockEl.classList.contains("active")) { replayLockAnim(); ping("lock", lockCfg() ? "Code requis" : "Réveillé", 1100); }
      else lockNow();
    });
  }

  /* une appli ne s'ouvre pas tant que le code n'est pas saisi (lien direct depuis le jeu, par ex.) */
  var origOrg = null;
  document.addEventListener("pointerdown", function (e) {
    var a = e.target && e.target.closest ? e.target.closest("#home .app") : null;
    if (!a) return;
    var ic = a.querySelector(".icon") || a, ir = ic.getBoundingClientRect(), sr = scr.getBoundingClientRect();
    origOrg = { x: (ir.left + ir.width / 2 - sr.left) / sr.width * 100, y: (ir.top + ir.height / 2 - sr.top) / sr.height * 100, t: Date.now() };
  }, true);
  var _open = window.openApp;
  if (typeof _open === "function") {
    window.openApp = function (id) {
      if (lockCfg() && !authed) {
        if (!lockEl.classList.contains("active")) lockNow(true);
        showPin(id);
        return;
      }
      var r = _open.apply(this, arguments);
      var el = $("scr-" + id);
      if (el) {
        if (origOrg && Date.now() - origOrg.t < 1500) { el.style.setProperty("--ox", origOrg.x + "%"); el.style.setProperty("--oy", origOrg.y + "%"); }
        else { el.style.removeProperty("--ox"); el.style.removeProperty("--oy"); }
      }
      origOrg = null;
      return r;
    };
  }

  /* au retour dans le telephone apres une pause : reverrouille s'il y a un code */
  var hiddenAt = 0;
  window.addEventListener("cw:pagehide", function () { hiddenAt = Date.now(); });
  window.addEventListener("cw:pageshow", function () {
    if (lockCfg() && hiddenAt && Date.now() - hiddenAt > 30000 && !lockEl.classList.contains("active")) lockNow(true);
    else if (lockEl.classList.contains("active")) replayLockAnim();
  });
  /* demarrage : si une appli a ete ouverte avant le chargement de ce script (lien direct), on verrouille */
  (function () {
    if (lockCfg() && !lockEl.classList.contains("active")) {
      var act = document.querySelector("#appScreens .view.active");
      var id = act && act.id ? act.id.replace(/^scr-/, "") : null;
      lockNow(true); showPin(id);
    } else {
      replayLockAnim();
    }
  })();

  /* ------------------------------------------------------------ navigation par gestes */
  var nav = $("navbar");
  var pill = document.createElement("div");
  pill.id = "navPill"; pill.innerHTML = "<i></i>";
  if (nav) nav.appendChild(pill);
  var g = null;
  pill.addEventListener("pointerdown", function (e) {
    g = { x: e.clientX, y: e.clientY, t: Date.now() };
    pill.classList.add("drag");
    try { pill.setPointerCapture(e.pointerId); } catch (_) { /* ignore */ }
  });
  pill.addEventListener("pointerup", function (e) {
    if (!g) return;
    var z = zoom(), dy = (g.y - e.clientY) / z, dx = (e.clientX - g.x) / z, dt = Date.now() - g.t;
    g = null; pill.classList.remove("drag");
    if (dy > 26 && dy > Math.abs(dx)) { if (dy > 120 || dt > 420) call("navRecents"); else call("navHome"); }
    else if (Math.abs(dx) > 38) call("navBack");          // balayer la barre vers la gauche / droite = retour
    else if (Math.abs(dy) < 9) call("navHome");           // simple tap = accueil
  });
  pill.addEventListener("pointercancel", function () { g = null; pill.classList.remove("drag"); });

  /* retour depuis les bords de l'ecran */
  var cue = document.createElement("div");
  cue.id = "backCue"; cue.className = "l"; cue.innerHTML = IC.back;
  scr.appendChild(cue);
  var eg = null;
  function cueSet(p) {
    var off = p * 84;
    cue.style.opacity = p;
    cue.style.transform = "translateX(" + (eg && eg.side === "r" ? -off : off) + "px)";
  }
  scr.addEventListener("pointerdown", function (e) {
    if (scr.dataset.locked === "1") return;
    var r = scr.getBoundingClientRect(), rx = (e.clientX - r.left) / r.width, ry = (e.clientY - r.top) / r.height;
    if (ry < 0.12 || ry > 0.95) return;
    var side = rx < 0.045 ? "l" : rx > 0.955 ? "r" : null;
    if (!side) return;
    eg = { side: side, x: e.clientX, w: r.width, p: 0 };
    cue.className = side; cue.style.transition = "none"; cueSet(0);
  }, true);
  window.addEventListener("pointermove", function (e) {
    if (!eg) return;
    var d = eg.side === "l" ? e.clientX - eg.x : eg.x - e.clientX;
    eg.p = Math.max(0, Math.min(1, d / (eg.w * 0.2)));
    cueSet(eg.p);
  });
  function edgeEnd(fire) {
    if (!eg) return;
    var go = fire && eg.p >= 1;
    cue.style.transition = "transform .3s cubic-bezier(.2,.9,.25,1), opacity .25s";
    cue.style.opacity = 0; cue.style.transform = "none";
    eg = null;
    if (go) call("navBack");
  }
  window.addEventListener("pointerup", function () { edgeEnd(true); });
  window.addEventListener("pointercancel", function () { edgeEnd(false); });

  /* petite aide la premiere fois */
  if (!ls.get("cwNavHint")) {
    ls.set("cwNavHint", "1");
    var hintT = setInterval(function () {
      if (!lockEl.classList.contains("active")) { clearInterval(hintT); setTimeout(function () { ping("ok", "Barre ← → : retour", 3200); }, 700); }
    }, 600);
  }

  /* ------------------------------------------------------------ parametres : verrouillage */
  var sheet = document.createElement("div");
  sheet.id = "lockSheet";
  sheet.innerHTML = '<div class="lsHead"><div class="lsBack">' + IC.back + '</div><span class="lsTitle">Écran de verrouillage</span></div><div class="lsBody"></div><div class="padWrap"></div>';
  scr.appendChild(sheet);
  var sBody = sheet.querySelector(".lsBody"), sTitle = sheet.querySelector(".lsTitle");
  var sp = makePad(sheet.querySelector(".padWrap"));
  var flowDone = null;

  function typeKey(cfg) { return !cfg ? "none" : cfg.t === "pwd" ? "pwd" : "pin" + cfg.n; }
  function renderSheetBody() {
    var cfg = lockCfg(), cur = typeKey(cfg);
    function opt(k, t, s) {
      return '<div class="stRow' + (cur === k ? " sel" : "") + '" data-opt="' + k + '" style="cursor:pointer"><div class="tx"><b>' + t + "</b><span>" + s + '</span></div><div class="radio"></div></div>';
    }
    sBody.innerHTML =
      '<div class="stGroup" style="margin-top:4px">' +
      opt("none", "Aucun", "Glisser vers le haut pour déverrouiller") +
      opt("pin4", "Code PIN à 4 chiffres", "Rapide à saisir en jeu") +
      opt("pin6", "Code PIN à 6 chiffres", "Plus difficile à deviner") +
      opt("pwd", "Mot de passe", "Lettres, chiffres et symboles") +
      "</div>" +
      (cfg ? '<div class="stGroup">' +
        '<div class="stRow" data-act="change" style="cursor:pointer"><div class="tx"><b>Changer le code</b></div><span class="chev">›</span></div>' +
        '<div class="stRow" data-act="lock" style="cursor:pointer"><div class="tx"><b>Verrouiller maintenant</b></div><span class="chev">›</span></div></div>' : "") +
      '<div class="lsNote">Le code est enregistré automatiquement dès que tu le confirmes, et gardé sur le téléphone même après avoir fermé ou relancé le jeu.</div>';
  }
  function openSheet() {
    sheet.classList.remove("pad");
    sTitle.textContent = "Écran de verrouillage";
    renderSheetBody();
    void sheet.offsetWidth;
    sheet.classList.add("show");
  }
  function closeSheet() {
    if (!sheet || !sheet.classList.contains("show")) return;
    sp.stop();
    var i = sheet.querySelector("input"); if (i) i.blur();
    sheet.classList.remove("show", "pad");
    refreshSettings();
  }
  function refreshSettings() {
    var b = $("settingsBody");
    if (b && typeof window.settingsBodyHTML === "function") b.innerHTML = window.settingsBodyHTML();
  }
  function cancelPad() {
    sp.stop();
    var i = sheet.querySelector("input"); if (i) i.blur();
    sheet.classList.remove("pad");
    sTitle.textContent = "Écran de verrouillage";
    renderSheetBody();
  }
  function toPad() { sheet.classList.add("pad"); }
  function typeSpec(k) { return k === "pwd" ? { mode: "pwd", n: 0, t: "pwd" } : { mode: "pin", n: k === "pin6" ? 6 : 4, t: "pin" }; }

  function verifyCurrent(next) {
    var cfg = lockCfg();
    sTitle.textContent = "Confirme ton identité";
    sp.render(cfg.t === "pwd" ? "pwd" : "pin", cfg.n, cfg.t === "pwd" ? "Mot de passe actuel" : "Code actuel", "");
    toPad(); sp.watch();
    if (cfg.t === "pwd") sp.focus();
    sp.onSubmit = function (val) {
      var r = verify(val);
      if (r === "ok") next();
      else if (r === "wait") { sp.fail("Patiente avant de réessayer"); sp.watch(); }
      else { sp.fail("Code incorrect"); ping("err", "Code incorrect", 1300); if (lockoutLeft() > 0) setTimeout(function () { sp.watch(); }, 560); }
    };
  }
  function askNew(k) {
    var spec = typeSpec(k), first = "";
    function stepNew() {
      sTitle.textContent = spec.mode === "pwd" ? "Nouveau mot de passe" : "Nouveau code PIN";
      sp.render(spec.mode, spec.n, spec.mode === "pwd" ? "Choisis ton mot de passe" : "Choisis un code à " + spec.n + " chiffres",
        spec.mode === "pwd" ? "4 caractères minimum" : "");
      toPad();
      if (spec.mode === "pwd") sp.focus();
      sp.onSubmit = function (val) {
        if (spec.mode === "pwd" && val.length < 4) { sp.fail("4 caractères minimum"); return; }
        first = val; stepConfirm();
      };
    }
    function stepConfirm() {
      sp.render(spec.mode, spec.n, "Confirme ton code", spec.mode === "pwd" ? "Saisis-le une seconde fois" : "Saisis-le une seconde fois");
      toPad();
      if (spec.mode === "pwd") sp.focus();
      sp.onSubmit = function (val) {
        if (val !== first) { sp.fail("Les codes ne correspondent pas"); setTimeout(stepNew, 900); return; }
        saveLock(spec.t, spec.n, val);                 // enregistrement immediat
        authed = true;
        ping("ok", "Code enregistré", 2000);
        cancelPad();
        refreshSettings();
      };
    }
    stepNew();
  }
  function startChange(k) {
    var cfg = lockCfg();
    if (k === "none") {
      if (!cfg) return;
      verifyCurrent(function () { clearLock(); ping("ok", "Verrouillage retiré", 1800); cancelPad(); refreshSettings(); });
      return;
    }
    if (cfg) verifyCurrent(function () { askNew(k); });
    else askNew(k);
  }
  sheet.querySelector(".lsBack").addEventListener("click", function () {
    if (sheet.classList.contains("pad")) cancelPad(); else closeSheet();
  });
  sBody.addEventListener("click", function (e) {
    var o = e.target.closest("[data-opt]"), a = e.target.closest("[data-act]");
    if (o) { startChange(o.getAttribute("data-opt")); return; }
    if (a) {
      if (a.getAttribute("data-act") === "lock") { closeSheet(); lockNow(); }
      else startChange(typeKey(lockCfg()));
    }
  });
  window.cwOpenLockSheet = openSheet;

  /* retour / accueil / recents ferment d'abord la feuille */
  (function () {
    var nb = window.navBack;
    window.navBack = function () {
      if (sheet.classList.contains("show")) { if (sheet.classList.contains("pad")) cancelPad(); else closeSheet(); return; }
      return typeof nb === "function" ? nb.apply(this, arguments) : undefined;
    };
    ["navHome", "navRecents", "closeApp"].forEach(function (n) {
      var f = window[n];
      if (typeof f !== "function") return;
      window[n] = function () { closeSheet(); return f.apply(this, arguments); };
    });
  })();

  /* ------------------------------------------------------------ page Parametres (Xiaomi 18 Pro Max) */
  window.settingsBodyHTML = function () {
    var ds = (typeof devSettings !== "undefined" && devSettings) || {};
    var rows = [["airplane", "plane", "Mode avion", "#ff9f1a"], ["wifi", "wifi", "Wi-Fi", "#3482ff"], ["bluetooth", "bt", "Bluetooth", "#4b6cf5"], ["mobile", "data", "Données mobiles", "#22b573"]];
    var sw = function (k) { return '<div class="iosSwitch ' + (ds[k] ? "on" : "") + '" onclick="toggleDevSetting(\'' + k + '\')"><div class="knob"></div></div>'; };
    var info = [
      ["Écran", "6,9\" OLED plat · 120 Hz · 4 000 nits"], ["Écran arrière", "2,9\" OLED · 120 Hz"],
      ["Processeur", "Snapdragon 8 Elite Extreme Gen 6"], ["Mémoire", "16 Go + 1 To (max)"],
      ["Appareil photo Leica", "200 MP + 200 MP + 50 MP"], ["Batterie", "8 500 mAh · charge 100 W"],
      ["Système", "Xiaomi HyperOS 4"], ["Poids", "235 g"]
    ];
    var cfg = lockCfg();
    var badge = cfg ? (cfg.t === "pwd" ? "Mot de passe" : "PIN " + cfg.n) : "Aucun";
    return '<div class="stDev"><div class="pic"></div><div><b>Xiaomi 18 Pro Max</b><span>Xiaomi HyperOS 4</span><span>Crestwood Mobile</span></div></div>' +
      '<div class="stGroup">' + rows.map(function (r) {
        return '<div class="stRow"><div class="sic" style="background:' + r[3] + '"><svg class="i"><use href="#i-' + r[1] + '"/></svg></div><div class="tx"><b>' + r[2] + "</b></div>" + sw(r[0]) + "</div>";
      }).join("") + "</div>" +
      '<div class="stGroup">' +
      '<div class="stRow" style="cursor:pointer" onclick="cwOpenLockSheet()"><div class="sic" style="background:#2f9e5c"><svg class="i"><use href="#i-lock"/></svg></div><div class="tx"><b>Écran de verrouillage et mot de passe</b></div><span class="stBadge ' + (cfg ? "" : "off") + '">' + badge + '</span><span class="chev">›</span></div>' +
      '<div class="stRow" style="cursor:pointer" onclick="openWallpaperPicker()"><div class="sic" style="background:#a56bff"><svg class="i"><use href="#i-image"/></svg></div><div class="tx"><b>Fond d\'écran</b></div><span class="chev">›</span></div>' +
      "</div>" +
      '<div class="stGroup stInfo"><div class="stRow" style="padding-bottom:4px"><div class="sic" style="background:#3482ff"><svg class="i"><use href="#i-info"/></svg></div><div class="tx"><b>À propos du téléphone</b></div></div>' +
      info.map(function (r) { return '<div class="stRow"><div class="tx"><b>' + r[0] + '</b></div><div class="v">' + r[1] + "</div></div>"; }).join("") + "</div>" +
      '<div class="stGroup"><div class="stRow" style="cursor:pointer;color:#f0443a;justify-content:center;font-weight:600" onclick="toast(\'Déconnexion…\')">Se déconnecter</div></div>';
  };
  refreshSettings();
})();

/* ---- widgets d'accueil v2 : horloge, calendrier, batterie (reconstruits a chaque renderHome) */
(function () {
  var orig = window.renderHome;
  if (typeof orig !== "function") return;
  function widgets() {
    var now = new Date(), h = now.getHours();
    var day = now.toLocaleDateString("fr-FR", { weekday: "long" }), mon = now.toLocaleDateString("fr-FR", { month: "long" });
    var hh = ("0" + h).slice(-2) + ":" + ("0" + now.getMinutes()).slice(-2);
    var hello = h < 6 ? "Bonne nuit" : h < 18 ? "Bonne journée" : "Bonne soirée";
    var bat = 82;
    return '<div class="cw-wd clock"><div class="top"><span>CRESTWOOD MOBILE</span><i>' + hello + '</i></div>' +
      '<div class="big">' + hh + '</div><div class="sub">' + day + " " + now.getDate() + " " + mon + '</div></div>' +
      '<div class="cw-wd cal"><small>' + day + '</small><b>' + now.getDate() + '</b><span>' + mon + '</span><em>Aucun événement</em></div>' +
      '<div class="cw-wd bat"><div class="ring" style="--p:' + bat + '" data-v="' + bat + '%"></div><div><small>Batterie</small><br><span>Charge rapide 100 W</span></div></div>';
  }
  window.renderHome = function () {
    var r = orig.apply(this, arguments);
    var w = document.querySelector("#homeGrid .cw-widgets");
    if (w) w.innerHTML = widgets();
    return r;
  };
  try { window.renderHome(); } catch (e) { /* ignore */ }
})();

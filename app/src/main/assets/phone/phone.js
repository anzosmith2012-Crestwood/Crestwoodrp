/* Téléphone Crestwood.
   Serveur -> page : PhoneNet.onNative(json)        Page -> serveur : SampPhone.action(type, json) */
(() => {
  "use strict";
  const B = window.SampPhone || null;
  const $ = (id) => document.getElementById(id);
  const view = $("view"), screenEl = $("screen"), overlay = $("overlay");
  const ST = { num: "", has: 1, unread: 0, cash: 0, bank: 0, contacts: [], convs: [], recents: [], conv: { num: "", msgs: [] } };
  const WALLS = ["aurore.jpg", "ocean.jpg", "sable.jpg", "nuit.jpg", "foret.jpg", "corail.jpg", ...[1, 2, 3, 4, 5, 6, 7, 10].map((i) => "p" + i + ".png")];
  let page = "home", arg = "", tab = "clavier", dial = "", calc = "", call = null, timer = 0, toastT = 0;

  const send = (type, o) => { try { B ? B.action(type, JSON.stringify(o || {})) : console.log(type, o || {}); } catch (_) {} };
  const digits = (s) => String(s || "").replace(/\D/g, "").slice(0, 9);
  const fmt = (n) => { n = digits(n); return n.length === 9 ? n.replace(/(\d{2})(\d{3})(\d{2})(\d{2})/, "$1 $2 $3 $4") : n; };
  const esc = (s) => String(s == null ? "" : s).replace(/[&<>"']/g, (c) => "&#" + c.charCodeAt(0) + ";");
  const money = (v) => Math.max(0, Math.floor(Number(v) || 0)).toLocaleString("fr-FR") + " $";
  const nameOf = (n) => { const c = ST.contacts.find((x) => x[2] === n); return c ? c[1] : fmt(n); };
  const hhmm = (d) => d.toTimeString().slice(0, 5);
  const val = (id) => ($(id) ? $(id).value.trim() : "");

  function load(k) { try { return localStorage.getItem(k) || ""; } catch (_) { return ""; } }
  let wall = load("cwWall"); if (!WALLS.includes(wall)) wall = WALLS[0];

  function toast(t) {
    const el = $("toast"); el.textContent = t; el.hidden = false;
    clearTimeout(toastT); toastT = setTimeout(() => (el.hidden = true), 3500);
  }

  const row = (act, a, img, title, sub, cls) =>
    `<button class="row" data-act="${act}" data-a="${esc(a)}"><img src="img/${img}" alt=""><span class="t ${cls || ""}">${esc(title)}<small>${esc(sub)}</small></span></button>`;
  const btn = (act, label, a) => `<button class="btn" data-act="${act}" data-a="${esc(a || "")}">${label}</button>`;
  const head = (title, back) => `<h1><button data-act="open" data-a="${back || "home"}"><img src="img/arrow.png" alt="Retour"></button>${esc(title)}</h1>`;

  const APPS = [["tel", "Téléphone", "telefone"], ["contacts", "Contacts", "contacts"], ["msgs", "Messages", "gozap"], ["bank", "Banque", "gobank"],
    ["camera", "Appareil", "camera"], ["calc", "Calculatrice", "calculadora"], ["taxi", "Taxi", "detran"], ["config", "Réglages", "config"]];

  const PAGES = {
    home() {
      const d = new Date();
      return `<div class="clock"><b>${hhmm(d)}</b><span>${d.toLocaleDateString("fr-FR", { weekday: "long", day: "numeric", month: "long" })}</span></div><div class="grid">` +
        APPS.map(([id, n, i]) => `<button class="ic" data-act="open" data-a="${id}"><img src="img/apps/${i}.png" alt="">${n}${id === "msgs" && ST.unread ? `<i class="badge">${ST.unread}</i>` : ""}</button>`).join("") + "</div>";
    },
    tel() {
      const tabs = `<div class="tabs">${[["clavier", "Clavier"], ["recents", "Récents"], ["sos", "Urgences"]].map(([k, l]) => `<button class="btn ${tab === k ? "on" : ""}" data-act="tab" data-a="${k}">${l}</button>`).join("")}</div>`;
      let body;
      if (tab === "recents") body = ST.recents.map((r) => row("call", r[0], "user.png", nameOf(r[0]), (r[1] === 0 ? "Sortant · " : r[1] === 1 ? "Entrant · " : "Manqué · ") + hhmm(new Date(r[2] * 1000)), r[1] > 1 ? "miss" : "")).join("") || "<p class='card'>Aucun appel.</p>";
      else if (tab === "sos") body = `<input id="sosText" maxlength="64" placeholder="Explique la situation">` + btn("sos", "Police (17)", "police") + btn("sos", "SAMU (15)", "medic") + btn("sos", "Dépannage (18)", "mech") + btn("soscancel", "Annuler ma demande");
      else body = `<div class="num">${esc(fmt(dial))}</div><div class="keys">${"123456789*0#".split("").map((k) => `<button data-act="key" data-a="${k}">${k}</button>`).join("")}</div>
        <button class="round" data-act="call" data-a="${dial}"><img src="img/call.png" alt="Appeler"></button>${btn("erase", "Effacer")}`;
      return head("Téléphone") + tabs + body;
    },
    contacts() {
      return head("Contacts") + `<div class="card">Mon numéro<b>${esc(fmt(ST.num) || "—")}</b></div>
        <input id="cName" maxlength="24" placeholder="Nom"><input id="cNum" inputmode="numeric" maxlength="12" placeholder="Numéro">` + btn("addc", "Ajouter") +
        ST.contacts.map((c) => row("contact", c[2], "user.png", c[1], fmt(c[2]))).join("");
    },
    contact() {
      const c = ST.contacts.find((x) => x[2] === arg);
      return head(nameOf(arg), "contacts") + `<div class="card">Numéro<b>${esc(fmt(arg))}</b></div>` + btn("call", "Appeler", arg) + btn("conv", "Message", arg) + (c ? btn("delc", "Supprimer", c[0]) : "");
    },
    msgs() {
      return head("Messages") + `<input id="newNum" inputmode="numeric" maxlength="12" placeholder="Nouveau numéro">` + btn("newconv", "Écrire") +
        ST.convs.map((c) => row("conv", c[0], "user.png", nameOf(c[0]) + (!c[3] && c[4] ? " (" + c[4] + ")" : ""), c[1])).join("");
    },
    chat() {
      // msgs : [moi (1/0), texte, date]
      return head(nameOf(arg), "msgs") + btn("call", "Appeler", arg) +
        (ST.conv.num === arg ? ST.conv.msgs.map((m) => `<div class="msg ${Number(m[0]) ? "me" : ""}">${esc(m[1])}</div>`).join("") : "") +
        `<div class="send"><input id="sms" maxlength="96" placeholder="Message"><button data-act="sms"><img src="img/send.png" alt="Envoyer"></button></div>`;
    },
    bank() {
      return head("Banque") + `<div class="card">Compte bancaire<b>${money(ST.bank)}</b></div><div class="card">Liquide<b>${money(ST.cash)}</b></div>
        <input id="wNum" inputmode="numeric" maxlength="12" placeholder="Numéro du destinataire"><input id="wAmt" inputmode="numeric" maxlength="7" placeholder="Montant">` + btn("wave", "Envoyer (CrestPay)");
    },
    calc() {
      return head("Calculatrice") + `<div class="num">${esc(calc || "0")}</div><div class="keys four">${["C", "(", ")", "/", "7", "8", "9", "*", "4", "5", "6", "-", "1", "2", "3", "+", "0", ".", "⌫", "="].map((k) => `<button data-act="calc" data-a="${k}">${k}</button>`).join("")}</div>`;
    },
    taxi() {
      return head("Taxi") + `<input id="dest" maxlength="60" placeholder="Où vas-tu ?">` + btn("taxi", "Appeler un taxi") + btn("soscancel", "Annuler");
    },
    config() {
      return head("Réglages") + `<div class="card">Mon numéro<b>${esc(fmt(ST.num) || "—")}</b></div>` + (ST.has ? "" : btn("shopgps", "Pas de puce : GPS vers le 24/7")) +
        `<h1>Fond d'écran</h1><div class="walls">${WALLS.map((w) => `<button class="${w === wall ? "on" : ""}" data-act="wall" data-a="${w}" style="background-image:url(wall/${w})"></button>`).join("")}</div>`;
    },
  };

  // Redessine la page sans perdre ce que le joueur est en train de taper
  function render() {
    const typed = {}, focus = document.activeElement && document.activeElement.id;
    view.querySelectorAll("input").forEach((i) => (typed[i.id] = i.value));
    view.className = page === "home" ? "" : "app";
    screenEl.style.backgroundImage = `url(wall/${wall})`;
    view.innerHTML = PAGES[page]();
    Object.keys(typed).forEach((id) => { if ($(id)) $(id).value = typed[id]; });
    if (focus && $(focus)) $(focus).focus();
  }
  function open(p, a) {
    view.innerHTML = ""; page = p; arg = a || "";
    if (p === "tel") send("recents");
    if (p === "msgs") send("convs");
    render(); view.scrollTop = p === "chat" ? view.scrollHeight : 0;
  }

  function drawCall() {
    overlay.hidden = !call;
    clearInterval(timer);
    if (!call) return;
    const sub = () => call.st === "incoming" ? "Appel entrant" : call.st === "ringing" ? "Appel en cours…" : new Date(Date.now() - call.since).toISOString().slice(14, 19);
    overlay.innerHTML = `<img src="img/user.png" alt=""><h2>${esc(call.name)}</h2><p>${sub()}</p><div class="acts">` +
      (call.st === "incoming" ? `<button class="round" data-act="accept"><img src="img/call.png" alt="Décrocher"></button>` : "") +
      `<button class="round" data-act="${call.st === "incoming" ? "decline" : "hangup"}"><img src="img/finishCall.png" alt="Raccrocher"></button></div>`;
    if (call.st === "incall") timer = setInterval(() => { overlay.querySelector("p").textContent = sub(); }, 1000);
  }

  const ACTS = {
    open: (a) => (a === "camera" ? send("camera") : open(a)),
    tab: (a) => { tab = a; render(); },
    key: (a) => { if (dial.length < 9) dial += a; render(); },
    erase: () => { dial = dial.slice(0, -1); render(); },
    call: (a) => { const n = digits(a); if (n) send("call", { num: n }); },
    accept: () => send("accept"),
    decline: () => { send("decline"); call = null; drawCall(); },
    hangup: () => { send("hangup"); call = null; drawCall(); },
    contact: (a) => open("contact", a),
    addc: () => {
      const name = val("cName"), num = digits(val("cNum"));
      if (!name || num.length < 2) return toast("Nom et numéro requis");
      send("addc", { num, name }); $("cName").value = $("cNum").value = ""; setTimeout(() => send("sync"), 600);
    },
    delc: (a) => { send("delc", { id: a }); setTimeout(() => send("sync"), 600); open("contacts"); },
    conv: (a) => { send("conv", { num: a }); open("chat", a); },
    newconv: () => { const n = digits(val("newNum")); if (n) ACTS.conv(n); },
    sms: () => {
      const text = val("sms"); if (!text) return;
      send("sms", { num: arg, text }); $("sms").value = ""; setTimeout(() => send("conv", { num: arg }), 600);
    },
    wave: () => {
      const num = digits(val("wNum")), amount = digits(val("wAmt"));
      if (!num || !Number(amount)) return toast("Numéro et montant requis");
      send("wave", { num, amount: amount.slice(0, 7) });
    },
    sos: (a) => send("sos", { svc: a, text: val("sosText") || "Besoin d'aide" }),
    soscancel: () => { send("soscancel"); toast("Demande annulée"); },
    taxi: () => send("taxi", { text: val("dest") || "Course" }),
    shopgps: () => send("shopgps"),
    wall: (a) => { wall = a; try { localStorage.setItem("cwWall", a); } catch (_) {} render(); },
    calc: (k) => {
      if (k === "C") calc = "";
      else if (k === "⌫") calc = calc.slice(0, -1);
      else if (k === "=") {
        try { const r = /^[\d+\-*/(). ]+$/.test(calc) ? Function('"use strict";return (' + calc + ")")() : NaN; calc = Number.isFinite(r) ? String(Math.round(r * 1e6) / 1e6) : ""; } catch (_) { calc = ""; }
      } else if (calc.length < 18) calc += k;
      render();
    },
  };

  $("phone").addEventListener("click", (e) => { const b = e.target.closest("[data-act]"); if (b) ACTS[b.dataset.act](b.dataset.a); });
  $("bar").onclick = () => open("home");
  $("close").onclick = () => send("close");

  let lock = 0;
  function onNative(raw) {
    let d; try { d = typeof raw === "string" ? JSON.parse(raw) : raw; } catch (_) { return; }
    if (!d || !d.ev) return;
    const num = d.num || "";
    switch (d.ev) {
      case "sync":
        if (d.own !== undefined && !Number(d.own)) return send("close");
        clearTimeout(lock); document.documentElement.style.visibility = "";
        ST.num = num; ST.has = Number(d.has) ? 1 : 0; ST.unread = Number(d.unread) || 0;
        ST.cash = Number(d.cash) || 0; ST.bank = Number(d.bank) || 0;
        ST.contacts = Array.isArray(d.contacts) ? d.contacts : [];
        if (d.call && Number(d.call.st)) {
          const c = d.call, st = Number(c.st);
          call = { name: c.name || nameOf(c.num), st: st === 2 ? "incoming" : st === 3 ? "incall" : "ringing", since: st === 3 ? Number(c.since || 0) * 1000 : Date.now() };
          drawCall();
        }
        break;
      case "simnew": ST.has = 1; ST.num = num || ST.num; toast("Puce activée : " + fmt(ST.num)); send("sync"); break;
      case "convs":
        ST.convs = Array.isArray(d.list) ? d.list : [];
        ST.unread = ST.convs.reduce((s, c) => s + (c[3] ? 0 : Number(c[4]) || 0), 0);
        break;
      case "recents": ST.recents = Array.isArray(d.list) ? d.list : []; break;
      case "conv": ST.conv = { num, msgs: Array.isArray(d.msgs) ? d.msgs : [] }; send("convs"); render(); view.scrollTop = view.scrollHeight; return;
      case "sent": toast("Message envoyé"); send("convs"); break;
      case "sms":
        if (page === "chat" && arg === d.from) send("conv", { num: d.from });
        else { toast((d.name || fmt(d.from)) + " : " + d.text); send("convs"); }
        break;
      case "call":
        if (d.st === "ended") { call = null; toast(d.why || "Appel terminé"); send("recents"); }
        else call = { name: d.name || nameOf(num), st: d.st, since: Date.now() };
        drawCall(); break;
      case "sos":
        toast(d.st === "taken" ? (d.name || "Un agent") + " arrive" : d.st === "done" ? "Intervention clôturée" : Number(d.n) ? "Demande transmise (" + d.n + " en service)" : "Personne en service pour le moment");
        break;
      case "wave": ST.bank = Number(d.bank) || ST.bank; toast((d.st === "in" ? "Reçu : " : "Envoyé : ") + money(d.amount)); break;
      case "err": toast(d.msg || "Erreur"); if (call && call.st !== "incall") { call = null; drawCall(); } break;
    }
    render();
  }
  window.PhoneNet = { onNative };

  const fit = () => $("phone").style.setProperty("--s", Math.min((innerHeight - 12) / 517, (innerWidth - 80) / 250));
  addEventListener("resize", fit); fit();
  setInterval(() => { $("hour").textContent = hhmm(new Date()); if (page === "home") render(); }, 15000);
  $("hour").textContent = hhmm(new Date());
  render();

  if (B && B.ready) {
    document.documentElement.style.visibility = "hidden";   // visible seulement si le serveur confirme le téléphone
    lock = setTimeout(() => send("close"), 4000);
    B.ready();
  }
})();

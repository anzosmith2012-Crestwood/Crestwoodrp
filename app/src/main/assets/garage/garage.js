/* Garage Crestwood.
   Serveur -> page : GarageApp.openFromNative(json) / onUpdateFromNative(json)
   Page -> serveur : SampGarage.action(type, '{"arg":"<id>"}') -> /garact <type> <id>
   Le serveur re-verifie tout (proprietaire, distance, argent). */
(() => {
  "use strict";
  const $ = (id) => document.getElementById(id);
  const bridge = () => window.SampGarage || null;

  const CAT = {
    bike: [448, 461, 462, 463, 468, 471, 481, 509, 510, 521, 522, 523, 581, 586],
    boat: [430, 446, 452, 453, 454, 472, 473, 484, 493, 595],
    air: [417, 425, 447, 460, 469, 476, 487, 488, 497, 511, 512, 513, 519, 520, 548, 553, 563, 577, 592, 593],
    truck: [403, 406, 407, 408, 413, 414, 416, 423, 427, 428, 431, 433, 437, 440, 443, 455, 456, 459, 482, 483, 498, 499, 508, 514, 515, 524, 525, 528, 532, 544, 552, 573, 578, 582, 588, 601, 609]
  };
  const catOf = (m) => {
    for (const [k, list] of Object.entries(CAT)) if (list.includes(m)) return k;
    return "car";
  };
  const fmt = (n) => `${Math.round(Number(n) || 0).toLocaleString("fr-FR").replace(/ | /g, " ")} FCFA`;
  const sil = (m) => `<svg viewBox="0 0 64 32" aria-hidden="true"><use href="#sil-${catOf(m)}"/></svg>`;
  const esc = (s) => String(s ?? "").replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));

  const S = { garage: "Garage", cash: 0, maxOut: 2, veh: [] };
  let cat = "all";
  let selId = null;
  let busy = false;

  function parse(json) {
    if (typeof json === "object" && json) return json;
    try { return JSON.parse(json || "{}"); } catch (_) { return {}; }
  }

  function apply(json, open) {
    const d = parse(json);
    if (d.garage !== undefined) S.garage = d.garage;
    if (d.cash !== undefined) S.cash = d.cash;
    if (d.maxOut !== undefined) S.maxOut = d.maxOut;
    if (Array.isArray(d.veh)) S.veh = d.veh;
    busy = false;
    $("app").hidden = false;
    if (open && !S.veh.some((v) => v.id === selId)) selId = S.veh.length ? S.veh[0].id : null;
    if (!S.veh.some((v) => v.id === selId)) selId = S.veh.length ? S.veh[0].id : null;
    render();
    if (d.msg) toast(d.msg, d.ok === 0);
  }

  function render() {
    $("garName").textContent = S.garage || "Garage";
    $("cash").textContent = fmt(S.cash);
    // compteurs des onglets
    document.querySelectorAll(".tab").forEach((t) => {
      const c = t.dataset.cat;
      const n = c === "all" ? S.veh.length : S.veh.filter((v) => catOf(v.m) === c).length;
      t.classList.toggle("on", c === cat);
      t.innerHTML = `${t.textContent.replace(/\s*\d+$/, "")}${n ? ` <b>${n}</b>` : ""}`;
    });
    const list = S.veh.filter((v) => cat === "all" || catOf(v.m) === cat);
    const grid = $("grid");
    grid.innerHTML = list.map((v, i) => `
      <div class="card${v.id === selId ? " on" : ""}" data-id="${v.id}" style="animation-delay:${Math.min(i, 8) * 30}ms">
        <h3>${esc(v.n)}</h3>
        <span class="tag${v.out ? " out" : ""}">${v.out ? "Sorti" : "Au garage"}</span>
        <div class="art">${sil(v.m)}</div>
        <div class="meta"><span>${esc(v.plate || "")}</span><span>${Math.round(v.hp ?? 100)} %</span></div>
        <button class="pick" type="button">${v.id === selId ? "Sélectionné" : "Sélectionner"}</button>
      </div>`).join("");
    $("empty").hidden = list.length > 0;
    grid.hidden = list.length === 0;
    renderSel();
  }

  function renderSel() {
    const v = S.veh.find((x) => x.id === selId);
    const outCount = S.veh.filter((x) => x.out).length;
    $("selName").textContent = v ? v.n : "Aucun véhicule";
    $("selPlate").textContent = v ? (v.plate || "—") : "—";
    $("selPlate").hidden = !v;
    const st = $("selState");
    st.hidden = !v;
    if (v) { st.textContent = v.out ? "Sorti" : "Au garage"; st.className = `state ${v.out ? "out" : "in"}`; }
    $("selArt").innerHTML = v ? sil(v.m) : "";
    const hp = v ? Math.max(0, Math.min(100, Math.round(v.hp ?? 100))) : 0;
    const fuel = v ? Math.max(0, Math.min(100, Math.round(v.fuel ?? 100))) : 0;
    $("selHp").textContent = v ? `${hp} %` : "—";
    $("selFuel").textContent = v ? `${fuel} %` : "—";
    $("selHpBar").style.width = `${hp}%`;
    $("selHpBar").style.background = hp < 35 ? "var(--red)" : "";
    $("selFuelBar").style.width = `${fuel}%`;
    $("selSell").textContent = v ? fmt(v.sell) : "—";
    $("btnTake").disabled = busy || !v || !!v.out || outCount >= (S.maxOut || 1);
    $("btnStore").disabled = busy || !v || !v.out;
    $("btnGps").disabled = busy || !v || !v.out;
    $("btnSell").disabled = busy || !v || !!v.out;
  }

  function send(type, id) {
    const b = bridge();
    busy = true;
    renderSel();
    if (b && b.action) {
      try { b.action(type, JSON.stringify({ arg: String(id ?? "") })); } catch (_) { busy = false; renderSel(); }
      setTimeout(() => { if (busy) { busy = false; renderSel(); } }, 3000);
    } else demo(type, id);
  }

  let toastTimer = 0;
  function toast(msg, err) {
    const t = $("toast");
    t.textContent = msg;
    t.classList.toggle("err", !!err);
    t.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { t.hidden = true; }, 2800);
  }

  // ------------------------------------------------------------ evenements
  $("tabs").addEventListener("click", (e) => {
    const t = e.target.closest(".tab");
    if (!t) return;
    cat = t.dataset.cat;
    const list = S.veh.filter((v) => cat === "all" || catOf(v.m) === cat);
    if (list.length && !list.some((v) => v.id === selId)) selId = list[0].id;
    render();
  });
  $("grid").addEventListener("click", (e) => {
    const c = e.target.closest(".card");
    if (!c) return;
    selId = Number(c.dataset.id);
    render();
  });
  document.querySelector(".actions").addEventListener("click", (e) => {
    const b = e.target.closest("[data-act]");
    if (!b || b.disabled) return;
    const v = S.veh.find((x) => x.id === selId);
    if (!v) return;
    const act = b.dataset.act;
    if (act === "sell") {
      $("cfTitle").textContent = `Vendre ${v.n} ?`;
      $("cfText").textContent = `Tu recevras ${fmt(v.sell)}. Cette action est définitive.`;
      $("cfYesText").textContent = `Vendre pour ${fmt(v.sell)}`;
      $("confirm").hidden = false;
      $("cfYes").onclick = () => { $("confirm").hidden = true; send("sell", v.id); };
      return;
    }
    send(act, v.id);
  });
  $("cfNo").addEventListener("click", () => { $("confirm").hidden = true; });
  $("confirm").addEventListener("click", (e) => { if (e.target.id === "confirm") $("confirm").hidden = true; });
  $("close").addEventListener("click", () => { const b = bridge(); if (b && b.close) b.close(); else $("app").hidden = true; });

  window.GarageApp = {
    openFromNative(json) { apply(json, true); },
    onUpdateFromNative(json) { apply(json, false); },
    closeFromNative() { $("app").hidden = true; }
  };

  /* Apercu dans un navigateur : donnees d'exemple et simulation du serveur */
  const SAMPLE = {
    garage: "Garage Central", cash: 48500, maxOut: 2,
    veh: [
      { id: 1, m: 579, n: "Huntley", plate: "CW-0001", hp: 100, fuel: 88, out: 0, sell: 33000 },
      { id: 2, m: 522, n: "NRG-500", plate: "CW-0002", hp: 74, fuel: 50, out: 1, sell: 21000 },
      { id: 3, m: 411, n: "Infernus", plate: "CW-0003", hp: 100, fuel: 100, out: 0, sell: 57000 },
      { id: 4, m: 473, n: "Dinghy", plate: "CW-0004", hp: 90, fuel: 70, out: 0, sell: 9000 },
      { id: 5, m: 455, n: "Flatbed", plate: "CW-0005", hp: 62, fuel: 35, out: 0, sell: 15000 }
    ]
  };
  function demo(type, id) {
    const d = JSON.parse(JSON.stringify(S));
    const v = d.veh.find((x) => x.id === id);
    if (type === "take" && v) { v.out = 1; d.msg = `${v.n} est sorti du garage.`; }
    if (type === "store" && v) { v.out = 0; d.msg = `${v.n} est rangé.`; }
    if (type === "gps" && v) d.msg = `Position de ${v.n} marquée sur ton GPS.`;
    if (type === "sell" && v) { d.cash += v.sell; d.veh = d.veh.filter((x) => x.id !== id); d.msg = `${v.n} vendu.`; }
    d.ok = 1;
    setTimeout(() => apply(d, false), 150);
  }

  const b = bridge();
  if (b && b.ready) { try { b.ready(); } catch (_) { /* ignore */ } } else apply(SAMPLE, true);
})();

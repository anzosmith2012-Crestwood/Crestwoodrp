/* [Crestwood] Joystick analogique de direction (Parametres > Commandes & HUD > Direction).
   Actif seulement au volant ; les fleches natives sont alors masquees par le moteur. */
(() => {
  "use strict";
  const root = document.querySelector(".hud-root");
  const zone = document.getElementById("tcStickZone");
  const stick = document.getElementById("tcStick");
  const hud = window.AndroidHUD;
  if (!root || !zone || !stick || !hud?.getSteerAnalog || Number(hud.getSteerAnalog()) !== 1) return;

  const style = document.createElement("style");
  style.textContent = ".hud-root.cw-steer-analog.vehicle-hud-active:not(.hud-editing) #tcStickZone{display:block!important}";
  document.head.appendChild(style);
  root.classList.add("cw-steer-analog");

  const DEADZONE = 0.1;
  let id = null, ox = 0, oy = 0, r = 60;

  const push = (x, y, on) => { try { hud.padStick(x, y, on); } catch (_) { /* ignore */ } };
  const axis = (n) => Math.abs(n) <= DEADZONE ? 0 : Math.round(Math.sign(n) * (Math.abs(n) - DEADZONE) / (1 - DEADZONE) * 128);

  function move(e) {
    let dx = e.clientX - ox, dy = e.clientY - oy;
    const dist = Math.hypot(dx, dy);
    if (dist > r) { dx *= r / dist; dy *= r / dist; }
    stick.style.setProperty("--kx", `${dx.toFixed(1)}px`);
    stick.style.setProperty("--ky", `${dy.toFixed(1)}px`);
    push(axis(dx / r), axis(dy / r), true);
  }
  function end() {
    if (id === null) return;
    id = null;
    stick.classList.remove("tc-active");
    stick.style.left = stick.style.bottom = "";
    stick.style.setProperty("--kx", "0px");
    stick.style.setProperty("--ky", "0px");
    push(0, 0, false);
  }

  zone.addEventListener("pointerdown", (e) => {
    if (id !== null) return;
    e.preventDefault();
    try { zone.setPointerCapture(e.pointerId); } catch (_) { /* ignore */ }
    id = e.pointerId;
    const zr = zone.getBoundingClientRect();
    r = Math.max(30, (stick.querySelector(".tc-stick-base")?.getBoundingClientRect().width || 120) / 2);
    ox = e.clientX; oy = e.clientY;
    stick.style.left = `${ox - zr.left}px`;
    stick.style.bottom = `${zr.bottom - oy}px`;
    stick.classList.add("tc-active");
    move(e);
  });
  zone.addEventListener("pointermove", (e) => { if (e.pointerId === id) { e.preventDefault(); move(e); } });
  ["pointerup", "pointercancel", "lostpointercapture"].forEach((n) =>
    zone.addEventListener(n, (e) => { if (e.pointerId === id) end(); }));

  // zones tactiles a jour quand on monte / descend ; joystick relache en sortant du vehicule
  let was = false;
  const refresh = () => {
    const now = root.classList.contains("vehicle-hud-active") && !root.classList.contains("hud-editing");
    if (now === was) return;
    was = now;
    if (!now) end();
    setTimeout(() => window.crestwoodSyncTouchBounds?.(), 0);
  };
  new MutationObserver(refresh).observe(root, { attributes: true, attributeFilter: ["class"] });
  document.addEventListener("visibilitychange", () => { if (document.hidden) end(); });
  window.addEventListener("pagehide", end);
  refresh();
})();

/* Scene animee « style cine » : joueur connu (mot de passe) ou nouveau (creation de compte).
   Le serveur choisit l'ecran (Auth_Exists) ; ce fichier ne fait que l'habillage. */
(() => {
  "use strict";
  const $ = (id) => document.getElementById(id);
  const root = $("cwAuth"), login = $("screen-login"), reg = $("screen-register"), user = $("loginUsername");
  const T = (s) => (window.CwI18n ? window.CwI18n.t(s) : s);
  let scene = null;
  // nouveau joueur : meme ecran qu'un joueur connu (un seul champ), qui cree le compte puis connecte
  let fresh = false, secret = "";
  const form = $("loginForm"), pw = $("loginPassword"), label = form.querySelector(".cw-primary span");

  function render() {
    if (reg.classList.contains("active") && user.readOnly && user.value) {
      fresh = true;
      document.querySelector('.cw-tab[data-screen="login"]').click();
    }
    const on = login.classList.contains("active") && user.readOnly && !!user.value;
    root.classList.toggle("welcome", on);
    root.classList.toggle("fresh", on && fresh);
    if (!on) { if (scene) scene.querySelector("video").pause(); return; }
    if (!scene) scene = window.cine(root);
    scene.querySelector("video").play().catch(() => {});
    login.querySelector("h1").textContent = T(fresh ? "Nouveau en ville" : "Content de te revoir") + ", " + user.value.split("_")[0];
    pw.placeholder = T(fresh ? "Choisis ton mot de passe" : "Mot de passe");
    label.textContent = T(fresh ? "Créer mon compte" : "Se connecter");
  }
  const watch = new MutationObserver(render);
  [login, reg].forEach((n) => watch.observe(n, { attributes: true, attributeFilter: ["class"] }));
  watch.observe(user.closest(".cw-field"), { attributes: true, attributeFilter: ["class"] });
  window.addEventListener("cw:lang", () => setTimeout(render, 0));

  form.addEventListener("submit", (e) => {
    if (!fresh) return;
    e.preventDefault(); e.stopImmediatePropagation();
    secret = pw.value;
    if (secret.length < 4) shake();
    // le serveur exige une adresse : on en fabrique une, unique comme le pseudo
    $("registerUsername").value = user.value;
    $("registerEmail").value = user.value.toLowerCase() + "@crestwood.rp";
    $("registerPassword").value = $("registerConfirmPassword").value = secret;
    $("acceptTerms").checked = true;
    $("registerForm").requestSubmit();
  }, true);

  const field = $("loginPassword").closest(".cw-field");
  const shake = () => { field.classList.remove("wl-shake"); void field.offsetWidth; field.classList.add("wl-shake"); };
  const handle = window.DXAuth.handleResponse;
  window.DXAuth.handleResponse = (raw) => {
    handle(raw);
    try {
      const d = typeof raw === "string" ? JSON.parse(raw) : raw;
      if (fresh && d.type === "success" && d.screen === "login") {   // compte cree : connexion directe
        fresh = false; render(); pw.value = secret; secret = ""; form.requestSubmit();
      }
    } catch (_) {}
    try { const r = typeof raw === "string" ? JSON.parse(raw) : raw; if (/^(error|danger)$/i.test(r.type)) shake(); } catch (_) {}
  };
  new MutationObserver(() => { if (field.classList.contains("bad")) shake(); }).observe(field, { attributes: true, attributeFilter: ["class"] });
  // rien ne s'affiche avant que le serveur ait choisi l'ecran (evite l'ancienne page qui clignote)
  root.classList.add("wait");
  const reveal = () => root.classList.remove("wait");
  const open = window.DXAuth.openFromNative;
  window.DXAuth.openFromNative = (raw) => { open(raw); render(); reveal(); };
  setTimeout(reveal, 2500);
  render();
})();

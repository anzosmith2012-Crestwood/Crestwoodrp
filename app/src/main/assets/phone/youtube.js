/* Recherche YouTube dans le téléphone (API officielle YouTube Data v3). */
// Colle ici ta clé API (console.cloud.google.com -> activer « YouTube Data API v3 » -> créer une clé)
const YT_API_KEY = "";

(function () {
  let lastQuery = "";
  // texte venant d'internet : on décode les entités puis on neutralise les balises
  const clean = (s) => {
    const t = document.createElement("textarea");
    t.innerHTML = String(s || "");
    return t.value.replace(/</g, "‹").replace(/>/g, "›");
  };

  const baseHTML = window.ytHTML;
  window.ytHTML = function () {
    // on garde la liste d'origine, mais la barre « lien » devient une barre de recherche
    const box = document.createElement("div");
    box.innerHTML = baseHTML();
    const input = box.querySelector("#ytUrlInput");
    input.placeholder = "Rechercher sur YouTube...";
    input.setAttribute("value", lastQuery.replace(/"/g, ""));
    input.setAttribute("onkeydown", "if(event.key==='Enter')ytSearch()");
    const btn = input.nextElementSibling;
    btn.textContent = "🔍";
    btn.setAttribute("onclick", "ytSearch()");
    return box.innerHTML;
  };

  window.ytSearch = async function () {
    const q = document.getElementById("ytUrlInput").value.trim();
    if (!q) return;
    if (!YT_API_KEY) { toast("Clé API YouTube manquante (youtube.js)"); return; }
    lastQuery = q;
    const cacheKey = "yt:" + q.toLowerCase();
    let list = null;
    try { list = JSON.parse(localStorage.getItem(cacheKey)); } catch (_) {}
    if (!list) {
      toast("Recherche...");
      try {
        const r = await fetch("https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&videoEmbeddable=true&safeSearch=strict&maxResults=20&q="
          + encodeURIComponent(q) + "&key=" + YT_API_KEY);
        if (!r.ok) { toast(r.status === 403 ? "Limite du jour atteinte ou clé refusée" : "Erreur YouTube " + r.status); return; }
        list = (await r.json()).items.map((v) => ({ id: v.id.videoId, title: v.snippet.title, channel: v.snippet.channelTitle }));
      } catch (_) { toast("Pas de connexion à YouTube"); return; }
      // on garde les résultats : une recherche déjà faite ne consomme pas le quota
      try { localStorage.setItem(cacheKey, JSON.stringify(list)); } catch (_) {}
    }
    if (!list.length) { toast("Aucun résultat"); return; }
    ytVideos.length = 0;
    list.forEach((v) => ytVideos.push({ id: v.id, title: clean(v.title), channel: clean(v.channel), vertical: false }));
    ytRefreshList();
  };
})();

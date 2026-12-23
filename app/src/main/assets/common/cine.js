/* Decor commun (style « Crestwood cine ») : video, lames d'entree, logo qui se trace. */
window.cine = (host, src = "../common/cine.mp4") => {
  const box = document.createElement("div");
  box.className = "cine";
  box.innerHTML = `<video poster='data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7' muted loop playsinline autoplay src="${src}"></video><div class="ci-grade"></div>
    <div class="ci-logo"><h2>${[..."CRESTWOOD"].map((c, i) => `<span style="--i:${i}"${i > 4 ? ' class="bl"' : ""}>${c}</span>`).join("")}</h2><div class="ci-line"></div><p>ROLEPLAY</p></div>
    <i class="blade"></i><i class="blade b2"></i><i class="blade b3"></i>`;
  host.prepend(box);
  box.querySelector("video").play().catch(() => {});
  return box;
};

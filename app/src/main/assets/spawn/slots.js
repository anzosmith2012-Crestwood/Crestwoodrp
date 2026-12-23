/* Slot de personnage : affiche avant le choix du spawn (jamais pendant le trailer d'ouverture). */
(() => {
  if (window.AndroidIntro || !window.SampSpawn) return;
  const get = (f) => { try { return SampSpawn[f](); } catch (e) { return ""; } };
  const img = get("portrait"), name = (get("portraitName") || "Ton personnage").replace(/_/g, " ").replace(/[<>&]/g, "");
  const el = document.createElement("div");
  el.id = "slots";
  const lock = (n) => `<div class="c off" style="--d:${n * .12}s"><b>+</b><strong>Emplacement ${n}</strong><small>Bientôt disponible</small></div>`;
  el.innerHTML = `<style>
#slots{position:fixed;inset:0;z-index:50;background:#01030a;color:#fff;font:italic 900 4vh Exo,sans-serif;transition:transform .7s cubic-bezier(.75,0,.15,1)}
#slots.out{transform:translateX(-110%)}
#slots h1{position:absolute;left:7vw;top:4vh;font-size:7vh;margin:0}
#slots .row{position:absolute;left:8vw;right:8vw;top:16vh;bottom:3vh;display:flex;gap:2vw}
#slots .c{flex:1;position:relative;overflow:hidden;transform:skewX(-8deg);background:#050b1c;border-bottom:1.2vh solid #16336e;display:flex;flex-direction:column;align-items:center;justify-content:center;animation:sl .7s var(--d) cubic-bezier(.2,.9,.2,1) backwards}
#slots .c>*{transform:skewX(8deg)}
#slots .on{flex:1.5;justify-content:flex-end;background:linear-gradient(165deg,#1668ff,#06256e 70%,#030816);border-color:#fff}
#slots img{position:absolute;top:0;left:-8%;width:116%;height:100%;object-fit:contain}
#slots img.bk{object-fit:cover;filter:blur(14px) brightness(.45)}
#slots .on strong{position:relative;width:120%;text-align:center;padding:6vh 0 2vh;background:linear-gradient(transparent,#01030a)}
#slots .off{color:#5f7fc0} #slots .off b{font-size:12vh} #slots small{font-size:2.6vh}
#slots button{position:absolute;right:4vw;top:3vh;width:24vw;height:11vh;border:0;background:#fff;color:#01030a;font:inherit;font-size:5vh;clip-path:polygon(8% 0,100% 0,92% 100%,0 100%)}
@keyframes sl{from{opacity:0;transform:translateY(12vh) skewX(-8deg)}}</style>
<h1>Choisis ton personnage</h1><div class="row">${lock(2)}<div class="c on" style="--d:0s">${img ? `<img class="bk" alt="" src="${img}"><img alt="" src="${img}">` : ""}<strong>${name}</strong></div>${lock(3)}</div><button>CONTINUER</button>`;
  document.body.append(el);
  el.querySelector("button").onclick = () => { el.classList.add("out"); setTimeout(() => el.remove(), 750); };
})();

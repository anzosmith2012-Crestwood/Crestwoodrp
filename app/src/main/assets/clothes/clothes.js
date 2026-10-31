(function () {
  'use strict';
  var $ = function (id) { return document.getElementById(id); };
  var bridge = window.AndroidClothes, source = window.SouthCatalogue || [];
  var state = {fields:[]}, active = 'haut', focusedKey = '', original = false, zoom = 280, finished = false;
  var genderLock = 0, signature = '', pending = {};
  var categories = [
    ['haut','Hauts','M5 3 2 6l3 4 2-1v12h10V9l2 1 3-4-3-3-4 2h-4Z',73,240],
    ['bas','Bas','M6 3h12l1 18h-6l-1-10-1 10H5Z M6 6h12',39,235],
    ['chaussures','Chaussures','M4 8h6l2 6 8 2v4H3V8Z M3 17h17',8,155],
    ['sacs','Sacs','M8 6V4h8v2 M5 7h14v14H5Z M8 12h8v6H8Z',66,270],
    ['tete','Tete','M3 9c4-3 14-3 18 0l-2 9-7 3-7-3Z M3 10 1 8v7l4 2 M21 10l2-2v7l-4 2',95,140],
    ['bijoux','Bijoux','M9 2h6v5H9Z M9 17h6v5H9Z M7 7h10v10H7Z M12 9v4l2 1',85,175],
    ['cheveux','Cheveux','M4 14V9a8 8 0 0 1 16 0v5 M5 10l5-5 4 4 5 1 M6 12v3a6 6 0 0 0 12 0v-3',97,140],
    ['visage','Visage','M5 4h14v10a7 7 0 0 1-14 0Z M8 10h1 M15 10h1 M10 16h4',97,140],
    ['tatouages','Tatouages','m12 2 3 6 7 1-5 5 1 7-6-3-6 3 1-7-5-5 7-1Z',70,260],
    ['police','Uniforme','M5 3h14v11l-7 8-7-8Z m7 3 2 4 4 1-3 3 1 4-4-2-4 2 1-4-3-3 4-1Z',70,260]
  ];
  var labels = {skinTone:'Teint',face:'Visage',hairStyle:'Coupe de cheveux',hairColor:'Couleur des cheveux',eyebrowStyle:'Sourcils',eyebrowColor:'Couleur des sourcils',beardStyle:'Barbe',beardColor:'Couleur de la barbe',makeupStyle:'Maquillage',makeupColor:'Couleur du maquillage',topStyle:'Modele du haut',topColor:'Couleur du haut',bottomStyle:'Modele du bas',bottomColor:'Couleur du bas',shoesStyle:'Modele des chaussures',shoesColor:'Couleur des chaussures',hatStyle:'Chapeau',hatColor:'Couleur du chapeau',glasseStyle:'Lunettes',glasseColor:'Couleur des lunettes',maskStyle:'Masque',maskColor:'Couleur du masque',earStyle:'Boucles d oreilles',earColor:'Couleur des boucles',clockStyle:'Montre',clockColor:'Couleur de la montre',necklaceStyle:'Collier',necklaceColor:'Couleur du collier',backpackStyle:'Sac a dos',backpackColor:'Couleur du sac',tattooArmLeft:'Tatouage · bras gauche',tattooArmRight:'Tatouage · bras droit',tattooLegLeft:'Tatouage · jambe gauche',tattooLegRight:'Tatouage · jambe droite',tattooBack:'Tatouage · dos',tattooFront:'Tatouage · torse',policeBelt:'Ceinture',policeVest:'Gilet',policeHat:'Casquette d uniforme'};
  function toast(text) { $('toast').textContent = text; $('toast').style.display = 'block'; clearTimeout(toast.timer); toast.timer = setTimeout(function () { $('toast').style.display = 'none'; }, 2500); }
  function send(method) { if (!bridge || finished) return; try { bridge[method].apply(bridge, Array.prototype.slice.call(arguments,1)); } catch (e) { toast('Impossible d envoyer l action au jeu.'); } }
  function fields() { return state.fields.filter(function (f) { return f.tab === active; }); }
  function field(key) { return state.fields.find(function (f) { return f.key === key; }); }
  function groups() { var model = (state.model === 9 || state.model === 12) ? 9 : 7; return source.filter(function (g) { return g.model === model && fields().some(function (f) { return f.key === g.key; }); }); }
  function currentGroup() { var gs = groups(); return gs.find(function (g) { return g.key === focusedKey; }) || gs[0]; }
  function setOption(key,value) { var f = field(key); if (!f) return; value = Math.max(f.min,Math.min(f.max,value)); f.val = value; pending[key] = value; send('setOption',key,value); if (!bridge) delete pending[key]; render(); }
  function pretty(name) { return name.replace(/_/g,' ').replace(/\b\w/g,function (s) { return s.toUpperCase(); }); }
  function focus() { var c = categories.find(function (c) { return c[0] === active; }); if (!c) return; zoom = c[4]; send('camera','focus',c[3]); send('camera','zoom',zoom); }
  function bounds() { var result = 'viewport=' + innerWidth + ',' + innerHeight; ['panel','categories','camera'].forEach(function (id) { var r = $(id).getBoundingClientRect(); result += ';' + id + '=' + [r.left,r.top,r.right,r.bottom].map(Math.round).join(','); }); send('setTouchBounds',result); }
  function renderNav() { $('categories').replaceChildren(); categories.forEach(function (c) { if (!state.fields.some(function (f) { return f.tab === c[0]; })) return; var b = document.createElement('button'); b.className = 'category' + (active === c[0] ? ' active' : ''); b.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="' + c[2] + '"></path></svg><span></span>'; b.lastChild.textContent = c[1]; b.setAttribute('aria-pressed',String(active === c[0])); b.onclick = function () { active = c[0]; focusedKey = ''; signature = ''; render(); focus(); var sc = $('scroll'); if (sc) sc.scrollTop = 0; }; $('categories').appendChild(b); }); }
  function render() {
    if (!state.fields.some(function (f) { return f.tab === active; }) && state.fields.length) active = state.fields[0].tab;
    renderNav();
    var category = categories.find(function (c) { return c[0] === active; }); $('category-title').textContent = category ? category[1] : 'Ton look';
    var shopNames = ['TON STYLE, TES REGLES','STUDIO DE STYLE · BOUTIQUE','BOUTIQUE D ACCESSOIRES','BARBIER','SALON DE TATOUAGE'];
    var shop = state.shop | 0; $('shop-name').textContent = shopNames[shop] || shopNames[0];
    $('shop-note').hidden = !shop; $('body-row').hidden = !!shop || !state.canSwitchGender;   // corps choisi a l inscription
    $('footer-note').textContent = shop ? 'Essayage gratuit : seules les nouvelles pieces sont payees a l enregistrement.' : 'Les changements s affichent sur ton personnage en temps reel.';
    $('body').value = state.gender || 0; $('body').disabled = !state.canSwitchGender || Date.now() < genderLock;
    $('model-label').textContent = 'PERSONNAGE #' + (state.model || '—');
    var hasSouth = state.fields.some(function (f) { return f.key.indexOf('south') === 0; });
    document.querySelector('.tabs').hidden = !hasSouth;   // catalogue Utgawa seul : reglages par piece
    var gs = groups(), catalogue = !original && gs.length > 0;
    $('catalog-mode').classList.toggle('active',!original); $('original-mode').classList.toggle('active',original);
    $('selection').hidden = $('items').hidden = $('collection-title').hidden = !catalogue;
    $('fields').style.display = catalogue ? 'none' : 'block';
    var oldBody = false;   // [v13] 289 = corps Homme de l APK   // ancien corps (vetements hors APK) : le serveur le remplace par 163 au prochain spawn
    if (oldBody) { $('selection').hidden = $('items').hidden = $('collection-title').hidden = true; $('fields').style.display = 'none'; }
    $('status').style.display = oldBody || !state.supported || !state.fields.length ? 'block' : 'none';
    $('status').textContent = oldBody ? 'Ton personnage utilise l ancien corps. Deconnecte-toi puis reconnecte-toi : il passe sur le nouveau corps avec les vetements de l application.' : !state.fields.length ? 'Chargement de ta garde-robe…' : 'Ce modele ne peut pas etre personnalise. Choisis un autre personnage.';
    if (oldBody) { $('save').disabled = true; return; }
    $('save').disabled = !state.supported || !state.fields.length;
    var nextSignature = active + ':' + focusedKey + ':' + catalogue + ':' + state.model + ':' + JSON.stringify(fields());
    if (nextSignature === signature) return; signature = nextSignature;
    if (catalogue) {
      var chosen = currentGroup(), selected = field(chosen.key).val, piece = chosen.items[selected-1];
      $('piece-name').textContent = piece ? pretty(piece.name) : 'Aucune piece';
      $('piece-number').textContent = piece ? '#' + String(selected).padStart(3,'0') : 'AUCUNE';
      $('piece-count').textContent = chosen.items.length + ' pieces · ' + chosen.label;
      var scroll = $('items').scrollTop; $('items').replaceChildren();
      gs.forEach(function (g) { var f = field(g.key); g.items.forEach(function (item,index) {
        var b = document.createElement('button'); b.className = 'item' + (f.val === index+1 ? ' selected' : ''); b.setAttribute('aria-pressed',String(f.val === index+1));
        var img = document.createElement('img'); img.src = item.texture ? 'south/' + item.texture : 'south/utg/no_preview.png'; img.loading = 'lazy'; img.alt = ''; b.appendChild(img);
        var number = document.createElement('small'); number.textContent = '#' + String(index+1).padStart(3,'0'); b.appendChild(number);
        var label = document.createElement('span'); label.textContent = pretty(item.name); b.appendChild(label); b.title = g.label + ' · ' + label.textContent;
        b.onclick = function () { focusedKey = g.key; setOption(g.key,index+1); }; $('items').appendChild(b);
      }); }); $('items').scrollTop = scroll;
    } else {
      $('fields').replaceChildren(); fields().filter(function (f) { return f.key.indexOf('south') !== 0; }).forEach(function (f) {
        var div = document.createElement('div'); div.className = 'field'; var label = document.createElement('label'); label.textContent = labels[f.key] || f.label; div.appendChild(label);
        var controls = document.createElement('div'); controls.className = 'field-controls'; var prev = document.createElement('button'), next = document.createElement('button'), value = document.createElement('output');
        prev.textContent = '−'; next.textContent = '+'; value.textContent = f.val + ' / ' + f.max;
        prev.setAttribute('aria-label','Diminuer ' + label.textContent); next.setAttribute('aria-label','Augmenter ' + label.textContent);
        prev.disabled = f.val <= f.min; next.disabled = f.val >= f.max;
        prev.onclick = function () { setOption(f.key,f.val-1); }; next.onclick = function () { setOption(f.key,f.val+1); };
        controls.append(prev,value,next); div.appendChild(controls); $('fields').appendChild(div);
      });
    }
  }
  window.ClothesApp = {onState:function (json) {
    var next; try { next = typeof json === 'string' ? JSON.parse(json) : json; } catch (e) { toast('Impossible de recevoir les donnees du personnage.'); return; }
    if (!next || !Array.isArray(next.fields)) return;
    if (state.model !== next.model) pending = {};
    Object.keys(pending).forEach(function (key) { var f = next.fields.find(function (f) { return f.key === key; }); if (!f || f.val === pending[key]) delete pending[key]; else f.val = pending[key]; });
    state = next; render(); bounds();
  }};
  $('catalog-mode').onclick = function () { original = false; signature = ''; render(); };
  $('original-mode').onclick = function () { original = true; signature = ''; render(); };
  $('previous').onclick = function () { var g = currentGroup(); if (!g) return; var f = field(g.key); setOption(g.key,f.val <= 1 ? g.items.length : f.val-1); };
  $('next').onclick = function () { var g = currentGroup(); if (!g) return; var f = field(g.key); setOption(g.key,f.val >= g.items.length ? 1 : f.val+1); };
  $('restore-piece').onclick = function () { var g = currentGroup(); if (g) setOption(g.key,0); };  // hauts / bas / chaussures : minimum 1 (le jeu borne)
  $('body').onchange = function () { if (Date.now() < genderLock) return; genderLock = Date.now()+1500; pending = {}; send('setGender',Number(this.value)); this.disabled = true; setTimeout(function () { $('body').disabled = !state.canSwitchGender; },1550); };
  var frame = 0; $('rotation').oninput = function () { if (frame) return; frame = requestAnimationFrame(function () { frame = 0; send('camera','rotate',Number($('rotation').value)); }); };
  $('zoom-in').onclick = function () { zoom = Math.max(100,zoom-20); send('camera','zoom',zoom); };
  $('zoom-out').onclick = function () { zoom = Math.min(450,zoom+20); send('camera','zoom',zoom); };
  $('reset-camera').onclick = function () { $('rotation').value = 0; send('camera','rotate',0); focus(); };
  function cancel() { if (finished) return; send('cancel'); finished = true; }
  $('close').onclick = $('cancel').onclick = cancel;
  $('save').onclick = function () { if (finished || !state.supported) return; send('save'); finished = true; };
  document.addEventListener('keydown',function (e) { if (e.key === 'Escape') cancel(); }); window.addEventListener('resize',bounds);
  if (!bridge) {
    document.body.classList.add('preview');
    var mock = [{key:'topStyle',label:'Haut',tab:'haut',min:0,max:4,val:2},{key:'topColor',label:'Couleur du haut',tab:'haut',min:1,max:42,val:5},{key:'bottomStyle',label:'Bas',tab:'bas',min:1,max:8,val:1},{key:'hatStyle',label:'Chapeau',tab:'tete',min:0,max:1,val:0},{key:'hairStyle',label:'Cheveux',tab:'cheveux',min:1,max:4,val:1},{key:'tattooBack',label:'Dos',tab:'tatouages',min:0,max:16,val:0}];
    window.ClothesApp.onState({model:163,gender:0,canSwitchGender:true,supported:true,fields:mock});
  }
  render(); bounds(); send('ready');
})();

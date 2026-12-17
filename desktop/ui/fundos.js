'use strict';
// Visuais com arte de fundo (Noite Azul, Lua de Sangue, Kitsune, Floresta Élfica).
// A arte fica atrás de tudo; no modo "Personagem" ela é ampliada e deslocada pra que o rosto
// da personagem fique na barra da esquerda (o meio da tela é coberto pelos jogos).

// fx/fy: onde fica o rosto na imagem (fração da largura/altura)
const ART = {
  noiteazul: { fx: .325, fy: .295 },
  luasangue: { fx: .331, fy: .317 },
  kitsune: { fx: .356, fy: .317 },
  elfica: { fx: .325, fy: .295 },
  onipixel: { fx: .344, fy: .389, pixel: true },
};

let artId = null;

function artEl() {
  let el = document.getElementById('art');
  if (!el) {
    el = document.createElement('div');
    el.id = 'art';
    el.setAttribute('aria-hidden', 'true');
    // .r = cenário (lado direito da arte, atrás dos detalhes); .l = personagem (na barra lateral)
    el.innerHTML = '<img class="r" alt="" draggable="false"><img class="l" alt="" draggable="false">';
    document.body.prepend(el);
    el.querySelector('img.l').onload = placeArt;
  }
  return el;
}

function artOpts() {
  const s = (typeof cfg !== 'undefined' && cfg?.settings) || {};
  return { focus: s.artFocus || 'personagem', dim: s.artDim ?? 0 };
}

// posiciona a imagem conforme o tamanho da janela e da barra lateral
function placeArt() {
  const el = document.getElementById('art');
  if (!el || !artId) return;
  const img = el.querySelector('img.l'), right = el.querySelector('img.r'), a = ART[artId];
  const iw = img.naturalWidth, ih = img.naturalHeight;
  if (!iw || !ih) return;
  const W = window.innerWidth, H = window.innerHeight, o = artOpts();
  let s, x, y;
  if (o.focus === 'cenario') {
    // imagem inteira cobrindo a tela, encostada à esquerda
    s = Math.max(W / iw, H / ih);
    x = 0;
    y = (H - ih * s) * .35;
  } else {
    // rosto bem no meio da barra lateral, no tamanho natural da arte (altura da janela);
    // o que sobra à direita fica atrás dos jogos e some num degradê
    const side = document.getElementById('sidebar')?.getBoundingClientRect().width || 240;
    const tx = Math.max(side * .5, 40), ty = H * .3;
    s = H / ih * 1.04;
    x = Math.min(0, tx - a.fx * iw * s);
    y = Math.min(0, Math.max(H - ih * s, ty - a.fy * ih * s));
  }
  img.style.width = `${Math.ceil(iw * s)}px`;
  img.style.height = `${Math.ceil(ih * s)}px`;
  img.style.transform = `translate3d(${Math.round(x)}px, ${Math.round(y)}px, 0)`;
  // no modo personagem, o lado direito da arte (castelo, lua) aparece atrás da coluna da direita
  right.hidden = o.focus === 'cenario';
  if (!right.hidden) {
    const rs = H / ih;
    right.style.width = `${Math.ceil(iw * rs)}px`;
    right.style.height = `${Math.ceil(ih * rs)}px`;
    right.style.transform = `translate3d(${Math.round(W - iw * rs)}px, 0, 0)`;
  }
  el.style.setProperty('--art-dim', String(o.dim));
  el.dataset.focus = o.focus;
}

function applyArt(themeId) {
  const has = !!ART[themeId];
  document.documentElement.classList.toggle('arted', has);
  const el = artEl();
  el.hidden = !has;
  if (!has) { artId = null; return; }
  if (artId !== themeId) {
    artId = themeId;
    el.querySelectorAll('img').forEach((i) => (i.src = `fundos/${themeId}.webp`));
    el.classList.toggle('pixel', !!ART[themeId].pixel);
  }
  placeArt();
}

// opções que aparecem na janela "Visual do IdleBox"
function artSectionHtml() {
  const o = artOpts();
  const opt = (v, t, cur) => `<option value="${v}" ${String(v) === String(cur) ? 'selected' : ''}>${t}</option>`;
  return `<div class="art-sec">
    <div class="art-head"><b>Visuais com arte</b><small>Noite Azul, Lua de Sangue, Kitsune, Floresta Élfica e Oni Pixel</small></div>
    <div class="art-row">
      <label>Mostrar <select data-art="focus">${opt('personagem', 'Personagem na barra lateral', o.focus)}${opt('cenario', 'Arte inteira', o.focus)}</select></label>
      <label>Brilho da arte <select data-art="dim">${opt(0, 'Normal', o.dim)}${opt(.25, 'Mais escura', o.dim)}${opt(.5, 'Bem escura', o.dim)}</select></label>
    </div></div>`;
}

function bindArtSection(f) {
  const set = (k, v) => { cfg.settings[k] = v; save(); placeArt(); };
  f.querySelector('[data-art=focus]')?.addEventListener('change', (e) => set('artFocus', e.target.value));
  f.querySelector('[data-art=dim]')?.addEventListener('change', (e) => set('artDim', +e.target.value));
}

window.addEventListener('resize', placeArt);
// a barra lateral muda de largura ao recolher/expandir
if (window.ResizeObserver) {
  const ro = new ResizeObserver(() => placeArt());
  const sb = document.getElementById('sidebar');
  if (sb) ro.observe(sb);
}
artEl();
if (typeof cfg !== 'undefined' && cfg) applyArt(cfg.settings.theme);

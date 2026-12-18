'use strict';
const { invoke } = window.__TAURI__.core;
const { listen, emit } = window.__TAURI__.event;

const $ = (s, r = document) => r.querySelector(s);
const $$ = (s, r = document) => [...r.querySelectorAll(s)];
const app = $('#app');
const grid = $('#grid');

const DEFAULT_CFG = {
  games: [], accounts: [],
  settings: {
    layout: 'auto', blockAds: true, muteAll: false, eco: false, collapsed: true, closeToTray: true, theme: 'neon',
    watch: true, watchSec: 30,
    // só textos da página de erro do navegador: frases como "desconectado" podem aparecer no chat do jogo
    dropWords: "não é possível acessar esta página, can't reach this page, err_internet_disconnected, err_connection_, err_name_not_resolved, err_network_changed",
    alerts: { windows: true, eachDrop: false, shot: true, discord: '', telegramToken: '', telegramChat: '' },
    hotkeys: true, lang: 'auto',
  },
  schedule: [], presets: [], groups: [], timers: [],
};

// Atalhos do "Adicionar jogo" (dá pra colocar qualquer site)
const CATALOG = [
  { name: 'Ashensfall', url: 'https://ashensfall.com' },
  { name: 'Cookie Clicker', url: 'https://orteil.dashnet.org/cookieclicker/' },
  { name: 'Idle Pixel', url: 'https://idle-pixel.com' },
  { name: 'Kittens Game', url: 'https://kittensgame.com/web/' },
  { name: 'Trimps', url: 'https://trimps.github.io' },
  { name: 'Paperclips', url: 'https://www.decisionproblem.com/paperclips/' },
];

let cfg;
let selectedId = null;
let focusId = null;
let view = 'grade'; // 'grade' | 'resumo'
let modalOpen = false;
let totals = { mem: 0, cpu: 0 };
const rt = {}; // estado em tempo real de cada conta

// ---------- utilidades ----------
const uid = (p) => p + Math.random().toString(36).slice(2, 8);
const fmtMB = (mb) => (mb >= 1024 ? (mb / 1024).toFixed(1).replace('.', ',') + ' GB' : Math.round(mb) + ' MB');
const fmtPct = (v) => v.toFixed(1).replace('.', ',') + '%';
const hhmm = (d = new Date()) => d.toTimeString().slice(0, 5);
const today = () => new Date().toISOString().slice(0, 10);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
function fmtDur(ms) {
  const s = Math.floor(ms / 1000), h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60);
  return h ? `${h} h ${m} min` : m ? `${m} min` : `${s % 60} s`;
}
function normUrl(u) {
  u = u.trim();
  if (!/^https?:\/\//i.test(u)) u = 'https://' + u;
  new URL(u);
  return u;
}
const hostOf = (u) => { try { return new URL(u).hostname.replace(/^www\./, ''); } catch { return ''; } };
const initials = (name) => (name.match(/\d+$/)?.[0] || name.replace(/\s+/g, '').slice(0, 2)).toUpperCase();
function fav(url, name, cls = '') {
  const h = hostOf(url);
  const letter = esc((name || h || '?')[0].toUpperCase());
  return `<span class="fav ${cls}" data-letter="${letter}">${h ? `<img src="https://icons.duckduckgo.com/ip3/${esc(h)}.ico" alt="">` : letter}</span>`;
}
// favicon que não carregou vira a letra inicial
document.addEventListener('error', (e) => {
  const img = e.target;
  if (img.tagName === 'IMG' && img.parentElement?.classList.contains('fav')) img.parentElement.textContent = img.parentElement.dataset.letter;
}, true);

let saveT;
function save() { clearTimeout(saveT); saveT = setTimeout(() => invoke('save_config', { cfg }), 400); }
const game = (id) => cfg.games.find((g) => g.id === id);
const acc = (id) => cfg.accounts.find((a) => a.id === id);
function R(id) {
  return (rt[id] ||= { running: false, startedAt: 0, mem: 0, cpu: 0, samples: [], muted: false, detached: false, panel: null, lastOpt: 0, state: null,
    w: { last: 0, busy: false, fails: 0, downSince: 0, attempts: 0, alerted: false, offline: false } });
}
// estatística do dia de cada conta (zera sozinha na virada do dia)
function dayOf(a) {
  const d = today();
  if (a.day?.d !== d) a.day = { d, ms: 0, opt: 0, drops: 0 };
  return a.day;
}
const urlOf = (id) => { const a = acc(id); return a.lastUrl || game(a.gameId)?.url; };
const isMuted = (id) => R(id).muted || cfg.settings.muteAll;
const openArgs = (id) => ({ id, url: urlOf(id), zoom: acc(id).zoom || 1, blockAds: !!cfg.settings.blockAds });
const limitOf = (a) => a.limitMB || 1536;

function toast(text, kind = 'ok') {
  const t = document.createElement('div');
  t.className = 'toast ' + kind;
  t.innerHTML = ic(kind === 'err' ? 'alert' : kind === 'info' ? 'info' : 'check') + `<span>${esc(text)}</span>`;
  $('#toasts').appendChild(t);
  setTimeout(() => { t.classList.add('out'); setTimeout(() => t.remove(), 300); }, 3500);
}

function log(id, text, kind = '') {
  const a = acc(id);
  if (!a) return;
  a.history = [{ t: hhmm(), d: today(), text, kind }, ...(a.history || [])].slice(0, 60);
  save();
  if (selectedId === id) renderDetails();
}

function setState(id, state) {
  R(id).state = state;
  updatePanelHead(id);
  renderSidebar();
}

// ---------- ligar / desligar ----------
async function startAccount(id, persist = true) {
  const r = R(id);
  if (r.running) return;
  Object.assign(r, { running: true, startedAt: Date.now(), samples: [], detached: false, lastOpt: Date.now(), mem: 0, cpu: 0 });
  Object.assign(r.w, { last: Date.now(), fails: 0, downSince: 0, attempts: 0, alerted: false, offline: false });
  if (persist) { acc(id).autostart = true; save(); }
  buildPanel(id);
  setState(id, 'abrindo');
  renderAll();
  try {
    await invoke('open_account', openArgs(id));
    await invoke('set_muted', { id, muted: isMuted(id) });
  } catch (e) {
    log(id, 'erro ao abrir: ' + e, 'err');
    toast(`${acc(id).name}: não abriu (${e})`, 'err');
  }
  setState(id, null);
  scheduleLayout();
}

async function stopAccount(id) {
  const r = R(id);
  Object.assign(r, { running: false, detached: false, state: null, mem: 0, cpu: 0, samples: [] });
  r.panel?.remove();
  r.panel = null;
  if (focusId === id) focusId = null;
  if (acc(id)) acc(id).autostart = false;
  save();
  await invoke('close_account', { id }).catch(() => {});
  renderAll();
}

async function optimize(id, reason = '') {
  const r = R(id);
  if (!r.running || r.detached || r.state) return;
  const before = r.mem;
  setState(id, 'otimizando');
  r.lastOpt = Date.now();
  if (reason) markAutoReload(id, reason); else markManualReload(id);
  try {
    await invoke('optimize', openArgs(id));
    await invoke('set_muted', { id, muted: isMuted(id) });
    r.samples = [];
    dayOf(acc(id)).opt++;
    const what = reason || 'otimizada';
    log(id, `${what}: abriu de novo num processo novo (estava com ${fmtMB(before)})`, reason ? 'auto' : '');
    toast(`${acc(id).name} otimizada · liberou a memória acumulada`);
  } catch (e) {
    log(id, 'erro ao otimizar: ' + e, 'err');
    toast(`${acc(id).name}: erro ao otimizar`, 'err');
  }
  setState(id, null);
  scheduleLayout();
}

async function detach(id, floating = false) {
  const r = R(id), a = acc(id);
  r.detached = true;
  setPanelBody(id);
  scheduleLayout();
  try {
    await invoke('detach', { ...openArgs(id), name: a.name, floating });
    await invoke('set_muted', { id, muted: isMuted(id) });
  } catch (e) {
    r.detached = false;
    toast('Não deu pra destacar: ' + e, 'err');
    await invoke('open_account', openArgs(id)).catch(() => {});
    setPanelBody(id);
  }
  updatePanelHead(id);
  renderDetails();
}

listen('detached-closed', async ({ payload: { id, url } }) => {
  const r = R(id);
  if (!r.running || !r.detached) return;
  r.detached = false;
  if (acc(id)) acc(id).lastUrl = url;
  setPanelBody(id);
  setState(id, 'abrindo');
  await invoke('open_account', openArgs(id)).catch((e) => log(id, 'erro ao reabrir: ' + e, 'err'));
  await invoke('set_muted', { id, muted: isMuted(id) });
  setState(id, null);
  renderDetails();
  scheduleLayout();
});

listen('nav', ({ payload: { id, url } }) => {
  const a = acc(id);
  if (a && a.lastUrl !== url) { a.lastUrl = url; save(); }
});

// ---------- alertas ----------
async function sendAlert(title, body, shotOf = null) {
  const al = cfg.settings.alerts;
  try {
    await invoke('alert', { title, body, shotOf: al.shot !== false ? shotOf : null,
      cfg: { windows: !!al.windows, discord: al.discord || '', telegram_token: al.telegramToken || '', telegram_chat: al.telegramChat || '' } });
  } catch (e) { toast('Alerta não enviado: ' + e, 'err'); }
}

// ---------- vigia: detecta conta travada/caída e recupera sozinho ----------
const dropWordsFor = (a) => [cfg.settings.dropWords, game(a.gameId)?.dropWords]
  .filter(Boolean).join(',').split(',').map((w) => w.trim()).filter(Boolean);

async function watch(id) {
  const r = R(id), a = acc(id), w = r.w;
  if (!a || !r.running || r.detached || r.state || w.busy) return;
  w.busy = true;
  w.last = Date.now();
  let res;
  try {
    res = await invoke('probe', { id, words: dropWordsFor(a), triggers: triggersOf(a), fields: fieldsOf(a) });
  } catch {
    // o webview da conta não existe (não abriu ou o processo morreu): tenta abrir de novo
    w.busy = false;
    if (!R(id).running || r.state || r.detached || !cfg.settings.watch) return;
    setState(id, 'abrindo');
    try {
      await invoke('open_account', openArgs(id));
      await invoke('set_muted', { id, muted: isMuted(id) });
      log(id, 'reaberta pelo vigia (a conta não estava aberta)', 'auto');
    } catch (e) { log(id, 'erro ao reabrir: ' + e, 'err'); }
    setState(id, null);
    scheduleLayout();
    return;
  }
  w.busy = false;
  if (!R(id).running || r.state) return;
  if (res.alive) handleProbeExtras(id, res);
  if (!cfg.settings.watch) return; // só gatilhos/dados/login

  if (res.alive && !res.online) { // sem internet: não adianta recarregar
    if (!w.offline) { w.offline = true; log(id, 'sem internet: esperando a conexão voltar', 'err'); updatePanelHead(id); }
    return;
  }
  w.offline = false;
  // tela branca ou preta: a placa de vídeo apagou o desenho do jogo e ele não voltou (depois de
  // muito tempo minimizado, o PC dormir ou o driver de vídeo reiniciar). Confirma na checagem
  // seguinte e recarrega (na 3ª vez, processo novo). Trava de segurança: no máximo 3 consertos
  // por hora em cada conta; passou disso, para de mexer nela até reabrir o IdleBox.
  if (res.alive && res.gl_lost && !w.glOff && logsOut(a)) skippedForLogin(id, 'recarreguei a tela apagada');
  else if (res.alive && res.gl_lost && !w.glOff) {
    const now = Date.now();
    if (!w.glSince) { w.glSince = now; w.last -= (cfg.settings.watchSec || 30) * 700; return; }
    if (now - (w.glFix || 0) < 120000) return; // acabou de recarregar: dá tempo do jogo abrir
    w.glTimes = (w.glTimes || []).filter((t) => now - t < 3600000);
    if (w.glTimes.length >= 3) {
      w.glOff = true;
      log(id, 'a tela do jogo apagou de novo; parei de recarregar essa conta sozinho até reabrir o IdleBox', 'err');
      toast(`${a.name}: a tela apagou várias vezes, parei de recarregar sozinho`, 'info');
      return;
    }
    w.glTimes.push(now); w.glFix = now; w.glSince = 0; w.glFixes = (w.glFixes || 0) + 1;
    toast(`${a.name}: a placa de vídeo apagou a tela do jogo, recarreguei`, 'info');
    if (w.glFixes % 3 === 0) await optimize(id, 'tela apagada pela placa de vídeo: reaberta num processo novo');
    else { log(id, 'a placa de vídeo apagou a tela do jogo (ficou branca ou preta): recarregada', 'auto'); markAutoReload(id, 'recarregar a tela apagada'); invoke('reload', { id }); }
    return;
  }
  w.glSince = 0;
  if (res.alive && !res.hit) { // tudo certo
    if (w.downSince) {
      const secs = Math.round((Date.now() - w.downSince) / 1000);
      log(id, `voltou sozinha em ${fmtDur(secs * 1000)}`, '');
      toast(`${a.name} voltou (${fmtDur(secs * 1000)})`);
      if (w.alerted || cfg.settings.alerts.eachDrop) sendAlert(`✅ ${a.name} voltou`, `${game(a.gameId)?.name} · ficou fora ${fmtDur(secs * 1000)}`);
    }
    Object.assign(w, { fails: 0, downSince: 0, attempts: 0, alerted: false });
    updatePanelHead(id);
    return;
  }
  // travou (não respondeu) ou caiu (texto de queda na página)
  w.fails++;
  if (w.fails < 2 && !w.downSince) { w.last -= (cfg.settings.watchSec || 30) * 500; return; } // confirma na próxima checagem (em metade do tempo)
  const why = res.alive ? `caiu ("${res.hit}")` : 'travou (a página parou de responder)';
  if (!w.downSince) {
    w.downSince = Date.now();
    dayOf(a).drops++;
    log(id, why, 'err');
    toast(`${a.name} ${why.split(' (')[0]} · recuperando…`, 'err');
    if (cfg.settings.alerts.eachDrop) sendAlert(`⚠️ ${a.name} ${why.split(' (')[0]}`, `${game(a.gameId)?.name} · tentando recuperar sozinho`);
  }
  w.attempts++;
  if (w.attempts >= 4 && !w.alerted) {
    w.alerted = true;
    log(id, 'não voltou depois de 3 tentativas: precisa de você', 'err');
    sendAlert(`🛑 ${a.name} precisa de você`, `${game(a.gameId)?.name} · ${why}. Tentei recuperar 3 vezes e não voltou.`, id);
  }
  updatePanelHead(id);
  // tentativa 1 e 3: recarrega; 2 e 4+: reabre num processo novo
  if (w.attempts % 2 === 1 && res.alive) { markAutoReload(id, 'recuperar a conta'); invoke('reload', { id }); }
  else await optimize(id, 'reaberta pelo vigia');
  // espera mais a cada tentativa (30 s, 60 s, 90 s... até 3 min)
  w.last = Date.now() + Math.min(w.attempts * 30, 180) * 1000 - (cfg.settings.watchSec || 30) * 1000;
}

// ---------- painéis da grade ----------
const TOOL = (act, icon, title, cls = '') => `<button class="icon-btn ${cls}" data-act="${act}" title="${title}">${ic(icon)}</button>`;

function buildPanel(id) {
  const a = acc(id), g = game(a.gameId), r = R(id);
  const p = document.createElement('div');
  p.className = 'panel';
  p.dataset.id = id;
  p.innerHTML = `<div class="ph">
      <span class="dot on"></span>${fav(g?.url, g?.name)}<span class="pname"></span><span class="mir"></span><span class="badge mem">—</span><span class="grow"></span>
      <div class="tools">
        <span class="wide-only">${TOOL('zoomOut', 'zoomOut', 'Diminuir zoom')}${TOOL('zoomIn', 'zoomIn', 'Aumentar zoom')}<span class="sep"></span></span>
        ${TOOL('reload', 'refresh', 'Recarregar (F5)')}${TOOL('mute', 'volume', 'Som')}
        ${TOOL('optimize', 'gauge', 'Otimizar: reabre num processo novo')}
        <span class="wide-only">${TOOL('detach', 'external', 'Destacar em outra janela')}</span>
        ${TOOL('focus', 'focus', 'Foco (só essa conta)')}<span class="sep"></span>${TOOL('stop', 'power', 'Desligar', 'stop')}
      </div></div><div class="pb"></div>`;
  p.addEventListener('mousedown', () => select(id));
  p.querySelector('.ph').addEventListener('click', (e) => {
    const b = e.target.closest('button[data-act]');
    if (b) panelAction(id, b.dataset.act);
  });
  p.querySelector('.ph').addEventListener('dblclick', (e) => { if (!e.target.closest('button')) panelAction(id, 'focus'); });
  r.panel = p;
  grid.appendChild(p);
  setPanelBody(id);
  updatePanelHead(id);
}

function setPanelBody(id) {
  const r = R(id), body = r.panel?.querySelector('.pb');
  if (!body) return;
  if (r.detached) {
    body.innerHTML = `<div class="placeholder"><div class="big">${ic('external')}</div>
      <div>Essa conta está numa janela separada</div><button class="btn">${ic('collapseWin')}Trazer de volta</button></div>`;
    body.querySelector('button').onclick = () => invoke('close_detached', { id });
  } else {
    body.innerHTML = '<div class="loading"><div class="spinner"></div><span>carregando…</span></div>';
  }
}

function memLevel(a, mem) {
  const lim = limitOf(a);
  return mem > lim ? 'high' : mem > lim * 0.75 ? 'mid' : '';
}

function updatePanelHead(id) {
  const r = R(id), p = r.panel, a = acc(id);
  if (!p || !a) return;
  p.querySelector('.pname').textContent = a.name;
  const mb = p.querySelector('[data-act=mute]');
  mb.innerHTML = ic(isMuted(id) ? 'volumeX' : 'volume');
  mb.classList.toggle('on', isMuted(id));
  p.querySelector('[data-act=focus]').classList.toggle('on', focusId === id);
  p.querySelector('[data-act=detach]').title = r.detached ? 'Trazer de volta' : 'Destacar em outra janela';
  const down = r.w.downSince || r.w.offline;
  p.querySelector('.dot').className = 'dot ' + (r.state || down ? 'busy' : 'on');
  const badge = p.querySelector('.badge');
  if (r.state) { badge.className = 'badge state'; badge.textContent = r.state + '…'; }
  else if (r.w.offline) { badge.className = 'badge high'; badge.textContent = 'sem internet'; }
  else if (r.w.downSince) { badge.className = 'badge high'; badge.textContent = 'recuperando…'; }
  else { badge.className = 'badge mem ' + memLevel(a, r.mem); badge.textContent = r.mem ? fmtMB(r.mem) : '—'; }
  p.classList.toggle('sel', selectedId === id);
  if (typeof mirrorTag === 'function') mirrorTag(p, id);
}

function setZoom(id, z) {
  z = Math.round(Math.min(3, Math.max(0.3, z)) * 10) / 10;
  acc(id).zoom = z;
  save();
  invoke('set_zoom', { id, zoom: z });
}

function panelAction(id, act) {
  const r = R(id), a = acc(id);
  switch (act) {
    case 'reload': markManualReload(id); invoke('reload', { id }); break;
    case 'mute':
      r.muted = !r.muted;
      invoke('set_muted', { id, muted: isMuted(id) });
      updatePanelHead(id);
      renderDetails();
      break;
    case 'zoomIn': setZoom(id, (a.zoom || 1) + 0.1); renderDetails(); break;
    case 'zoomOut': setZoom(id, (a.zoom || 1) - 0.1); renderDetails(); break;
    case 'optimize': optimize(id); break;
    case 'detach': r.detached ? invoke('close_detached', { id }) : detach(id); break;
    case 'focus': setFocus(focusId === id ? null : id); break;
    case 'stop': stopAccount(id); break;
  }
}

function setFocus(id) {
  focusId = id;
  if (id) view = 'grade';
  if (id) select(id);
  layoutGrid();
  Object.keys(rt).forEach(updatePanelHead);
  renderCrumb();
}

function layoutGrid() {
  const panels = $$('.panel', grid);
  $('.empty', grid)?.remove();
  $('.summary', grid)?.remove();
  if (focusId && !R(focusId).running) focusId = null;
  const resumo = view === 'resumo';
  // Lista + palco: só a conta escolhida fica na tela (a lista mostra o resto)
  let stage = null;
  if (curTheme().id === 'palco' && !focusId && !resumo) {
    const cand = panels.filter((p) => inFilter(p.dataset.id));
    stage = (cand.find((p) => p.dataset.id === selectedId) || cand[0])?.dataset.id || null;
  }
  panels.forEach((p) => p.classList.toggle('hidden', resumo || (!!focusId && p.dataset.id !== focusId)
    || (!focusId && !inFilter(p.dataset.id)) || (!!stage && p.dataset.id !== stage)));
  $$('#layoutSeg button').forEach((b) => b.classList.toggle('active', resumo ? b.dataset.layout === 'resumo' : b.dataset.layout === String(cfg.settings.layout)));
  if (resumo) {
    grid.style.gridTemplateColumns = '1fr';
    grid.style.gridTemplateRows = '1fr';
    grid.insertAdjacentHTML('beforeend', '<div class="summary"></div>');
    renderSummary();
    renderCrumb();
    scheduleLayout();
    return;
  }
  const shown = panels.filter((p) => !p.classList.contains('hidden'));
  const n = focusId ? 1 : shown.length;
  if (!n) {
    const hasGames = cfg.games.length > 0;
    grid.insertAdjacentHTML('beforeend', `<div class="empty"><div class="big">${ic('gamepad')}</div>
      <h2>${hasGames ? 'Nenhuma conta ligada' : 'Bem-vindo ao IdleBox'}</h2>
      <p>${hasGames ? 'Clique numa conta na barra da esquerda pra ligar.' : 'Adicione um jogo idle pra começar. Cada conta fica com o login separado.'}</p>
      ${hasGames ? '' : `<button class="btn primary" id="emptyAdd">${ic('plus')}Adicionar jogo</button>`}</div>`);
    $('#emptyAdd')?.addEventListener('click', addGame);
  }
  // Bento: a conta escolhida fica grande e as outras em volta
  const bento = curTheme().id === 'bento' && cfg.settings.layout === 'auto' && !focusId && n >= 3;
  grid.classList.toggle('bento', bento);
  const bigId = bento ? (shown.some((p) => p.dataset.id === selectedId) ? selectedId : shown[0].dataset.id) : null;
  panels.forEach((p) => { p.classList.toggle('big', p.dataset.id === bigId); p.style.order = p.dataset.id === bigId ? '-1' : ''; });
  if (bento) {
    const small = n - 1;
    const rows = small <= 4 ? 2 : 2 + Math.ceil((small - 4) / 3);
    grid.style.gridTemplateColumns = n === 3 ? '2fr 1fr' : '2fr 1fr 1fr';
    grid.style.gridTemplateRows = `repeat(${rows}, minmax(0, 1fr))`;
    renderCrumb();
    scheduleLayout();
    return;
  }
  let cols = cfg.settings.layout === 'auto' ? Math.ceil(Math.sqrt(n)) : +cfg.settings.layout;
  cols = Math.max(1, Math.min(cols, n || 1));
  const rows = Math.max(1, Math.ceil(n / cols));
  grid.style.gridTemplateColumns = `repeat(${cols}, minmax(0, 1fr))`;
  grid.style.gridTemplateRows = `repeat(${rows}, minmax(0, 1fr))`;
  renderCrumb();
  scheduleLayout();
}

function renderSummary() {
  const el = $('.summary', grid);
  if (!el) return;
  const accs = cfg.accounts.filter((a) => inFilter(a.id));
  const on = accs.filter((a) => R(a.id).running);
  let ms = 0, opt = 0, drops = 0;
  accs.forEach((a) => { const d = dayOf(a); ms += d.ms; opt += d.opt; drops += d.drops; });
  const downNow = on.filter((a) => R(a.id).w.downSince || R(a.id).w.offline).length;
  const kpi = (icon, label, value, sub = '', cls = '') => `<div class="kpi ${cls}"><span class="ki">${ic(icon)}</span><div><small>${label}</small><b>${value}</b>${sub ? `<em>${sub}</em>` : ''}</div></div>`;
  const rows = accs.map((a) => {
    const r = R(a.id), d = dayOf(a), g = game(a.gameId);
    const down = r.w.downSince || r.w.offline;
    const status = !r.running ? '<span class="st off">desligada</span>' : r.state ? `<span class="st busy">${r.state}</span>`
      : down ? '<span class="st bad">recuperando</span>' : r.detached ? '<span class="st ok">janela separada</span>' : '<span class="st ok">rodando</span>';
    const pct = r.mem ? Math.min(100, (r.mem / limitOf(a)) * 100) : 0;
    const last = (a.history || []).find((h) => h.d === today());
    return `<tr data-id="${a.id}">
      <td><div class="who">${fav(g?.url, g?.name)}<div><b>${esc(a.name)}</b><small>${esc(g?.name)}</small></div></div></td>
      <td>${status}</td>
      <td class="num">${fmtDur(d.ms)}</td>
      <td><div class="mbar"><span>${r.running && r.mem ? fmtMB(r.mem) : '—'}</span><div class="bar"><i style="width:${pct}%;background:${pct >= 100 ? 'var(--bad)' : pct >= 75 ? 'var(--warn)' : 'var(--ok)'}"></i></div></div></td>
      <td class="num">${r.running && r.mem ? fmtPct(r.cpu) : '—'}</td>
      <td class="num">${d.opt}</td>
      <td class="num ${d.drops ? 'warn' : ''}">${d.drops}</td>
      <td class="num">${summaryData(a)}</td>
      <td class="last">${last ? `<time>${last.t}</time> ${esc(last.text)}` : '<span class="muted">—</span>'}</td>
      <td class="act"><button class="btn ghost sm" data-s="${r.running ? 'focus' : 'start'}">${ic(r.running ? 'focus' : 'play')}${r.running ? 'Ver' : 'Ligar'}</button></td>
    </tr>`;
  }).join('');
  el.innerHTML = `
    <div class="kpis">
      ${kpi('layers', 'Contas ligadas', `${on.length}<span>/${accs.length}</span>`)}
      ${kpi('clock', 'Farmando hoje', fmtDur(ms), 'todas as contas somadas')}
      ${kpi('memory', 'Memória agora', totals.mem ? fmtMB(totals.mem) : '—', totals.mem ? fmtPct(totals.cpu) + ' de CPU' : '')}
      ${kpi('gauge', 'Otimizações hoje', opt)}
      ${kpi('shield', 'Quedas hoje', drops, downNow ? `${downNow} recuperando agora` : drops ? 'todas recuperadas' : 'nenhuma', downNow ? 'bad' : '')}
    </div>
    ${accs.length ? `<div class="tbl-wrap"><table class="tbl">
      <thead><tr><th>Conta</th><th>Status</th><th>Hoje</th><th>Memória</th><th>CPU</th><th>Otim.</th><th>Quedas</th><th>Dados do jogo</th><th>Último evento</th><th></th></tr></thead>
      <tbody>${rows}</tbody></table></div>` : '<div class="muted" style="padding:20px">Nenhuma conta ainda.</div>'}
    ${compareHtml()}
    ${calendarHtml()}`;
  el.onclick = (e) => {
    if (statsClick(e)) return;
    const b = e.target.closest('[data-s]');
    const tr = e.target.closest('tr[data-id]');
    if (!tr) return;
    const id = tr.dataset.id;
    if (b?.dataset.s === 'start') startAccount(id);
    else if (b?.dataset.s === 'focus') setFocus(id);
    else select(id);
  };
}

// Os jogos são janelas nativas do WebView2 por cima da interface:
// o Rust posiciona cada uma em cima da célula certa. Só manda quando algo mudou.
let layoutRaf = 0, lastLayout = '', layoutForce = false, lastForce = 0;
/** force: reaplica a posição de todas as contas, mesmo sem mudança (corrige conta que o Windows mostrou sozinho). */
function scheduleLayout(force = false) {
  if (force === true) layoutForce = true;
  // setTimeout em vez de requestAnimationFrame: o Windows pode pausar os quadros da interface quando
  // as contas cobrem quase toda a janela, e aí a posição nova nunca era enviada
  clearTimeout(layoutRaf);
  layoutRaf = setTimeout(() => {
    const rects = [];
    if (!modalOpen) {
      for (const [id, r] of Object.entries(rt)) {
        if (!r.running || r.detached || !r.panel || r.panel.classList.contains('hidden')) continue;
        const b = r.panel.querySelector('.pb').getBoundingClientRect();
        if (b.width > 2 && b.height > 2) rects.push({ id, x: Math.round(b.left), y: Math.round(b.top), w: Math.round(b.width), h: Math.round(b.height) });
      }
    }
    const eco = !!cfg?.settings.eco;
    const key = JSON.stringify([rects, eco, Object.keys(rt).filter((k) => rt[k].running && !rt[k].state)]);
    const force = layoutForce;
    if (key === lastLayout && !force) return;
    lastLayout = key;
    layoutForce = false;
    if (force) lastForce = Date.now();
    invoke('layout', { rects, eco, force });
  }, 16);
}
new ResizeObserver(scheduleLayout).observe(grid);
window.addEventListener('resize', scheduleLayout);

// ---------- barra lateral ----------
function select(id) {
  if (selectedId === id) return;
  selectedId = id;
  renderSidebar();
  renderDetails();
  Object.keys(rt).forEach(updatePanelHead);
  if (['bento', 'palco'].includes(curTheme().id) && !focusId) layoutGrid();
}

function renderSidebar() {
  const el = $('#games');
  el.innerHTML = '';
  renderGroups();
  const filtering = !!cfg.settings.groupFilter;
  for (const g of cfg.games) {
    const accs = cfg.accounts.filter((a) => a.gameId === g.id && inFilter(a.id));
    if (filtering && !accs.length) continue;
    const on = accs.filter((a) => R(a.id).running).length;
    const box = document.createElement('div');
    box.className = 'game';
    box.innerHTML = `<div class="gh" title="${esc(g.url)}">${fav(g.url, g.name)}<span class="name">${esc(g.name)}</span>
        <span class="pill">${on}/${accs.length}</span>
        <button class="icon-btn" data-g="edit" title="Editar jogo">${ic('more')}</button></div>
      <div class="accs"></div>
      <button class="add-acc" data-g="add" title="Nova conta">${ic('plus')}<span>Nova conta</span></button>`;
    const list = box.querySelector('.accs');
    for (const a of accs) {
      const r = R(a.id);
      const row = document.createElement('div');
      row.className = 'acc' + (r.running ? ' on' : '') + (selectedId === a.id ? ' sel' : '') + (multi.has(a.id) ? ' multi' : '');
      row.title = a.note ? `${a.name}\n${a.note}` : a.name;
      row.dataset.acc = a.id;
      const grp = a.groupId && groupOf(a.groupId);
      if (grp) { row.style.setProperty('--gc', grp.color); row.classList.add('grouped'); }
      dragRow(row, a);
      row.innerHTML = `<span class="dot ${r.state ? 'busy' : ''}"></span><span class="ini">${esc(initials(a.name))}</span><span class="name">${esc(a.name)}<span class="pal-data" data-pal="${a.id}"></span></span>
        <span class="mem" data-mem="${a.id}">${r.running && r.mem ? fmtMB(r.mem) : ''}</span>
        <button class="icon-btn" title="${r.running ? 'Desligar' : 'Ligar'}">${ic(r.running ? 'power' : 'play')}</button>`;
      row.onclick = (e) => {
        if (e.ctrlKey || e.shiftKey || e.metaKey) return toggleMulti(a.id); // Ctrl+clique: seleciona várias
        if (e.target.closest('button')) return r.running ? stopAccount(a.id) : startAccount(a.id);
        select(a.id);
        if (!r.running) startAccount(a.id);
        else if (focusId && focusId !== a.id) setFocus(a.id);
      };
      list.appendChild(row);
    }
    box.querySelector('[data-g=add]').onclick = () => addAccount(g.id);
    box.querySelector('[data-g=edit]').onclick = () => editGame(g.id);
    el.appendChild(box);
  }
}

function renderCrumb() {
  const el = $('#crumb');
  [...multi].forEach((id) => { if (!acc(id)) multi.delete(id); });
  el.classList.toggle('bulk-on', multi.size > 0);
  $('#topbar').classList.toggle('bulk-mode', multi.size > 0);
  if (multi.size) return bulkCrumb(el);
  const total = cfg.accounts.length, on = Object.values(rt).filter((r) => r.running).length;
  if (view === 'resumo') {
    el.innerHTML = `<span>${ic('chart')}</span><span>Resumo do dia</span><span class="sub">${new Date().toLocaleDateString('pt-BR', { weekday: 'long', day: 'numeric', month: 'long' })}</span>`;
  } else if (focusId && acc(focusId)) {
    el.innerHTML = `<span>${ic('focus')}</span><span>Foco · ${esc(acc(focusId).name)}</span>
      <button class="btn ghost" id="exitFocus">Sair do foco <span class="muted">Esc</span></button>`;
    $('#exitFocus').onclick = () => setFocus(null);
  } else {
    el.innerHTML = `<span>Todas as contas</span><span class="sub">${on} de ${total} ligadas</span>`;
  }
  if (typeof mirrorPill === 'function') mirrorPill(el);
}

async function addGame() {
  let picked = null;
  const res = await ask({
    title: 'Adicionar jogo',
    html: `<div class="catalog">${CATALOG.map((c, i) => `<button type="button" data-cat="${i}">${fav(c.url, c.name)}<span>${esc(c.name)}</span></button>`).join('')}</div>`,
    onMount: (f) => $$('[data-cat]', f).forEach((b) => (b.onclick = () => {
      picked = CATALOG[+b.dataset.cat];
      $$('[data-cat]', f).forEach((x) => x.classList.toggle('picked', x === b));
      f.elements.name.value = picked.name;
      f.elements.url.value = picked.url;
    })),
    fields: [
      { key: 'name', label: 'Nome', placeholder: 'Ex.: Ashensfall', required: true },
      { key: 'url', label: 'Endereço do jogo', placeholder: 'ashensfall.com', required: true },
    ],
    okLabel: 'Adicionar',
  });
  if (!res) return;
  let url;
  try { url = normUrl(res.url); } catch { return alertBox('Esse endereço não parece válido.'); }
  const g = { id: uid('g'), name: res.name || hostOf(url), url };
  cfg.games.push(g);
  save();
  addAccount(g.id);
}

async function editGame(gid) {
  const g = game(gid);
  const res = await ask({
    title: 'Editar jogo',
    danger: 'Apagar jogo',
    fields: [
      { key: 'name', label: 'Nome', value: g.name, required: true },
      { key: 'url', label: 'Endereço inicial', value: g.url, required: true },
      { key: 'links', type: 'textarea', label: 'Atalhos (wiki, mercado, live...)', rows: 3,
        value: (g.links || []).map((l) => `${l.name} | ${l.url}`).join('\n'),
        placeholder: 'Wiki | https://wiki.exemplo.com\nLive | https://twitch.tv/canal',
        hint: 'Um por linha: Nome | endereço. Abrem numa janela com o login da conta.' },
      { key: 'dropWords', label: 'Textos que mostram que caiu (opcional)', value: g.dropWords || '',
        placeholder: 'ex.: você foi desconectado, sessão expirada', hint: 'Separados por vírgula. Se aparecer na tela, o vigia recarrega a conta.' },
      { key: 'triggers', type: 'textarea', label: 'Gatilhos de alerta (opcional)', rows: 3, value: g.triggers || '',
        placeholder: 'inventário cheio\nvocê morreu\ncaptcha', hint: 'Um por linha. Quando aparecer na tela de qualquer conta, você recebe um alerta (com print, se ligado). O IdleBox só avisa, não joga por você.' },
    ],
  });
  if (!res) return;
  if (res.__danger) {
    const accs = cfg.accounts.filter((a) => a.gameId === gid);
    if (!(await confirmBox(`Apagar "${g.name}"?`, `${accs.length} conta(s) serão desligadas e o login delas apagado.`))) return;
    for (const a of accs) await deleteAccount(a.id, true);
    cfg.games = cfg.games.filter((x) => x.id !== gid);
    save();
    return renderAll();
  }
  try { g.url = normUrl(res.url); } catch { return alertBox('Esse endereço não parece válido.'); }
  g.name = res.name;
  g.dropWords = res.dropWords;
  g.triggers = res.triggers;
  g.links = res.links.split('\n').map((line) => {
    const [name, url] = line.includes('|') ? line.split('|').map((x) => x.trim()) : [hostOf(normSafe(line)), line.trim()];
    const u = normSafe(url);
    return u ? { name: name || hostOf(u), url: u } : null;
  }).filter(Boolean);
  save();
  renderAll();
}
function normSafe(u) { try { return u ? normUrl(u) : null; } catch { return null; } }

function addAccount(gid) {
  const n = cfg.accounts.filter((a) => a.gameId === gid).length + 1;
  const a = { id: uid('c'), gameId: gid, name: `Conta ${n}`, zoom: 1, autoOptimize: true, limitMB: 1536, restartHours: 0, history: [] };
  cfg.accounts.push(a);
  save();
  selectedId = a.id;
  startAccount(a.id);
}

async function deleteAccount(id, skipConfirm = false) {
  const a = acc(id);
  if (!skipConfirm && !(await confirmBox(`Apagar "${a.name}"?`, 'A conta será desligada e o login dela apagado deste app.'))) return;
  await stopAccount(id);
  cfg.accounts = cfg.accounts.filter((x) => x.id !== id);
  delete rt[id];
  if (selectedId === id) selectedId = null;
  save();
  invoke('clear_profile', { id }).catch(() => {});
  invoke('vault_delete', { id }).catch(() => {});
  vaultIds.delete(id);
  renderAll();
}

// ---------- painel de detalhes ----------
function renderDetails() {
  const el = $('#details');
  const ae = document.activeElement;
  if (ae && el.contains(ae) && (ae.tagName === 'TEXTAREA' || (ae.tagName === 'INPUT' && ['number', 'datetime-local'].includes(ae.type)))) return; // digitando: não apaga o campo
  const a = selectedId && acc(selectedId);
  if (!a) {
    el.innerHTML = `<div class="d-empty">${ic('layers')}<div>Selecione uma conta pra ver<br>consumo, otimização e histórico.</div></div>`;
    return;
  }
  const r = R(a.id), g = game(a.gameId), off = !r.running ? 'disabled' : '';
  const hist = (a.history || []).slice(0, 15);
  el.innerHTML = `
    <div class="d-head">
      <div class="avatar">${fav(g?.url, g?.name, 'lg')}<span class="dot ${r.running ? 'on' : ''}"></span></div>
      <div style="min-width:0"><h2>${esc(a.name)}</h2><div class="sub">${esc(g?.name)} · <span id="dStatus"></span></div></div>
    </div>
    <div class="chips">
      <span class="chip" title="Tempo ligada hoje">${ic('clock')}<span id="dToday">—</span></span>
      <span class="chip" title="Último reinício do processo">${ic('history')}<span id="dSince">—</span></span>
      <span class="chip" id="dHealth" title="Vigia de queda">${ic('shield')}<span>—</span></span>
    </div>
    <div class="qa">
      <button data-a="reload" ${off}>${ic('refresh')}Recarregar</button>
      <button data-a="mute" class="${isMuted(a.id) ? 'on' : ''}" ${off}>${ic(isMuted(a.id) ? 'volumeX' : 'volume')}Som</button>
      <button data-a="detach" ${off}>${ic(r.detached ? 'collapseWin' : 'external')}${r.detached ? 'Recolher' : 'Destacar'}</button>
      <button data-a="focus" class="${focusId === a.id ? 'on' : ''}" ${off}>${ic('focus')}Foco</button>
    </div>

    <div class="sec">
      <div class="sec-h">Consumo <small>últimos 3 min</small></div>
      <div class="cards">
        <div class="card"><small>${ic('memory')}Memória</small><b id="dMem">—</b><canvas id="cMem"></canvas></div>
        <div class="card"><small>${ic('cpu')}CPU</small><b id="dCpu">—</b><canvas id="cCpu"></canvas></div>
      </div>
      <div class="bar"><i id="dBar"></i></div>
      <div class="bar-l"><span id="dBarTxt">—</span><span>limite ${fmtMB(limitOf(a))}</span></div>
    </div>

    <div class="sec">
      <div class="sec-h">Dados do jogo <small>lidos da tela</small></div>
      <div id="gData" class="gd"></div>
      <button class="btn ghost add-field" data-a="addField" ${off || (r.detached ? 'disabled' : '')}>${ic('plus')}Acompanhar um número da tela</button>
    </div>

    <div class="sec">
      <div class="sec-h">Otimizar</div>
      <button class="opt" data-a="optimize" ${off || (r.detached ? 'disabled' : '')}>
        <span class="oi">${ic('gauge')}</span>
        <span><b>Otimizar agora</b><small>Reabre num processo novo e libera a memória acumulada</small></span>
        ${ic('chevronRight', 'chev')}
      </button>
      <label class="set" style="margin-top:8px"><span>Otimizar sozinho</span><input type="checkbox" class="switch" id="dAuto" ${a.autoOptimize ? 'checked' : ''}></label>
      <label class="set"><span>Quando passar de</span><span class="r"><input type="number" id="dLimit" min="256" step="128" value="${limitOf(a)}">MB</span></label>
      <label class="set"><span>Reiniciar a cada</span><span class="r"><input type="number" id="dRestart" min="0" max="48" step="1" value="${a.restartHours || 0}">h</span></label>
      <label class="set" title="Só recarrega a página (mais rápido que otimizar). 0 = nunca"><span>Recarregar a cada</span><span class="r"><input type="number" id="dReloadMin" min="0" max="1440" step="5" value="${a.reloadMin || 0}">min</span></label>
      <div class="set"><span>Zoom</span><span class="zoom">
        <button class="icon-btn" data-a="zoomOut" title="Diminuir">${ic('minus')}</button><span>${Math.round((a.zoom || 1) * 100)}%</span>
        <button class="icon-btn" data-a="zoomIn" title="Aumentar">${ic('plus')}</button></span></div>
    </div>

    ${(g?.links || []).length ? `<div class="sec">
      <div class="sec-h">Atalhos do jogo <small>abre com o login desta conta</small></div>
      <div class="links">${g.links.map((l, i) => `<button class="btn" data-link="${i}">${fav(l.url, l.name)}${esc(l.name)}</button>`).join('')}</div>
    </div>` : ''}

    <div class="sec">
      <div class="sec-h">Histórico <small>${(a.history || []).length} eventos</small></div>
      ${hist.length ? `<div class="tl">${hist.map((h) => `<div class="it ${h.kind || ''}"><time>${h.t}</time><span class="rail"></span><span class="txt">${esc(h.text)}</span></div>`).join('')}</div>`
        : '<div class="tl-empty">Nada ainda. Otimizações e erros aparecem aqui.</div>'}
    </div>

    <div class="sec">
      <div class="sec-h">Login salvo <small>${vaultIds.has(a.id) ? 'criptografado pelo Windows' : 'opcional'}</small></div>
      ${vaultIds.has(a.id) ? `<div class="acts">
        <button class="btn" data-a="fill" ${off || (r.detached ? 'disabled' : '')}>${ic('key')}Preencher agora</button>
        <button class="btn" data-a="vaultSet">${ic('pencil')}Trocar</button>
        <button class="btn danger full" data-a="vaultDel">${ic('trash')}Apagar login salvo</button>
      </div>
      <label class="set" style="margin-top:6px"><span>Entrar sozinho se cair o login</span><input type="checkbox" class="switch" id="dAutoLogin" ${a.autoLogin ? 'checked' : ''}></label>`
      : `<button class="btn block" data-a="vaultSet">${ic('key')}Salvar usuário e senha</button>
      <div class="hint" style="margin-top:6px">Fica guardado só neste PC, criptografado pelo Windows. Serve pra preencher o login quando o jogo deslogar.</div>`}
      <label class="set" style="margin-top:8px"><span>${esc(game(a.gameId)?.name || 'O jogo')} desloga ao recarregar</span><input type="checkbox" class="switch" id="dLogout" ${game(a.gameId)?.logoutOnReload ? 'checked' : ''}></label>
      <div class="hint">Ligado, o IdleBox não recarrega nem otimiza sozinho as contas desse jogo (a não ser com o login salvo e "Entrar sozinho" ligado). Ele liga isso sozinho quando percebe.</div>
    </div>

    ${notesHtml(a)}

    <div class="sec">
      <div class="sec-h">Conta</div>
      <label class="set"><span>Grupo</span><select id="dGroup"><option value="">Sem grupo</option>${(cfg.groups || []).map((x) => `<option value="${x.id}" ${a.groupId === x.id ? 'selected' : ''}>${esc(x.name)}</option>`).join('')}<option value="+">Novo grupo…</option></select></label>
      <div class="acts">
        <button class="btn full" data-a="float" ${off}>${ic('pin')}${r.detached ? 'Voltar pra grade' : 'Janela flutuante (sempre por cima)'}</button>
        <button class="btn" data-a="rename">${ic('pencil')}Renomear</button>
        <button class="btn" data-a="logout">${ic('logout')}Sair do login</button>
        <button class="btn full" data-a="report">${ic('bug')}Meu jogo não funciona</button>
        <button class="btn danger full" data-a="delete">${ic('trash')}Apagar conta</button>
        <button class="btn ${r.running ? 'danger' : 'primary'} full block" data-a="power">${ic(r.running ? 'power' : 'play')}${r.running ? 'Desligar' : 'Ligar'}</button>
      </div>
    </div>`;

  el.onclick = async (e) => {
    const b = e.target.closest('[data-a]');
    const lk = e.target.closest('[data-link]');
    if (lk) {
      const l = g.links[+lk.dataset.link];
      return invoke('open_extra', { id: a.id, title: `${l.name} · ${a.name}`, url: l.url, blockAds: !!cfg.settings.blockAds }).catch((err) => toast(String(err), 'err'));
    }
    if (!b || b.disabled) return;
    const id = a.id;
    switch (b.dataset.a) {
      case 'rename': {
        const res = await ask({ title: 'Renomear conta', fields: [{ key: 'name', label: 'Nome', value: a.name, required: true }] });
        if (res?.name) { a.name = res.name; save(); renderAll(); }
        break;
      }
      case 'logout':
        if (await confirmBox('Sair do login dessa conta?', 'Apaga cookies e dados salvos dela. Você vai precisar logar de novo.')) {
          const was = R(id).running;
          await stopAccount(id);
          await invoke('clear_profile', { id }).then(() => toast('Login apagado')).catch((err) => toast(String(err), 'err'));
          a.lastUrl = null;
          save();
          log(id, 'login apagado');
          if (was) startAccount(id);
        }
        break;
      case 'delete': deleteAccount(id); break;
      case 'addField': addField(id); break;
      case 'fill': fillLogin(id, true, false); break;
      case 'vaultSet': setVault(id); break;
      case 'vaultDel':
        if (await confirmBox('Apagar o login salvo?', 'O usuário e a senha guardados desta conta vão ser apagados do cofre.')) {
          await invoke('vault_delete', { id }).catch(() => {});
          vaultIds.delete(id); a.autoLogin = false; save(); renderDetails();
        }
        break;
      case 'float':
        if (r.detached) invoke('close_detached', { id });
        else detach(id, true);
        break;
      case 'report': openReport(id); break;
      case 'remind': setReminder(a); break;
      case 'remindDel': delete a.remind; save(); renderDetails(); break;
      case 'goal': break;
      case 'power': r.running ? stopAccount(id) : startAccount(id); break;
      default: panelAction(id, b.dataset.a);
    }
  };
  $('#dAuto').onchange = (e) => { a.autoOptimize = e.target.checked; save(); };
  $('#dLimit').onchange = (e) => { a.limitMB = Math.max(256, +e.target.value || 1536); save(); renderDetails(); };
  $('#dRestart').onchange = (e) => { a.restartHours = Math.max(0, Math.min(48, +e.target.value || 0)); save(); };
  $('#dReloadMin').onchange = (e) => { a.reloadMin = Math.max(0, Math.min(1440, Math.round(+e.target.value || 0))); R(a.id).lastReload = Date.now(); save(); };
  $('#dGroup').onchange = (e) => {
    if (e.target.value === '+') { multi = new Set([a.id]); editGroup(null).then(() => { multi.clear(); renderAll(); }); return; }
    if (e.target.value) a.groupId = e.target.value; else delete a.groupId;
    save(); renderSidebar(); layoutGrid();
  };
  bindNotes(a);
  const al = $('#dAutoLogin');
  if (al) al.onchange = (e) => { a.autoLogin = e.target.checked; save(); };
  const lo = $('#dLogout');
  if (lo) lo.onchange = (e) => { const g = game(a.gameId); if (g) { g.logoutOnReload = e.target.checked; save(); } };
  el.querySelectorAll('[data-rmf]').forEach((b) => (b.onclick = (e) => { e.stopPropagation(); removeField(a.gameId, +b.dataset.rmf); }));
  updateLive();
}

function spark(canvas, vals, color) {
  if (!canvas) return;
  const dpr = window.devicePixelRatio || 1;
  const w = Math.round(canvas.clientWidth * dpr), h = Math.round(canvas.clientHeight * dpr);
  if (!w || !h) return;
  if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
  const c = canvas.getContext('2d');
  c.clearRect(0, 0, w, h);
  if (vals.length < 2) return;
  const max = Math.max(...vals) * 1.15 || 1, min = Math.min(...vals) * 0.85;
  const span = max - min || 1;
  const pts = vals.map((v, i) => [(i / (vals.length - 1)) * w, h - ((v - min) / span) * (h - 3 * dpr) - 1.5 * dpr]);
  c.beginPath();
  pts.forEach(([x, y], i) => (i ? c.lineTo(x, y) : c.moveTo(x, y)));
  c.strokeStyle = color;
  c.lineWidth = 1.5 * dpr;
  c.lineJoin = 'round';
  c.stroke();
  c.lineTo(w, h);
  c.lineTo(0, h);
  c.closePath();
  const grd = c.createLinearGradient(0, 0, 0, h);
  grd.addColorStop(0, color + '55');
  grd.addColorStop(1, color + '00');
  c.fillStyle = grd;
  c.fill();
}

function updateLive() {
  if (document.hidden) return; // janela minimizada/na bandeja: não desenha nada
  if (view === 'resumo') renderSummary();
  for (const id of Object.keys(rt)) {
    const r = rt[id];
    if (r.panel && !r.state) updatePanelHead(id);
    const s = document.querySelector(`[data-mem="${id}"]`);
    if (s) s.textContent = r.running && r.mem ? fmtMB(r.mem) : '';
    const pd = document.querySelector(`[data-pal="${id}"]`);
    if (pd && acc(id)) pd.textContent = trText(!r.running ? 'desligada' : dataLineOf(acc(id)) || (r.state ? r.state + '…' : 'rodando'));
  }
  $('#stAcc').textContent = Object.values(rt).filter((r) => r.running).length;
  $('#stMem').textContent = totals.mem ? fmtMB(totals.mem) : '—';
  $('#stCpu').textContent = totals.mem ? fmtPct(totals.cpu) : '—';

  const a = selectedId && acc(selectedId);
  if (!a || !$('#dStatus')) return;
  const r = R(a.id);
  $('#dStatus').textContent = !r.running ? 'desligada' : r.state ? r.state + '…'
    : (r.detached ? 'em janela separada · ' : '') + 'ligada há ' + fmtDur(Date.now() - r.startedAt);
  $('#dToday').textContent = 'hoje ' + fmtDur(dayOf(a).ms);
  const hEl = $('#dHealth');
  const st = !r.running ? ['—', ''] : !cfg.settings.watch ? ['vigia desligado', ''] : r.w.offline ? ['sem internet', 'bad']
    : r.w.downSince ? ['recuperando', 'bad'] : ['online', 'ok'];
  hEl.lastElementChild.textContent = st[0];
  hEl.className = 'chip ' + st[1];
  $('#dSince').textContent = r.running ? 'desde ' + hhmm(new Date(r.lastOpt)) : '—';
  $('#dMem').textContent = r.running && r.mem ? fmtMB(r.mem) : '—';
  $('#dCpu').textContent = r.running && r.mem ? fmtPct(r.cpu) : '—';
  const pct = Math.min(100, (r.mem / limitOf(a)) * 100);
  const bar = $('#dBar');
  bar.style.width = pct + '%';
  bar.style.background = pct >= 100 ? 'var(--bad)' : pct >= 75 ? 'var(--warn)' : 'var(--ok)';
  $('#dBarTxt').textContent = r.mem ? Math.round(pct) + '% do limite' : '—';
  updateGameData(a);
  spark($('#cMem'), r.samples.map((x) => x.mem), '#f97316');
  spark($('#cCpu'), r.samples.map((x) => x.cpu), '#22c55e');
}

// ---------- medição + automações ----------
// A cada 2 s (5 s com a janela minimizada). O Rust só faz varredura pesada a cada 15 s.
let lastTick = Date.now(), lastUptimeSave = 0;
async function tick() {
  try { runSchedule(); } catch { /* regra estragada não para o resto */ }
  try {
    const now = Date.now(), dt = Math.min(now - lastTick, 15000); // PC hibernou: não conta o tempo dormindo
    lastTick = now;
    const ids = Object.entries(rt).filter(([, r]) => r.running).map(([id]) => id);
    if (ids.length) {
      const res = await invoke('metrics', { ids });
      totals = { mem: res.total_mb, cpu: res.total_cpu };
      for (const id of ids) {
        const r = R(id), a = acc(id);
        if (!a) continue;
        addUptime(a, dt);
        if (r.state) continue;
        const m = res.items.find((x) => x.id === id);
        r.mem = m ? m.mem_mb : 0;
        r.cpu = m ? m.cpu : 0;
        if (!m) continue;
        r.samples.push({ mem: r.mem, cpu: r.cpu });
        if (r.samples.length > 90) r.samples.shift();
        if (r.detached) continue;
        if ((cfg.settings.watch || needsProbe(a)) && now - r.w.last > (cfg.settings.watchSec || 30) * 1000) watch(id);
        if (r.w.downSince) continue;
        const since = now - r.lastOpt;
        if (a.autoOptimize && r.mem > limitOf(a) && since > 120000) {
          if (logsOut(a)) skippedForLogin(id, 'otimizei');
          else optimize(id, `otimizada sozinha (passou de ${fmtMB(limitOf(a))})`);
        } else if (a.restartHours > 0 && since > a.restartHours * 3600000) {
          if (logsOut(a)) skippedForLogin(id, 'reiniciei');
          else optimize(id, `reinício programado (${a.restartHours} h)`);
        }
        if (now - (r.lastOpt || 0) < 5000) r.lastReload = now; // acabou de reabrir: conta o "recarregar a cada" daqui
      }
      if (now - lastUptimeSave > 30000) { lastUptimeSave = now; save(); }
    } else {
      totals = { mem: 0, cpu: 0 };
    }
    tickV07(now);
    if (now - lastForce > 8000) scheduleLayout(true);
    updateLive();
  } catch { /* ignora uma medição perdida */ }
  setTimeout(tick, document.hidden ? 5000 : 2000);
}

// ---------- modal ----------
function ask({ title, fields = [], html = '', onMount, danger, okLabel = 'Salvar', text, wide = false, noCancel = false }) {
  return new Promise((resolve) => {
    const m = $('#modal'), f = $('#modalForm'), box = $('#modalFields');
    f.classList.toggle('wide', wide);
    $('#modalCancel').hidden = noCancel;
    $('#modalTitle').textContent = title;
    box.innerHTML = (text ? `<div class="txt">${esc(text)}</div>` : '') + html
      + fields.map(fieldHtml).join('');
    onMount?.(f);
    f.querySelector('[type=submit]').textContent = okLabel;
    const dBtn = $('#modalDanger');
    dBtn.hidden = !danger;
    if (danger) dBtn.innerHTML = ic('trash') + esc(danger);
    const close = (v) => {
      m.classList.add('hidden');
      modalOpen = false;
      scheduleLayout(true);
      document.removeEventListener('keydown', onKey);
      resolve(v);
    };
    const onKey = (e) => { if (e.key === 'Escape') close(null); };
    document.addEventListener('keydown', onKey);
    f.onsubmit = (e) => {
      e.preventDefault();
      const o = {};
      fields.forEach((fl) => {
        if (fl.type === 'section' || fl.type === 'action') return;
        const el = f.elements[fl.key];
        o[fl.key] = fl.type === 'checkbox' ? el.checked : fl.type === 'number' ? +el.value : el.value.trim();
      });
      close(o);
    };
    $('#modalCancel').onclick = () => close(null);
    dBtn.onclick = () => close({ __danger: true });
    // os jogos ficam por cima da interface: some com eles enquanto o modal está aberto
    modalOpen = true;
    scheduleLayout(true);
    m.classList.remove('hidden');
    const first = fields.find((fl) => !fl.type || fl.type === 'text');
    setTimeout(() => (first ? f.elements[first.key].focus() : f.querySelector('[type=submit]').focus()), 0);
  });
}
function fieldHtml(fl) {
  const hint = fl.hint ? `<small class="hint">${esc(fl.hint)}</small>` : '';
  switch (fl.type) {
    case 'section': return `<div class="f-sec">${esc(fl.label)}</div>`;
    case 'action': return `<button type="button" class="btn" data-action="${fl.key}">${fl.icon ? ic(fl.icon) : ''}${esc(fl.label)}</button>`;
    case 'checkbox': return `<label class="f-check"><span><span>${esc(fl.label)}</span>${hint}</span><input type="checkbox" class="switch" name="${fl.key}" ${fl.value ? 'checked' : ''}></label>`;
    case 'textarea': return `<label>${esc(fl.label)}<textarea name="${fl.key}" rows="${fl.rows || 3}" placeholder="${esc(fl.placeholder)}">${esc(fl.value)}</textarea>${hint}</label>`;
    case 'select': return `<label>${esc(fl.label)}<select name="${fl.key}">${fl.options.map(([v, t]) => `<option value="${esc(v)}" ${v === fl.value ? 'selected' : ''}>${esc(t)}</option>`).join('')}</select>${hint}</label>`;
    case 'number': return `<label class="f-check"><span><span>${esc(fl.label)}</span>${hint}</span><input type="number" name="${fl.key}" value="${esc(fl.value)}" min="${fl.min ?? 0}" max="${fl.max ?? 9999}"></label>`;
    default: return `<label>${esc(fl.label)}<input name="${fl.key}" value="${esc(fl.value)}" placeholder="${esc(fl.placeholder)}" ${fl.required ? 'required' : ''} ${fl.secret ? 'type="password"' : ''}>${hint}</label>`;
  }
}
const confirmBox = async (title, text) => !!(await ask({ title, text, okLabel: 'Confirmar' }));
const alertBox = (text) => ask({ title: 'Ops', text, okLabel: 'OK' });

// ---------- geral ----------
function renderAll() {
  renderSidebar();
  renderTimers();
  layoutGrid();
  renderDetails();
  Object.keys(rt).forEach(updatePanelHead);
  updateLive();
}

function applySettingsUI() {
  applyTheme(cfg.settings.theme);
  applyMiniUI();
  $('#btnCollapse').innerHTML = ic('chevronLeft');
  $('#btnCollapse').title = cfg.settings.collapsed ? 'Expandir barra' : 'Recolher barra';
  for (const [sel, key] of [['#setAds', 'blockAds'], ['#setMute', 'muteAll'], ['#setEco', 'eco']]) {
    $(sel).checked = !!cfg.settings[key];
    $(sel).closest('.toggle').classList.toggle('active', !!cfg.settings[key]);
  }
}

// ---------- temas (visual) ----------
// side: como a barra de contas fica ao escolher o tema (o usuário ainda pode recolher/expandir)
const THEMES = [
  { id: 'neon', name: 'Neon', desc: 'Azul-noite e ciano, contas em ícones', side: 'rail', light: false, sw: ['#0a0d1c', '#0e1430', '#22d3ee', '#6d8ff2'] },
  { id: 'comando', name: 'Barra de comando', desc: 'Âmbar, cantos retos, quadros colados', side: 'full', sw: ['#121212', '#1a1a1a', '#ffb347', '#3a3a3a'] },
  { id: 'claro', name: 'Claro', desc: 'Fundo claro, verde, cartões soltos', side: 'full', light: true, sw: ['#f3f4f1', '#ffffff', '#16a34a', '#dfe3dc'] },
  { id: 'taverna', name: 'Taverna RPG', desc: 'Madeira escura, dourado, molduras', side: 'full', sw: ['#120d09', '#1c150e', '#e3b558', '#6b5228'] },
  { id: 'terminal', name: 'Terminal', desc: 'Verde fósforo, letra de código', side: 'full', sw: ['#050805', '#050805', '#9dff9d', '#1f5e1f'] },
  { id: 'dock', name: 'Dock', desc: 'Contas num dock embaixo, coral', side: 'dock', sw: ['#141017', '#2a1d22', '#ff8a65', '#f3a3bd'] },
  { id: 'cyber', name: 'Cyberpunk', desc: 'Amarelo e preto, cantos cortados', side: 'full', sw: ['#0b0b0d', '#fcee0a', '#fcee0a', '#ff2a6d'] },
  { id: 'pixel', name: 'Pixel retrô', desc: 'Cara de 8-bit, bordas pixeladas', side: 'full', light: true, sw: ['#5c94fc', '#ffffff', '#e40058', '#f8b800'] },
  { id: 'bento', name: 'Bento', desc: 'A conta escolhida fica grande', side: 'full', sw: ['#0f1720', '#16222d', '#2dd4bf', '#22354a'] },
  { id: 'win98', name: 'Windows 98', desc: 'Janelinhas cinza com relevo', side: 'full', light: true, sw: ['#008080', '#c0c0c0', '#000080', '#b5b5b5'] },
  { id: 'gameboy', name: 'Game Boy', desc: 'Quatro tons de verde, pixelado', side: 'full', light: true, sw: ['#8bac0f', '#9bbc0f', '#0f380f', '#306230'] },
  { id: 'crt', name: 'Arcade CRT', desc: 'Âmbar com linhas de tela antiga', side: 'full', sw: ['#0a0603', '#100904', '#ff7a00', '#3a220c'] },
  { id: 'grimorio', name: 'Grimório', desc: 'Pergaminho claro e vermelho-vinho', side: 'full', light: true, sw: ['#e7d8b4', '#f4ead0', '#7a1f1f', '#c7ae7e'] },
  { id: 'steampunk', name: 'Steampunk', desc: 'Latão e cobre, com rebites', side: 'full', sw: ['#1a120b', '#231810', '#c8893b', '#5a3d22'] },
  { id: 'floresta', name: 'Floresta', desc: 'Verde-musgo e madeira', side: 'full', sw: ['#111811', '#172117', '#8cbf6a', '#263726'] },
  { id: 'gelo', name: 'Gelo', desc: 'Azul clarinho com vidro fosco', side: 'full', light: true, sw: ['#e6eff6', '#ffffff', '#2b8fd6', '#d6e5f0'] },
  { id: 'abismo', name: 'Profundezas', desc: 'Azul-escuro com brilho verde-água', side: 'full', sw: ['#020c13', '#041722', '#3ff2c8', '#0a2c3a'] },
  { id: 'sakura', name: 'Sakura', desc: 'Rosa clarinho e branco', side: 'full', light: true, sw: ['#fdf1f4', '#ffffff', '#e0628c', '#fbe3ea'] },
  { id: 'oled', name: 'OLED', desc: 'Preto puro, ótimo à noite', side: 'full', sw: ['#000000', '#000000', '#ffffff', '#151515'] },
  { id: 'contraste', name: 'Alto contraste', desc: 'Preto, branco e amarelo, letra maior', side: 'full', sw: ['#000000', '#000000', '#ffe500', '#ffffff'] },
  { id: 'cafe', name: 'Café', desc: 'Marrom quente, cansa menos a vista', side: 'full', sw: ['#1c1510', '#241b14', '#d4a373', '#382a1f'] },
  { id: 'suico', name: 'Suíço minimalista', desc: 'Preto, branco e um vermelho', side: 'full', light: true, sw: ['#ffffff', '#ffffff', '#e30613', '#000000'] },
  { id: 'palco', name: 'Lista + palco', desc: 'Lista com ganhos e uma conta grande', side: 'full', sw: ['#0d1117', '#121821', '#f0a04b', '#212b38'] },
  { id: 'mosaico', name: 'Mosaico compacto', desc: 'Quadros colados, mais espaço pro jogo', side: 'full', sw: ['#0b0c0f', '#000000', '#7dd3fc', '#20242c'] },
  { id: 'noiteazul', name: 'Noite Azul', desc: 'Arte: lua cheia, castelo e borboletas', side: 'full', art: true, sw: ['#060a22', '#0b1440', '#5b8cff', '#16337e'] },
  { id: 'luasangue', name: 'Lua de Sangue', desc: 'Arte: lua vermelha, templo e pétalas', side: 'full', art: true, sw: ['#16030a', '#2a060d', '#ff3352', '#5c0b18'] },
  { id: 'kitsune', name: 'Kitsune', desc: 'Arte: pôr do sol, torii e cerejeiras', side: 'full', art: true, sw: ['#1e0806', '#5a1a0d', '#ff9548', '#ff8f3a'] },
  { id: 'elfica', name: 'Floresta Élfica', desc: 'Arte: floresta, castelo e vaga-lumes', side: 'full', art: true, sw: ['#03100a', '#0a3322', '#3ee08a', '#0e4a30'] },
  { id: 'onipixel', name: 'Oni Pixel', desc: 'Arte em pixel: lua, torii e cerejeiras', side: 'full', art: true, sw: ['#0e0a2a', '#1a1450', '#ff4d6d', '#2a2070'] },
];
const themeOf = (id) => THEMES.find((t) => t.id === id) || THEMES[0];
const curTheme = () => themeOf(cfg?.settings.theme);

function applyTheme(id) {
  const t = themeOf(id), root = document.documentElement;
  root.dataset.theme = t.id;
  root.classList.toggle('light', !!t.light);
  root.classList.toggle('avatars', t.side === 'rail' || t.side === 'dock');
  if (typeof applyArt === 'function') applyArt(t.id);
  // o dock sempre mostra as contas como ícones
  app.classList.toggle('collapsed', t.side === 'dock' || !!cfg.settings.collapsed);
  lastLayout = '';
  layoutGrid();
  setTimeout(scheduleLayout, 60);
  setTimeout(scheduleLayout, 260);
}

function miniPreview(t) {
  const [bg, side, acc, alt] = t.sw;
  const tile = (i) => `<i style="background:${i === 0 ? acc : alt};opacity:${i === 0 ? .9 : .55}"></i>`;
  if (t.side === 'dock') {
    return `<div class="mini" style="background:${bg};grid-template-columns:1fr 1fr;grid-template-rows:1fr 1fr 12px">
      ${tile(0)}${tile(1)}${tile(2)}${tile(3)}<i style="grid-column:1/-1;background:${side};margin:0 25%"></i></div>`;
  }
  if (t.id === 'bento') {
    return `<div class="mini" style="background:${bg};grid-template-columns:12px 2fr 1fr 1fr;grid-template-rows:1fr 1fr">
      <i style="grid-row:1/-1;background:${side}"></i><i style="grid-row:1/-1;background:${acc};opacity:.9"></i>${tile(1)}${tile(2)}${tile(3)}${tile(1)}</div>`;
  }
  if (t.id === 'palco') {
    return `<div class="mini" style="background:${bg};grid-template-columns:30px 1fr;grid-template-rows:1fr">
      <i style="background:${side}"></i><i style="background:${acc};opacity:.9"></i></div>`;
  }
  if (t.art) {
    return `<div class="mini art-mini" style="--a:${acc};background:url('fundos/${t.id}-mini.webp');grid-template-columns:22px 1fr 1fr;grid-template-rows:1fr 1fr">
      <i style="grid-row:1/-1"></i><i></i><i></i><i></i><i></i></div>`;
  }
  const w = t.side === 'rail' ? 10 : 22;
  return `<div class="mini" style="background:${bg};grid-template-columns:${w}px 1fr 1fr;grid-template-rows:1fr 1fr">
    <i style="grid-row:1/-1;background:${side}"></i>${tile(0)}${tile(1)}${tile(2)}${tile(3)}</div>`;
}

async function openThemes() {
  const before = cfg.settings.theme || 'neon';
  let pick = before;
  const html = `<div class="themes">${THEMES.map((t) => `<button type="button" class="th${t.id === before ? ' on' : ''}" data-t="${t.id}">
      ${miniPreview(t)}<b>${esc(t.name)}${t.id === 'neon' ? '<em>padrão</em>' : ''}</b><small>${esc(t.desc)}</small></button>`).join('')}</div>`
    + (typeof artSectionHtml === 'function' ? artSectionHtml() : '');
  const res = await ask({
    title: 'Visual do IdleBox', html, wide: true, okLabel: 'Usar este',
    onMount: (f) => {
      f.querySelectorAll('.th').forEach((b) => (b.onclick = () => {
        pick = b.dataset.t;
        f.querySelectorAll('.th').forEach((x) => x.classList.toggle('on', x === b));
        cfg.settings.theme = pick;
        applyTheme(pick); // mostra na hora; se cancelar, volta
      }));
      if (typeof bindArtSection === 'function') bindArtSection(f);
    },
  });
  if (!res) { cfg.settings.theme = before; applyTheme(before); return; }
  cfg.settings.theme = pick;
  const t = themeOf(pick);
  if (pick !== before && t.side !== 'dock') cfg.settings.collapsed = t.side === 'rail';
  save();
  applySettingsUI();
  toast(`Visual: ${t.name}`);
}

// ---------- atualização (GitHub) ----------
let updateInfo = null, updating = false;
function renderUpdateBanner() {
  const b = $('#updBanner');
  b.hidden = !updateInfo;
  if (!updateInfo) return scheduleLayout();
  b.classList.toggle('busy', updating);
  b.innerHTML = updating
    ? `<span class="spinner"></span><b>Baixando a versão ${esc(updateInfo.latest)}…</b><span class="sub">o IdleBox fecha e abre sozinho em instantes</span>`
    : `${ic('download')}<b>Nova versão ${esc(updateInfo.latest)} disponível</b>
       <span class="sub">clique aqui pra atualizar agora${updateInfo.notes ? ' · ' + esc(updateInfo.notes.split(':')[0]) : ''}</span>
       <span class="go">Atualizar</span>`;
  scheduleLayout(); // a faixa empurra a grade pra baixo: reposiciona os jogos
}

async function checkUpdate(manual = false) {
  try {
    const info = await invoke('check_update');
    updateInfo = info.available ? info : null;
    renderUpdateBanner();
    if (manual) toast(info.available ? `Versão ${info.latest} disponível` : `Você já está na versão mais nova (${info.current})`, 'info');
    // notificação do Windows uma vez por versão nova
    if (updateInfo && cfg.settings.notifiedVersion !== info.latest) {
      cfg.settings.notifiedVersion = info.latest;
      save();
      invoke('alert', {
        title: `IdleBox ${info.latest} disponível`,
        body: 'Abra o IdleBox e clique na faixa verde no topo pra atualizar.',
        cfg: { windows: true, discord: '', telegram_token: '', telegram_chat: '' },
      }).catch(() => {});
    }
    return info;
  } catch (e) {
    if (manual) toast('Não deu pra procurar atualização: ' + e, 'err');
    return null;
  }
}

/** Um clique na faixa verde: baixa, fecha e abre a versão nova (as contas religam sozinhas). */
async function askUpdate() {
  if (!updateInfo || updating) return;
  updating = true;
  renderUpdateBanner();
  clearTimeout(saveT);
  await invoke('save_config', { cfg }).catch(() => {});
  try {
    await invoke('install_update');
  } catch (e) {
    updating = false;
    renderUpdateBanner();
    const go = await ask({
      title: 'A atualização não terminou',
      text: `Motivo: ${e}\n\nO IdleBox continua na versão ${updateInfo?.current || 'atual'}, nada foi perdido. ` +
        'Você pode baixar a versão nova na página do GitHub e trocar o IdleBox.exe na pasta do app.',
      okLabel: 'Abrir página de download',
    });
    if (go) invoke('open_releases').catch(() => {});
  }
}

// ---------- novidades (changelog) ----------
const CL_TAG = { novo: 'Novo', melhoria: 'Melhoria', correcao: 'Correção', aviso: 'Atenção' };
const verNum = (v) => String(v || '0').split('.').map((n) => parseInt(n, 10) || 0).reduce((a, n) => a * 1000 + n, 0);
let changelogCache = null;
async function loadChangelog() {
  if (!changelogCache) {
    try { changelogCache = JSON.parse(await invoke('changelog')); } catch { changelogCache = []; }
  }
  return changelogCache;
}

function changelogHtml(list, since, current) {
  const fmtData = (d) => { try { return new Date(d + 'T12:00:00').toLocaleDateString('pt-BR'); } catch { return d; } };
  return `<div class="cl">${list.map((v) => {
    const isNew = since && verNum(v.versao) > verNum(since);
    return `<section class="cl-v ${isNew ? 'new' : ''}">
      <div class="cl-h"><span class="cl-ver">v${esc(v.versao)}</span>
        ${v.versao === current ? '<span class="cl-cur">sua versão</span>' : ''}
        <b>${esc(v.titulo)}</b><time>${esc(fmtData(v.data))}</time></div>
      <ul>${(v.itens || []).map((i) => `<li>
        <span class="cl-tag t-${esc(i.tipo)}">${CL_TAG[i.tipo] || esc(i.tipo)}</span>
        ${i.onde && i.onde !== 'ambos' ? `<span class="cl-onde">${i.onde === 'pc' ? 'PC' : 'Android'}</span>` : ''}
        <span class="cl-txt">${esc(i.texto)}</span></li>`).join('')}</ul></section>`;
  }).join('')}</div>`;
}

async function openChangelog(since = null) {
  const [list, current] = await Promise.all([loadChangelog(), invoke('app_version').catch(() => '')]);
  const updatedTo = since ? list.find((v) => v.versao === current) : null;
  await ask({
    title: updatedTo ? `Atualizado para a v${current}` : 'Novidades',
    text: updatedTo ? 'Veja o que mudou (em destaque o que é novo pra você):' : '',
    html: changelogHtml(list, since, current),
    okLabel: 'Fechar',
    wide: true,
    noCancel: true,
  });
  cfg.settings.lastSeenVersion = current;
  save();
  $('#btnNews').classList.remove('dot-new');
}

/** Depois de uma atualização, mostra as novidades uma vez. */
async function maybeShowChangelog() {
  const current = await invoke('app_version').catch(() => '');
  const last = cfg.settings.lastSeenVersion;
  if (!current) return;
  if (!last) {
    // primeira vez: quem já usava o app (tem contas) vê as novidades; instalação nova não
    if (cfg.accounts.length) return openChangelog('0.4.2');
    cfg.settings.lastSeenVersion = current;
    return save();
  }
  if (verNum(current) > verNum(last)) openChangelog(last);
}

async function openSettings() {
  const st = cfg.settings, al = st.alerts;
  const autostart = await invoke('autostart_get').catch(() => false);
  const version = await invoke('app_version').catch(() => '?');
  const res = await ask({
    title: 'Configurações',
    okLabel: 'Salvar',
    onMount: (f) => {
      f.querySelector('[data-action=update]').onclick = async (ev) => {
        const b = ev.currentTarget;
        b.disabled = true;
        const info = await checkUpdate(true);
        b.disabled = false;
        if (info?.available) $('#modalCancel').click(); // a faixa verde aparece no topo
      };
      f.querySelector('[data-action=news]').onclick = () => { $('#modalCancel').click(); setTimeout(() => openChangelog(), 50); };
      f.querySelector('[data-action=keys]').onclick = () => { $('#modalCancel').click(); setTimeout(openKeys, 50); };
      f.querySelector('[data-action=sched]').onclick = () => { $('#modalCancel').click(); setTimeout(openSchedule, 50); };
      f.querySelector('[data-action=presets]').onclick = () => { $('#modalCancel').click(); setTimeout(openPresets, 50); };
      f.querySelector('[data-action=export]').onclick = () => { $('#modalCancel').click(); setTimeout(exportCfg, 50); };
      f.querySelector('[data-action=import]').onclick = () => { $('#modalCancel').click(); setTimeout(importCfg, 50); };
      f.querySelector('[data-action=report]').onclick = () => { $('#modalCancel').click(); setTimeout(() => openReport(selectedId), 50); };
      f.querySelector('[data-action=theme]').onclick = () => { $('#modalCancel').click(); setTimeout(() => openThemes(), 50); };
      f.querySelector('[data-action=test]').onclick = () => {
        const tmp = {
          windows: f.elements.alertWin.checked, discord: f.elements.discord.value.trim(),
          telegram_token: f.elements.tgToken.value.trim(), telegram_chat: f.elements.tgChat.value.trim(),
        };
        invoke('alert', { title: 'Teste do IdleBox', body: 'Se você está vendo isso, os alertas estão funcionando.', cfg: tmp })
          .then(() => toast('Alerta de teste enviado')).catch((e) => toast(String(e), 'err'));
      };
    },
    fields: [
      { type: 'section', label: 'Aparência' },
      { key: 'theme', type: 'action', label: `Visual: ${curTheme().name} (trocar)`, icon: 'palette' },
      { key: 'lang', type: 'select', label: 'Idioma', value: st.lang || 'auto', hint: 'Vale quando o IdleBox reiniciar',
        options: [['auto', 'Automático (do Windows)'], ['pt', 'Português'], ['en', 'English'], ['es', 'Español']] },
      { type: 'section', label: 'Atalhos e automação' },
      { key: 'hotkeys', type: 'checkbox', label: 'Atalhos de teclado globais', value: st.hotkeys !== false, hint: hotkeyHint() },
      { key: 'keys', type: 'action', label: 'Escolher as teclas dos atalhos', icon: 'settings' },
      { key: 'mini', type: 'checkbox', label: 'Barra mínima', value: !!st.mini, hint: 'Faixa fininha sempre por cima de tudo com o status das contas e o ganho por hora' },
      { key: 'sched', type: 'action', label: `Agendador (${(cfg.schedule || []).length} regra(s))`, icon: 'timer' },
      { key: 'presets', type: 'action', label: `Arranjos salvos (${(cfg.presets || []).length})`, icon: 'layers' },
      { type: 'section', label: 'Windows' },
      { key: 'autostart', type: 'checkbox', label: 'Iniciar com o Windows', value: autostart, hint: 'Abre minimizado na bandeja e religa as contas' },
      { key: 'closeToTray', type: 'checkbox', label: 'Fechar no X manda pra bandeja', value: st.closeToTray, hint: 'As contas continuam rodando. Sair pelo ícone da bandeja.' },
      { type: 'section', label: 'Placa de vídeo' },
      { key: 'gpuMode', type: 'select', label: 'Modo de vídeo', value: st.gpuMode || 'normal', hint: gpuHint(),
        options: [['normal', 'Normal'], ['estavel', 'Estável (não derruba a placa quando ela demora)'], ['alternativo', 'Alternativo (outro jeito de desenhar)'], ['cpu', 'Sem placa de vídeo (pesa no processador)']] },
      { type: 'section', label: 'Vigia de queda' },
      { key: 'watch', type: 'checkbox', label: 'Recuperar contas travadas ou caídas', value: st.watch, hint: 'Recarrega e, se precisar, reabre a conta sozinho. Também quando a tela do jogo fica branca ou preta' },
      { key: 'watchSec', type: 'number', label: 'Verificar a cada (segundos)', value: st.watchSec, min: 10, max: 600 },
      { key: 'dropWords', type: 'textarea', label: 'Textos que indicam queda (todos os jogos)', value: st.dropWords, rows: 2 },
      { type: 'section', label: 'Alertas' },
      { key: 'alertWin', type: 'checkbox', label: 'Notificação do Windows', value: al.windows },
      { key: 'eachDrop', type: 'checkbox', label: 'Avisar a cada queda', value: al.eachDrop, hint: 'Desligado: só avisa quando a conta não volta sozinha' },
      { key: 'discord', label: 'Webhook do Discord (opcional)', value: al.discord, placeholder: 'https://discord.com/api/webhooks/...', secret: true },
      { key: 'tgToken', label: 'Telegram: token do bot (opcional)', value: al.telegramToken, placeholder: '123456:ABC...', secret: true },
      { key: 'tgChat', label: 'Telegram: seu chat id', value: al.telegramChat, placeholder: '123456789' },
      { key: 'shot', type: 'checkbox', label: 'Mandar print da conta junto', value: al.shot !== false, hint: 'Vale pro Discord e pro Telegram (gatilhos e quedas que precisam de você)' },
      { key: 'test', type: 'action', label: 'Enviar alerta de teste', icon: 'bell' },
      { type: 'section', label: 'Backup e ajuda' },
      { key: 'export', type: 'action', label: 'Exportar configurações', icon: 'download' },
      { key: 'import', type: 'action', label: 'Importar configurações', icon: 'upload' },
      { key: 'report', type: 'action', label: 'Meu jogo não funciona', icon: 'bug' },
      { type: 'section', label: `Versão ${version}` },
      { key: 'update', type: 'action', label: 'Procurar atualização', icon: 'download' },
      { key: 'news', type: 'action', label: 'Ver novidades de cada versão', icon: 'news' },
    ],
  });
  if (!res) return;
  Object.assign(st, {
    closeToTray: res.closeToTray, watch: res.watch, watchSec: Math.max(10, Math.min(600, res.watchSec || 30)), dropWords: res.dropWords,
  });
  Object.assign(al, { windows: res.alertWin, eachDrop: res.eachDrop, shot: res.shot, discord: res.discord, telegramToken: res.tgToken, telegramChat: res.tgChat });
  if (res.hotkeys !== (st.hotkeys !== false)) { st.hotkeys = res.hotkeys; applyHotkeys(true); }
  if (res.mini !== !!st.mini) setMini(res.mini);
  if (res.lang !== (st.lang || 'auto')) { st.lang = res.lang; toast('O idioma muda quando o IdleBox reiniciar', 'info'); }
  if (res.gpuMode !== (st.gpuMode || 'normal')) { st.gpuMode = res.gpuMode; toast('O modo de vídeo muda quando o IdleBox reiniciar (Sair pela bandeja e abrir de novo)', 'info'); }
  save();
  invoke('set_close_to_tray', { on: !!st.closeToTray });
  if (res.autostart !== autostart) invoke('autostart_set', { on: res.autostart }).catch((e) => toast(String(e), 'err'));
  toast('Configurações salvas');
  renderDetails();
}

$('#btnSettings').innerHTML = ic('settings') + '<span class="t-txt">Configurações</span>';
$('#btnSettings').onclick = openSettings;
$('#btnNews').innerHTML = ic('news') + '<span class="t-txt">Novidades</span>';
$('#btnNews').onclick = () => openChangelog();
$('#btnTheme').innerHTML = ic('palette') + '<span class="t-txt">Visual</span>';
$('#btnTheme').onclick = openThemes;
$('#btnSched').innerHTML = ic('timer') + '<span class="t-txt">Agendador</span>';
$('#btnSched').onclick = () => openSchedule();
$('#btnPresets').innerHTML = ic('layers') + '<span class="t-txt">Arranjos</span>';
$('#btnPresets').onclick = () => openPresets();
$('#btnMini').innerHTML = ic('minus') + '<span class="t-txt">Barra mínima</span>';
$('#btnMini').onclick = () => setMini(!cfg.settings.mini);
$('#updBanner').onclick = askUpdate;
listen('tray-mute', () => { $('#setMute').checked = !$('#setMute').checked; $('#setMute').dispatchEvent(new Event('change')); });

$('#btnAddGame').innerHTML = ic('plus') + '<span>Adicionar jogo</span>';
$('#btnAddGame').onclick = addGame;
$('#btnCollapse').onclick = () => { cfg.settings.collapsed = !cfg.settings.collapsed; save(); applySettingsUI(); };
app.addEventListener('transitionend', scheduleLayout);
$$('#layoutSeg button').forEach((b) => (b.onclick = () => {
  if (b.dataset.layout === 'resumo') { view = view === 'resumo' ? 'grade' : 'resumo'; focusId = null; }
  else { view = 'grade'; cfg.settings.layout = b.dataset.layout; save(); }
  layoutGrid();
  Object.keys(rt).forEach(updatePanelHead);
}));
$('#setAds').onchange = (e) => {
  cfg.settings.blockAds = e.target.checked; save(); applySettingsUI();
  toast('Vale quando o IdleBox reiniciar', 'info');
};
$('#setEco').onchange = (e) => {
  cfg.settings.eco = e.target.checked; save(); applySettingsUI(); scheduleLayout();
  toast(e.target.checked ? 'Modo econômico ligado: contas escondidas param de desenhar' : 'Modo econômico desligado', 'info');
};
$('#setMute').onchange = (e) => {
  cfg.settings.muteAll = e.target.checked; save(); applySettingsUI();
  for (const [id, r] of Object.entries(rt)) if (r.running) { invoke('set_muted', { id, muted: isMuted(id) }); updatePanelHead(id); }
  renderDetails();
};
document.addEventListener('visibilitychange', () => { if (!document.hidden) updateLive(); });

document.addEventListener('keydown', (e) => {
  if (modalOpen) return;
  if (e.key === 'Escape' && focusId) setFocus(null);
  if (e.ctrlKey && /^[1-9]$/.test(e.key)) {
    const running = cfg.accounts.filter((a) => R(a.id).running);
    const a = running[+e.key - 1];
    if (a) setFocus(a.id);
  }
});

(async () => {
  // espera o extras.js e o resto da página carregarem antes de começar
  if (document.readyState === 'loading') await new Promise((ok) => document.addEventListener('DOMContentLoaded', ok, { once: true }));
  hydrateIcons();
  const loaded = await invoke('load_config');
  cfg = loaded && typeof loaded === 'object'
    ? { ...DEFAULT_CFG, ...loaded, settings: { ...DEFAULT_CFG.settings, ...(loaded.settings || {}) } }
    : structuredClone(DEFAULT_CFG);
  cfg.settings.alerts = { ...DEFAULT_CFG.settings.alerts, ...(cfg.settings.alerts || {}) };
  if (loaded && !loaded.settings?.theme) { cfg.settings.theme = 'neon'; cfg.settings.collapsed = true; }
  invoke('set_close_to_tray', { on: !!cfg.settings.closeToTray });
  cfg.schedule ||= []; cfg.presets ||= [];
  setLang(cfg.settings.lang);
  cfg.groups ||= []; cfg.timers ||= [];
  applyHotkeys(true);
  if (cfg.settings.mini) setMini(true, true);
  vaultIds = new Set(await invoke('vault_list').catch(() => []));
  applySettingsUI();
  const auto = cfg.accounts.filter((a) => a.autostart);
  selectedId = auto[0]?.id || cfg.accounts[0]?.id || null;
  renderAll();
  setTimeout(tick, 2000);
  setTimeout(maybeShowChangelog, 1500);
  // procura atualização 15 s depois de abrir e depois a cada 1 hora
  setTimeout(() => checkUpdate(), 15000);
  setInterval(() => checkUpdate(), 3600000);
  // liga as contas que estavam ligadas, uma de cada vez pra não travar o PC
  for (const a of auto) {
    await startAccount(a.id, false);
    await new Promise((r) => setTimeout(r, 1000));
  }
})();

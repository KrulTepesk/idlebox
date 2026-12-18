'use strict';
// Recursos da 0.7.0 (PC): teclas dos atalhos, notas e lembretes, cronômetros, recarregar a cada X min,
// grupos e ações em grupo, comparar contas, previsão (metas), calendário do mês e barra mínima.

const trx = (s) => (typeof trText === 'function' ? trText(s) : s);

// ============================================================ tempo ligado por dia
function addUptime(a, dt) {
  const d = dayOf(a);
  d.ms += dt;
  const days = (a.days ||= {});
  days[d.d] = d.ms;
  const keys = Object.keys(days);
  if (keys.length > 400) keys.sort().slice(0, keys.length - 400).forEach((k) => delete days[k]);
}

// ============================================================ teclas dos atalhos
const DEFAULT_KEYS = { toggle: 'Ctrl+Alt+H', grid: 'Ctrl+Alt+0', modifier: 'Ctrl+Alt' };
const keysCfg = () => ({ ...DEFAULT_KEYS, ...(cfg.settings.keys || {}) });
const toTauri = (s) => String(s || '').replace(/\s/g, '').toLowerCase().replace(/\bwin\b/g, 'super');

async function applyHotkeys(showErr = false) {
  const k = keysCfg();
  const failed = await invoke('set_hotkeys', {
    on: cfg.settings.hotkeys !== false,
    keys: { toggle: toTauri(k.toggle), grid: toTauri(k.grid), modifier: toTauri(k.modifier) },
  }).catch(() => []);
  if (failed?.length && showErr) toast(`Não deu pra usar: ${failed.join(', ')} (outro programa já usa)`, 'err');
  return failed || [];
}

function comboFromEvent(e, modifierOnly) {
  const mods = [];
  if (e.ctrlKey) mods.push('Ctrl');
  if (e.altKey) mods.push('Alt');
  if (e.shiftKey) mods.push('Shift');
  if (e.metaKey) mods.push('Win');
  if (modifierOnly) return mods.length ? mods.join('+') : null;
  let key = null;
  if (/^Key[A-Z]$/.test(e.code)) key = e.code.slice(3);
  else if (/^Digit\d$/.test(e.code)) key = e.code.slice(5);
  else if (/^F\d{1,2}$/.test(e.code)) key = e.code;
  if (!key) return null;
  if (!mods.length && !key.startsWith('F')) return null; // letra sozinha atrapalharia a digitação no PC todo
  return [...mods, key].join('+');
}

function keyRecorder(input, modifierOnly) {
  input.readOnly = true;
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Tab') return;
    e.preventDefault();
    e.stopPropagation();
    if (e.key === 'Escape') return input.blur();
    if (e.key === 'Backspace' || e.key === 'Delete') { input.value = ''; return; }
    const c = comboFromEvent(e, modifierOnly);
    if (c) input.value = c;
  });
  input.addEventListener('focus', () => input.classList.add('rec'));
  input.addEventListener('blur', () => input.classList.remove('rec'));
}

async function openKeys() {
  const k = keysCfg();
  await invoke('set_hotkeys', { on: false }).catch(() => {}); // senão o Windows "rouba" a tecla enquanto você grava
  const res = await ask({
    title: 'Teclas dos atalhos',
    text: 'Clique num campo e aperte as teclas. Backspace apaga (deixa o atalho desligado).',
    okLabel: 'Salvar',
    html: `<div class="keys">
      <label>Mostrar/esconder o IdleBox<input id="kToggle" value="${esc(k.toggle)}" placeholder="ex.: Ctrl+Shift+I"></label>
      <label>Voltar pra grade<input id="kGrid" value="${esc(k.grid)}" placeholder="ex.: Ctrl+Shift+0"></label>
      <label>Mostrar a conta 1…9 (segure estas teclas + o número)<input id="kMod" value="${esc(k.modifier)}" placeholder="ex.: Ctrl+Shift"></label>
      <button type="button" class="btn ghost" id="kReset">${ic('refresh')}Voltar ao padrão</button>
      <div class="hint">No teclado ABNT2, Ctrl+Alt é o mesmo que AltGr: com Ctrl+Alt+número, o AltGr+1/2/3 (¹²³) para de funcionar em outros programas. Ctrl+Shift evita isso.</div>
    </div>`,
    onMount: (f) => {
      keyRecorder(f.querySelector('#kToggle'), false);
      keyRecorder(f.querySelector('#kGrid'), false);
      keyRecorder(f.querySelector('#kMod'), true);
      f.querySelector('#kReset').onclick = () => {
        f.querySelector('#kToggle').value = DEFAULT_KEYS.toggle;
        f.querySelector('#kGrid').value = DEFAULT_KEYS.grid;
        f.querySelector('#kMod').value = DEFAULT_KEYS.modifier;
      };
    },
  });
  if (res) {
    // o modal só esconde ao fechar: os campos ainda estão lá pra ler
    cfg.settings.keys = { toggle: $('#kToggle').value.trim(), grid: $('#kGrid').value.trim(), modifier: $('#kMod').value.trim() };
    save();
  }
  const failed = await applyHotkeys(true);
  if (res && !failed.length) toast('Atalhos salvos');
}

const hotkeyHint = () => {
  const k = keysCfg();
  return `Funcionam mesmo com outro programa na frente: ${k.modifier || '—'}+1…9 mostra a conta, ${k.grid || '—'} volta pra grade, ${k.toggle || '—'} mostra/esconde o IdleBox`;
};

// ============================================================ grupos de contas
const GROUP_COLORS = ['#22d3ee', '#f472b6', '#facc15', '#4ade80', '#a78bfa', '#fb923c', '#60a5fa', '#f87171'];
const groupOf = (id) => (cfg.groups || []).find((g) => g.id === id);
const inFilter = (id) => { const f = cfg.settings.groupFilter; return !f || acc(id)?.groupId === f; };

function renderGroups() {
  const el = $('#groupBar');
  if (!el) return;
  const groups = cfg.groups || [];
  const f = cfg.settings.groupFilter || '';
  if (f && !groupOf(f)) cfg.settings.groupFilter = '';
  const count = (gid) => cfg.accounts.filter((a) => a.groupId === gid);
  el.innerHTML = `<button class="grp ${!cfg.settings.groupFilter ? 'on' : ''}" data-grp="">Todas</button>`
    + groups.map((g) => {
      const accs = count(g.id), on = accs.filter((a) => R(a.id).running).length;
      return `<button class="grp ${f === g.id ? 'on' : ''}" data-grp="${g.id}" style="--gc:${g.color}" title="${esc(g.name)}: ${on} de ${accs.length} ligadas. Clique de novo pra ver as opções.">
        <i></i>${esc(g.name)}<small>${on}/${accs.length}</small></button>`;
    }).join('')
    + `<button class="grp add" data-grp="+" title="Novo grupo">${ic('plus')}</button>`;
  el.onclick = (e) => {
    const b = e.target.closest('[data-grp]');
    if (!b) return;
    const id = b.dataset.grp;
    if (id === '+') return editGroup(null);
    if (id && cfg.settings.groupFilter === id) return groupMenu(id);
    cfg.settings.groupFilter = id;
    save();
    renderAll();
  };
}

async function editGroup(gid) {
  const g = gid ? groupOf(gid) : null;
  let color = g?.color || GROUP_COLORS[(cfg.groups || []).length % GROUP_COLORS.length];
  const res = await ask({
    title: g ? 'Editar grupo' : 'Novo grupo',
    danger: g ? 'Apagar grupo' : undefined,
    fields: [{ key: 'name', label: 'Nome', value: g?.name || '', placeholder: 'ex.: Principais, Alts, Teste', required: true }],
    html: `<div class="colors">${GROUP_COLORS.map((c) => `<button type="button" data-c="${c}" style="background:${c}" class="${c === color ? 'on' : ''}"></button>`).join('')}</div>`,
    onMount: (f) => f.querySelectorAll('[data-c]').forEach((b) => (b.onclick = () => {
      color = b.dataset.c;
      f.querySelectorAll('[data-c]').forEach((x) => x.classList.toggle('on', x === b));
    })),
  });
  if (!res) return;
  if (res.__danger) {
    cfg.groups = cfg.groups.filter((x) => x.id !== gid);
    cfg.accounts.forEach((a) => { if (a.groupId === gid) delete a.groupId; });
    if (cfg.settings.groupFilter === gid) cfg.settings.groupFilter = '';
  } else if (g) {
    Object.assign(g, { name: res.name, color });
  } else {
    (cfg.groups ||= []).push({ id: uid('grp'), name: res.name, color });
    // contas selecionadas entram direto no grupo novo
    if (multi.size) multi.forEach((id) => { const a = acc(id); if (a) a.groupId = cfg.groups[cfg.groups.length - 1].id; });
  }
  save();
  renderAll();
}

async function groupMenu(gid) {
  const g = groupOf(gid);
  const accs = cfg.accounts.filter((a) => a.groupId === gid);
  let act = null;
  await ask({
    title: g.name, okLabel: 'Fechar', noCancel: true,
    text: `${accs.length} conta(s) neste grupo.`,
    html: `<div class="menu-list">
      <button type="button" class="btn" data-m="on">${ic('play')}Ligar todas do grupo</button>
      <button type="button" class="btn" data-m="off">${ic('power')}Desligar todas do grupo</button>
      <button type="button" class="btn" data-m="sel">${ic('check')}Selecionar todas (ações em grupo)</button>
      <button type="button" class="btn" data-m="edit">${ic('pencil')}Renomear / trocar cor</button>
    </div>`,
    onMount: (f) => f.querySelectorAll('[data-m]').forEach((b) => (b.onclick = () => { act = b.dataset.m; f.querySelector('[type=submit]').click(); })),
  });
  if (act === 'on') bulk('start', accs.map((a) => a.id));
  else if (act === 'off') bulk('stop', accs.map((a) => a.id));
  else if (act === 'sel') { multi = new Set(accs.map((a) => a.id)); renderSidebar(); renderCrumb(); }
  else if (act === 'edit') editGroup(gid);
}

// ============================================================ ações em grupo (Ctrl+clique)
let multi = new Set();

function toggleMulti(id) {
  if (multi.has(id)) multi.delete(id); else multi.add(id);
  renderSidebar();
  renderCrumb();
}

function bulkCrumb(el) {
  el.innerHTML = `<span class="bulk-n">${multi.size} selecionada(s)</span>
    <div class="bulk">
      <button class="btn sm" data-b="start">${ic('play')}Ligar</button>
      <button class="btn sm" data-b="stop">${ic('power')}Desligar</button>
      <button class="btn sm" data-b="reload">${ic('refresh')}Recarregar</button>
      <button class="btn sm" data-b="mute">${ic('volumeX')}Silenciar</button>
      <button class="btn sm" data-b="unmute">${ic('volume')}Som</button>
      <button class="btn sm" data-b="optimize">${ic('gauge')}Otimizar</button>
      <button class="btn sm" data-b="group">${ic('layers')}Grupo</button>
      <button class="icon-btn" data-b="clear" title="Limpar seleção (Esc)">${ic('x')}</button>
    </div>`;
  el.querySelectorAll('[data-b]').forEach((b) => (b.onclick = () => {
    const what = b.dataset.b;
    if (what === 'clear') { multi.clear(); renderSidebar(); return renderCrumb(); }
    if (what === 'group') return bulkGroup();
    bulk(what, [...multi]);
  }));
}

async function bulk(what, ids) {
  let n = 0;
  for (const id of ids) {
    const r = R(id);
    if (!acc(id)) continue;
    if (what === 'start' && !r.running) { await startAccount(id); n++; await new Promise((ok) => setTimeout(ok, 800)); }
    else if (what === 'stop' && r.running) { await stopAccount(id); n++; }
    else if (what === 'reload' && r.running && !r.state) { markManualReload(id); invoke('reload', { id }); n++; }
    else if ((what === 'mute' || what === 'unmute') && r.running) {
      r.muted = what === 'mute';
      invoke('set_muted', { id, muted: isMuted(id) });
      n++;
    } else if (what === 'optimize' && r.running && !r.detached && !r.state) { optimize(id, 'otimizada (ação em grupo)'); n++; }
  }
  const txt = { start: 'ligada(s)', stop: 'desligada(s)', reload: 'recarregada(s)', mute: 'silenciada(s)', unmute: 'com som', optimize: 'otimizada(s)' }[what];
  toast(`${n} conta(s) ${txt}`);
  renderAll();
}

async function bulkGroup() {
  const groups = cfg.groups || [];
  const res = await ask({
    title: `Grupo de ${multi.size} conta(s)`,
    fields: [{ key: 'g', type: 'select', label: 'Mover pro grupo', value: '', options: [['', 'Sem grupo'], ...groups.map((g) => [g.id, g.name]), ['+', 'Novo grupo…']] }],
  });
  if (!res) return;
  if (res.g === '+') return editGroup(null);
  multi.forEach((id) => { const a = acc(id); if (!a) return; if (res.g) a.groupId = res.g; else delete a.groupId; });
  save();
  renderAll();
}

document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape' && multi.size && !modalOpen) { multi.clear(); renderSidebar(); renderCrumb(); }
});

// ============================================================ notas e lembretes
const fmtWhen = (ms) => new Date(ms).toLocaleString('pt-BR', { weekday: 'short', day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' });
const localInput = (ms) => { const d = new Date(ms - new Date().getTimezoneOffset() * 60000); return d.toISOString().slice(0, 16); };

function notesHtml(a) {
  const rem = a.remind && !a.remind.done ? a.remind : null;
  return `<div class="sec">
    <div class="sec-h">Notas <small>só aparecem aqui</small></div>
    <textarea id="dNote" rows="3" placeholder="ex.: farmando madeira, trocar dia 20">${esc(a.note || '')}</textarea>
    <div class="remind"><input type="datetime-local" id="dRemAt" value="${rem ? localInput(rem.at) : ''}">
      <button class="btn" data-a="remind">${ic('bell')}${rem ? 'Trocar' : 'Lembrar'}</button></div>
    ${rem ? `<div class="rem-on">${ic('bell')}<span>Lembrete ${esc(fmtWhen(rem.at))}</span><button class="icon-btn" data-a="remindDel" title="Cancelar lembrete">${ic('x')}</button></div>`
      : '<div class="hint">Escolha dia e hora pra receber um aviso com a nota (no Windows e no Discord/Telegram, se ligados).</div>'}
  </div>`;
}

function bindNotes(a) {
  const ta = $('#dNote');
  if (!ta) return;
  let t = 0;
  ta.oninput = () => { a.note = ta.value; clearTimeout(t); t = setTimeout(() => { save(); renderSidebarTitles(); }, 600); };
}

function setReminder(a) {
  const v = $('#dRemAt')?.value;
  if (!v) return toast('Escolha o dia e a hora', 'err');
  const at = new Date(v).getTime();
  if (!(at > Date.now())) return toast('Essa hora já passou', 'err');
  a.remind = { at, text: (a.note || '').trim().split('\n')[0] || a.name, done: false };
  save();
  toast(`Lembrete marcado: ${fmtWhen(at)}`);
  renderDetails();
}

function renderSidebarTitles() {
  for (const a of cfg.accounts) {
    const row = document.querySelector(`.acc[data-acc="${a.id}"]`);
    if (row) row.title = a.note ? `${a.name}\n${a.note}` : a.name;
  }
}

function checkReminders() {
  const now = Date.now();
  for (const a of cfg.accounts) {
    const rem = a.remind;
    if (!rem || rem.done || rem.at > now) continue;
    rem.done = true;
    log(a.id, `lembrete: ${rem.text}`, 'auto');
    toast(`Lembrete · ${a.name}: ${rem.text}`, 'info');
    sendAlert(`Lembrete · ${a.name}`, rem.text);
    save();
    if (selectedId === a.id) renderDetails();
  }
}

// ============================================================ cronômetros
// "4h", "30m", "1h20", "1h20m", "90" (min), "18:00" (próxima vez que der 18:00)
function parseWhen(s) {
  s = String(s || '').trim().toLowerCase().replace(/\s/g, '');
  let m = s.match(/^(\d{1,2}):(\d{2})$/);
  if (m) {
    const d = new Date();
    d.setHours(+m[1], +m[2], 0, 0);
    if (d.getTime() <= Date.now()) d.setDate(d.getDate() + 1);
    return { end: d.getTime(), repeatMs: 0 };
  }
  m = s.match(/^(?:(\d+)d)?(?:(\d+)h)?(?:(\d+)(?:m|min)?)?$/);
  if (!m || !s || !(m[1] || m[2] || m[3])) return null;
  const ms = ((+m[1] || 0) * 24 * 60 + (+m[2] || 0) * 60 + (+m[3] || 0)) * 60000;
  return ms > 0 ? { end: Date.now() + ms, repeatMs: ms } : null;
}

function fmtLeft(ms) {
  if (ms <= 0) return 'pronto';
  const s = Math.floor(ms / 1000), h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), ss = s % 60;
  return h ? `${h}:${String(m).padStart(2, '0')}:${String(ss).padStart(2, '0')}` : `${m}:${String(ss).padStart(2, '0')}`;
}

function renderTimers() {
  const el = $('#timers');
  if (!el) return;
  const ts = cfg.timers || [];
  $('#topbar')?.classList.toggle('has-timers', ts.length > 0);
  const key = ts.map((t) => t.id + t.end + t.name).join('|');
  if (el.dataset.k !== key) {
    el.dataset.k = key;
    el.innerHTML = ts.map((t) => `<button class="tmr" data-t="${t.id}" title="${esc(t.name)}${t.accId && acc(t.accId) ? ' · ' + esc(acc(t.accId).name) : ''}${t.repeatMs ? ' · repete' : ''}">
        ${ic('timer')}<span class="tn">${esc(t.name)}</span><b data-left="${t.id}"></b></button>`).join('')
      + `<button class="tmr add" data-t="+" title="Novo cronômetro (baú, evento, construção…)">${ic('timer')}<span>+</span></button>`;
    el.onclick = (e) => {
      const b = e.target.closest('[data-t]');
      if (!b) return;
      if (b.dataset.t === '+') addTimer(); else timerMenu(b.dataset.t);
    };
  }
  const now = Date.now();
  for (const t of ts) {
    const b = el.querySelector(`[data-left="${t.id}"]`);
    if (!b) continue;
    b.textContent = trx(fmtLeft(t.end - now));
    b.parentElement.classList.toggle('done', t.end <= now);
    b.parentElement.classList.toggle('soon', t.end > now && t.end - now < 5 * 60000);
  }
}

function checkTimers() {
  const now = Date.now();
  for (const t of cfg.timers || []) {
    if (t.end > now || t.fired) continue;
    t.fired = true;
    const who = t.accId && acc(t.accId) ? ` · ${acc(t.accId).name}` : '';
    toast(`Cronômetro: ${t.name}${who}`, 'info');
    sendAlert(`Cronômetro: ${t.name}`, `Acabou agora (${hhmm()})${who}`);
    if (t.accId && acc(t.accId)) log(t.accId, `cronômetro "${t.name}" acabou`, 'auto');
    if (t.repeatMs) { t.end += t.repeatMs * Math.max(1, Math.ceil((now - t.end) / t.repeatMs)); t.fired = false; }
    save();
  }
}

async function addTimer(edit = null) {
  const res = await ask({
    title: edit ? 'Editar cronômetro' : 'Novo cronômetro',
    fields: [
      { key: 'name', label: 'Nome', value: edit?.name || '', placeholder: 'ex.: Baú, Evento, Construção', required: true },
      { key: 'when', label: 'Daqui a quanto tempo, ou que horas', value: '', placeholder: '4h · 30m · 1h20 · 18:00', required: !edit,
        hint: edit ? 'Deixe vazio pra manter o horário atual' : 'Ex.: "4h", "45m", "1h30" ou uma hora do dia como "18:00"' },
      { key: 'repeat', type: 'checkbox', label: 'Repetir sozinho (recomeça quando acabar)', value: !!edit?.repeatMs },
      { key: 'acc', type: 'select', label: 'Conta (opcional)', value: edit?.accId || '', options: [['', 'Nenhuma'], ...cfg.accounts.map((a) => [a.id, `${a.name} · ${game(a.gameId)?.name || ''}`])] },
    ],
  });
  if (!res) return;
  let w = null;
  if (res.when) { w = parseWhen(res.when); if (!w) return alertBox('Não entendi o tempo. Use algo como 4h, 30m, 1h20 ou 18:00.'); }
  const t = edit || { id: uid('t') };
  t.name = res.name;
  if (w) { t.end = w.end; t.fired = false; t.repeatMs = res.repeat ? (w.repeatMs || 24 * 3600000) : 0; }
  else t.repeatMs = res.repeat ? (t.repeatMs || 24 * 3600000) : 0;
  t.accId = res.acc || '';
  if (!edit) (cfg.timers ||= []).push(t);
  save();
  renderTimers();
}

async function timerMenu(id) {
  const t = (cfg.timers || []).find((x) => x.id === id);
  if (!t) return;
  let act = null;
  await ask({
    title: t.name, okLabel: 'Fechar', noCancel: true,
    text: t.end > Date.now() ? `Acaba ${fmtWhen(t.end)}` : 'Já acabou.',
    html: `<div class="menu-list">
      ${t.repeatMs ? `<button type="button" class="btn" data-m="restart">${ic('refresh')}Recomeçar agora</button>` : ''}
      <button type="button" class="btn" data-m="edit">${ic('pencil')}Editar</button>
      <button type="button" class="btn danger" data-m="del">${ic('trash')}Apagar</button>
    </div>`,
    onMount: (f) => f.querySelectorAll('[data-m]').forEach((b) => (b.onclick = () => { act = b.dataset.m; f.querySelector('[type=submit]').click(); })),
  });
  if (act === 'restart') { t.end = Date.now() + t.repeatMs; t.fired = false; }
  else if (act === 'del') cfg.timers = cfg.timers.filter((x) => x.id !== id);
  else if (act === 'edit') return addTimer(t);
  if (act) { save(); renderTimers(); }
}

// ============================================================ recarregar a cada X minutos
function checkPeriodicReload(a, r, now) {
  const min = +a.reloadMin || 0;
  if (min <= 0 || !r.running || r.detached || r.state || r.w.downSince) return;
  const last = r.lastReload || r.startedAt || now;
  if (now - last < min * 60000) return;
  r.lastReload = now;
  if (logsOut(a)) return skippedForLogin(a.id, `recarreguei (a cada ${min} min)`);
  markAutoReload(a.id, `recarregar a cada ${min} min`);
  invoke('reload', { id: a.id });
  log(a.id, `recarregada (a cada ${min} min)`, 'auto');
}

// ============================================================ metas e previsão
function whenText(hours) {
  const ms = hours * 3600000;
  if (ms < 60000) return 'em menos de 1 min';
  const d = new Date(Date.now() + ms);
  if (hours < 20) return `às ${hhmm(d)} (em ${fmtDur(ms)})`;
  if (hours < 24 * 60) return `em ${Math.round(hours / 24 * 10) / 10} dias (${d.toLocaleDateString('pt-BR', { day: '2-digit', month: '2-digit' })})`;
  return 'em mais de 2 meses';
}

function etaText(f, e) {
  if (!f.goal) return '';
  if (e?.v == null) return `meta ${fmtNum(f.goal)}`;
  if (e.v >= f.goal) return `meta ${fmtNum(f.goal)} atingida`;
  const ph = perHour(e.hist);
  if (!ph) return `meta ${fmtNum(f.goal)}: calculando…`;
  return `meta ${fmtNum(f.goal)} ${whenText((f.goal - e.v) / ph)}`;
}

async function setGoal(gid, i) {
  const f = game(gid)?.fields?.[i];
  if (!f) return;
  const res = await ask({
    title: `Meta de ${f.name}`,
    text: 'Quando chegar nesse número, o IdleBox avisa. Enquanto isso mostra a previsão no ritmo atual.',
    danger: f.goal ? 'Tirar a meta' : undefined,
    fields: [{ key: 'goal', label: 'Meta', value: f.goal ? String(f.goal) : '', placeholder: 'ex.: 1M, 500k, 50 (nível)', required: true }],
  });
  if (!res) return;
  if (res.__danger) delete f.goal;
  else {
    const v = parseNum(res.goal);
    if (v == null) return alertBox('Não entendi o número. Use algo como 1M, 250k ou 50.');
    f.goal = v;
  }
  cfg.accounts.filter((a) => a.gameId === gid).forEach((a) => { const r = R(a.id); if (r.goalHit) delete r.goalHit[f.name]; });
  save();
  renderDetails();
}

function checkGoals(id) {
  const a = acc(id), g = game(a?.gameId), r = R(id);
  for (const f of g?.fields || []) {
    const e = r.vals?.[f.name];
    if (!f.goal || e?.v == null || e.v < f.goal) continue;
    const hit = (r.goalHit ||= {});
    if (hit[f.name] === f.goal) continue;
    hit[f.name] = f.goal;
    log(id, `meta de ${f.name} atingida (${fmtNum(f.goal)})`, 'auto');
    toast(`${a.name}: meta de ${f.name} atingida`, 'ok');
    sendAlert(`${a.name}: meta de ${f.name} atingida`, `${g.name} · ${f.name} chegou em ${fmtNum(e.v)} (meta ${fmtNum(f.goal)})`, id);
  }
}

// ============================================================ resumo: comparar contas e calendário
const cmpPick = {};
let calOffset = 0; // 0 = este mês, -1 = mês passado…

function compareHtml() {
  const blocks = [];
  for (const g of cfg.games) {
    const fields = g.fields || [];
    if (!fields.length) continue;
    const accs = cfg.accounts.filter((a) => a.gameId === g.id && inFilter(a.id));
    if (!accs.length) continue;
    const fname = fields.some((f) => f.name === cmpPick[g.id]) ? cmpPick[g.id] : fields[0].name;
    const f = fields.find((x) => x.name === fname);
    const rows = accs.map((a) => {
      const e = R(a.id).vals?.[fname];
      return { a, e, ph: e ? perHour(e.hist) : null };
    });
    const max = Math.max(1, ...rows.map((x) => x.ph || 0));
    const best = rows.reduce((b, x) => ((x.ph || 0) > (b?.ph || 0) ? x : b), null);
    blocks.push(`<div class="cmp">
      <div class="cmp-h"><b>${esc(g.name)}</b>
        <div class="seg">${fields.map((x) => `<button class="${x.name === fname ? 'active' : ''}" data-cf="${g.id}|${esc(x.name)}">${esc(x.name)}</button>`).join('')}</div></div>
      ${rows.map(({ a, e, ph }) => `<div class="cmp-row ${best && best.a === a && ph ? 'best' : ''}">
        <span class="cmp-n">${esc(a.name)}</span>
        <span class="cmp-v">${e ? esc(e.v != null ? fmtNum(e.v) : e.text) : R(a.id).running ? 'lendo…' : 'desligada'}</span>
        <div class="cmp-bar"><i style="width:${ph ? Math.max(2, (ph / max) * 100) : 0}%"></i></div>
        <span class="cmp-r">${ph != null ? `+${fmtNum(ph)}/h` : '—'}</span>
        <span class="cmp-eta">${esc(etaText(f, e))}</span></div>`).join('')}
    </div>`);
  }
  if (!blocks.length) return '';
  return `<div class="stats-sec"><div class="st-h">${ic('chart')}<b>Comparar contas</b><small>quanto cada conta ganha por hora (última hora)</small></div>${blocks.join('')}</div>`;
}

function calendarHtml() {
  const base = new Date();
  base.setDate(1);
  base.setMonth(base.getMonth() + calOffset);
  const y = base.getFullYear(), m = base.getMonth();
  const nDays = new Date(y, m + 1, 0).getDate();
  const todayStr = today();
  const pad = (n) => String(n).padStart(2, '0');
  const keyOf = (d) => `${y}-${pad(m + 1)}-${pad(d)}`;
  const accs = cfg.accounts.filter((a) => inFilter(a.id));
  if (!accs.length) return '';
  const lvl = (ms) => (!ms ? 0 : ms < 2 * 3600000 ? 1 : ms < 6 * 3600000 ? 2 : ms < 12 * 3600000 ? 3 : 4);
  const head = Array.from({ length: nDays }, (_, i) => `<span class="${keyOf(i + 1) === todayStr ? 'today' : ''}">${i + 1}</span>`).join('');
  const rows = accs.map((a) => {
    let total = 0, daysOn = 0;
    const cells = Array.from({ length: nDays }, (_, i) => {
      const k = keyOf(i + 1);
      const ms = (a.days || {})[k] || (a.day?.d === k ? a.day.ms : 0) || 0;
      total += ms;
      if (ms > 60000) daysOn++;
      return `<i class="l${lvl(ms)}" title="${pad(i + 1)}/${pad(m + 1)} · ${ms ? fmtDur(ms) : 'desligada'}"></i>`;
    }).join('');
    return `<div class="cal-row"><span class="cal-n" title="${esc(game(a.gameId)?.name || '')}">${esc(a.name)}</span>
      <div class="cal-cells" style="--n:${nDays}">${cells}</div><span class="cal-t">${daysOn} dia(s) · ${fmtDur(total)}</span></div>`;
  }).join('');
  const title = base.toLocaleDateString('pt-BR', { month: 'long', year: 'numeric' });
  return `<div class="stats-sec"><div class="st-h">${ic('clock')}<b>Tempo ligado no mês</b>
      <div class="cal-nav"><button class="icon-btn" data-cal="-1" title="Mês anterior">${ic('chevronLeft')}</button><span>${esc(title)}</span>
      <button class="icon-btn" data-cal="1" title="Próximo mês" ${calOffset >= 0 ? 'disabled' : ''}>${ic('chevronRight')}</button></div></div>
    <div class="cal"><div class="cal-row cal-head"><span class="cal-n"></span><div class="cal-cells" style="--n:${nDays}">${head}</div><span class="cal-t"></span></div>${rows}</div>
    <div class="cal-leg">menos <i class="l0"></i><i class="l1"></i><i class="l2"></i><i class="l3"></i><i class="l4"></i> mais <small>(até 2 h, 6 h, 12 h, 24 h)</small></div></div>`;
}

function statsClick(e) {
  const cf = e.target.closest('[data-cf]');
  if (cf) { const [gid, name] = cf.dataset.cf.split('|'); cmpPick[gid] = name; renderSummary(); return true; }
  const cal = e.target.closest('[data-cal]');
  if (cal) { calOffset = Math.min(0, calOffset + +cal.dataset.cal); renderSummary(); return true; }
  return false;
}

// ============================================================ barra mínima
let miniOn = false, lastMiniPush = 0;

async function setMini(on, quiet = false) {
  cfg.settings.mini = on;
  save();
  const p = cfg.settings.miniPos;
  try {
    await invoke('mini_bar', { on, x: p?.x ?? null, y: p?.y ?? null, width: null });
    miniOn = on;
    lastMiniPush = 0;
    if (on) setTimeout(pushMini, 600);
    // abrir/fechar outra janela faz o Windows mostrar as contas escondidas: reaplica as posições
    for (const ms of [80, 400, 1200]) setTimeout(() => scheduleLayout(true), ms);
    if (!quiet) toast(on ? 'Barra mínima ligada (arraste pela pontinha)' : 'Barra mínima desligada');
  } catch (e) { toast('Não abriu a barra: ' + e, 'err'); }
  applyMiniUI();
}

function applyMiniUI() {
  const b = $('#btnMini');
  if (b) b.classList.toggle('active', !!cfg.settings.mini);
}

function pushMini() {
  if (!miniOn) return;
  const now = Date.now();
  if (now - lastMiniPush < 1500) return;
  lastMiniPush = now;
  const css = getComputedStyle(document.documentElement);
  const v = (n) => css.getPropertyValue('--' + n).trim();
  const accounts = cfg.accounts.filter((a) => inFilter(a.id)).slice(0, 24).map((a, i) => {
    const r = R(a.id);
    const down = r.w.downSince || r.w.offline;
    const status = !r.running ? '' : r.state ? 'warn' : down ? 'bad' : 'ok';
    const dl = dataLineOf(a);
    return { id: a.id, ini: initials(a.name), on: r.running, status, color: GROUP_COLORS[i % GROUP_COLORS.length],
      tip: `${a.name} · ${game(a.gameId)?.name || ''} · ${trx(!r.running ? 'desligada' : down ? 'recuperando' : 'rodando')}${dl ? ' · ' + dl : ''}` };
  });
  const sums = {};
  for (const a of cfg.accounts) {
    const f = game(a.gameId)?.fields?.[0];
    const e = f && R(a.id).vals?.[f.name];
    const ph = e ? perHour(e.hist) : null;
    if (ph) sums[f.name] = (sums[f.name] || 0) + ph;
  }
  const rates = Object.entries(sums).sort((x, y) => y[1] - x[1]).slice(0, 2).map(([name, val]) => ({ name, value: fmtNum(val) }));
  emit('mini-state', {
    accounts, rates,
    colors: { bg: v('bg'), line: v('line-2'), text: v('text'), muted: v('muted'), accent: v('accent'), ok: v('ok'), warn: v('warn'), bad: v('bad') },
    dragTip: trx('Arraste pra mudar de lugar'), emptyTxt: trx('Nenhuma conta'), closeTip: trx('Fechar a barra mínima'),
  });
}

function dataLineOf(a) {
  const f = game(a.gameId)?.fields?.[0];
  const e = f && R(a.id).vals?.[f.name];
  if (!e) return '';
  const ph = perHour(e.hist);
  return `${f.name} ${e.v != null ? fmtNum(e.v) : e.text}${ph ? ` (+${fmtNum(ph)}/h)` : ''}`;
}

listen('mini-moved', ({ payload }) => {
  if (!cfg || !payload) return;
  cfg.settings.miniPos = { x: Math.round(payload.x), y: Math.round(payload.y) };
  save();
});
listen('mini-closed', () => {
  for (const ms of [80, 400]) setTimeout(() => scheduleLayout(true), ms);
  if (!cfg || !miniOn) return;
  miniOn = false;
  cfg.settings.mini = false;
  save();
  applyMiniUI();
});
listen('focus-account', ({ payload: id }) => {
  if (!cfg || !acc(id)) return;
  view = 'grade';
  select(id);
  const r = R(id);
  if (!r.running) startAccount(id);
  else if (r.detached) invoke('close_detached', { id }).catch(() => {});
  else setFocus(id);
});

// janela voltou da bandeja / ganhou foco: confere as posições das contas
// voltou pro app (estava minimizado ou em outra janela): reaplica a grade e confere as contas já,
// sem esperar a próxima checagem (pega rápido a tela apagada pela placa de vídeo)
let lastBack = 0;
function backToApp() {
  scheduleLayout(true);
  if (Date.now() - lastBack < 20000) return;
  lastBack = Date.now();
  for (const id of Object.keys(rt)) if (rt[id].running && rt[id].w && rt[id].w.last <= Date.now()) rt[id].w.last = 0;
}
window.addEventListener('focus', backToApp);
// voltou do minimizado/bandeja: o Rust escondeu as contas, reaplica a grade pra mostrar de novo
listen('views-resumed', () => { lastBack = 0; backToApp(); });
document.addEventListener('visibilitychange', () => { if (!document.hidden) backToApp(); });

// ============================================================ chamado a cada medição
function tickV07(now) {
  try {
    checkTimers();
    checkReminders();
    for (const a of cfg.accounts) checkPeriodicReload(a, R(a.id), now);
    if (!document.hidden) renderTimers();
    pushMini();
  } catch { /* não deixa um erro aqui parar o resto */ }
}

'use strict';
// Recursos da 0.6.0: gatilhos de alerta, dados do jogo, agendador, atalhos globais,
// arranjos, reordenar contas, cofre de logins, "meu jogo não funciona" e backup.

let vaultIds = new Set();
const splitList = (s) => String(s || '').split(/[\n,]/).map((x) => x.trim()).filter(Boolean);
const triggersOf = (a) => splitList(game(a.gameId)?.triggers);
const fieldsOf = (a) => (game(a.gameId)?.fields || []).map(({ name, sel }) => ({ name, sel }));
const needsProbe = (a) => triggersOf(a).length > 0 || fieldsOf(a).length > 0 || (a.autoLogin && vaultIds.has(a.id));

// ---------- números lidos da tela ----------
// Entende "1.234.567", "1,234,567", "12,5k", "3.2M", "1 234", "Ouro: 15.300"
function parseNum(txt) {
  const m = String(txt || '').replace(/(\d)[\s ](?=\d{3}\b)/g, '$1').match(/-?\d[\d.,]*\s*(k|m|b|t|mi|bi|mil)?\b/i);
  if (!m) return null;
  let s = m[0].replace(/[^\d.,-]/g, '');
  if (/^-?\d{1,3}([.,]\d{3})+$/.test(s)) s = s.replace(/[.,]/g, '');
  else if (s.includes('.') && s.includes(',')) s = s.lastIndexOf(',') > s.lastIndexOf('.') ? s.replace(/\./g, '').replace(',', '.') : s.replace(/,/g, '');
  else s = s.replace(',', '.');
  let v = parseFloat(s);
  if (!isFinite(v)) return null;
  const suf = (m[1] || '').toLowerCase();
  v *= { k: 1e3, mil: 1e3, m: 1e6, mi: 1e6, b: 1e9, bi: 1e9, t: 1e12 }[suf] || 1;
  return v;
}
const nf = new Intl.NumberFormat('pt-BR', { notation: 'compact', maximumFractionDigits: 1 });
const fmtNum = (v) => (v == null ? '—' : Math.abs(v) < 10000 ? (Math.round(v * 10) / 10).toLocaleString('pt-BR') : nf.format(v));

// ganho por hora: soma só as subidas da última hora (gastar ouro ou zerar XP não vira "prejuízo")
function perHour(hist) {
  const now = Date.now();
  const h = hist.filter((p) => now - p.t <= 3600000);
  if (h.length < 2) return null;
  const hours = (h[h.length - 1].t - h[0].t) / 3600000;
  if (hours < 2 / 60) return null;
  let up = 0;
  for (let i = 1; i < h.length; i++) up += Math.max(0, h[i].v - h[i - 1].v);
  return up / hours;
}

function handleProbeExtras(id, res) {
  const a = acc(id), g = game(a?.gameId), r = R(id), now = Date.now();
  if (!a || !g) return;
  for (const [name, text] of Object.entries(res.fields || {})) {
    const e = ((r.vals ||= {})[name] ||= { hist: [] });
    e.text = text;
    const v = parseNum(text);
    if (v == null) continue;
    e.v = v;
    e.hist.push({ t: now, v });
    while (e.hist.length && (now - e.hist[0].t > 7200000 || e.hist.length > 500)) e.hist.shift();
  }
  checkGoals(id);
  for (const t of res.triggers || []) {
    const cd = (r.trig ||= {});
    if (now - (cd[t] || 0) < 15 * 60000) continue; // o mesmo aviso no máximo a cada 15 min
    cd[t] = now;
    log(id, `apareceu na tela: "${t}"`, 'err');
    toast(`${a.name}: "${t}"`, 'err');
    sendAlert(`${a.name}: "${t}"`, `${g.name} · apareceu na tela às ${hhmm()}`, id);
  }
  onLoginState(id, res);
  if (res.login_form && a.autoLogin && vaultIds.has(id) && now - (r.lastFill || 0) > 120000) {
    r.lastFill = now;
    fillLogin(id, true, true);
  }
}

// ---------- dados do jogo (painel de detalhes e resumo) ----------
function updateGameData(a) {
  const el = $('#gData');
  if (!el) return;
  const g = game(a.gameId), r = R(a.id), fields = g?.fields || [];
  if (!fields.length) {
    if (el.dataset.k !== 'empty') {
      el.dataset.k = 'empty';
      el.innerHTML = '<div class="tl-empty">Escolha um número na tela do jogo (ouro, nível, XP…) e o IdleBox mostra quanto sobe por hora.</div>';
    }
    return;
  }
  const key = fields.map((f) => f.name + (f.goal || '')).join('|');
  if (el.dataset.k !== key) {
    el.dataset.k = key;
    el.innerHTML = fields.map((f, i) => `<div class="gd-row">
      <div class="gd-top"><span class="gd-name">${esc(f.name)}</span>
        <button class="icon-btn" data-goal="${i}" title="Meta e previsão">${ic('flag')}</button>
        <button class="icon-btn" data-rmf="${i}" title="Parar de acompanhar">${ic('x')}</button></div>
      <div class="gd-vals"><b data-gv="${i}">—</b><span data-gr="${i}"></span></div>
      <div class="gd-eta" data-ge="${i}"></div>
      <canvas data-gc="${i}"></canvas></div>`).join('');
    el.querySelectorAll('[data-rmf]').forEach((b) => (b.onclick = (e) => { e.stopPropagation(); removeField(a.gameId, +b.dataset.rmf); }));
    el.querySelectorAll('[data-goal]').forEach((b) => (b.onclick = (e) => { e.stopPropagation(); setGoal(a.gameId, +b.dataset.goal); }));
  }
  fields.forEach((f, i) => {
    const e = r.vals?.[f.name];
    el.querySelector(`[data-gv="${i}"]`).textContent = e ? (e.v != null ? fmtNum(e.v) : e.text || '—') : r.running ? 'lendo…' : '—';
    const ph = e ? perHour(e.hist) : null;
    const rEl = el.querySelector(`[data-gr="${i}"]`);
    rEl.textContent = ph == null ? '' : `+${fmtNum(ph)}/h`;
    const eEl = el.querySelector(`[data-ge="${i}"]`);
    const eta = etaText(f, e);
    eEl.textContent = eta;
    eEl.classList.toggle('hit', eta.endsWith('atingida'));
    spark(el.querySelector(`[data-gc="${i}"]`), (e?.hist || []).slice(-120).map((p) => p.v), '#22d3ee');
  });
}

function summaryData(a) {
  const f = game(a.gameId)?.fields?.[0];
  if (!f) return '<span class="muted">—</span>';
  const e = R(a.id).vals?.[f.name];
  if (!e) return `<span class="muted">${esc(f.name)}</span>`;
  const ph = perHour(e.hist);
  return `${esc(f.name)} ${esc(e.v != null ? fmtNum(e.v) : e.text)}${ph != null ? ` <span class="up">+${fmtNum(ph)}/h</span>` : ''}`;
}

async function addField(id) {
  const a = acc(id), g = game(a.gameId), r = R(id);
  if (!r.running || r.detached) return;
  const res = await ask({
    title: 'Acompanhar um número da tela',
    text: 'Dê um nome (ex.: Ouro, Nível, XP). Depois clique no número dentro do jogo. Vale pra todas as contas desse jogo.',
    okLabel: 'Escolher na tela',
    fields: [{ key: 'name', label: 'Nome', placeholder: 'Ouro', required: true }],
  });
  if (!res?.name) return;
  if ((g.fields || []).some((f) => f.name.toLowerCase() === res.name.toLowerCase())) return alertBox('Já existe um dado com esse nome.');
  if (view === 'resumo' || (focusId && focusId !== id)) { view = 'grade'; setFocus(id); }
  toast('Clique no número dentro da conta. Esc cancela.', 'info');
  let picked = null;
  try { picked = await invoke('pick_element', { id }); } catch (e) { return toast(String(e), 'err'); }
  if (!picked?.sel) return toast('Cancelado', 'info');
  (g.fields ||= []).push({ name: res.name, sel: picked.sel });
  save();
  toast(`${res.name}: ${picked.text || 'escolhido'}`);
  cfg.accounts.filter((x) => x.gameId === g.id).forEach((x) => (R(x.id).w.last = 0)); // lê já na próxima volta
  renderDetails();
}

function removeField(gid, i) {
  const g = game(gid);
  if (!g?.fields?.[i]) return;
  g.fields.splice(i, 1);
  save();
  renderDetails();
}

// ---------- cofre de logins ----------
async function setVault(id) {
  const a = acc(id);
  const res = await ask({
    title: `Login de ${a.name}`,
    text: 'Fica guardado só neste PC, criptografado com a sua conta do Windows. O IdleBox só preenche no site do próprio jogo.',
    fields: [
      { key: 'user', label: 'Usuário ou e-mail', required: true },
      { key: 'pass', label: 'Senha', secret: true, required: true },
    ],
  });
  if (!res) return;
  try {
    await invoke('vault_set', { id, user: res.user, pass: res.pass });
    vaultIds.add(id);
    toast('Login salvo no cofre');
  } catch (e) { toast('Não salvou: ' + e, 'err'); }
  renderDetails();
}

async function fillLogin(id, submit, auto) {
  const a = acc(id), g = game(a.gameId);
  try {
    const r = await invoke('vault_fill', { id, host: hostOf(g.url), submit });
    if (r === 'ok') { log(id, auto ? 'login preenchido sozinho' : 'login preenchido', 'auto'); if (!auto) toast('Login preenchido'); }
    else if (!auto) toast(r === 'nopw' ? 'Não achei o campo de senha nessa tela' : r === 'host' ? `A conta está fora do site do jogo (${hostOf(g.url)}), não preenchi` : 'Não consegui preencher', 'err');
  } catch (e) { if (!auto) toast(String(e), 'err'); }
}

// ---------- agendador ----------
const DIAS = ['Dom', 'Seg', 'Ter', 'Qua', 'Qui', 'Sex', 'Sáb'];
const ACOES = { ligar: 'Ligar', desligar: 'Desligar', reiniciar: 'Reiniciar' };
const alvoName = (alvo) => (alvo === 'todas' ? 'todas as contas' : acc(alvo)?.name || 'conta apagada');
const ruleText = (r) => `${r.hora} · ${r.dias.length === 7 ? 'todo dia' : r.dias.map((d) => DIAS[d]).join(', ')} · ${ACOES[r.acao]} ${alvoName(r.alvo)}`;

async function openSchedule() {
  let rules = structuredClone(cfg.schedule || []);
  const accOpts = cfg.accounts.map((a) => `<option value="${a.id}">${esc(a.name)} (${esc(game(a.gameId)?.name)})</option>`).join('');
  const html = `<div class="sch-list"></div>
    <div class="f-sec">Nova regra</div>
    <div class="sch-new">
      <label>Hora<input type="time" id="schHora" value="08:00"></label>
      <label>Fazer<select id="schAcao">${Object.entries(ACOES).map(([k, v]) => `<option value="${k}">${v}</option>`).join('')}</select></label>
      <label class="wide">Em<select id="schAlvo"><option value="todas">Todas as contas</option>${accOpts}</select></label>
    </div>
    <div class="sch-days">${DIAS.map((d, i) => `<label><input type="checkbox" value="${i}" checked><span>${d}</span></label>`).join('')}</div>
    <button type="button" class="btn" id="schAdd">${ic('plus')}Adicionar regra</button>`;
  const res = await ask({
    title: 'Agendador', html, okLabel: 'Salvar',
    text: 'Liga, desliga ou reinicia contas sozinho nos horários marcados (com o IdleBox aberto, mesmo na bandeja).',
    onMount: (f) => {
      const list = f.querySelector('.sch-list');
      const draw = () => {
        list.innerHTML = rules.length ? rules.map((r, i) => `<div class="sch-row ${r.on === false ? 'off' : ''}">
            <input type="checkbox" class="switch" data-on="${i}" ${r.on === false ? '' : 'checked'}><span>${esc(ruleText(r))}</span>
            <button type="button" class="icon-btn" data-del="${i}" title="Apagar">${ic('trash')}</button></div>`).join('')
          : '<div class="tl-empty">Nenhuma regra ainda.</div>';
        list.querySelectorAll('[data-del]').forEach((b) => (b.onclick = () => { rules.splice(+b.dataset.del, 1); draw(); }));
        list.querySelectorAll('[data-on]').forEach((b) => (b.onchange = () => { rules[+b.dataset.on].on = b.checked; draw(); }));
      };
      draw();
      f.querySelector('#schAdd').onclick = () => {
        const dias = [...f.querySelectorAll('.sch-days input:checked')].map((x) => +x.value);
        const hora = f.querySelector('#schHora').value;
        if (!hora || !dias.length) return toast('Escolha a hora e pelo menos um dia', 'err');
        rules.push({ id: uid('r'), hora, dias, acao: f.querySelector('#schAcao').value, alvo: f.querySelector('#schAlvo').value, on: true });
        rules.sort((x, y) => x.hora.localeCompare(y.hora));
        draw();
      };
    },
  });
  if (!res) return;
  cfg.schedule = rules;
  save();
  toast(rules.length ? `Agendador: ${rules.filter((r) => r.on !== false).length} regra(s) ativa(s)` : 'Agendador vazio');
}

let lastSchedKey = '';
function runSchedule() {
  const d = new Date(), key = today() + ' ' + hhmm(d);
  if (key === lastSchedKey || !cfg?.schedule?.length) return;
  lastSchedKey = key;
  for (const rule of cfg.schedule) {
    if (rule.on === false || rule.hora !== hhmm(d) || !rule.dias.includes(d.getDay())) continue;
    const targets = rule.alvo === 'todas' ? cfg.accounts : [acc(rule.alvo)].filter(Boolean);
    runRule(rule, targets);
  }
}
async function runRule(rule, targets) {
  for (const a of targets) {
    const r = R(a.id);
    if (rule.acao === 'ligar' && !r.running) { await startAccount(a.id); log(a.id, 'ligada pelo agendador', 'auto'); await new Promise((ok) => setTimeout(ok, 1000)); }
    else if (rule.acao === 'desligar' && r.running) { log(a.id, 'desligada pelo agendador', 'auto'); await stopAccount(a.id); }
    else if (rule.acao === 'reiniciar' && r.running && !r.detached) await optimize(a.id, 'reiniciada pelo agendador');
  }
}

// ---------- atalhos globais ----------
listen('hotkey', ({ payload: n }) => {
  if (!cfg) return;
  if (n === 0) { view = 'grade'; setFocus(null); return; }
  const running = cfg.accounts.filter((a) => R(a.id).running);
  const a = running[n - 1];
  if (a) { if (R(a.id).detached) return toast(`${a.name} está em janela separada`, 'info'); view = 'grade'; setFocus(a.id); }
});

// ---------- arrastar pra reordenar contas ----------
let dragId = null;
function dragRow(row, a) {
  row.draggable = true;
  row.ondragstart = (e) => { dragId = a.id; e.dataTransfer.effectAllowed = 'move'; row.classList.add('dragging'); };
  row.ondragend = () => { dragId = null; $$('.acc.drop-before, .acc.drop-after, .acc.dragging').forEach((x) => x.classList.remove('drop-before', 'drop-after', 'dragging')); };
  row.ondragover = (e) => {
    if (!dragId || dragId === a.id || acc(dragId)?.gameId !== a.gameId) return;
    e.preventDefault();
    const after = e.offsetY > row.offsetHeight / 2;
    row.classList.toggle('drop-after', after);
    row.classList.toggle('drop-before', !after);
  };
  row.ondragleave = () => row.classList.remove('drop-before', 'drop-after');
  row.ondrop = (e) => {
    e.preventDefault();
    const from = cfg.accounts.findIndex((x) => x.id === dragId);
    if (from < 0 || dragId === a.id) return;
    const [moved] = cfg.accounts.splice(from, 1);
    let to = cfg.accounts.findIndex((x) => x.id === a.id);
    if (row.classList.contains('drop-after')) to++;
    cfg.accounts.splice(to, 0, moved);
    dragId = null;
    save();
    reorderPanels();
    renderSidebar();
  };
}
// a grade segue a ordem da barra lateral
function reorderPanels() {
  for (const a of cfg.accounts) { const p = R(a.id).panel; if (p) grid.appendChild(p); }
  layoutGrid();
}

// ---------- arranjos (grupos de contas ligadas + layout) ----------
async function openPresets() {
  let list = structuredClone(cfg.presets || []);
  let apply = null;
  const on = cfg.accounts.filter((a) => R(a.id).running);
  const html = `<div class="sch-list"></div>
    <div class="f-sec">Salvar o que está ligado agora (${on.length} conta(s), grade ${cfg.settings.layout === 'auto' ? 'automática' : cfg.settings.layout + ' col.'})</div>
    <div class="sch-new"><label class="wide">Nome<input id="prName" placeholder="ex.: Farm noturno"></label></div>
    <button type="button" class="btn" id="prAdd" ${on.length ? '' : 'disabled'}>${ic('plus')}Salvar arranjo</button>`;
  const res = await ask({
    title: 'Arranjos', html, okLabel: 'Fechar', noCancel: true,
    text: 'Um arranjo guarda quais contas ficam ligadas e o jeito da grade. Trocar de arranjo liga e desliga as contas sozinho.',
    onMount: (f) => {
      const box = f.querySelector('.sch-list');
      const draw = () => {
        box.innerHTML = list.length ? list.map((p, i) => `<div class="sch-row"><span><b>${esc(p.name)}</b> · ${p.on.length} conta(s)</span>
            <button type="button" class="btn sm" data-ap="${i}">Usar</button>
            <button type="button" class="icon-btn" data-del="${i}" title="Apagar">${ic('trash')}</button></div>`).join('')
          : '<div class="tl-empty">Nenhum arranjo salvo.</div>';
        box.querySelectorAll('[data-del]').forEach((b) => (b.onclick = () => { list.splice(+b.dataset.del, 1); cfg.presets = list; save(); draw(); }));
        box.querySelectorAll('[data-ap]').forEach((b) => (b.onclick = () => { apply = list[+b.dataset.ap]; f.querySelector('[type=submit]').click(); }));
      };
      draw();
      f.querySelector('#prAdd').onclick = () => {
        const name = f.querySelector('#prName').value.trim() || `Arranjo ${list.length + 1}`;
        list.push({ id: uid('p'), name, on: on.map((a) => a.id), layout: cfg.settings.layout });
        cfg.presets = list;
        save();
        f.querySelector('#prName').value = '';
        draw();
      };
    },
  });
  if (res && apply) applyPreset(apply);
}

async function applyPreset(p) {
  toast(`Arranjo: ${p.name}`, 'info');
  cfg.settings.layout = p.layout || 'auto';
  view = 'grade';
  focusId = null;
  for (const a of cfg.accounts) if (R(a.id).running && !p.on.includes(a.id)) await stopAccount(a.id);
  for (const id of p.on) {
    if (!acc(id) || R(id).running) continue;
    await startAccount(id);
    await new Promise((ok) => setTimeout(ok, 1000));
  }
  reorderPanels();
  save();
}

// ---------- "meu jogo não funciona" ----------
async function openReport(id) {
  const a = id && acc(id), g = a ? game(a.gameId) : cfg.games[0];
  const d = await invoke('diagnostics').catch(() => ({ app: '?', os: '?', webview2: '?' }));
  const res = await ask({
    title: 'Meu jogo não funciona',
    text: 'Abre uma página no GitHub do IdleBox já preenchida. Você confere o texto e envia por lá (precisa de conta no GitHub). Nenhuma senha ou login vai junto.',
    okLabel: 'Abrir no GitHub',
    fields: [
      { key: 'game', type: 'select', label: 'Jogo', value: g?.id || '', options: cfg.games.map((x) => [x.id, x.name]) },
      { key: 'what', type: 'textarea', label: 'O que acontece?', rows: 4, placeholder: 'ex.: a tela fica preta depois do login; o som não sai; o jogo não salva…' },
      { key: 'withLog', type: 'checkbox', label: 'Mandar o histórico recente da conta', value: true, hint: 'Ajuda a achar o problema (quedas, erros, reaberturas)' },
    ],
  });
  if (!res) return;
  const gg = game(res.game) || g;
  const hist = a && a.gameId === gg?.id && res.withLog ? (a.history || []).slice(0, 12).map((h) => `- ${h.d} ${h.t} ${h.text}`).join('\n') : '';
  const body = [
    `**Jogo:** ${gg?.name || '?'}`, `**Endereço:** ${gg?.url || '?'}`, '',
    '**O que acontece:**', res.what || '(não descrito)', '',
    '**Sistema:**', `- IdleBox ${d.app}`, `- ${d.os}`, `- WebView2 ${d.webview2}`,
    `- Bloquear anúncios: ${cfg.settings.blockAds ? 'ligado' : 'desligado'}`, `- Modo econômico: ${cfg.settings.eco ? 'ligado' : 'desligado'}`,
    hist ? `\n**Histórico recente:**\n${hist}` : '',
  ].join('\n');
  invoke('open_issue', { title: `Jogo não funciona: ${gg?.name || 'jogo'}`, body })
    .then(() => toast('Página aberta no navegador'))
    .catch((e) => toast(String(e), 'err'));
}

// ---------- exportar / importar ----------
async function exportCfg() {
  const res = await ask({
    title: 'Exportar configurações',
    text: 'Salva jogos, contas, ajustes, agendador e arranjos num arquivo. Logins das contas e senhas do cofre nunca vão junto.',
    okLabel: 'Escolher onde salvar',
    fields: [{ key: 'secrets', type: 'checkbox', label: 'Incluir webhook do Discord e token do Telegram', value: false, hint: 'Deixe desligado se for mandar o arquivo pra alguém' }],
  });
  if (!res) return;
  const data = structuredClone(cfg);
  if (!res.secrets) Object.assign(data.settings.alerts, { discord: '', telegramToken: '', telegramChat: '' });
  data.accounts.forEach((a) => { delete a.lastUrl; });
  const version = await invoke('app_version').catch(() => '?');
  const json = JSON.stringify({ tipo: 'idlebox-config', versao: version, exportado: new Date().toISOString(), cfg: data }, null, 2);
  try {
    const path = await invoke('export_config', { json, fileName: `IdleBox-config-${today()}.json` });
    if (path) toast('Salvo em ' + path);
  } catch (e) { toast(String(e), 'err'); }
}

async function importCfg() {
  let text;
  try { text = await invoke('import_config'); } catch (e) { return toast(String(e), 'err'); }
  if (!text) return;
  let data;
  try { data = JSON.parse(text); } catch { return alertBox('Esse arquivo não é uma configuração do IdleBox.'); }
  const c = data?.tipo === 'idlebox-config' ? data.cfg : data;
  if (!c || !Array.isArray(c.games) || !Array.isArray(c.accounts)) return alertBox('Esse arquivo não é uma configuração do IdleBox.');
  if (!(await confirmBox('Importar configurações?',
    `O arquivo tem ${c.games.length} jogo(s) e ${c.accounts.length} conta(s). Tudo o que está aqui agora vai ser trocado e as contas ligadas vão ser desligadas.\n\nContas com o mesmo nome de antes mantêm o login; as novas vão precisar logar.`))) return;
  for (const [id, r] of Object.entries(rt)) if (r.running) await stopAccount(id);
  const keepAl = cfg.settings.alerts;
  const next = { ...DEFAULT_CFG, ...c, settings: { ...DEFAULT_CFG.settings, ...(c.settings || {}) } };
  next.settings.alerts = { ...DEFAULT_CFG.settings.alerts, ...(c.settings?.alerts || {}) };
  for (const k of ['discord', 'telegramToken', 'telegramChat']) if (!next.settings.alerts[k]) next.settings.alerts[k] = keepAl[k] || '';
  next.accounts = next.accounts.filter((a) => a && typeof a.id === 'string' && /^[A-Za-z0-9_-]{1,40}$/.test(a.id));
  cfg = next;
  clearTimeout(saveT);
  await invoke('save_config', { cfg });
  location.reload();
}

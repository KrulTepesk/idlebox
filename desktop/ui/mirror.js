'use strict';
// Modo espelho: você joga na conta "líder" e os cliques, o teclado e a rolagem são repetidos nas
// contas que você marcar. Quem faz o trabalho pesado é o Rust (mirror.rs); aqui é só a escolha,
// os selos nos painéis e o aviso no topo.

const mirror = { on: false, leader: null, followers: [], opts: { clicks: true, keys: true, scroll: true } };

function mirrorTag(p, id) {
  const el = p.querySelector('.mir');
  if (!el) return;
  const lead = mirror.on && mirror.leader === id, fol = mirror.on && mirror.followers.includes(id);
  el.className = 'mir' + (lead ? ' lead' : fol ? ' fol' : '');
  el.textContent = lead ? 'LÍDER' : fol ? 'ESPELHO' : '';
  el.title = lead ? 'O que você faz aqui é repetido nas contas marcadas' : fol ? 'Essa conta está repetindo a conta líder' : '';
}

function mirrorPill(el) {
  if (!mirror.on) return;
  const m = acc(mirror.leader);
  const pill = document.createElement('span');
  pill.className = 'mir-pill';
  pill.innerHTML = `${ic('mirror')}<span>Espelho: ${esc(m?.name || '?')} → ${mirror.followers.length} conta(s)</span>
    <button class="btn sm" data-mir="edit" title="Trocar as contas">${ic('pencil')}</button>
    <button class="btn sm danger" data-mir="stop">Parar</button>`;
  pill.querySelector('[data-mir=stop]').onclick = () => stopMirror();
  pill.querySelector('[data-mir=edit]').onclick = () => openMirror();
  el.appendChild(pill);
}

function applyMirrorUI() {
  const b = $('#btnMirror');
  b.innerHTML = ic('mirror') + '<span class="t-txt">Modo espelho</span>';
  b.classList.toggle('active', mirror.on);
  if (typeof cfg === 'undefined' || !cfg) return; // ainda carregando
  renderCrumb();
  Object.keys(rt).forEach(updatePanelHead);
}

async function openMirror() {
  const on = cfg.accounts.filter((a) => R(a.id).running);
  if (on.length < 2) return alertBox('Ligue pelo menos duas contas: uma vai ser a líder e as outras vão repetir o que você faz nela.');

  if (!cfg.settings.mirrorWarned) {
    const ok = await ask({
      title: 'Antes de usar o modo espelho',
      text: 'Alguns jogos proíbem controlar várias contas ao mesmo tempo (multibox ou repetir comandos) e podem banir quem faz isso. '
        + 'Confira as regras do jogo antes. O IdleBox só repete o que você faz na conta líder; ele não joga sozinho.',
      okLabel: 'Entendi',
    });
    if (!ok) return;
    cfg.settings.mirrorWarned = true;
    save();
  }

  const last = cfg.mirror || {};
  const isOn = (id) => on.some((a) => a.id === id);
  const leader = mirror.on ? mirror.leader : isOn(selectedId) ? selectedId : isOn(last.leader) ? last.leader : on[0].id;
  const leadGame = acc(leader)?.gameId;
  const saved = (mirror.on ? mirror.followers : last.followers || []).filter(isOn);
  const follows = (id) => id !== leader && (saved.length ? saved.includes(id) : acc(id).gameId === leadGame);
  const opts = mirror.on ? mirror.opts : { ...mirror.opts, ...(last.opts || {}) };

  let form = null;
  const rows = on.map((a) => {
    const g = game(a.gameId);
    return `<div class="mir-row" data-id="${a.id}">
      ${fav(g?.url, g?.name)}<span class="mir-name">${esc(a.name)}<small>${esc(g?.name || '')}</small></span>
      <label class="mir-opt" title="Conta onde você joga"><input type="radio" name="mirLead" value="${a.id}" ${a.id === leader ? 'checked' : ''}>Líder</label>
      <label class="mir-opt" title="Repete o que você faz na líder"><input type="checkbox" name="mirFol" value="${a.id}" ${follows(a.id) ? 'checked' : ''}>Segue</label>
    </div>`;
  }).join('');

  const res = await ask({
    title: 'Modo espelho',
    wide: true,
    html: `<div class="txt">Escolha a conta <b>líder</b> (onde você joga) e marque as contas que vão <b>seguir</b>. Tudo o que você fizer na líder acontece nelas também.</div>
      <div class="mir-list">${rows}</div>
      <small class="hint">Funciona melhor com as contas na mesma tela do jogo e com painéis do mesmo tamanho. Se o tamanho for diferente, o clique vai pro ponto proporcional. Senha digitada na líder nunca é repetida.</small>`,
    fields: [
      { key: 'clicks', type: 'checkbox', label: 'Cliques e arrastar', value: opts.clicks },
      { key: 'keys', type: 'checkbox', label: 'Teclado', value: opts.keys },
      { key: 'scroll', type: 'checkbox', label: 'Rolagem (rodinha do mouse)', value: opts.scroll },
    ],
    onMount: (f) => {
      form = f;
      const sync = () => {
        const m = f.querySelector('[name=mirLead]:checked')?.value;
        f.querySelectorAll('[name=mirFol]').forEach((c) => {
          c.disabled = c.value === m;
          if (c.value === m) c.checked = false;
          c.closest('.mir-row').classList.toggle('is-lead', c.value === m);
        });
      };
      f.querySelectorAll('[name=mirLead]').forEach((r) => (r.onchange = sync));
      sync();
    },
    danger: mirror.on ? 'Parar espelho' : null,
    okLabel: mirror.on ? 'Atualizar' : 'Começar',
  });
  if (!res) return;
  if (res.__danger) return stopMirror();

  const lead = form.querySelector('[name=mirLead]:checked')?.value;
  const fols = [...form.querySelectorAll('[name=mirFol]:checked')].map((c) => c.value).filter((id) => id !== lead);
  const o = { clicks: !!res.clicks, keys: !!res.keys, scroll: !!res.scroll };
  if (!lead) return alertBox('Escolha qual conta vai ser a líder.');
  if (!fols.length) return alertBox('Marque pelo menos uma conta pra seguir a líder.');
  if (!o.clicks && !o.keys && !o.scroll) return alertBox('Deixe pelo menos uma opção ligada (cliques, teclado ou rolagem).');
  cfg.mirror = { leader: lead, followers: fols, opts: o };
  save();
  startMirror(lead, fols, o);
}

async function startMirror(leader, followers, opts) {
  try {
    await invoke('mirror_start', { leader, followers, opts });
  } catch (e) {
    return alertBox('Não deu pra ligar o espelho: ' + e);
  }
  const was = mirror.on;
  Object.assign(mirror, { on: true, leader, followers: [...followers], opts });
  applyMirrorUI();
  if (!was) toast(`Espelho ligado: ${acc(leader)?.name} → ${followers.length} conta(s)`);
}

function stopMirror(reason) {
  if (!mirror.on) return;
  invoke('mirror_stop').catch(() => {});
  mirror.on = false;
  applyMirrorUI();
  toast(reason ? `Espelho desligado: ${reason}` : 'Espelho desligado', reason ? 'info' : 'ok');
}

// conta desligada no meio do caminho: tira do espelho (ou desliga, se foi a líder)
setInterval(() => {
  if (!mirror.on) return;
  if (!acc(mirror.leader) || !R(mirror.leader).running) return stopMirror('a conta líder foi desligada');
  const still = mirror.followers.filter((id) => acc(id) && R(id).running);
  if (still.length === mirror.followers.length) return;
  if (!still.length) return stopMirror('nenhuma conta seguindo');
  startMirror(mirror.leader, still, mirror.opts);
}, 1000);

listen('mirror-stopped', (e) => {
  if (!mirror.on) return;
  mirror.on = false;
  applyMirrorUI();
  toast('Espelho desligado: ' + (e.payload || ''), 'info');
});

$('#btnMirror').onclick = () => openMirror();
applyMirrorUI();

'use strict';
// Jogos que deslogam ao recarregar: em alguns jogos, recarregar a página (ou reabrir a conta num
// processo novo) volta pra tela de login e o personagem fica offline. O IdleBox descobre isso
// sozinho (a conta caiu na tela de login logo depois de ele recarregar) e, a partir daí, não
// recarrega nem otimiza sozinho as contas desse jogo, a não ser que o login esteja salvo no cofre
// com "Entrar sozinho" ligado. Também avisa sempre que uma conta volta pra tela de login.

// recarregar sozinho essa conta pode deslogar o personagem?
function logsOut(a) {
  const g = game(a.gameId);
  return !!g?.logoutOnReload && !(a.autoLogin && vaultIds.has(a.id));
}

// o IdleBox vai recarregar/reabrir a conta sozinho: anota pra saber se foi isso que deslogou
function markAutoReload(id, why) {
  const r = R(id);
  r.autoAt = Date.now();
  r.autoWhy = why;
}

// a pessoa recarregou na mão: não avisa a queda de login logo em seguida
function markManualReload(id) {
  R(id).manualAt = Date.now();
}

// o IdleBox deixou de fazer algo sozinho por causa do login: avisa no máximo a cada 3 h por motivo
function skippedForLogin(id, what) {
  const r = R(id), a = acc(id), k = 'skip_' + what, now = Date.now();
  if (now - (r[k] || 0) < 3 * 3600000) return;
  r[k] = now;
  log(id, `não ${what} sozinho: ${game(a.gameId)?.name} desloga ao recarregar`, 'auto');
}

// chamado a cada checagem da conta (probe)
function onLoginState(id, res) {
  const r = R(id), a = acc(id), g = game(a.gameId), now = Date.now();
  const was = r.loginState;
  r.loginState = !!res.login_form;
  if (!res.login_form || was !== false) return; // só quando estava logada e caiu pro login
  const byAuto = r.autoAt && now - r.autoAt < 240000;
  const byHand = r.manualAt && now - r.manualAt < 240000;
  if (byAuto && g && !g.logoutOnReload) {
    g.logoutOnReload = true;
    save();
    log(id, `voltou pra tela de login logo depois de o IdleBox recarregar a conta (${r.autoWhy}). ${g.name} desloga ao recarregar: o IdleBox não vai mais recarregar nem otimizar sozinho as contas desse jogo`, 'err');
    toast(`${g.name} desloga ao recarregar: parei de recarregar e otimizar essas contas sozinho`, 'info');
    if (selectedId === id) renderDetails();
  } else if (!byHand) {
    log(id, 'voltou pra tela de login: o personagem ficou offline', 'err');
  }
  if (byHand || (a.autoLogin && vaultIds.has(id))) return; // entrou na mão, ou o cofre entra sozinho
  if (now - (r.loginAlert || 0) < 30 * 60000) return;
  r.loginAlert = now;
  toast(`${a.name}: voltou pra tela de login, o personagem ficou offline`, 'err');
  sendAlert(`🔑 ${a.name} voltou pra tela de login`, `${g?.name || ''} · o personagem ficou offline às ${hhmm()}`, id);
}

// ============================================================ placa de vídeo do navegador
// O navegador das contas é um só pro app todo. Quando o processo da placa de vídeo dele cai, ele
// volta sozinho, mas o app inteiro pisca branco (e às vezes o jogo fica sem desenho). Guarda
// quando e por quê, mostra em Configurações e sugere outro modo de vídeo se repetir.
const GPU_REASON = { 0: 'motivo desconhecido', 1: 'a placa demorou pra responder', 2: 'fechado', 3: 'falhou', 4: 'não conseguiu abrir', 5: 'faltou memória', 6: 'perfil apagado' };
const gpuFails = [];

function gpuHint() {
  const now = Date.now(), day = gpuFails.filter((f) => now - f.t < 86400000);
  const base = 'Vale quando o IdleBox reiniciar. ';
  if (!day.length) return base + 'Nenhum reinício da placa de vídeo desde que o app abriu.';
  const last = day[day.length - 1];
  return base + `A placa de vídeo do navegador reiniciou ${day.length} vez(es) desde que o app abriu (última às ${hhmm(new Date(last.t))}: ${GPU_REASON[last.reason] || 'motivo ' + last.reason}).`;
}

listen('process-failed', (e) => {
  const p = e.payload || {};
  if (p.kind !== 6) return; // só o processo da placa de vídeo
  const now = Date.now();
  gpuFails.push({ t: now, reason: p.reason, code: p.code });
  if (gpuFails.length > 200) gpuFails.shift();
  const hour = gpuFails.filter((f) => now - f.t < 3600000).length;
  const why = GPU_REASON[p.reason] || 'motivo ' + p.reason;
  console.warn('placa de vídeo do navegador reiniciou:', why, p.code);
  if (now - (window.__gpuToast || 0) < 10 * 60000) return;
  window.__gpuToast = now;
  const mode = cfg.settings.gpuMode || 'normal';
  const tip = hour >= 2 && mode === 'normal' ? ' Se repetir, teste o modo Estável em Configurações > Placa de vídeo.'
    : hour >= 2 && mode === 'estavel' ? ' Se repetir, teste o modo Alternativo em Configurações > Placa de vídeo.' : '';
  toast(`A placa de vídeo do navegador reiniciou (${why}): foi isso que piscou branco.${tip}`, 'info');
});

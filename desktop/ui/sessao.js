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

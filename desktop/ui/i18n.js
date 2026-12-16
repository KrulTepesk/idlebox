'use strict';
// Tradução da interface (inglês e espanhol). O app é escrito em português; aqui cada texto
// que aparece na tela é trocado pela versão do idioma escolhido, inclusive os que surgem depois.

const I18N_WORDS = [
  // [português, inglês, espanhol]
  ['navegador de idle', 'idle game browser', 'navegador de juegos idle'],
  ['Adicionar jogo', 'Add game', 'Agregar juego'],
  ['Nova conta', 'New account', 'Nueva cuenta'],
  ['Visual', 'Look', 'Apariencia'],
  ['Agendador', 'Scheduler', 'Programador'],
  ['Arranjos', 'Setups', 'Arreglos'],
  ['Novidades', "What's new", 'Novedades'],
  ['Configurações', 'Settings', 'Ajustes'],
  ['Modo econômico', 'Eco mode', 'Modo ahorro'],
  ['Bloquear anúncios', 'Block ads', 'Bloquear anuncios'],
  ['Silenciar tudo', 'Mute all', 'Silenciar todo'],
  ['Recolher barra', 'Collapse bar', 'Contraer barra'],
  ['Expandir barra', 'Expand bar', 'Expandir barra'],
  ['ligadas', 'on', 'encendidas'],
  ['memória', 'memory', 'memoria'],
  ['Resumo', 'Summary', 'Resumen'],
  ['Resumo do dia', "Today's summary", 'Resumen del día'],
  ['Automático', 'Automatic', 'Automático'],
  ['Todas as contas', 'All accounts', 'Todas las cuentas'],
  ['Recarregar', 'Reload', 'Recargar'],
  ['Som', 'Sound', 'Sonido'],
  ['Destacar', 'Pop out', 'Separar'],
  ['Recolher', 'Dock back', 'Volver'],
  ['Foco', 'Focus', 'Foco'],
  ['Consumo', 'Usage', 'Consumo'],
  ['últimos 3 min', 'last 3 min', 'últimos 3 min'],
  ['Memória', 'Memory', 'Memoria'],
  ['Otimizar', 'Optimize', 'Optimizar'],
  ['Otimizar agora', 'Optimize now', 'Optimizar ahora'],
  ['Reabre num processo novo e libera a memória acumulada', 'Reopens in a new process and frees the built-up memory', 'Reabre en un proceso nuevo y libera la memoria acumulada'],
  ['Otimizar sozinho', 'Auto-optimize', 'Optimizar solo'],
  ['Quando passar de', 'When it goes over', 'Cuando pase de'],
  ['Reiniciar a cada', 'Restart every', 'Reiniciar cada'],
  ['Dados do jogo', 'Game data', 'Datos del juego'],
  ['lidos da tela', 'read from the screen', 'leídos de la pantalla'],
  ['Acompanhar um número da tela', 'Track a number on screen', 'Seguir un número de la pantalla'],
  ['Escolha um número na tela do jogo (ouro, nível, XP…) e o IdleBox mostra quanto sobe por hora.', 'Pick a number on the game screen (gold, level, XP…) and IdleBox shows how much it goes up per hour.', 'Elige un número en la pantalla del juego (oro, nivel, XP…) y IdleBox muestra cuánto sube por hora.'],
  ['lendo…', 'reading…', 'leyendo…'],
  ['Parar de acompanhar', 'Stop tracking', 'Dejar de seguir'],
  ['Atalhos do jogo', 'Game shortcuts', 'Atajos del juego'],
  ['abre com o login desta conta', "opens with this account's login", 'abre con el login de esta cuenta'],
  ['Histórico', 'History', 'Historial'],
  ['Nada ainda. Otimizações e erros aparecem aqui.', 'Nothing yet. Optimizations and errors show up here.', 'Nada aún. Optimizaciones y errores aparecen aquí.'],
  ['Login salvo', 'Saved login', 'Login guardado'],
  ['criptografado pelo Windows', 'encrypted by Windows', 'cifrado por Windows'],
  ['opcional', 'optional', 'opcional'],
  ['Preencher agora', 'Fill in now', 'Rellenar ahora'],
  ['Trocar', 'Change', 'Cambiar'],
  ['Apagar login salvo', 'Delete saved login', 'Borrar login guardado'],
  ['Entrar sozinho se cair o login', 'Log in by itself if logged out', 'Entrar solo si se cae la sesión'],
  ['Salvar usuário e senha', 'Save username and password', 'Guardar usuario y contraseña'],
  ['Fica guardado só neste PC, criptografado pelo Windows. Serve pra preencher o login quando o jogo deslogar.', 'Stored only on this PC, encrypted by Windows. Used to fill in the login when the game logs you out.', 'Se guarda solo en esta PC, cifrado por Windows. Sirve para rellenar el login cuando el juego cierra la sesión.'],
  ['Conta', 'Account', 'Cuenta'],
  ['Janela flutuante (sempre por cima)', 'Floating window (always on top)', 'Ventana flotante (siempre encima)'],
  ['Voltar pra grade', 'Back to the grid', 'Volver a la cuadrícula'],
  ['Renomear', 'Rename', 'Renombrar'],
  ['Sair do login', 'Log out', 'Cerrar sesión'],
  ['Meu jogo não funciona', "My game doesn't work", 'Mi juego no funciona'],
  ['Apagar conta', 'Delete account', 'Borrar cuenta'],
  ['Desligar', 'Turn off', 'Apagar'],
  ['Ligar', 'Turn on', 'Encender'],
  ['Reiniciar', 'Restart', 'Reiniciar'],
  ['desligada', 'off', 'apagada'],
  ['sem internet', 'offline', 'sin internet'],
  ['recuperando', 'recovering', 'recuperando'],
  ['vigia desligado', 'watchdog off', 'vigía apagado'],
  ['rodando', 'running', 'funcionando'],
  ['janela separada', 'separate window', 'ventana separada'],
  ['abrindo', 'opening', 'abriendo'],
  ['Ver', 'View', 'Ver'],
  ['Selecione uma conta pra ver', 'Select an account to see', 'Selecciona una cuenta para ver'],
  ['consumo, otimização e histórico.', 'usage, optimization and history.', 'consumo, optimización e historial.'],
  ['Contas ligadas', 'Accounts on', 'Cuentas encendidas'],
  ['Farmando hoje', 'Farming today', 'Farmeando hoy'],
  ['todas as contas somadas', 'all accounts combined', 'todas las cuentas sumadas'],
  ['Memória agora', 'Memory now', 'Memoria ahora'],
  ['Otimizações hoje', 'Optimizations today', 'Optimizaciones hoy'],
  ['Quedas hoje', 'Drops today', 'Caídas hoy'],
  ['nenhuma', 'none', 'ninguna'],
  ['todas recuperadas', 'all recovered', 'todas recuperadas'],
  ['Hoje', 'Today', 'Hoy'],
  ['Otim.', 'Opt.', 'Optim.'],
  ['Quedas', 'Drops', 'Caídas'],
  ['Último evento', 'Last event', 'Último evento'],
  ['Nenhuma conta ainda.', 'No accounts yet.', 'Todavía no hay cuentas.'],
  ['Nenhuma conta ligada', 'No accounts on', 'Ninguna cuenta encendida'],
  ['Bem-vindo ao IdleBox', 'Welcome to IdleBox', 'Bienvenido a IdleBox'],
  ['Clique numa conta na barra da esquerda pra ligar.', 'Click an account on the left bar to turn it on.', 'Haz clic en una cuenta de la barra izquierda para encenderla.'],
  ['Adicione um jogo idle pra começar. Cada conta fica com o login separado.', 'Add an idle game to start. Each account keeps its own login.', 'Agrega un juego idle para empezar. Cada cuenta tiene su propio login.'],
  ['Cancelar', 'Cancel', 'Cancelar'],
  ['Salvar', 'Save', 'Guardar'],
  ['Confirmar', 'Confirm', 'Confirmar'],
  ['Fechar', 'Close', 'Cerrar'],
  ['Ops', 'Oops', 'Ups'],
  ['Aparência', 'Appearance', 'Apariencia'],
  ['Idioma', 'Language', 'Idioma'],
  ['Automático (do Windows)', 'Automatic (from Windows)', 'Automático (de Windows)'],
  ['Vale quando o IdleBox reiniciar', 'Takes effect when IdleBox restarts', 'Se aplica cuando IdleBox se reinicie'],
  ['Iniciar com o Windows', 'Start with Windows', 'Iniciar con Windows'],
  ['Abre minimizado na bandeja e religa as contas', 'Opens minimized in the tray and turns the accounts back on', 'Abre minimizado en la bandeja y vuelve a encender las cuentas'],
  ['Fechar no X manda pra bandeja', 'Closing with X sends it to the tray', 'Cerrar con la X lo manda a la bandeja'],
  ['As contas continuam rodando. Sair pelo ícone da bandeja.', 'Accounts keep running. Quit from the tray icon.', 'Las cuentas siguen funcionando. Salir desde el ícono de la bandeja.'],
  ['Vigia de queda', 'Drop watchdog', 'Vigía de caídas'],
  ['Recuperar contas travadas ou caídas', 'Recover frozen or dropped accounts', 'Recuperar cuentas congeladas o caídas'],
  ['Recarrega e, se precisar, reabre a conta sozinho', 'Reloads and, if needed, reopens the account by itself', 'Recarga y, si hace falta, reabre la cuenta solo'],
  ['Verificar a cada (segundos)', 'Check every (seconds)', 'Revisar cada (segundos)'],
  ['Textos que indicam queda (todos os jogos)', 'Texts that mean a drop (all games)', 'Textos que indican caída (todos los juegos)'],
  ['Alertas', 'Alerts', 'Alertas'],
  ['Notificação do Windows', 'Windows notification', 'Notificación de Windows'],
  ['Avisar a cada queda', 'Alert on every drop', 'Avisar en cada caída'],
  ['Desligado: só avisa quando a conta não volta sozinha', "Off: only alerts when the account doesn't come back by itself", 'Apagado: solo avisa cuando la cuenta no vuelve sola'],
  ['Webhook do Discord (opcional)', 'Discord webhook (optional)', 'Webhook de Discord (opcional)'],
  ['Telegram: token do bot (opcional)', 'Telegram: bot token (optional)', 'Telegram: token del bot (opcional)'],
  ['Telegram: seu chat id', 'Telegram: your chat id', 'Telegram: tu chat id'],
  ['Mandar print da conta junto', 'Attach a screenshot of the account', 'Enviar captura de la cuenta'],
  ['Vale pro Discord e pro Telegram (gatilhos e quedas que precisam de você)', 'For Discord and Telegram (triggers and drops that need you)', 'Para Discord y Telegram (disparadores y caídas que te necesitan)'],
  ['Enviar alerta de teste', 'Send test alert', 'Enviar alerta de prueba'],
  ['Atalhos e automação', 'Shortcuts and automation', 'Atajos y automatización'],
  ['Atalhos de teclado globais', 'Global keyboard shortcuts', 'Atajos de teclado globales'],
  ['Funcionam mesmo com outro programa na frente: Ctrl+Alt+1…9 mostra a conta, Ctrl+Alt+0 volta pra grade, Ctrl+Alt+H mostra/esconde o IdleBox', 'Work even with another program in front: Ctrl+Alt+1…9 shows the account, Ctrl+Alt+0 back to the grid, Ctrl+Alt+H shows/hides IdleBox', 'Funcionan aunque haya otro programa delante: Ctrl+Alt+1…9 muestra la cuenta, Ctrl+Alt+0 vuelve a la cuadrícula, Ctrl+Alt+H muestra/oculta IdleBox'],
  ['Backup e ajuda', 'Backup and help', 'Copia y ayuda'],
  ['Exportar configurações', 'Export settings', 'Exportar ajustes'],
  ['Importar configurações', 'Import settings', 'Importar ajustes'],
  ['Procurar atualização', 'Check for updates', 'Buscar actualización'],
  ['Ver novidades de cada versão', "See what's new in each version", 'Ver novedades de cada versión'],
  ['Visual do IdleBox', 'IdleBox look', 'Apariencia de IdleBox'],
  ['Usar este', 'Use this one', 'Usar este'],
  ['padrão', 'default', 'predeterminado'],
  ['Nova regra', 'New rule', 'Nueva regla'],
  ['Hora', 'Time', 'Hora'],
  ['Fazer', 'Do', 'Hacer'],
  ['Em', 'On', 'En'],
  ['Adicionar regra', 'Add rule', 'Agregar regla'],
  ['Nenhuma regra ainda.', 'No rules yet.', 'Todavía no hay reglas.'],
  ['Liga, desliga ou reinicia contas sozinho nos horários marcados (com o IdleBox aberto, mesmo na bandeja).', 'Turns accounts on, off or restarts them at set times (with IdleBox open, even in the tray).', 'Enciende, apaga o reinicia cuentas solo en los horarios marcados (con IdleBox abierto, incluso en la bandeja).'],
  ['Dom', 'Sun', 'Dom'], ['Seg', 'Mon', 'Lun'], ['Ter', 'Tue', 'Mar'], ['Qua', 'Wed', 'Mié'], ['Qui', 'Thu', 'Jue'], ['Sex', 'Fri', 'Vie'], ['Sáb', 'Sat', 'Sáb'],
  ['Salvar arranjo', 'Save setup', 'Guardar arreglo'],
  ['Nome', 'Name', 'Nombre'],
  ['Usar', 'Use', 'Usar'],
  ['Nenhum arranjo salvo.', 'No saved setups.', 'No hay arreglos guardados.'],
  ['Um arranjo guarda quais contas ficam ligadas e o jeito da grade. Trocar de arranjo liga e desliga as contas sozinho.', 'A setup stores which accounts are on and the grid layout. Switching setups turns accounts on and off by itself.', 'Un arreglo guarda qué cuentas quedan encendidas y la forma de la cuadrícula. Cambiar de arreglo enciende y apaga las cuentas solo.'],
  ['Editar jogo', 'Edit game', 'Editar juego'],
  ['Apagar jogo', 'Delete game', 'Borrar juego'],
  ['Endereço inicial', 'Start address', 'Dirección inicial'],
  ['Atalhos (wiki, mercado, live...)', 'Shortcuts (wiki, market, stream...)', 'Atajos (wiki, mercado, directo...)'],
  ['Textos que mostram que caiu (opcional)', 'Texts that show it dropped (optional)', 'Textos que muestran que se cayó (opcional)'],
  ['Gatilhos de alerta (opcional)', 'Alert triggers (optional)', 'Disparadores de alerta (opcional)'],
  ['Escolher na tela', 'Pick on screen', 'Elegir en pantalla'],
  ['Abrir no GitHub', 'Open on GitHub', 'Abrir en GitHub'],
  ['Jogo', 'Game', 'Juego'],
  ['O que acontece?', 'What happens?', '¿Qué pasa?'],
  ['Mandar o histórico recente da conta', "Send the account's recent history", 'Enviar el historial reciente de la cuenta'],
  ['Incluir webhook do Discord e token do Telegram', 'Include Discord webhook and Telegram token', 'Incluir webhook de Discord y token de Telegram'],
  ['Escolher onde salvar', 'Choose where to save', 'Elegir dónde guardar'],
  ['Configurações salvas', 'Settings saved', 'Ajustes guardados'],
  ['Usuário ou e-mail', 'Username or e-mail', 'Usuario o e-mail'],
  ['Senha', 'Password', 'Contraseña'],
  ['Login salvo no cofre', 'Login saved in the vault', 'Login guardado en la bóveda'],
  ['Login preenchido', 'Login filled in', 'Login rellenado'],
  ['Cancelado', 'Cancelled', 'Cancelado'],
  ['Página aberta no navegador', 'Page opened in the browser', 'Página abierta en el navegador'],
  ['Clique no número dentro da conta. Esc cancela.', 'Click the number inside the account. Esc cancels.', 'Haz clic en el número dentro de la cuenta. Esc cancela.'],
  ['Atualização pronta', 'Update ready', 'Actualización lista'],
  ['Atualizar agora', 'Update now', 'Actualizar ahora'],
];

const I18N_RULES = {
  en: [
    [/^ligada há (.+)$/, 'on for $1'], [/^hoje (.+)$/, 'today $1'], [/^desde (.+)$/, 'since $1'],
    [/^(\d+) de (\d+) ligadas$/, '$1 of $2 on'], [/^(\d+)% do limite$/, '$1% of the limit'], [/^limite (.+)$/, 'limit $1'],
    [/^(\d+) eventos$/, '$1 events'], [/^Visual: (.+) \(trocar\)$/, 'Look: $1 (change)'], [/^Agendador \((\d+) regra\(s\)\)$/, 'Scheduler ($1 rule(s))'],
    [/^Arranjos salvos \((\d+)\)$/, 'Saved setups ($1)'], [/^Versão (.+)$/, 'Version $1'], [/^em janela separada · ligada há (.+)$/, 'in a separate window · on for $1'],
    [/^Login de (.+)$/, 'Login for $1'], [/^Visual: (.+)$/, 'Look: $1'], [/^Arranjo: (.+)$/, 'Setup: $1'],
  ],
  es: [
    [/^ligada há (.+)$/, 'encendida hace $1'], [/^hoje (.+)$/, 'hoy $1'], [/^desde (.+)$/, 'desde $1'],
    [/^(\d+) de (\d+) ligadas$/, '$1 de $2 encendidas'], [/^(\d+)% do limite$/, '$1% del límite'], [/^limite (.+)$/, 'límite $1'],
    [/^(\d+) eventos$/, '$1 eventos'], [/^Visual: (.+) \(trocar\)$/, 'Apariencia: $1 (cambiar)'], [/^Agendador \((\d+) regra\(s\)\)$/, 'Programador ($1 regla(s))'],
    [/^Arranjos salvos \((\d+)\)$/, 'Arreglos guardados ($1)'], [/^Versão (.+)$/, 'Versión $1'], [/^em janela separada · ligada há (.+)$/, 'en ventana separada · encendida hace $1'],
    [/^Login de (.+)$/, 'Login de $1'], [/^Visual: (.+)$/, 'Apariencia: $1'], [/^Arranjo: (.+)$/, 'Arreglo: $1'],
  ],
};

let LANG = 'pt';
const I18N_MAP = { en: new Map(), es: new Map() };
for (const [pt, en, es] of I18N_WORDS) { I18N_MAP.en.set(pt, en); I18N_MAP.es.set(pt, es); }

function trText(s) {
  if (LANG === 'pt' || !s) return s;
  const t = s.trim();
  if (!t) return s;
  let out = I18N_MAP[LANG].get(t);
  if (out == null) for (const [re, rep] of I18N_RULES[LANG]) if (re.test(t)) { out = t.replace(re, rep); break; }
  return out == null ? s : s.replace(t, out);
}
function trTree(root) {
  if (LANG === 'pt' || !root) return;
  if (root.nodeType === 3) {
    if (root.parentElement?.closest('.pname, .gh .name, .acc .name, .d-head h2, .who b, textarea')) return;
    const n = trText(root.nodeValue); if (n !== root.nodeValue) root.nodeValue = n; return; }
  if (root.nodeType !== 1 || root.closest?.('.pname, .gh .name, .acc .name, .d-head h2, .who b, textarea')) return;
  for (const attr of ['title', 'placeholder']) {
    const v = root.getAttribute?.(attr);
    if (v) { const n = trText(v); if (n !== v) root.setAttribute(attr, n); }
  }
  for (const c of root.childNodes) trTree(c);
}

function setLang(pref) {
  const nav = (navigator.language || 'pt').toLowerCase();
  LANG = pref && pref !== 'auto' ? pref : nav.startsWith('pt') ? 'pt' : nav.startsWith('es') ? 'es' : 'en';
  if (LANG === 'pt') return;
  document.documentElement.lang = LANG;
  trTree(document.body);
  new MutationObserver((muts) => {
    for (const m of muts) {
      if (m.type === 'characterData') trTree(m.target);
      else m.addedNodes.forEach(trTree);
    }
  }).observe(document.body, { childList: true, subtree: true, characterData: true });
}

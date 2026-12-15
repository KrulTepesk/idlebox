# IdleBox (Windows)

Navegador só pra jogo idle, feito em **Rust + Tauri 2**. Abre várias contas lado a lado,
cada uma com login separado, e otimiza a memória sozinho.

## O que ele faz
- **Várias contas do mesmo jogo**: cada conta tem perfil próprio (cookies/login separados).
- **Grade automática** (ou 1/2/3/4 colunas), **Foco** numa conta só (Ctrl+1..9, Esc sai).
- **Memória e CPU por conta**, com gráfico, mais o total do app.
- **Otimizar**: fecha a conta e reabre num processo novo, o que libera a memória acumulada.
  - **Otimizar sozinho**: liga por conta e define o limite em MB.
  - O histórico mostra quando otimizou e quanto a conta estava usando.
- **Destacar**: joga a conta numa janela separada. Fechando a janela, ela volta pra grade.
- **Som** por conta, ou **Silenciar tudo**.
- **Zoom** por conta (botões − / + ou Ctrl+roda do mouse), salvo automaticamente.
- **Bloqueio de anúncios/rastreadores**: vale quando o IdleBox reiniciar.
- O jogo **não desacelera** em segundo plano, nem minimizado.
- Lembra a última página de cada conta e religa as contas que estavam abertas.
- **F5** recarrega e **F12** abre o DevTools do jogo clicado.

## Atualização automática
- Procura versão nova no GitHub a cada 1 hora (e em *Configurações > Procurar atualização*).
  Quando tem, aparece um botão verde no topo. Um clique baixa, confere o SHA-256, troca o .exe e reabre.

## Recursos
- **Vigia de queda**: a cada 30 s confere se cada conta responde e se apareceu algum texto
  de queda na tela (configurável por jogo). Se travou ou caiu, recarrega. Se não voltar,
  reabre num processo novo, esperando mais a cada tentativa. Sem internet, ele só espera.
- **Alertas**: notificação do Windows, webhook do Discord e bot do Telegram. Por padrão
  só avisa quando a conta não volta sozinha (dá pra pedir aviso a cada queda).
- **Bandeja**: fechar no X manda pra bandeja e as contas continuam rodando.
  Menu da bandeja: abrir, silenciar tudo, sair.
- **Iniciar com o Windows**: abre minimizado na bandeja e religa as contas.
- **Resumo do dia**: tempo farmando, memória, otimizações e quedas de cada conta.
- **Atalhos por jogo** (wiki, mercado, live...): abrem numa janela com o login da conta.
  Configure no ⋮ do jogo.

## Pré-requisitos (Windows, só na primeira vez)
1. **Rust**: https://rustup.rs (aceite o padrão, toolchain `msvc`).
2. **Visual Studio Build Tools** com a carga “Desenvolvimento para desktop com C++”.
   O instalador do rustup oferece instalar isso.
3. **WebView2**: já vem no Windows 11.
4. **Tauri CLI**: `cargo install tauri-cli --version "^2" --locked`

## Rodar
- `RODAR.bat` (ou `cd src-tauri` e depois `cargo tauri dev`)

## Gerar o instalador (.exe)
- `GERAR_EXE.bat` (ou `cd src-tauri` e depois `cargo tauri build`)
- O resultado sai em `src-tauri/target/release/` (`idlebox.exe`) e o instalador
  em `src-tauri/target/release/bundle/nsis/`.

## Onde ficam os dados
- Configuração: `%APPDATA%\com.krul.idlebox\config.json`
- Navegador e perfis (login) das contas: `%LOCALAPPDATA%\com.krul.idlebox\EBWebView`

## Estrutura
- `src-tauri/src/main.rs`: backend em Rust (webviews, layout, métricas, otimizar, destacar, mute).
- `ui/`: interface (HTML/CSS/JS puro, sem npm).

## Como funciona por dentro
- A janela principal tem um webview de interface (`ui`) e um webview nativo do WebView2
  por conta (`acc-<id>`). A interface calcula a posição de cada célula da grade e o Rust
  posiciona o webview do jogo exatamente em cima dela.
- Todas as contas dividem um único navegador WebView2 (um grupo só no Gerenciador de Tarefas),
  e cada conta tem um perfil próprio (cookies/login separados). O WebView2 informa qual processo
  mostra cada conta, e a memória/CPU vem desses processos (crate `sysinfo`).
- Os jogos são sites externos e **não** têm acesso aos comandos do Rust. Só a interface local tem.

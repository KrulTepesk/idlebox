# Krul Idle — Android

Versão Android do Krul Idle (a de PC é em Rust/Tauri). Abre várias contas de jogos idle,
cada uma com o **login separado**, e mantém tudo rodando com a tela desligada.

> Por que não Tauri no Android? No Android o Tauri só tem um webview por tela e não separa
> os logins. Então esta versão é nativa (Kotlin) e usa os **perfis do WebView**
> (androidx.webkit), que dão cookies e armazenamento próprios pra cada conta.

## O que tem
- **Abas ou grade**: uma conta em tela cheia com as abas em cima, ou todas lado a lado.
  Toque na aba pra ligar ou trocar de conta. Segure o dedo nela pra ver as opções.
- **Login separado por conta** (precisa do Android System WebView 123 ou mais novo).
- **Roda em segundo plano**: notificação fixa "N contas rodando". O botão voltar não fecha
  o app, só manda ele pro segundo plano.
- **Versão de computador** por jogo (a maioria dos idle só funciona assim). Dá pra dar zoom com pinça.
- **Vigia de queda**: confere se cada conta responde e se apareceu texto de queda na tela.
  Se travou ou caiu, recarrega. Se não voltar, reabre. Sem internet, ele só espera.
- **Alertas**: notificação no celular, webhook do Discord e bot do Telegram.
- **Otimizar**: reabre a conta do zero. É automático quando a memória livre do celular fica baixa,
  quando o Android avisa que está sem memória, ou a cada X horas (por conta).
- **Resumo do dia**: tempo farmando, otimizações e quedas de cada conta.
- **Atalhos por jogo** (wiki, mercado, live) que abrem com o login da conta.
- **Atualização automática**: procura versão nova no GitHub a cada 1 hora; instala com um toque
  (o Android pede pra confirmar).
- **Silenciar** por conta ou tudo, **bloqueio de anúncios** e **modo econômico**.

## Gerar o APK

### Jeito 1: Android Studio (mais fácil)
1. Instale o Android Studio: https://developer.android.com/studio
2. **File → Open** e escolha esta pasta. Espere o Gradle sincronizar.
3. **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
4. O APK sai em `app/build/outputs/apk/debug/app-debug.apk`. Mande pro celular e instale
   (permita "instalar apps desconhecidos").

Ou ligue o celular no PC com a depuração USB ativa e aperte ▶ **Run**.

### Jeito 2: GitHub
As versões oficiais são compiladas sozinhas pelo GitHub Actions quando sai uma tag nova
(veja o README da raiz). O APK fica na página de Releases.

### Jeito 3: linha de comando
Com o JDK 17 e o Android SDK instalados: `gradlew assembleRelease` (Windows) ou `./gradlew assembleRelease`.

## Dicas pra não matar as contas
- Em **Configurações → Liberar da otimização de bateria**: libere o app.
- Em celulares Xiaomi, Samsung e Motorola, também deixe o app sem restrição de bateria
  nas configurações do sistema.
- "Manter o processador acordado" ajuda com a tela desligada, mas gasta mais bateria.

## Limitações do Android
- Conta escondida (em outra aba ou com a tela desligada) pode ter os timers do jogo
  desacelerados pelo navegador do Android, e isso não dá pra desligar no WebView. Jogos idle
  que calculam o progresso pelo relógio (a maioria) não perdem nada. Pra jogos que dependem de
  ficar "na tela", use a **grade**, com todas as contas visíveis.
- Login com Google não funciona dentro de app (o Google bloqueia). Nos jogos com
  "versão de computador" ligada costuma funcionar. Se não funcionar, use login por e-mail ou Discord.
- O Android não informa a memória de cada conta separada (o navegador do sistema é
  compartilhado). O app mostra a memória dele e a memória livre do celular.
- O WebView não tem botão de mudo. O silenciar funciona injetando um script que corta o áudio
  da página, e cobre quase todos os jogos.

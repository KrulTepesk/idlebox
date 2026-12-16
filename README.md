# IdleBox

Navegador só pra **jogos idle**: várias contas lado a lado, cada uma com o **login separado**,
rodando mesmo com o app minimizado. Para **Windows** e **Android**.

- **[Instalador para Windows (IdleBox-Instalador.exe)](https://github.com/KrulTepesk/idlebox/releases/latest/download/IdleBox-Instalador.exe)**:
  escolha a pasta, cria atalhos no menu Iniciar e na área de trabalho.
- **[Windows sem instalação (IdleBox.exe)](https://github.com/KrulTepesk/idlebox/releases/latest/download/IdleBox.exe)**:
  é só abrir. Deixe numa pasta fixa (ex.: Documentos\IdleBox).
- Se aparecer "O Windows protegeu o computador": *Mais informações* > *Executar assim mesmo*.
- **[Baixar para Android (IdleBox.apk)](https://github.com/KrulTepesk/idlebox/releases/latest/download/IdleBox.apk)**:
  abra o arquivo no celular e permita "instalar apps desconhecidos".

## O que faz
- Várias contas do mesmo jogo, cada uma com cookies e login próprios. Em grade, em abas ou em foco.
- **Vigia de queda**: percebe conta travada ou caída e recupera sozinho. Avisa no Windows/celular, Discord ou Telegram.
- **Otimizar**: reabre a conta do zero pra liberar memória (na hora, automático por limite ou a cada X horas).
- **Resumo do dia**: tempo farmando, memória, otimizações e quedas por conta.
- Bandeja do Windows, iniciar com o Windows, modo econômico, bloqueio de anúncios, silenciar.
- **Se atualiza sozinho**: procura versão nova a cada 1 hora (ou em *Configurações > Procurar atualização*)
  e instala com um clique.

Não joga por você: sem bot, macro ou cliques automáticos. Logins e dados ficam só no seu aparelho.

---

## Para o desenvolvedor

```
desktop/   app do Windows (Rust + Tauri 2)        → desktop/README.md
android/   app do Android (Kotlin, WebView)       → android/README.md
versao.json    versão mais nova (os apps leem daqui) — atualizado sozinho pelo GitHub
changelog/      novidades de cada versão (aparece no app e na página da versão)
```

### Publicar uma versão nova
1. Adicione a versão nova no começo do `changelog/changelog.json`.
2. Na aba **Actions** > **Publicar versão** > **Run workflow**, digite a versão (ex.: `0.4.1`).
   (Ou crie e envie uma tag: `git tag v0.4.1 && git push origin v0.4.1`.)
3. O GitHub Actions compila o `.exe` e o `.apk`, cria a Release e atualiza o `versao.json`.
   Em até 1 hora os apps de todo mundo avisam que tem versão nova.

### Secrets necessários (Settings > Secrets and variables > Actions)
- `ANDROID_KEYSTORE_B64`: a chave de assinatura do Android em base64.
- `ANDROID_KEYSTORE_PASS`: a senha da chave.

⚠️ **Guarde a chave (`idlebox.jks`) e a senha com cuidado.** Toda versão do Android precisa
da mesma chave. Se perder, quem já instalou vai ter que desinstalar e instalar de novo.

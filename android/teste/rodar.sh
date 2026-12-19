#!/usr/bin/env bash
# Teste do IdleBox no emulador: instala o APK de teste, monta contas de exemplo, passa por todas as telas
# tirando prints e confere no logcat se os recursos funcionaram de verdade.
set -u
PKG=com.krul.idlebox
ACT=$PKG/.MainActivity
APK=android/app/build/outputs/apk/debug/app-debug.apk
OUT=prints
mkdir -p "$OUT"
FALHAS=0

adb install -r -g "$APK" || exit 1
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell cmd appops set $PKG PICTURE_IN_PICTURE allow 2>/dev/null || true
adb logcat -c

abrir() { adb shell am start -W -n $ACT "$@" > /dev/null; }
shot() { sleep "${2:-3}"; adb exec-out screencap -p > "$OUT/$1.png"; echo "print $1"; }
voltar() { adb shell input keyevent KEYCODE_BACK; sleep 1; }
tem() { adb logcat -d -s IdleBoxTest:I | grep -q "$1"; }
confere() { if tem "$1"; then echo "OK    $2"; else echo "FALHOU $2"; FALHAS=$((FALHAS+1)); fi; }

# 1) primeira abertura: contas de exemplo (página de teste + Kittens + Cookie Clicker)
adb shell am start -S -W -n $ACT --ez demo true > /dev/null
shot 01-neon-abas 40

# 2) dados do jogo lidos da tela e gatilho de alerta
abrir --es abrir dados --el espera 300
shot 02-dados-do-jogo 3; voltar

# 2b) login do Google: a página tem que enxergar um Chrome comum
UA=$(adb logcat -d -s IdleBoxTest:I | grep " ua " | head -1)
echo "$UA"
if [ -n "$UA" ] && ! echo "$UA" | grep -q "; wv" && ! echo "$UA" | grep -q "Android WebView"; then echo "OK    navegador parece Chrome (login do Google)"; else echo "FALHOU navegador parece Chrome (login do Google)"; FALHAS=$((FALHAS+1)); fi

# 3) grade e os 9 visuais
abrir --es view grid
shot 03-neon-grade 5
n=10
for t in comando claro taverna terminal dock cyber pixel bento; do
  abrir --es tema "$t" --es view grid
  shot "$n-tema-$t" 4
  n=$((n+1))
done
abrir --es tema neon --es view tabs
sleep 3

# 4) telas e diálogos
abrir --es abrir temas --el espera 300;    shot 20-escolher-visual 3; voltar
abrir --es abrir config --el espera 300;   shot 21-configuracoes 3; voltar
abrir --es abrir agenda --el espera 300;   shot 22-agendador 3; voltar
abrir --es abrir arranjos --el espera 300; shot 23-arranjos 3; voltar
abrir --es abrir menu --el espera 300;     shot 24-menu-da-conta 3; voltar
abrir --es abrir editar --el espera 300;   shot 25-editar-jogo 3; voltar
abrir --es abrir resumo --el espera 300;   shot 26-resumo 3; voltar

# 5) cofre: guarda usuário/senha e preenche na página de teste
abrir --es abrir cofre --el espera 300
shot 27-cofre-preencheu 4

# 6) escolher um número na tela tocando nele
abrir --es abrir escolher --el espera 300
sleep 3
adb shell uiautomator dump /sdcard/tela.xml > /dev/null 2>&1
adb pull /sdcard/tela.xml "$OUT/tela.xml" > /dev/null 2>&1
XY=$(python3 - "$OUT/tela.xml" <<'PY'
import re,sys
try:
    s=open(sys.argv[1],encoding='utf-8').read()
except Exception:
    print(""); sys.exit()
for m in re.finditer(r'<node [^>]*>',s):
    n=m.group(0)
    t=re.search(r'text="([^"]*)"',n); d=re.search(r'content-desc="([^"]*)"',n)
    v=(t.group(1) if t else '')+(d.group(1) if d else '')
    b=re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n)
    if v.startswith('XP ') and b:
        x1,y1,x2,y2=map(int,b.groups()); print((x1+x2)//2,(y1+y2)//2); break
PY
)
if [ -z "$XY" ]; then
  # sem árvore de acessibilidade: calcula pela tela (o bloco do XP fica no meio da página de teste)
  read W H < <(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | tr 'x' ' ')
  XY="$((W/2)) $((H*42/100))"
fi
echo "tocando em $XY"
adb shell input tap $XY
shot 28-escolheu-numero 4

# 7) janela flutuante (picture-in-picture)
abrir --es abrir flutuante --el espera 300
shot 29-janela-flutuante 4
abrir
sleep 3

# 8) em inglês
abrir --es lang en --es view tabs
shot 30-ingles 4
abrir --es lang en --es abrir config --el espera 300
shot 31-ingles-config 3; voltar
abrir --es lang pt
sleep 2
abrir --es tema claro --es abrir config --el espera 800
shot 32-claro-config 4; voltar
abrir --es tema neon
sleep 2

# 8b) tela cheia
adb shell settings put secure immersive_mode_confirmations confirmed
abrir --es view tabs
sleep 2
abrir --es abrir tela-cheia --el espera 500
shot 50-tela-cheia 4
voltar
shot 51-saiu-da-tela-cheia 3

# 8c) o Android fecha a tela do app mas o app continua vivo: o jogo não pode recarregar
abrir --es abrir marca --el espera 300
sleep 4
adb shell settings put global always_finish_activities 1
adb shell input keyevent KEYCODE_HOME
sleep 10
adb shell settings put global always_finish_activities 0
abrir --es abrir marca --el espera 4000
sleep 8
shot 52-voltou-sem-recarregar 2
M=$(adb logcat -d -s IdleBoxTest:I | grep " marca " | sed 's/.* marca //' | sort -u)
echo "marcas: $M"
confere "tela fechada, 1 conta" "Android fechou a tela e a conta ficou guardada rodando"
confere "conta cteste voltou sem recarregar" "conta voltou pra tela sem recarregar"
if [ "$(echo "$M" | grep -c .)" = "1" ] && [ -n "$M" ] && [ "$M" != "null" ]; then echo "OK    jogo continuou rodando sem recarregar"; else echo "FALHOU jogo continuou rodando sem recarregar"; FALHAS=$((FALHAS+1)); fi

echo "---- checagens"
adb logcat -d -s IdleBoxTest:I > "$OUT/logcat-idlebox.txt"
confere "campo Ouro=" "dado do jogo (Ouro) lido da tela"
confere "gatilho inventário cheio" "gatilho de alerta disparou"
confere "cofre ok" "cofre preencheu o login"
confere "escolhido XP" "escolher número tocando na tela"
adb logcat -d -b crash > "$OUT/crash.txt"
if grep -q "$PKG" "$OUT/crash.txt"; then echo "FALHOU o app travou (veja crash.txt)"; FALHAS=$((FALHAS+1)); else echo "OK    nenhum travamento"; fi
echo "falhas: $FALHAS"
exit $FALHAS

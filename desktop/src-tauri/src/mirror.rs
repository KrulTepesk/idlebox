//! Modo espelho: o que a pessoa faz na conta "líder" (cliques, arrastar, rolagem, teclado) é repetido
//! nas contas marcadas. A líder guarda os eventos numa fila (JS) e o Rust lê a fila a cada ~40 ms e
//! reproduz nas outras com o protocolo do DevTools do WebView2, que gera entrada "de verdade"
//! (o jogo não consegue diferenciar de um clique normal). Senha digitada na líder nunca é repetida.

use std::{
    collections::HashMap,
    sync::atomic::{AtomicU64, Ordering},
    time::{Duration, Instant},
};

use serde::Deserialize;
use serde_json::{json, Value};
use tauri::{AppHandle, Emitter, Manager};

use crate::extras::eval_get;

/// Cada início ganha um número; o laço antigo para quando o número muda.
static GEN: AtomicU64 = AtomicU64::new(0);

#[derive(Deserialize, Clone, Copy)]
pub struct MirrorOpts {
    clicks: bool,
    keys: bool,
    scroll: bool,
}

/// Instala a captura na líder (só uma vez por página) e devolve a fila desde a última leitura.
const POLL_JS: &str = r#"(function(){var w=window;if(!w.__ibxM){w.__ibxM={q:[],down:false,btn:0};var M=w.__ibxM;
var mods=function(e){return (e.altKey?1:0)|(e.ctrlKey?2:0)|(e.metaKey?4:0)|(e.shiftKey?8:0)};
var add=function(o){if(M.q.length<600)M.q.push(o)};
var pw=function(e){var t=e.target;return !!(t&&t.tagName==='INPUT'&&String(t.type).toLowerCase()==='password')};
var L={
mousedown:function(e){M.down=true;M.btn=e.button;add({t:'d',x:e.clientX,y:e.clientY,b:e.button,c:e.detail||1,m:mods(e)})},
mouseup:function(e){M.down=false;add({t:'u',x:e.clientX,y:e.clientY,b:e.button,c:e.detail||1,m:mods(e)})},
mousemove:function(e){if(!M.down)return;var n=Date.now();if(n-(M.lm||0)<25)return;M.lm=n;add({t:'m',x:e.clientX,y:e.clientY,b:M.btn,m:mods(e)})},
wheel:function(e){add({t:'w',x:e.clientX,y:e.clientY,dx:e.deltaX,dy:e.deltaY,m:mods(e)})},
keydown:function(e){if(pw(e))return;add({t:'kd',k:e.key,c:e.code,v:e.keyCode,m:mods(e)})},
keyup:function(e){if(pw(e))return;add({t:'ku',k:e.key,c:e.code,v:e.keyCode,m:mods(e)})}};
for(var k in L)w.addEventListener(k,L[k],{capture:true,passive:true});
w.__ibxMirrorOff=function(){for(var k in L)w.removeEventListener(k,L[k],{capture:true});delete w.__ibxM;};}
return JSON.stringify({w:innerWidth,h:innerHeight,e:w.__ibxM.q.splice(0)});})()"#;

const SIZE_JS: &str = "JSON.stringify([innerWidth,innerHeight])";
const OFF_JS: &str = "(function(){window.__ibxMirrorOff&&window.__ibxMirrorOff();return ''})()";

fn exists(app: &AppHandle, id: &str) -> bool {
    app.get_webview(&format!("acc-{id}")).is_some() || app.get_webview_window(&format!("win-{id}")).is_some()
}

/// Transforma um evento da líder em chamadas do DevTools (método, parâmetros), já na escala da conta.
fn to_cdp(ev: &Value, sx: f64, sy: f64, o: MirrorOpts) -> Vec<(&'static str, String)> {
    let t = ev["t"].as_str().unwrap_or("");
    let x = ev["x"].as_f64().unwrap_or(0.0) * sx;
    let y = ev["y"].as_f64().unwrap_or(0.0) * sy;
    let m = ev["m"].as_i64().unwrap_or(0);
    let (button, buttons) = match ev["b"].as_i64().unwrap_or(0) {
        1 => ("middle", 4),
        2 => ("right", 2),
        _ => ("left", 1),
    };
    let mouse = |kind: &str, pressed: bool| {
        json!({ "type": kind, "x": x, "y": y, "button": button, "buttons": if pressed { buttons } else { 0 },
                "clickCount": ev["c"].as_i64().unwrap_or(1), "modifiers": m })
        .to_string()
    };
    match t {
        "d" if o.clicks => vec![
            ("Input.dispatchMouseEvent", json!({ "type": "mouseMoved", "x": x, "y": y, "modifiers": m }).to_string()),
            ("Input.dispatchMouseEvent", mouse("mousePressed", true)),
        ],
        "u" if o.clicks => vec![("Input.dispatchMouseEvent", mouse("mouseReleased", false))],
        "m" if o.clicks => vec![("Input.dispatchMouseEvent", mouse("mouseMoved", true))],
        "w" if o.scroll => vec![(
            "Input.dispatchMouseEvent",
            json!({ "type": "mouseWheel", "x": x, "y": y, "deltaX": ev["dx"].as_f64().unwrap_or(0.0),
                    "deltaY": ev["dy"].as_f64().unwrap_or(0.0), "modifiers": m })
            .to_string(),
        )],
        "kd" | "ku" if o.keys => {
            let key = ev["k"].as_str().unwrap_or("");
            let code = ev["c"].as_str().unwrap_or("");
            let vk = ev["v"].as_i64().unwrap_or(0);
            let mut p = json!({ "key": key, "code": code, "windowsVirtualKeyCode": vk, "nativeVirtualKeyCode": vk, "modifiers": m });
            if t == "ku" {
                p["type"] = json!("keyUp");
            } else if key.chars().count() == 1 && m & (1 | 2 | 4) == 0 {
                // tecla que escreve: manda o texto junto
                p["type"] = json!("keyDown");
                p["text"] = json!(key);
                p["unmodifiedText"] = json!(key);
            } else {
                p["type"] = json!("rawKeyDown");
            }
            vec![("Input.dispatchKeyEvent", p.to_string())]
        }
        _ => vec![],
    }
}

/// Manda uma leva de chamadas do DevTools pra conta (na ordem).
fn send(app: &AppHandle, id: &str, calls: Vec<(&'static str, String)>) {
    if calls.is_empty() {
        return;
    }
    #[cfg(windows)]
    {
        let _ = crate::extras::with_account_webview(app, id, move |pw| unsafe { send_platform(pw, calls) });
    }
    #[cfg(not(windows))]
    {
        let _ = (app, id, calls);
    }
}

#[cfg(windows)]
unsafe fn send_platform(pw: tauri::webview::PlatformWebview, calls: Vec<(&'static str, String)>) {
    use webview2_com::CallDevToolsProtocolMethodCompletedHandler;
    use windows::core::HSTRING;
    unsafe {
        let Ok(core) = pw.controller().CoreWebView2() else { return };
        for (method, params) in calls {
            let handler = CallDevToolsProtocolMethodCompletedHandler::create(Box::new(|_res: windows::core::Result<()>, _json: String| Ok(())));
            let _ = core.CallDevToolsProtocolMethod(&HSTRING::from(method), &HSTRING::from(params), &handler);
        }
    }
}

/// Liga o espelho (ou troca as contas, se já estava ligado).
#[tauri::command]
pub async fn mirror_start(app: AppHandle, leader: String, followers: Vec<String>, opts: MirrorOpts) -> Result<(), String> {
    crate::check_id(&leader)?;
    let followers: Vec<String> = followers.into_iter().filter(|f| *f != leader && crate::check_id(f).is_ok()).collect();
    if followers.is_empty() {
        return Err("escolha pelo menos uma conta pra seguir a líder".into());
    }
    if !exists(&app, &leader) {
        return Err("a conta líder não está aberta".into());
    }
    let gen = GEN.fetch_add(1, Ordering::SeqCst) + 1;
    tauri::async_runtime::spawn(async move {
        let mut sizes: HashMap<String, (f64, f64, Instant)> = HashMap::new();
        let mut misses = 0;
        loop {
            if GEN.load(Ordering::SeqCst) != gen {
                break;
            }
            crate::sleep_ms(40).await;
            if !exists(&app, &leader) {
                misses += 1;
                if misses > 25 {
                    // líder fechada há ~1 s (não é só recarregando): desliga
                    let _ = app.emit("mirror-stopped", "a conta líder foi fechada");
                    break;
                }
                continue;
            }
            misses = 0;
            let Some(raw) = eval_get(&app, &leader, POLL_JS.to_string(), 1500).await else { continue };
            let Ok(batch) = serde_json::from_str::<Value>(&raw) else { continue };
            let Some(events) = batch["e"].as_array().filter(|e| !e.is_empty()) else { continue };
            let (mw, mh) = (batch["w"].as_f64().unwrap_or(1.0).max(1.0), batch["h"].as_f64().unwrap_or(1.0).max(1.0));
            for f in &followers {
                if !exists(&app, f) {
                    continue;
                }
                // tamanho da tela da conta (lê de novo a cada 1,5 s)
                let fresh = sizes.get(f).map(|s| s.2.elapsed() < Duration::from_millis(1500)).unwrap_or(false);
                if !fresh {
                    if let Some(s) = eval_get(&app, f, SIZE_JS.to_string(), 1000).await {
                        if let Ok(v) = serde_json::from_str::<Vec<f64>>(&s) {
                            if v.len() == 2 && v[0] > 0.0 && v[1] > 0.0 {
                                sizes.insert(f.clone(), (v[0], v[1], Instant::now()));
                            }
                        }
                    }
                }
                let (fw, fh) = sizes.get(f).map(|s| (s.0, s.1)).unwrap_or((mw, mh));
                // mesmo tamanho: posição idêntica; tamanho diferente: proporcional
                let (sx, sy) = if (fw - mw).abs() < 2.0 && (fh - mh).abs() < 2.0 { (1.0, 1.0) } else { (fw / mw, fh / mh) };
                let calls: Vec<_> = events.iter().flat_map(|e| to_cdp(e, sx, sy, opts)).collect();
                send(&app, f, calls);
            }
        }
        // tira a captura da líder
        let _ = eval_get(&app, &leader, OFF_JS.to_string(), 1000).await;
    });
    Ok(())
}

#[tauri::command]
pub fn mirror_stop() {
    GEN.fetch_add(1, Ordering::SeqCst);
}

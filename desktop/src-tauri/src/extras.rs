//! Recursos extras do IdleBox: print da conta, envio de alerta com imagem, cofre de logins,
//! "escolher na tela" (painel do jogo), exportar/importar, diagnóstico e links.

use std::{collections::HashMap, time::Duration};

use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Manager};
use tauri_plugin_dialog::DialogExt;
use tauri_plugin_opener::OpenerExt;

use crate::sleep_ms;

// ======================================================================= utilidades

/// Roda `f` no webview da conta (na grade ou em janela destacada).
#[cfg_attr(not(windows), allow(dead_code))]
pub(crate) fn with_account_webview<F>(app: &AppHandle, id: &str, f: F) -> bool
where
    F: FnOnce(tauri::webview::PlatformWebview) + Send + 'static,
{
    if let Some(w) = app.get_webview(&format!("acc-{id}")) {
        w.with_webview(f).is_ok()
    } else if let Some(w) = app.get_webview_window(&format!("win-{id}")) {
        w.with_webview(f).is_ok()
    } else {
        false
    }
}

/// Roda um JS na página da conta e devolve o resultado (texto), ou None se não respondeu.
pub(crate) async fn eval_get(app: &AppHandle, id: &str, js: String, timeout_ms: u64) -> Option<String> {
    let (tx, rx) = std::sync::mpsc::channel::<String>();
    let cb = move |res: String| {
        let _ = tx.send(res);
    };
    let ok = if let Some(w) = app.get_webview(&format!("acc-{id}")) {
        w.eval_with_callback(js, cb).is_ok()
    } else if let Some(w) = app.get_webview_window(&format!("win-{id}")) {
        w.eval_with_callback(js, cb).is_ok()
    } else {
        false
    };
    if !ok {
        return None;
    }
    let raw = tauri::async_runtime::spawn_blocking(move || rx.recv_timeout(Duration::from_millis(timeout_ms)).ok())
        .await
        .ok()
        .flatten()?;
    // o resultado vem em JSON: uma string vira "\"...\""
    Some(serde_json::from_str::<String>(&raw).unwrap_or(raw))
}

// ======================================================================= print da conta

/// Tira um print (PNG) da página da conta. None se não deu (conta fechada, escondida etc.).
pub async fn capture_png(app: &AppHandle, id: &str) -> Option<Vec<u8>> {
    #[cfg(windows)]
    {
        let (tx, rx) = std::sync::mpsc::channel::<Vec<u8>>();
        let ok = with_account_webview(app, id, move |pw| unsafe { capture_platform(pw, tx) });
        if !ok {
            return None;
        }
        tauri::async_runtime::spawn_blocking(move || rx.recv_timeout(Duration::from_secs(6)).ok())
            .await
            .ok()
            .flatten()
            .filter(|b| b.len() > 100)
    }
    #[cfg(not(windows))]
    {
        let _ = (app, id);
        None
    }
}

#[cfg(windows)]
unsafe fn capture_platform(pw: tauri::webview::PlatformWebview, tx: std::sync::mpsc::Sender<Vec<u8>>) {
    use webview2_com::{CapturePreviewCompletedHandler, Microsoft::Web::WebView2::Win32::COREWEBVIEW2_CAPTURE_PREVIEW_IMAGE_FORMAT_PNG};
    use windows::Win32::System::Com::{STATFLAG_NONAME, STATSTG, STREAM_SEEK_SET};
    use windows::Win32::UI::Shell::SHCreateMemStream;

    unsafe {
        let Ok(core) = pw.controller().CoreWebView2() else { return };
        let Some(stream) = SHCreateMemStream(None) else { return };
        let s2 = stream.clone();
        let handler = CapturePreviewCompletedHandler::create(Box::new(move |res| {
            res?;
            unsafe {
                let mut st: STATSTG = std::mem::zeroed();
                s2.Stat(&mut st, STATFLAG_NONAME)?;
                let len = st.cbSize as usize;
                s2.Seek(0, STREAM_SEEK_SET, None)?;
                let mut buf = vec![0u8; len];
                let mut read = 0u32;
                s2.Read(buf.as_mut_ptr() as _, len as u32, Some(&mut read)).ok()?;
                buf.truncate(read as usize);
                let _ = tx.send(buf);
            }
            Ok(())
        }));
        let _ = core.CapturePreview(COREWEBVIEW2_CAPTURE_PREVIEW_IMAGE_FORMAT_PNG, &stream, &handler);
    }
}

// ======================================================================= envio (Discord / Telegram)

fn multipart(fields: &[(&str, String)], file: Option<(&str, &str, &[u8])>) -> (String, Vec<u8>) {
    let boundary = format!(
        "----idlebox{}",
        std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0)
    );
    let mut body = Vec::new();
    for (k, v) in fields {
        body.extend_from_slice(format!("--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"\r\n\r\n").as_bytes());
        body.extend_from_slice(v.as_bytes());
        body.extend_from_slice(b"\r\n");
    }
    if let Some((field, name, data)) = file {
        body.extend_from_slice(
            format!("--{boundary}\r\nContent-Disposition: form-data; name=\"{field}\"; filename=\"{name}\"\r\nContent-Type: image/png\r\n\r\n")
                .as_bytes(),
        );
        body.extend_from_slice(data);
        body.extend_from_slice(b"\r\n");
    }
    body.extend_from_slice(format!("--{boundary}--\r\n").as_bytes());
    (format!("multipart/form-data; boundary={boundary}"), body)
}

/// Manda pro Discord e/ou Telegram (com o print, se tiver). Roda numa thread à parte.
pub fn send_remote(discord: String, tg_token: String, tg_chat: String, title: String, body: String, png: Option<Vec<u8>>) {
    std::thread::spawn(move || {
        let text = format!("**{title}**\n{body}");
        if !discord.is_empty() {
            let payload = serde_json::json!({ "username": "IdleBox", "content": text }).to_string();
            let _ = match &png {
                Some(img) => {
                    let (ct, data) = multipart(&[("payload_json", payload)], Some(("files[0]", "conta.png", img)));
                    ureq::post(&discord).header("Content-Type", ct).send(&data)
                }
                None => ureq::post(&discord).header("Content-Type", "application/json").send(payload.as_bytes()),
            };
        }
        if !tg_token.is_empty() && !tg_chat.is_empty() {
            let plain = format!("{title}\n{body}");
            let _ = match &png {
                Some(img) => {
                    let caption: String = plain.chars().take(1000).collect();
                    let (ct, data) = multipart(&[("chat_id", tg_chat.clone()), ("caption", caption)], Some(("photo", "conta.png", img)));
                    ureq::post(&format!("https://api.telegram.org/bot{tg_token}/sendPhoto")).header("Content-Type", ct).send(&data)
                }
                None => ureq::post(&format!("https://api.telegram.org/bot{tg_token}/sendMessage"))
                    .send_json(serde_json::json!({ "chat_id": tg_chat, "text": plain })),
            };
        }
    });
}

// ======================================================================= cofre de logins

#[derive(Serialize, Deserialize, Default)]
struct VaultEntry {
    /// usuário e senha criptografados pelo Windows (DPAPI), em hexadecimal
    u: String,
    p: String,
}

fn vault_path(app: &AppHandle) -> Result<std::path::PathBuf, String> {
    Ok(app.path().app_config_dir().map_err(|e| e.to_string())?.join("cofre.json"))
}

fn vault_load(app: &AppHandle) -> HashMap<String, VaultEntry> {
    vault_path(app).ok().and_then(|p| std::fs::read_to_string(p).ok()).and_then(|s| serde_json::from_str(&s).ok()).unwrap_or_default()
}

fn vault_save(app: &AppHandle, v: &HashMap<String, VaultEntry>) -> Result<(), String> {
    let p = vault_path(app)?;
    if let Some(d) = p.parent() {
        std::fs::create_dir_all(d).map_err(|e| e.to_string())?;
    }
    std::fs::write(p, serde_json::to_vec(v).unwrap()).map_err(|e| e.to_string())
}

fn hex(b: &[u8]) -> String {
    b.iter().map(|x| format!("{x:02x}")).collect()
}

fn unhex(s: &str) -> Option<Vec<u8>> {
    if s.len() % 2 != 0 {
        return None;
    }
    (0..s.len()).step_by(2).map(|i| u8::from_str_radix(&s[i..i + 2], 16).ok()).collect()
}

/// Criptografa/descriptografa com a chave do usuário do Windows (só esse usuário, nesse PC, abre).
#[cfg(windows)]
fn dpapi(data: &[u8], protect: bool) -> Result<Vec<u8>, String> {
    use windows::core::PCWSTR;
    use windows::Win32::Foundation::{LocalFree, HLOCAL};
    use windows::Win32::Security::Cryptography::{CryptProtectData, CryptUnprotectData, CRYPTPROTECT_UI_FORBIDDEN, CRYPT_INTEGER_BLOB};
    unsafe {
        let input = CRYPT_INTEGER_BLOB { cbData: data.len() as u32, pbData: data.as_ptr() as *mut u8 };
        let mut out = CRYPT_INTEGER_BLOB::default();
        let r = if protect {
            CryptProtectData(&input, PCWSTR::null(), None, None, None, CRYPTPROTECT_UI_FORBIDDEN, &mut out)
        } else {
            CryptUnprotectData(&input, None, None, None, None, CRYPTPROTECT_UI_FORBIDDEN, &mut out)
        };
        r.map_err(|e| e.to_string())?;
        let v = std::slice::from_raw_parts(out.pbData, out.cbData as usize).to_vec();
        let _ = LocalFree(Some(HLOCAL(out.pbData as _)));
        Ok(v)
    }
}

#[cfg(not(windows))]
fn dpapi(_data: &[u8], _protect: bool) -> Result<Vec<u8>, String> {
    Err("o cofre só funciona no Windows".into())
}

#[tauri::command]
pub fn vault_set(app: AppHandle, id: String, user: String, pass: String) -> Result<(), String> {
    crate::check_id(&id)?;
    let mut v = vault_load(&app);
    v.insert(id, VaultEntry { u: hex(&dpapi(user.as_bytes(), true)?), p: hex(&dpapi(pass.as_bytes(), true)?) });
    vault_save(&app, &v)
}

#[tauri::command]
pub fn vault_list(app: AppHandle) -> Vec<String> {
    vault_load(&app).into_keys().collect()
}

#[tauri::command]
pub fn vault_delete(app: AppHandle, id: String) -> Result<(), String> {
    let mut v = vault_load(&app);
    if v.remove(&id).is_some() {
        vault_save(&app, &v)?;
    }
    Ok(())
}

/// Preenche usuário e senha na página da conta (só no site do jogo). Devolve "ok", "nopw" (sem
/// campo de senha na tela), "host" (site diferente do jogo) ou erro.
#[tauri::command]
pub async fn vault_fill(app: AppHandle, id: String, host: String, submit: bool) -> Result<String, String> {
    let v = vault_load(&app);
    let e = v.get(&id).ok_or("nenhum login salvo pra essa conta")?;
    let user = String::from_utf8(dpapi(&unhex(&e.u).ok_or("cofre estragado")?, false)?).map_err(|e| e.to_string())?;
    let pass = String::from_utf8(dpapi(&unhex(&e.p).ok_or("cofre estragado")?, false)?).map_err(|e| e.to_string())?;
    let js = format!(
        "(function(u,p,host,submit){{try{{\
if(host&&!(location.hostname===host||location.hostname.endsWith('.'+host)))return 'host';\
var vis=function(e){{return e&&e.offsetParent!==null&&!e.disabled&&!e.readOnly}};\
var pw=[].slice.call(document.querySelectorAll('input[type=password]')).find(vis);if(!pw)return 'nopw';\
var root=pw.form||document;\
var c=[].slice.call(root.querySelectorAll('input[type=email],input[type=text],input[type=tel],input:not([type])')).filter(vis);\
var user=null;for(var i=0;i<c.length;i++){{if(c[i].compareDocumentPosition(pw)&4)user=c[i];}}user=user||c[0];\
var set=function(el,val){{var d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');d.set.call(el,val);\
el.dispatchEvent(new Event('input',{{bubbles:true}}));el.dispatchEvent(new Event('change',{{bubbles:true}}));}};\
if(user&&u)set(user,u);set(pw,p);\
if(submit){{var f=pw.form;var b=f&&(f.querySelector('button[type=submit],input[type=submit]')||f.querySelector('button'));\
if(b)b.click();else if(f&&f.requestSubmit)f.requestSubmit();}}\
return 'ok';}}catch(e){{return 'erro'}}}})({u},{p},{h},{s})",
        u = serde_json::to_string(&user).unwrap(),
        p = serde_json::to_string(&pass).unwrap(),
        h = serde_json::to_string(&host).unwrap(),
        s = submit,
    );
    eval_get(&app, &id, js, 5000).await.ok_or_else(|| "a conta não respondeu".to_string())
}

// ======================================================================= escolher na tela (painel do jogo)

const PICK_JS: &str = r#"(function(){if(window.__idleboxPicking)return;window.__idleboxPicking=true;window.__idleboxPick=null;
var box=document.createElement('div');box.style.cssText='position:fixed;pointer-events:none;z-index:2147483647;border:2px solid #8b5cf6;background:rgba(139,92,246,.18);border-radius:4px';
var tip=document.createElement('div');tip.textContent='IdleBox: clique no número que você quer acompanhar (Esc cancela)';
tip.style.cssText='position:fixed;top:10px;left:50%;transform:translateX(-50%);z-index:2147483647;background:#8b5cf6;color:#fff;font:600 13px system-ui,sans-serif;padding:7px 14px;border-radius:8px;pointer-events:none;box-shadow:0 6px 20px rgba(0,0,0,.4)';
document.documentElement.appendChild(box);document.documentElement.appendChild(tip);
function sel(el){if(el.id&&document.querySelectorAll('#'+CSS.escape(el.id)).length===1)return '#'+CSS.escape(el.id);
var parts=[];while(el&&el.nodeType===1&&el!==document.body&&el!==document.documentElement){var p=el.parentElement;if(!p)break;
if(el.id&&document.querySelectorAll('#'+CSS.escape(el.id)).length===1){parts.unshift('#'+CSS.escape(el.id));break;}
var same=[].filter.call(p.children,function(c){return c.tagName===el.tagName});
parts.unshift(el.tagName.toLowerCase()+(same.length>1?':nth-of-type('+(same.indexOf(el)+1)+')':''));el=p;}
return (parts.length&&parts[0].charAt(0)==='#'?'':'body > ')+parts.join(' > ');}
function move(e){var r=e.target.getBoundingClientRect();box.style.left=r.left+'px';box.style.top=r.top+'px';box.style.width=r.width+'px';box.style.height=r.height+'px';}
function stop(e){e.preventDefault();e.stopPropagation();e.stopImmediatePropagation();}
function done(v){['mousemove','click','mousedown','mouseup','pointerdown','pointerup','keydown'].forEach(function(t){document.removeEventListener(t,h[t],true)});
box.remove();tip.remove();window.__idleboxPicking=false;window.__idleboxPick=v;}
var h={mousemove:move,mousedown:stop,mouseup:stop,pointerdown:stop,pointerup:stop,
click:function(e){stop(e);var t=e.target;done(JSON.stringify({sel:sel(t),text:(t.innerText||t.textContent||'').trim().slice(0,80)}));},
keydown:function(e){if(e.key==='Escape'){stop(e);done('cancel');}}};
Object.keys(h).forEach(function(t){document.addEventListener(t,h[t],true)});})();"#;

#[derive(Serialize)]
pub struct Picked {
    sel: String,
    text: String,
}

/// Mostra um marcador na página da conta; a pessoa clica no número e volta o seletor dele.
#[tauri::command]
pub async fn pick_element(app: AppHandle, id: String) -> Result<Option<Picked>, String> {
    eval_get(&app, &id, PICK_JS.to_string(), 4000).await.ok_or("a conta não respondeu")?;
    for _ in 0..225 {
        // ~90 s
        sleep_ms(400).await;
        let Some(raw) = eval_get(&app, &id, "window.__idleboxPick||''".into(), 3000).await else { continue };
        if raw.is_empty() {
            continue;
        }
        if raw == "cancel" {
            return Ok(None);
        }
        let v: serde_json::Value = serde_json::from_str(&raw).map_err(|e| e.to_string())?;
        return Ok(Some(Picked {
            sel: v["sel"].as_str().unwrap_or_default().to_string(),
            text: v["text"].as_str().unwrap_or_default().to_string(),
        }));
    }
    let _ = eval_get(&app, &id, "document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape'}))".into(), 2000).await;
    Ok(None)
}

// ======================================================================= exportar / importar

#[tauri::command]
pub async fn export_config(app: AppHandle, json: String, file_name: String) -> Result<Option<String>, String> {
    let app2 = app.clone();
    let picked = tauri::async_runtime::spawn_blocking(move || {
        app2.dialog().file().add_filter("Configuração do IdleBox", &["json"]).set_file_name(file_name).blocking_save_file()
    })
    .await
    .map_err(|e| e.to_string())?;
    let Some(fp) = picked else { return Ok(None) };
    let path = fp.into_path().map_err(|e| e.to_string())?;
    std::fs::write(&path, json).map_err(|e| format!("não consegui salvar ({e})"))?;
    Ok(Some(path.display().to_string()))
}

#[tauri::command]
pub async fn import_config(app: AppHandle) -> Result<Option<String>, String> {
    let app2 = app.clone();
    let picked = tauri::async_runtime::spawn_blocking(move || {
        app2.dialog().file().add_filter("Configuração do IdleBox", &["json"]).blocking_pick_file()
    })
    .await
    .map_err(|e| e.to_string())?;
    let Some(fp) = picked else { return Ok(None) };
    let path = fp.into_path().map_err(|e| e.to_string())?;
    let text = std::fs::read_to_string(&path).map_err(|e| format!("não consegui ler ({e})"))?;
    if text.len() > 20 * 1024 * 1024 {
        return Err("arquivo grande demais".into());
    }
    Ok(Some(text))
}

// ======================================================================= diagnóstico e links

#[derive(Serialize)]
pub struct Diag {
    app: String,
    os: String,
    webview2: String,
}

#[tauri::command]
pub fn diagnostics() -> Diag {
    Diag {
        app: crate::update::current_version().to_string(),
        os: sysinfo::System::long_os_version().unwrap_or_else(|| "?".into()),
        webview2: tauri::webview_version().unwrap_or_else(|_| "?".into()),
    }
}

/// Abre um link do repositório do IdleBox no navegador (só links do próprio repositório).
#[tauri::command]
pub fn open_repo_url(app: AppHandle, url: String) -> Result<(), String> {
    if !url.starts_with("https://github.com/KrulTepesk/idlebox/") {
        return Err("link não permitido".into());
    }
    app.opener().open_url(url, None::<&str>).map_err(|e| e.to_string())
}

/// Monta o link de "nova issue" no GitHub já com título e texto.
#[tauri::command]
pub fn open_issue(app: AppHandle, title: String, body: String) -> Result<(), String> {
    let body: String = body.chars().take(5500).collect(); // links muito grandes falham
    let url = tauri::Url::parse_with_params(
        "https://github.com/KrulTepesk/idlebox/issues/new",
        &[("title", title.as_str()), ("body", body.as_str()), ("labels", "jogo não funciona")],
    )
    .map_err(|e| e.to_string())?;
    app.opener().open_url(url.as_str(), None::<&str>).map_err(|e| e.to_string())
}

#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

//! IdleBox — navegador só pra jogos idle.
//! Todas as contas dividem UM navegador WebView2 (um grupo só de processos),
//! e cada conta tem o seu perfil (login/cookies separados).

mod extras;
mod mini;
mod mirror;
mod gpu;
mod update;

use std::{
    collections::HashMap,
    path::PathBuf,
    sync::{
        atomic::{AtomicBool, AtomicU32, Ordering},
        Mutex,
    },
    time::{Duration, Instant},
};

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use sysinfo::{Pid, ProcessRefreshKind, ProcessesToUpdate, System};
use tauri::{
    menu::{Menu, MenuItem, PredefinedMenuItem},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
    AppHandle, Emitter, LogicalPosition, LogicalSize, Manager, Url, WebviewBuilder, WebviewUrl,
    WebviewWindowBuilder, WindowEvent,
};
use tauri_plugin_autostart::ManagerExt as _;
use tauri_plugin_notification::NotificationExt as _;

/// Argumentos do WebView2: os padrões do wry + não desacelerar jogo em segundo plano.
const BASE_ARGS: &str = "--disable-features=msWebOOUI,msPdfOOUI,msSmartScreenProtection \
--disable-background-timer-throttling --disable-renderer-backgrounding \
--disable-gpu-process-crash-limit";
// Antes ia também --disable-backgrounding-occluded-windows: com ele, os jogos continuavam
// desenhando com o app minimizado, e o Windows não mostra janela minimizada; a placa de vídeo
// ficava esperando, o navegador achava que ela travou e derrubava (tela branca/preta, piscar).
// Agora, minimizado ou na bandeja, as contas param de desenhar (como uma aba minimizada no Edge),
// mas o jogo continua rodando: os timers seguem sem freio pelas outras duas opções.

/// Vai em todas as páginas das contas (e iframes): vigia o desenho 3D (WebGL) do jogo.
/// Depois de muito tempo minimizado, quando o PC dorme ou o driver de vídeo reinicia, a placa de
/// vídeo "perde" o desenho. Só conta como tela apagada quando é um desenho grande e visível e:
///  - continua perdido (tela branca), ou
///  - o navegador devolveu, mas o jogo não desenhou mais nada nele em 20 s visível (tela preta).
/// Com o app minimizado a página fica escondida e o jogo não desenha mesmo: não conta.
/// Se o jogo voltar a desenhar sozinho, não é problema. Desenho 2D é ignorado: o navegador perde
/// e devolve esses o tempo todo e o jogo redesenha sozinho.
/// O probe lê `__ibxLost()`; o vigia confirma na checagem seguinte e recarrega a conta.
const GL_JS: &str = r#"(function(){if(window.__ibxGL)return;window.__ibxGL=1;var L=[],fr={};
try{var P=HTMLCanvasElement.prototype,g=P.getContext;P.getContext=function(){var c=g.apply(this,arguments);
try{if(c&&this.__ibxC!==c&&typeof c.drawArrays==='function'){this.__ibxC=c;L.push(new WeakRef(c));}}catch(e){}return c;};}catch(e){}
[window.WebGLRenderingContext,window.WebGL2RenderingContext].forEach(function(K){if(!K)return;var p=K.prototype;
['drawArrays','drawElements','drawArraysInstanced','drawElementsInstanced','drawRangeElements'].forEach(function(n){var f=p[n];if(typeof f!=='function')return;
p[n]=function(){this.__ibxD=(this.__ibxD||0)+1;return f.apply(this,arguments);};});
try{var ge=p.getExtension;p.getExtension=function(n){var x=ge.apply(this,arguments);try{if(x&&String(n).toLowerCase()==='webgl_lose_context'&&!x.__ibxP){x.__ibxP=1;
var ctx=this,lc=x.loseContext,rc=x.restoreContext;x.loseContext=function(){ctx.__ibxI=1;return lc.apply(this,arguments);};
x.restoreContext=function(){ctx.__ibxI=0;return rc.apply(this,arguments);};}}catch(e){}return x;};}catch(e){}});
function ctxOf(e){var t=e.target;return t&&t.__ibxC;}
addEventListener('webglcontextlost',function(e){var c=ctxOf(e);if(c&&!c.__ibxI){c.__ibxL=Date.now();c.__ibxR=0;}},true);
addEventListener('webglcontextrestored',function(e){var c=ctxOf(e);if(c&&c.__ibxL){c.__ibxR=Date.now();c.__ibxD0=c.__ibxD||0;}},true);
function big(v){if(!v||!v.isConnected||!v.width||!v.height)return false;var r=v.getBoundingClientRect();return r.width>=200&&r.height>=150;}
addEventListener('visibilitychange',function(){if(document.hidden)return;var n=Date.now();
for(var i=0;i<L.length;i++){var c=L[i].deref();if(c&&c.__ibxR){c.__ibxR=n;c.__ibxD0=c.__ibxD||0;}}},true);
function broken(){if(document.hidden)return false;var n=Date.now();for(var i=L.length-1;i>=0;i--){var c=L[i].deref();if(!c){L.splice(i,1);continue;}
if(c.__ibxI||!big(c.canvas))continue;var lost=false;try{lost=c.isContextLost();}catch(e){}
if(lost){if(c.__ibxL||(c.__ibxL=n))return true;continue;}
if(c.__ibxR){if((c.__ibxD||0)>c.__ibxD0){c.__ibxL=0;c.__ibxR=0;continue;}if(n-c.__ibxR>20000)return true;}}return false;}
if(window.top===window){addEventListener('message',function(e){var d=e.data;
if(d&&typeof d==='object'&&d.__ibxGL===1)fr[d.k]={l:!!d.l,t:Date.now()};},false);
window.__ibxLost=function(){if(broken())return true;var n=Date.now();for(var k in fr)if(fr[k].l&&n-fr[k].t<15000)return true;return false;};}
else{var k=Math.random().toString(36).slice(2);setInterval(function(){try{window.top.postMessage({__ibxGL:1,k:k,l:broken()},'*');}catch(e){}},5000);}})();"#;

/// Domínios de anúncio/rastreador bloqueados via DNS interno do Chromium.
const AD_HOSTS: &[&str] = &[
    "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
    "google-analytics.com", "adnxs.com", "taboola.com", "outbrain.com", "criteo.com", "criteo.net",
    "amazon-adsystem.com", "popads.net", "propellerads.com", "adsterra.com", "hotjar.com",
    "moatads.com", "pubmatic.com", "rubiconproject.com", "openx.net", "scorecardresearch.com",
    "exoclick.com", "juicyads.com", "adform.net", "media.net",
];

const OFFSCREEN: f64 = -20000.0;

/// Como cada webview está agora (pra não repetir chamadas nativas à toa).
#[derive(Clone, Copy, PartialEq)]
struct ViewState {
    visible: bool,
    low_mem: bool,
    rect: (i32, i32, i32, i32),
}

/// Processos do navegador. O próprio WebView2 diz quais existem e qual mostra cada conta.
#[derive(Default)]
struct ProcState {
    sys: System,
    /// frame principal de cada conta -> id da conta
    #[cfg_attr(not(windows), allow(dead_code))]
    frames: HashMap<u32, String>,
    /// processo que mostra a conta -> id da conta
    renderers: HashMap<u32, String>,
    /// todos os processos do navegador (pro total)
    all: Vec<u32>,
    last_scan: Option<Instant>,
}

#[derive(Default)]
struct AppState {
    /// app minimizado ou na bandeja: as contas ficam escondidas (não desenham) e o layout espera
    paused: AtomicBool,
    procs: Mutex<ProcState>,
    /// alguma conta abriu/fechou: pede o mapa de processos de novo
    dirty: AtomicBool,
    views: Mutex<HashMap<String, ViewState>>,
    /// argumentos do navegador, iguais pra todos (decididos ao abrir o app)
    args: Mutex<String>,
    /// fechar a janela manda pra bandeja em vez de sair
    close_to_tray: AtomicBool,
    extra_seq: AtomicU32,
    last_url: Mutex<HashMap<String, String>>,
}

#[derive(Deserialize)]
struct Rect {
    id: String,
    x: f64,
    y: f64,
    w: f64,
    h: f64,
}

#[derive(Serialize)]
struct AccMetric {
    id: String,
    mem_mb: f64,
    cpu: f64,
}

#[derive(Serialize)]
struct Metrics {
    items: Vec<AccMetric>,
    total_mb: f64,
    total_cpu: f64,
}

#[derive(Serialize, Clone)]
struct NavPayload {
    id: String,
    url: String,
}

// ---------- utilidades ----------

fn acc_label(id: &str) -> String {
    format!("acc-{id}")
}
fn win_label(id: &str) -> String {
    format!("win-{id}")
}

fn check_id(id: &str) -> Result<(), String> {
    if !id.is_empty() && id.len() <= 40 && id.chars().all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_') {
        Ok(())
    } else {
        Err("id de conta inválido".into())
    }
}

fn parse_url(url: &str) -> Result<Url, String> {
    let u: Url = url.parse().map_err(|_| "URL inválida".to_string())?;
    match u.scheme() {
        "http" | "https" => Ok(u),
        _ => Err("só http/https".into()),
    }
}

/// Pasta local do app (%LOCALAPPDATA%\\com.krul.idlebox). Perfis de navegador não devem ir pro Roaming.
fn local_root(app: &AppHandle) -> Result<PathBuf, String> {
    app.path().app_local_data_dir().map_err(|e| e.to_string())
}

/// Perfil do WebView2 de cada conta (16 bytes derivados do id). Tudo fica no mesmo
/// navegador, mas cada perfil tem cookies, armazenamento e cache próprios.
fn profile_id(id: &str) -> [u8; 16] {
    let h = Sha256::digest(format!("idlebox-conta:{id}").as_bytes());
    let mut out = [0u8; 16];
    out.copy_from_slice(&h[..16]);
    out
}

pub(crate) fn global_args(app: &AppHandle) -> String {
    app.try_state::<AppState>().map(|s| s.args.lock().unwrap().clone()).unwrap_or_else(|| browser_args(true, ""))
}

fn browser_args(block_ads: bool, gpu_mode: &str) -> String {
    let mut a = BASE_ARGS.to_string();
    a.push_str(gpu::mode_args(gpu_mode));
    if block_ads {
        let rules: Vec<String> = AD_HOSTS
            .iter()
            .flat_map(|h| [format!("MAP {h} ~NOTFOUND"), format!("MAP *.{h} ~NOTFOUND")])
            .collect();
        a.push_str(&format!(" --host-resolver-rules=\"{}\"", rules.join(", ")));
    }
    a
}

fn remember_url(app: &AppHandle, id: &str, url: &Url) {
    if !matches!(url.scheme(), "http" | "https") {
        return;
    }
    let s = url.to_string();
    if let Some(st) = app.try_state::<AppState>() {
        st.last_url.lock().unwrap().insert(id.to_string(), s.clone());
    }
    let _ = app.emit("nav", NavPayload { id: id.to_string(), url: s });
}

#[cfg(windows)]
fn mute_platform(pw: tauri::webview::PlatformWebview, muted: bool) {
    use webview2_com::Microsoft::Web::WebView2::Win32::ICoreWebView2_8;
    use windows_core::Interface;
    unsafe {
        if let Ok(core) = pw.controller().CoreWebView2() {
            if let Ok(c8) = core.cast::<ICoreWebView2_8>() {
                let _ = c8.SetIsMuted(muted);
            }
        }
    }
}
/// Pede pro WebView2 usar pouca memória (limpa caches, compacta o heap).
#[cfg(windows)]
fn low_mem_platform(pw: tauri::webview::PlatformWebview, low: bool) {
    use webview2_com::Microsoft::Web::WebView2::Win32::{
        ICoreWebView2_19, COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_LOW,
        COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_NORMAL,
    };
    use windows_core::Interface;
    unsafe {
        if let Ok(core) = pw.controller().CoreWebView2() {
            if let Ok(c19) = core.cast::<ICoreWebView2_19>() {
                let lvl = if low { COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_LOW } else { COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_NORMAL };
                let _ = c19.SetMemoryUsageTargetLevel(lvl);
            }
        }
    }
}
#[cfg(not(windows))]
fn low_mem_platform(_pw: tauri::webview::PlatformWebview, _low: bool) {}

/// Pergunta ao WebView2 quais processos existem e qual deles mostra cada conta.
/// A resposta chega em instantes (assíncrona) e fica guardada no estado.
#[cfg(windows)]
fn refresh_process_map(app: &AppHandle) {
    use webview2_com::{
        GetProcessExtendedInfosCompletedHandler,
        Microsoft::Web::WebView2::Win32::{ICoreWebView2Environment13, ICoreWebView2FrameInfo2, ICoreWebView2_20},
    };
    use windows_core::Interface;

    if let Some(st) = app.try_state::<AppState>() {
        st.procs.lock().unwrap().frames.clear();
    }
    // 1) frame principal de cada conta (na grade ou em janela destacada)
    for (label, wv) in app.webviews() {
        let Some(id) = label.strip_prefix("acc-").or_else(|| label.strip_prefix("win-")).map(str::to_string) else { continue };
        let app2 = app.clone();
        let _ = wv.with_webview(move |pw| unsafe {
            let Ok(core) = pw.controller().CoreWebView2() else { return };
            let Ok(c20) = core.cast::<ICoreWebView2_20>() else { return };
            let mut fid = 0u32;
            if c20.FrameId(&mut fid).is_ok() {
                if let Some(st) = app2.try_state::<AppState>() {
                    st.procs.lock().unwrap().frames.insert(fid, id);
                }
            }
        });
    }
    // 2) processos do navegador e os frames de cada um (roda depois do passo 1, na mesma fila)
    let Some(ui) = app.get_webview("ui") else { return };
    let app2 = app.clone();
    let _ = ui.with_webview(move |pw| unsafe {
        let Ok(env13) = pw.environment().cast::<ICoreWebView2Environment13>() else { return };
        let handler = GetProcessExtendedInfosCompletedHandler::create(Box::new(move |res, infos| {
            res?;
            let Some(infos) = infos else { return Ok(()) };
            let Some(st) = app2.try_state::<AppState>() else { return Ok(()) };
            let mut ps = st.procs.lock().unwrap();
            let mut renderers = HashMap::new();
            let mut all = Vec::new();
            unsafe {
                let mut count = 0u32;
                infos.Count(&mut count)?;
                for i in 0..count {
                    let info = infos.GetValueAtIndex(i)?;
                    let mut pid = 0i32;
                    info.ProcessInfo()?.ProcessId(&mut pid)?;
                    all.push(pid as u32);
                    let it = info.AssociatedFrameInfos()?.GetIterator()?;
                    let mut has = windows_core::BOOL::default();
                    it.HasCurrent(&mut has)?;
                    while has.as_bool() {
                        if let Ok(f2) = it.GetCurrent()?.cast::<ICoreWebView2FrameInfo2>() {
                            let mut fid = 0u32;
                            if f2.FrameId(&mut fid).is_ok() {
                                if let Some(acc) = ps.frames.get(&fid) {
                                    renderers.insert(pid as u32, acc.clone());
                                }
                            }
                        }
                        it.MoveNext(&mut has)?;
                    }
                }
            }
            ps.renderers = renderers;
            ps.all = all;
            Ok(())
        }));
        let _ = env13.GetProcessExtendedInfos(&handler);
    });
}
#[cfg(not(windows))]
fn refresh_process_map(_app: &AppHandle) {}

fn mark_dirty(app: &AppHandle) {
    if let Some(st) = app.try_state::<AppState>() {
        st.dirty.store(true, Ordering::Relaxed);
    }
}

fn forget_view(app: &AppHandle, id: &str) {
    if let Some(st) = app.try_state::<AppState>() {
        st.views.lock().unwrap().remove(&acc_label(id));
    }
}

#[cfg(not(windows))]
fn mute_platform(_pw: tauri::webview::PlatformWebview, _muted: bool) {}

async fn sleep_ms(ms: u64) {
    let _ = tauri::async_runtime::spawn_blocking(move || std::thread::sleep(Duration::from_millis(ms))).await;
}

// ---------- comandos ----------

#[tauri::command]
fn load_config(app: AppHandle) -> serde_json::Value {
    let Ok(p) = app.path().app_config_dir().map(|d| d.join("config.json")) else { return serde_json::Value::Null };
    let Ok(text) = std::fs::read_to_string(&p) else { return serde_json::Value::Null };
    match serde_json::from_str(&text) {
        Ok(v) => v,
        Err(_) => {
            // arquivo estragado: guarda uma cópia pra não perder as contas quando salvar de novo
            let _ = std::fs::copy(&p, p.with_file_name(format!("config.estragado-{}.json", std::process::id())));
            serde_json::Value::Null
        }
    }
}

#[tauri::command]
fn save_config(app: AppHandle, cfg: serde_json::Value) -> Result<(), String> {
    let dir = app.path().app_config_dir().map_err(|e| e.to_string())?;
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let tmp = dir.join("config.json.tmp");
    std::fs::write(&tmp, serde_json::to_vec_pretty(&cfg).unwrap()).map_err(|e| e.to_string())?;
    std::fs::rename(tmp, dir.join("config.json")).map_err(|e| e.to_string())
}

/// Abre a conta como um webview filho da janela principal (fica fora da tela até o layout).
#[tauri::command]
async fn open_account(
    app: AppHandle,
    state: tauri::State<'_, AppState>,
    id: String,
    url: String,
    zoom: f64,
    block_ads: bool,
) -> Result<(), String> {
    check_id(&id)?;
    let url = parse_url(&url)?;
    if app.get_webview(&acc_label(&id)).is_some() {
        return Ok(());
    }
    let _ = block_ads; // o bloqueio de anúncio vale pro navegador todo (decidido ao abrir o app)
    let window = app.get_window("main").ok_or("janela principal não encontrada")?;
    let args = global_args(&app);

    let mut last_err = String::new();
    for attempt in 0..5 {
        if attempt > 0 {
            sleep_ms(700).await;
        }
        let (app2, id2) = (app.clone(), id.clone());
        let builder = WebviewBuilder::new(acc_label(&id), WebviewUrl::External(url.clone()))
            .profile_identifier(profile_id(&id))
            .additional_browser_args(&args)
            .initialization_script_for_all_frames(GL_JS)
            .zoom_hotkeys_enabled(true)
            .on_navigation(move |u| {
                remember_url(&app2, &id2, u);
                true
            });
        match window.add_child(builder, LogicalPosition::new(OFFSCREEN, OFFSCREEN), LogicalSize::new(800.0, 600.0)) {
            Ok(wv) => {
                let _ = wv.set_zoom(zoom.clamp(0.25, 3.0));
                if state.paused.load(Ordering::Relaxed) {
                    let _ = wv.hide();
                }
                forget_view(&app, &id);
                mark_dirty(&app);
                return Ok(());
            }
            Err(e) => last_err = e.to_string(),
        }
    }
    Err(format!("não consegui abrir a conta: {last_err}"))
}

#[tauri::command]
async fn close_account(app: AppHandle, state: tauri::State<'_, AppState>, id: String) -> Result<(), String> {
    if let Some(w) = app.get_webview(&acc_label(&id)) {
        w.close().map_err(|e| e.to_string())?;
    }
    if let Some(w) = app.get_webview_window(&win_label(&id)) {
        let _ = w.destroy();
    }
    let extra = format!("x-{id}-");
    for (label, w) in app.webview_windows() {
        if label.starts_with(&extra) {
            let _ = w.destroy();
        }
    }
    let _ = &state;
    forget_view(&app, &id);
    mark_dirty(&app);
    Ok(())
}

/// Posiciona os webviews das contas em cima das células da grade da interface.
/// Contas fora da grade: no modo econômico param de desenhar (o jogo continua rodando)
/// e sempre ficam em memória baixa.
#[tauri::command]
fn layout(app: AppHandle, state: tauri::State<'_, AppState>, rects: Vec<Rect>, eco: bool, force: Option<bool>) {
    // force: reaplica tudo sem confiar no que foi feito antes (o Windows às vezes mostra as
    // contas de novo sozinho, por exemplo quando abre outra janela do app)
    let force = force.unwrap_or(false);
    if state.paused.load(Ordering::Relaxed) {
        return; // minimizado/na bandeja: as contas continuam escondidas até voltar
    }
    let map: HashMap<String, &Rect> = rects.iter().map(|r| (acc_label(&r.id), r)).collect();
    let mut views = state.views.lock().unwrap();
    for (label, wv) in app.webviews() {
        if !label.starts_with("acc-") {
            continue;
        }
        let want = match map.get(&label) {
            Some(r) => ViewState {
                visible: true,
                low_mem: eco,
                rect: (r.x.round() as i32, r.y.round() as i32, r.w.max(1.0).round() as i32, r.h.max(1.0).round() as i32),
            },
            None => ViewState { visible: false, low_mem: true, rect: (OFFSCREEN as i32, OFFSCREEN as i32, 0, 0) },
        };
        let prev = if force { None } else { views.get(&label).copied() };
        if prev == Some(want) {
            continue;
        }
        if want.visible {
            if prev.map_or(true, |p| p.rect != want.rect) {
                let (x, y, w, h) = want.rect;
                let _ = wv.set_position(LogicalPosition::new(x as f64, y as f64));
                let _ = wv.set_size(LogicalSize::new(w as f64, h as f64));
            }
            if prev.map_or(true, |p| !p.visible) {
                let _ = wv.show();
            }
        } else {
            // Esconde de verdade E tira da tela. Só "jogar pra fora da tela" não bastava: em alguns
            // PCs o Windows ignorava e a conta ficava por cima do app (Resumo, Configurações…).
            // O jogo continua rodando escondido (timers não são pausados, ver global_args).
            let _ = wv.hide();
            let _ = wv.set_position(LogicalPosition::new(OFFSCREEN, OFFSCREEN));
        }
        if prev.map_or(true, |p| p.low_mem != want.low_mem) {
            let low = want.low_mem;
            let _ = wv.with_webview(move |pw| low_mem_platform(pw, low));
        }
        views.insert(label, want);
    }
}

#[tauri::command]
fn reload(app: AppHandle, id: String) {
    if let Some(w) = app.get_webview(&acc_label(&id)) {
        let _ = w.reload();
    } else if let Some(w) = app.get_webview_window(&win_label(&id)) {
        let _ = w.reload();
    }
}

#[tauri::command]
fn set_zoom(app: AppHandle, id: String, zoom: f64) {
    let z = zoom.clamp(0.25, 3.0);
    if let Some(w) = app.get_webview(&acc_label(&id)) {
        let _ = w.set_zoom(z);
    }
    if let Some(w) = app.get_webview_window(&win_label(&id)) {
        let _ = w.set_zoom(z);
    }
}

#[tauri::command]
fn set_muted(app: AppHandle, id: String, muted: bool) {
    if let Some(w) = app.get_webview(&acc_label(&id)) {
        let _ = w.with_webview(move |pw| mute_platform(pw, muted));
    }
    if let Some(w) = app.get_webview_window(&win_label(&id)) {
        let _ = w.with_webview(move |pw| mute_platform(pw, muted));
    }
}

/// Fecha o webview (o processo dele morre) e abre de novo do zero.
#[tauri::command]
async fn optimize(
    app: AppHandle,
    state: tauri::State<'_, AppState>,
    id: String,
    url: String,
    zoom: f64,
    block_ads: bool,
) -> Result<(), String> {
    if let Some(w) = app.get_webview(&acc_label(&id)) {
        w.close().map_err(|e| e.to_string())?;
    }
    sleep_ms(900).await;
    open_account(app, state, id, url, zoom, block_ads).await
}

/// Tira a conta da grade e abre numa janela própria (mesmo login).
#[tauri::command]
async fn detach(
    app: AppHandle,
    state: tauri::State<'_, AppState>,
    id: String,
    name: String,
    url: String,
    zoom: f64,
    block_ads: bool,
    floating: Option<bool>,
) -> Result<(), String> {
    check_id(&id)?;
    let url = parse_url(&url)?;
    let floating = floating.unwrap_or(false);
    if let Some(w) = app.get_webview(&acc_label(&id)) {
        let _ = w.close();
    }
    let _ = (&state, block_ads);
    let args = global_args(&app);
    let (app2, id2) = (app.clone(), id.clone());
    let win = WebviewWindowBuilder::new(&app, win_label(&id), WebviewUrl::External(url.clone()))
        .title(if floating { format!("{name} (fixa) — IdleBox") } else { format!("{name} — IdleBox") })
        .inner_size(if floating { 520.0 } else { 1100.0 }, if floating { 360.0 } else { 760.0 })
        .always_on_top(floating)
        .profile_identifier(profile_id(&id))
        .additional_browser_args(&args)
        .initialization_script_for_all_frames(GL_JS)
        .on_navigation(move |u| {
            remember_url(&app2, &id2, u);
            true
        })
        .build()
        .map_err(|e| e.to_string())?;
    let _ = win.set_zoom(zoom.clamp(0.25, 3.0));
    forget_view(&app, &id);
    mark_dirty(&app);

    let (app3, id3, fallback) = (app.clone(), id.clone(), url.to_string());
    win.on_window_event(move |ev| {
        if let WindowEvent::Destroyed = ev {
            let url = app3
                .try_state::<AppState>()
                .and_then(|s| s.last_url.lock().unwrap().get(&id3).cloned())
                .unwrap_or_else(|| fallback.clone());
            let _ = app3.emit("detached-closed", NavPayload { id: id3.clone(), url });
        }
    });
    Ok(())
}

#[tauri::command]
fn close_detached(app: AppHandle, id: String) {
    if let Some(w) = app.get_webview_window(&win_label(&id)) {
        let _ = w.close();
    }
}

/// Memória/CPU por conta: o WebView2 diz qual processo mostra cada conta (mapa atualizado
/// a cada 10 s ou quando alguma conta abre/fecha); aqui só lemos memória/CPU desses processos.
#[tauri::command]
async fn metrics(app: AppHandle, state: tauri::State<'_, AppState>, ids: Vec<String>) -> Result<Metrics, String> {
    let ncpu = std::thread::available_parallelism().map(|n| n.get()).unwrap_or(1) as f64;
    let me = sysinfo::get_current_pid().ok();
    let dirty = state.dirty.swap(false, Ordering::Relaxed);
    let stale = state.procs.lock().unwrap().last_scan.map_or(true, |t| t.elapsed() > Duration::from_secs(10));
    if dirty || stale {
        state.procs.lock().unwrap().last_scan = Some(Instant::now());
        refresh_process_map(&app); // a resposta chega em instantes; por ora usa o mapa anterior
    }

    let mut guard = state.procs.lock().unwrap();
    let ps = &mut *guard;
    let mut list: Vec<Pid> = ps.all.iter().map(|p| Pid::from_u32(*p)).collect();
    list.extend(me);
    ps.sys.refresh_processes_specifics(ProcessesToUpdate::Some(&list), true, ProcessRefreshKind::nothing().with_memory().with_cpu());

    let mut total = 0f64;
    let mut total_cpu = 0f64;
    let mut per: HashMap<&str, (f64, f64)> = HashMap::new();
    for pid in &list {
        let Some(p) = ps.sys.process(*pid) else { continue };
        let mem = p.memory() as f64 / 1_048_576.0;
        let cpu = p.cpu_usage() as f64 / ncpu;
        total += mem;
        total_cpu += cpu;
        if let Some(acc) = ps.renderers.get(&pid.as_u32()) {
            let e = per.entry(acc.as_str()).or_default();
            e.0 += mem;
            e.1 += cpu;
        }
    }
    let items = ids
        .iter()
        .filter_map(|id| per.get(id.as_str()).map(|(m, c)| AccMetric { id: id.clone(), mem_mb: *m, cpu: *c }))
        .collect();
    Ok(Metrics { items, total_mb: total, total_cpu })
}

#[derive(Serialize, Default)]
struct Probe {
    /// a página respondeu (se não respondeu em 8 s, está travada)
    alive: bool,
    online: bool,
    url: String,
    title: String,
    /// texto de queda encontrado na página
    hit: Option<String>,
    /// gatilhos de alerta que apareceram na tela
    triggers: Vec<String>,
    /// dados do jogo lidos da tela (nome -> texto)
    fields: HashMap<String, String>,
    /// tem um campo de senha vazio na tela (tela de login)
    login_form: bool,
    /// a placa de vídeo apagou o desenho do jogo (tela branca ou preta) e ele não voltou
    gl_lost: bool,
}

#[derive(Deserialize, Serialize)]
struct FieldSel {
    name: String,
    sel: String,
}

/// "Cutuca" a página da conta: confere se o JS responde, se tem internet, se aparece algum
/// texto de queda ou gatilho de alerta, lê os dados do jogo e vê se está na tela de login.
#[tauri::command]
async fn probe(
    app: AppHandle,
    id: String,
    words: Vec<String>,
    #[allow(unused_variables)] triggers: Option<Vec<String>>,
    fields: Option<Vec<FieldSel>>,
) -> Result<Probe, String> {
    let wv = app.get_webview(&acc_label(&id)).ok_or("conta não está aberta")?;
    let clean = |v: Vec<String>| -> Vec<String> { v.into_iter().map(|w| w.trim().to_lowercase()).filter(|w| !w.is_empty()).collect() };
    let words_json = serde_json::to_string(&clean(words)).unwrap();
    let trig_json = serde_json::to_string(&clean(triggers.unwrap_or_default())).unwrap();
    let fields_json = serde_json::to_string(&fields.unwrap_or_default()).unwrap();
    let js = format!(
        "(function(){{try{{var t=((document.body&&document.body.innerText)||'').slice(0,30000).toLowerCase();\
var k={words_json},h=null;for(var i=0;i<k.length;i++){{if(t.indexOf(k[i])>=0){{h=k[i];break;}}}}\
var g={trig_json},th=[];for(var j=0;j<g.length;j++){{if(t.indexOf(g[j])>=0)th.push(g[j]);}}\
var fs={fields_json},fv={{}};for(var m=0;m<fs.length;m++){{try{{var e=document.querySelector(fs[m].sel);\
if(e)fv[fs[m].name]=((e.innerText||e.textContent||'')+'').trim().slice(0,100);}}catch(x){{}}}}\
var lf=[].slice.call(document.querySelectorAll('input[type=password]')).some(function(e){{return e.offsetParent!==null&&!e.value}});\
var gl=false;try{{gl=!!(window.__ibxLost&&window.__ibxLost());}}catch(x){{}}\
return JSON.stringify({{u:location.href,t:document.title,o:navigator.onLine,h:h,g:th,f:fv,l:lf,c:gl}});}}\
catch(e){{return JSON.stringify({{u:'',t:'',o:true,h:null,g:[],f:{{}},l:false}});}}}})()"
    );
    let (tx, rx) = std::sync::mpsc::channel::<String>();
    wv.eval_with_callback(js, move |res| {
        let _ = tx.send(res);
    })
    .map_err(|e| e.to_string())?;
    let got = tauri::async_runtime::spawn_blocking(move || rx.recv_timeout(Duration::from_secs(8)).ok()).await.ok().flatten();
    let Some(raw) = got else {
        return Ok(Probe { alive: false, online: true, ..Default::default() });
    };
    // o resultado vem serializado em JSON (uma string JSON dentro de outra)
    let inner: String = serde_json::from_str(&raw).unwrap_or(raw);
    let v: serde_json::Value = serde_json::from_str(&inner).unwrap_or_default();
    Ok(Probe {
        alive: true,
        online: v["o"].as_bool().unwrap_or(true),
        url: v["u"].as_str().unwrap_or_default().to_string(),
        title: v["t"].as_str().unwrap_or_default().to_string(),
        hit: v["h"].as_str().map(str::to_string),
        triggers: v["g"].as_array().map(|a| a.iter().filter_map(|x| x.as_str().map(str::to_string)).collect()).unwrap_or_default(),
        fields: v["f"]
            .as_object()
            .map(|o| o.iter().filter_map(|(k, x)| x.as_str().map(|s| (k.clone(), s.to_string()))).collect())
            .unwrap_or_default(),
        login_form: v["l"].as_bool().unwrap_or(false),
        gl_lost: v["c"].as_bool().unwrap_or(false),
    })
}

#[derive(Deserialize)]
struct AlertCfg {
    windows: bool,
    #[serde(default)]
    discord: String,
    #[serde(default)]
    telegram_token: String,
    #[serde(default)]
    telegram_chat: String,
}

/// Manda um alerta: notificação do Windows, webhook do Discord e/ou bot do Telegram.
/// Com `shot_of`, tira um print da conta e manda junto (Discord/Telegram).
#[tauri::command]
async fn alert(app: AppHandle, title: String, body: String, cfg: AlertCfg, shot_of: Option<String>) -> Result<(), String> {
    if cfg.windows {
        let _ = app.notification().builder().title(&title).body(&body).show();
    }
    let discord = cfg.discord.trim().to_string();
    let (tg_token, tg_chat) = (cfg.telegram_token.trim().to_string(), cfg.telegram_chat.trim().to_string());
    if !discord.is_empty()
        && !(discord.starts_with("https://discord.com/api/webhooks/") || discord.starts_with("https://discordapp.com/api/webhooks/"))
    {
        return Err("o link do Discord precisa ser um webhook (https://discord.com/api/webhooks/...)".into());
    }
    if !tg_token.is_empty() && !tg_token.chars().all(|c| c.is_ascii_alphanumeric() || c == ':' || c == '_' || c == '-') {
        return Err("token do Telegram inválido".into());
    }
    let remote = !discord.is_empty() || (!tg_token.is_empty() && !tg_chat.is_empty());
    let png = match (&shot_of, remote) {
        (Some(id), true) => extras::capture_png(&app, id).await,
        _ => None,
    };
    if remote {
        extras::send_remote(discord, tg_token, tg_chat, title, body, png);
    }
    Ok(())
}

#[tauri::command]
fn autostart_get(app: AppHandle) -> bool {
    app.autolaunch().is_enabled().unwrap_or(false)
}

#[tauri::command]
fn autostart_set(app: AppHandle, on: bool) -> Result<(), String> {
    let al = app.autolaunch();
    if on { al.enable() } else { al.disable() }.map_err(|e| e.to_string())
}

#[tauri::command]
fn set_close_to_tray(state: tauri::State<'_, AppState>, on: bool) {
    state.close_to_tray.store(on, Ordering::Relaxed);
}

/// Abre um atalho do jogo (wiki, mercado, live...) numa janela usando o login da conta.
#[tauri::command]
async fn open_extra(
    app: AppHandle,
    state: tauri::State<'_, AppState>,
    id: String,
    title: String,
    url: String,
    block_ads: bool,
) -> Result<(), String> {
    check_id(&id)?;
    let url = parse_url(&url)?;
    let _ = block_ads;
    let args = global_args(&app);
    let n = state.extra_seq.fetch_add(1, Ordering::Relaxed);
    WebviewWindowBuilder::new(&app, format!("x-{id}-{n}"), WebviewUrl::External(url))
        .title(format!("{title} — IdleBox"))
        .inner_size(1000.0, 740.0)
        .profile_identifier(profile_id(&id))
        .additional_browser_args(&args)
        .build()
        .map_err(|e| e.to_string())?;
    Ok(())
}

/// Teclas dos atalhos globais (a pessoa escolhe nas Configurações).
#[derive(Deserialize, Clone)]
struct HotkeyCfg {
    /// mostra/esconde o IdleBox (ex.: "ctrl+alt+h")
    toggle: String,
    /// volta pra grade (ex.: "ctrl+alt+0")
    grid: String,
    /// modificador das contas 1…9 (ex.: "ctrl+alt")
    modifier: String,
}

fn combo_ok(c: &str) -> bool {
    !c.is_empty() && c.len() <= 40 && c.chars().all(|ch| ch.is_ascii_alphanumeric() || ch == '+')
}

/// Registra os atalhos. Devolve os que não deu pra registrar (inválidos ou já usados por outro programa).
fn register_hotkeys(app: &AppHandle, k: &HotkeyCfg) -> Vec<String> {
    use tauri_plugin_global_shortcut::{GlobalShortcutExt, ShortcutState};
    let gs = app.global_shortcut();
    let mut failed = Vec::new();
    let modifier = k.modifier.trim().trim_end_matches('+').to_lowercase();
    if combo_ok(&modifier) {
        for n in 1..=9i32 {
            let combo = format!("{modifier}+{n}");
            let r = gs.on_shortcut(combo.as_str(), move |app, _sc, ev| {
                if ev.state == ShortcutState::Pressed {
                    show_main(app);
                    let _ = app.emit("hotkey", n);
                }
            });
            if r.is_err() {
                failed.push(combo);
            }
        }
    } else if !modifier.is_empty() {
        failed.push(format!("{modifier}+1…9"));
    }
    let grid = k.grid.trim().to_lowercase();
    if combo_ok(&grid) {
        let r = gs.on_shortcut(grid.as_str(), |app, _sc, ev| {
            if ev.state == ShortcutState::Pressed {
                show_main(app);
                let _ = app.emit("hotkey", 0);
            }
        });
        if r.is_err() {
            failed.push(grid);
        }
    }
    let toggle = k.toggle.trim().to_lowercase();
    if combo_ok(&toggle) {
        let r = gs.on_shortcut(toggle.as_str(), |app, _sc, ev| {
            if ev.state == ShortcutState::Pressed {
                let visible = app.get_window("main").and_then(|w| w.is_visible().ok()).unwrap_or(false);
                if visible {
                    if let Some(w) = app.get_window("main") {
                        let _ = w.hide();
                    }
                } else {
                    show_main(app);
                }
            }
        });
        if r.is_err() {
            failed.push(toggle);
        }
    }
    failed
}

#[tauri::command]
fn set_hotkeys(app: AppHandle, on: bool, keys: Option<HotkeyCfg>) -> Vec<String> {
    use tauri_plugin_global_shortcut::GlobalShortcutExt;
    let _ = app.global_shortcut().unregister_all();
    if !on {
        return Vec::new();
    }
    let k = keys.unwrap_or(HotkeyCfg { toggle: "ctrl+alt+h".into(), grid: "ctrl+alt+0".into(), modifier: "ctrl+alt".into() });
    register_hotkeys(&app, &k)
}

/// Sai do app. Se em 3 s ele ainda não fechou (alguma coisa travada), encerra o processo à força;
/// os processos do WebView2 (msedgewebview2.exe) fecham junto com ele.
fn quit_now(app: &AppHandle) {
    std::thread::spawn(|| {
        std::thread::sleep(Duration::from_secs(3));
        std::process::exit(0);
    });
    app.exit(0);
}

pub(crate) fn show_main(app: &AppHandle) {
    if let Some(w) = app.get_window("main") {
        let _ = w.show();
        let _ = w.unminimize();
        let _ = w.set_focus();
    }
    pause_views(app, false);
}

/// Minimizou/foi pra bandeja (on) ou voltou (off). Escondidas, as contas param de desenhar, mas
/// seguem rodando. Ao voltar, a interface reaplica a grade (evento "views-resumed").
pub(crate) fn pause_views(app: &AppHandle, on: bool) {
    let Some(st) = app.try_state::<AppState>() else { return };
    if st.paused.swap(on, Ordering::Relaxed) == on {
        return;
    }
    if on {
        for (label, wv) in app.webviews() {
            if label.starts_with("acc-") {
                let _ = wv.hide();
            }
        }
        st.views.lock().unwrap().clear(); // ao voltar, reaplica tudo
    } else {
        let _ = app.emit("views-resumed", ());
    }
}

fn build_tray(app: &tauri::App) -> tauri::Result<()> {
    let show = MenuItem::with_id(app, "show", "Abrir IdleBox", true, None::<&str>)?;
    let mute = MenuItem::with_id(app, "mute", "Silenciar / ativar som de tudo", true, None::<&str>)?;
    let sep = PredefinedMenuItem::separator(app)?;
    let quit = MenuItem::with_id(app, "quit", "Sair (desliga todas as contas)", true, None::<&str>)?;
    let menu = Menu::with_items(app, &[&show, &mute, &sep, &quit])?;
    let mut tb = TrayIconBuilder::with_id("main")
        .tooltip("IdleBox — contas rodando")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_menu_event(|app, ev| match ev.id().as_ref() {
            "show" => show_main(app),
            "mute" => {
                let _ = app.emit("tray-mute", ());
            }
            "quit" => quit_now(app),
            _ => {}
        })
        .on_tray_icon_event(|tray, ev| {
            if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = ev {
                show_main(tray.app_handle());
            }
        });
    if let Some(icon) = app.default_window_icon() {
        tb = tb.icon(icon.clone());
    }
    tb.build(app)?;
    Ok(())
}

#[tauri::command]
async fn clear_profile(app: AppHandle, id: String) -> Result<(), String> {
    check_id(&id)?;
    // o WebView2 demora um pouco pra soltar o perfil depois de fechar a conta
    #[cfg(windows)]
    {
        let mut last = String::new();
        for _ in 0..10 {
            match app.remove_profile(profile_id(&id)).await {
                Ok(()) => return Ok(()),
                Err(e) => last = e.to_string(),
            }
            sleep_ms(500).await;
        }
        Err(format!("não consegui apagar o login agora ({last})"))
    }
    #[cfg(not(windows))]
    {
        let _ = app;
        Ok(())
    }
}

fn main() {
    update::cleanup_old();
    let start_hidden = std::env::args().any(|a| a == "--minimizado");
    tauri::Builder::default()
        // abrir o app de novo só traz a janela pra frente (duas cópias brigariam pelos mesmos perfis)
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| show_main(app)))
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_global_shortcut::Builder::new().build())
        .plugin(tauri_plugin_autostart::init(
            tauri_plugin_autostart::MacosLauncher::LaunchAgent,
            Some(vec!["--minimizado"]),
        ))
        .manage(AppState { close_to_tray: AtomicBool::new(true), ..Default::default() })
        .setup(move |app| {
            // argumentos do navegador (iguais pra todos, senão o WebView2 não deixa dividir o mesmo navegador)
            let cfg = load_config(app.handle().clone());
            let block_ads = cfg["settings"]["blockAds"].as_bool().unwrap_or(true);
            let gpu_mode = cfg["settings"]["gpuMode"].as_str().unwrap_or("normal");
            *app.state::<AppState>().args.lock().unwrap() = browser_args(block_ads, gpu_mode);
            // a 0.4.0 guardava uma pasta de navegador por conta: não é mais usada
            if let Ok(old) = local_root(app.handle()).map(|d| d.join("perfis")) {
                std::thread::spawn(move || { let _ = std::fs::remove_dir_all(old); });
            }
            let ui_args = global_args(app.handle());

            let win = tauri::window::WindowBuilder::new(app, "main")
                .title("IdleBox")
                .inner_size(1600.0, 950.0)
                .min_inner_size(900.0, 600.0)
                .visible(!start_hidden)
                .build()?;
            let size = win.inner_size()?.to_logical::<f64>(win.scale_factor()?);
            let ui = win.add_child(
                WebviewBuilder::new("ui", WebviewUrl::App("index.html".into()))
                    .additional_browser_args(&ui_args)
                    .auto_resize(),
                LogicalPosition::new(0.0, 0.0),
                size,
            )?;
            gpu::watch(app.handle(), &ui);
            if start_hidden {
                pause_views(app.handle(), true);
            }
            if !start_hidden {
                let _ = win.maximize();
            }
            build_tray(app)?;

            let handle = app.handle().clone();
            let w2 = win.clone();
            win.on_window_event(move |ev| match ev {
                // fechar no X: vai pra bandeja e as contas continuam rodando
                WindowEvent::CloseRequested { api, .. } => {
                    let to_tray = handle.state::<AppState>().close_to_tray.load(Ordering::Relaxed);
                    if to_tray {
                        api.prevent_close();
                        let _ = w2.hide();
                        pause_views(&handle, true);
                    }
                }
                // minimizou ou voltou do minimizado
                WindowEvent::Resized(_) => {
                    let min = w2.is_minimized().unwrap_or(false);
                    let shown = w2.is_visible().unwrap_or(true);
                    pause_views(&handle, min || !shown);
                }
                WindowEvent::Destroyed => handle.exit(0),
                _ => {}
            });
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            load_config, save_config, open_account, close_account, layout, reload, set_zoom,
            set_muted, optimize, detach, close_detached, metrics, clear_profile, probe, alert,
            autostart_get, autostart_set, set_close_to_tray, open_extra,
            update::check_update, update::install_update, update::app_version, update::open_releases, update::changelog,
            set_hotkeys, extras::vault_set, extras::vault_list, extras::vault_delete, extras::vault_fill,
            extras::pick_element, extras::export_config, extras::import_config, extras::diagnostics,
            extras::open_repo_url, extras::open_issue,
            mini::mini_bar, mini::mini_resize, mini::mini_focus, mirror::mirror_start, mirror::mirror_stop
        ])
        .run(tauri::generate_context!())
        .expect("erro ao iniciar o IdleBox");
}

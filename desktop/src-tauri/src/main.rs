#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

//! Krul Idle — navegador só pra jogos idle.
//! Cada conta roda num WebView2 próprio, com pasta de perfil própria
//! (login/cookies separados) e processo próprio do navegador.

mod update;

use std::{
    collections::HashMap,
    path::{PathBuf, MAIN_SEPARATOR},
    sync::{
        atomic::{AtomicBool, AtomicU32, Ordering},
        Mutex,
    },
    time::{Duration, Instant},
};

use serde::{Deserialize, Serialize};
use sysinfo::{Pid, ProcessRefreshKind, ProcessesToUpdate, System, UpdateKind};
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
--disable-backgrounding-occluded-windows";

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

/// Cache de processos: pid -> conta. Só faz a varredura completa (cara) de vez em quando.
#[derive(Default)]
struct ProcCache {
    sys: System,
    pids: HashMap<Pid, String>,
    last_scan: Option<Instant>,
}

#[derive(Default)]
struct AppState {
    procs: Mutex<ProcCache>,
    /// alguma conta abriu/fechou: força nova varredura de processos
    dirty: AtomicBool,
    views: Mutex<HashMap<String, ViewState>>,
    /// argumentos usados quando a conta abriu (WebView2 exige os mesmos args pro mesmo perfil)
    args: Mutex<HashMap<String, String>>,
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

/// Pasta local do app (%LOCALAPPDATA%\\com.krul.idle). Perfis de navegador não devem ir pro Roaming.
fn local_root(app: &AppHandle) -> Result<PathBuf, String> {
    app.path().app_local_data_dir().map_err(|e| e.to_string())
}

fn profiles_root(app: &AppHandle) -> Result<PathBuf, String> {
    Ok(local_root(app)?.join("perfis"))
}

fn profile_dir(app: &AppHandle, id: &str) -> Result<PathBuf, String> {
    let d = profiles_root(app)?.join(id);
    std::fs::create_dir_all(&d).map_err(|e| e.to_string())?;
    Ok(d)
}

fn browser_args(block_ads: bool) -> String {
    let mut a = BASE_ARGS.to_string();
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
    let window = app.get_window("main").ok_or("janela principal não encontrada")?;
    let dir = profile_dir(&app, &id)?;
    let args = {
        let mut map = state.args.lock().unwrap();
        // se o perfil ainda pode estar vivo (ex.: janela destacada), reaproveita os mesmos args
        map.entry(id.clone()).or_insert_with(|| browser_args(block_ads)).clone()
    };

    let mut last_err = String::new();
    for attempt in 0..5 {
        if attempt > 0 {
            sleep_ms(700).await;
        }
        let (app2, id2) = (app.clone(), id.clone());
        let builder = WebviewBuilder::new(acc_label(&id), WebviewUrl::External(url.clone()))
            .data_directory(dir.clone())
            .additional_browser_args(&args)
            .zoom_hotkeys_enabled(true)
            .on_navigation(move |u| {
                remember_url(&app2, &id2, u);
                true
            });
        match window.add_child(builder, LogicalPosition::new(OFFSCREEN, OFFSCREEN), LogicalSize::new(800.0, 600.0)) {
            Ok(wv) => {
                let _ = wv.set_zoom(zoom.clamp(0.25, 3.0));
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
    // na próxima vez que ligar, usa os args atuais (ex.: bloqueio de anúncio ligado/desligado)
    state.args.lock().unwrap().remove(&id);
    forget_view(&app, &id);
    mark_dirty(&app);
    Ok(())
}

/// Posiciona os webviews das contas em cima das células da grade da interface.
/// Contas fora da grade: no modo econômico param de desenhar (o jogo continua rodando)
/// e sempre ficam em memória baixa.
#[tauri::command]
fn layout(app: AppHandle, state: tauri::State<'_, AppState>, rects: Vec<Rect>, eco: bool) {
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
        let prev = views.get(&label).copied();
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
        } else if eco {
            let _ = wv.hide(); // para de desenhar, economiza CPU/GPU
        } else {
            // fora da tela continua desenhando (pra jogo que depende de animação)
            let _ = wv.show();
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
) -> Result<(), String> {
    check_id(&id)?;
    let url = parse_url(&url)?;
    if let Some(w) = app.get_webview(&acc_label(&id)) {
        let _ = w.close();
    }
    let dir = profile_dir(&app, &id)?;
    let args = state.args.lock().unwrap().entry(id.clone()).or_insert_with(|| browser_args(block_ads)).clone();
    let (app2, id2) = (app.clone(), id.clone());
    let win = WebviewWindowBuilder::new(&app, win_label(&id), WebviewUrl::External(url.clone()))
        .title(format!("{name} — Krul Idle"))
        .inner_size(1100.0, 760.0)
        .data_directory(dir)
        .additional_browser_args(&args)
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

/// Memória/CPU por conta: soma os processos do WebView2 que usam a pasta de perfil da conta.
/// Varredura completa (lendo a linha de comando de todos os processos) só a cada 15 s
/// ou quando alguma conta abriu/fechou; no resto do tempo atualiza só os pids já conhecidos.
#[tauri::command]
async fn metrics(app: AppHandle, state: tauri::State<'_, AppState>, ids: Vec<String>) -> Result<Metrics, String> {
    let ncpu = std::thread::available_parallelism().map(|n| n.get()).unwrap_or(1) as f64;
    let me = sysinfo::get_current_pid().ok();
    let mut pc = state.procs.lock().unwrap();
    let pc = &mut *pc;

    let dirty = state.dirty.swap(false, Ordering::Relaxed);
    let stale = pc.last_scan.map_or(true, |t| t.elapsed() > Duration::from_secs(15));
    if dirty || stale {
        let base = local_root(&app)?.to_string_lossy().to_lowercase();
        let root = profiles_root(&app)?.to_string_lossy().to_lowercase();
        pc.sys.refresh_processes_specifics(
            ProcessesToUpdate::All,
            true,
            ProcessRefreshKind::nothing().with_memory().with_cpu().with_cmd(UpdateKind::OnlyIfNotSet),
        );
        pc.pids.clear();
        let sep = MAIN_SEPARATOR;
        for (pid, p) in pc.sys.processes() {
            let name = p.name().to_string_lossy().to_lowercase();
            if !(name.contains("msedgewebview2") || name.contains("webkit")) {
                continue;
            }
            let cmd = p.cmd().iter().map(|s| s.to_string_lossy()).collect::<Vec<_>>().join(" ").to_lowercase();
            if !cmd.contains(&base) {
                continue;
            }
            // processos da interface (EBWebView do app) contam só no total
            let Some(pos) = cmd.find(&root) else {
                pc.pids.insert(*pid, String::new());
                continue;
            };
            // ...\perfis\<id>\EBWebView  -> pega o <id>
            let rest = &cmd[pos + root.len()..];
            let rest = rest.strip_prefix(sep).unwrap_or(rest);
            let id: String = rest.chars().take_while(|c| *c != sep && *c != '"' && *c != ' ').collect();
            if !id.is_empty() {
                pc.pids.insert(*pid, id);
            }
        }
        pc.last_scan = Some(Instant::now());
    } else {
        let mut list: Vec<Pid> = pc.pids.keys().copied().collect();
        list.extend(me);
        pc.sys.refresh_processes_specifics(
            ProcessesToUpdate::Some(&list),
            true,
            ProcessRefreshKind::nothing().with_memory().with_cpu(),
        );
    }

    let wanted: HashMap<String, &String> = ids.iter().map(|i| (i.to_lowercase(), i)).collect();
    let mut per: HashMap<String, (f64, f64)> = HashMap::new();
    let mut total = 0f64;
    let mut total_cpu = 0f64;
    if let Some(p) = me.and_then(|m| pc.sys.process(m)) {
        total += p.memory() as f64 / 1_048_576.0;
        total_cpu += p.cpu_usage() as f64 / ncpu;
    }
    for (pid, id) in &pc.pids {
        let Some(p) = pc.sys.process(*pid) else { continue };
        let mem = p.memory() as f64 / 1_048_576.0;
        let cpu = p.cpu_usage() as f64 / ncpu;
        total += mem;
        total_cpu += cpu;
        if let Some(orig) = wanted.get(id) {
            let e = per.entry((*orig).clone()).or_default();
            e.0 += mem;
            e.1 += cpu;
        }
    }
    let items = per.into_iter().map(|(id, (mem_mb, cpu))| AccMetric { id, mem_mb, cpu }).collect();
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
}

/// "Cutuca" a página da conta: confere se o JS responde, se tem internet
/// e se aparece algum texto de queda ("desconectado", página de erro etc.).
#[tauri::command]
async fn probe(app: AppHandle, id: String, words: Vec<String>) -> Result<Probe, String> {
    let wv = app.get_webview(&acc_label(&id)).ok_or("conta não está aberta")?;
    let words: Vec<String> = words.into_iter().map(|w| w.trim().to_lowercase()).filter(|w| !w.is_empty()).collect();
    let words_json = serde_json::to_string(&words).unwrap();
    let js = format!(
        "(function(){{try{{var t=((document.body&&document.body.innerText)||'').slice(0,30000).toLowerCase();\
var k={words_json},h=null;for(var i=0;i<k.length;i++){{if(t.indexOf(k[i])>=0){{h=k[i];break;}}}}\
return JSON.stringify({{u:location.href,t:document.title,o:navigator.onLine,h:h}});}}catch(e){{return JSON.stringify({{u:'',t:'',o:true,h:null}});}}}})()"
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
#[tauri::command]
fn alert(app: AppHandle, title: String, body: String, cfg: AlertCfg) -> Result<(), String> {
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
    // rede fora da thread principal
    std::thread::spawn(move || {
        if !discord.is_empty() {
            let _ = ureq::post(&discord).send_json(serde_json::json!({
                "username": "Krul Idle",
                "content": format!("**{title}**\n{body}"),
            }));
        }
        if !tg_token.is_empty() && !tg_chat.is_empty() {
            let _ = ureq::post(&format!("https://api.telegram.org/bot{tg_token}/sendMessage"))
                .send_json(serde_json::json!({ "chat_id": tg_chat, "text": format!("{title}\n{body}") }));
        }
    });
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
    let dir = profile_dir(&app, &id)?;
    let args = state.args.lock().unwrap().entry(id.clone()).or_insert_with(|| browser_args(block_ads)).clone();
    let n = state.extra_seq.fetch_add(1, Ordering::Relaxed);
    WebviewWindowBuilder::new(&app, format!("x-{id}-{n}"), WebviewUrl::External(url))
        .title(format!("{title} — Krul Idle"))
        .inner_size(1000.0, 740.0)
        .data_directory(dir)
        .additional_browser_args(&args)
        .build()
        .map_err(|e| e.to_string())?;
    Ok(())
}

fn show_main(app: &AppHandle) {
    if let Some(w) = app.get_window("main") {
        let _ = w.show();
        let _ = w.unminimize();
        let _ = w.set_focus();
    }
}

fn build_tray(app: &tauri::App) -> tauri::Result<()> {
    let show = MenuItem::with_id(app, "show", "Abrir Krul Idle", true, None::<&str>)?;
    let mute = MenuItem::with_id(app, "mute", "Silenciar / ativar som de tudo", true, None::<&str>)?;
    let sep = PredefinedMenuItem::separator(app)?;
    let quit = MenuItem::with_id(app, "quit", "Sair (desliga todas as contas)", true, None::<&str>)?;
    let menu = Menu::with_items(app, &[&show, &mute, &sep, &quit])?;
    let mut tb = TrayIconBuilder::with_id("main")
        .tooltip("Krul Idle — contas rodando")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_menu_event(|app, ev| match ev.id().as_ref() {
            "show" => show_main(app),
            "mute" => {
                let _ = app.emit("tray-mute", ());
            }
            "quit" => app.exit(0),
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
    let dir = profiles_root(&app)?.join(&id);
    // o WebView2 demora um pouco pra soltar os arquivos depois de fechar
    for _ in 0..10 {
        if !dir.exists() || std::fs::remove_dir_all(&dir).is_ok() {
            return Ok(());
        }
        std::thread::sleep(Duration::from_millis(500));
    }
    Err("não consegui apagar a pasta do perfil (ainda em uso)".into())
}

fn main() {
    update::cleanup_old();
    let start_hidden = std::env::args().any(|a| a == "--minimizado");
    tauri::Builder::default()
        // abrir o app de novo só traz a janela pra frente (duas cópias brigariam pelos mesmos perfis)
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| show_main(app)))
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_autostart::init(
            tauri_plugin_autostart::MacosLauncher::LaunchAgent,
            Some(vec!["--minimizado"]),
        ))
        .manage(AppState { close_to_tray: AtomicBool::new(true), ..Default::default() })
        .setup(move |app| {
            let win = tauri::window::WindowBuilder::new(app, "main")
                .title("Krul Idle")
                .inner_size(1600.0, 950.0)
                .min_inner_size(900.0, 600.0)
                .visible(!start_hidden)
                .build()?;
            let size = win.inner_size()?.to_logical::<f64>(win.scale_factor()?);
            win.add_child(
                WebviewBuilder::new("ui", WebviewUrl::App("index.html".into())).auto_resize(),
                LogicalPosition::new(0.0, 0.0),
                size,
            )?;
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
                    }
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
            update::check_update, update::install_update, update::app_version
        ])
        .run(tauri::generate_context!())
        .expect("erro ao iniciar o Krul Idle");
}

//! Barra mínima: uma janelinha sempre por cima com as bolinhas de status das contas e o ouro/h.
//! A interface principal manda o estado pelo evento "mini-state"; clicar numa conta mostra ela.

use serde::Serialize;
use tauri::{AppHandle, Emitter, LogicalSize, Manager, WebviewUrl, WebviewWindowBuilder, WindowEvent};

const LABEL: &str = "mini";

#[derive(Serialize, Clone)]
struct Pos {
    x: f64,
    y: f64,
}

/// Liga/desliga a barra. `x`/`y` = posição salva (em pixels lógicos); sem ela, fica no topo, no meio da tela.
/// Precisa ser `async`: criar janela num comando síncrono trava a thread principal no Windows
/// (aí o app parava de posicionar/esconder as contas).
#[tauri::command]
pub async fn mini_bar(app: AppHandle, on: bool, x: Option<f64>, y: Option<f64>, width: Option<f64>) -> Result<(), String> {
    if !on {
        if let Some(w) = app.get_webview_window(LABEL) {
            let _ = w.close();
        }
        return Ok(());
    }
    if let Some(w) = app.get_webview_window(LABEL) {
        let _ = w.show();
        return Ok(());
    }
    let width = width.unwrap_or(260.0).clamp(120.0, 1400.0);
    let (px, py) = match (x, y) {
        (Some(x), Some(y)) => (x, y),
        _ => {
            let m = app.primary_monitor().ok().flatten();
            let (sw, scale) = m.map(|m| (m.size().width as f64, m.scale_factor())).unwrap_or((1920.0, 1.0));
            ((sw / scale - width) / 2.0, 6.0)
        }
    };
    let args = crate::global_args(&app);
    let win = WebviewWindowBuilder::new(&app, LABEL, WebviewUrl::App("mini.html".into()))
        .title("IdleBox · barra mínima")
        .inner_size(width, 34.0)
        .position(px, py)
        .decorations(false)
        .transparent(true)
        .shadow(false)
        .always_on_top(true)
        .skip_taskbar(true)
        .resizable(false)
        .focused(false)
        .additional_browser_args(&args)
        .build()
        .map_err(|e| e.to_string())?;
    let app2 = app.clone();
    let w2 = win.clone();
    win.on_window_event(move |ev| match ev {
        WindowEvent::Moved(p) => {
            let scale = w2.scale_factor().unwrap_or(1.0);
            let _ = app2.emit("mini-moved", Pos { x: p.x as f64 / scale, y: p.y as f64 / scale });
        }
        WindowEvent::Destroyed => {
            let _ = app2.emit("mini-closed", ());
        }
        _ => {}
    });
    Ok(())
}

/// A barra pede o tamanho certo pro conteúdo.
#[tauri::command]
pub fn mini_resize(app: AppHandle, width: f64) {
    if let Some(w) = app.get_webview_window(LABEL) {
        let _ = w.set_size(LogicalSize::new(width.clamp(120.0, 1400.0), 34.0));
    }
}

/// Clique numa conta da barra: mostra o IdleBox com ela em destaque.
#[tauri::command]
pub fn mini_focus(app: AppHandle, id: String) {
    crate::show_main(&app);
    let _ = app.emit("focus-account", id);
}

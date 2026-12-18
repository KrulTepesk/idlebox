//! Diagnóstico da placa de vídeo do navegador: o WebView2 avisa quando um processo dele cai
//! (o da placa de vídeo, quando reinicia, faz o app inteiro piscar branco). O aviso vai pra
//! interface com o motivo, pra mostrar no IdleBox e sugerir o modo de vídeo certo.

use serde::Serialize;
use tauri::AppHandle;

#[derive(Serialize, Clone)]
#[cfg_attr(not(windows), allow(dead_code))]
pub struct Failed {
    /// tipo de processo (6 = placa de vídeo, 0 = navegador, 1 = página...)
    kind: i32,
    /// motivo (0 = inesperado, 1 = travou, 2 = fechado, 3 = falhou, 5 = sem memória...)
    reason: i32,
    code: i32,
}

/// Modo de vídeo escolhido em Configurações (vale ao abrir o app).
pub fn mode_args(mode: &str) -> &'static str {
    match mode {
        // não deixa o navegador derrubar a placa de vídeo quando ela demora pra responder
        // (acontece depois de muito tempo minimizado ou com a tela desligada)
        "estavel" => " --disable-gpu-watchdog",
        // outro jeito de desenhar (OpenGL em vez de Direct3D 11): contorna problemas de driver
        "alternativo" => " --use-angle=gl --disable-gpu-watchdog",
        // sem placa de vídeo: tudo desenhado pelo processador
        "cpu" => " --disable-gpu --disable-gpu-compositing",
        _ => "",
    }
}

/// Registra o aviso de processo caído no webview da interface (o navegador é um só pro app todo).
pub fn watch(app: &AppHandle, wv: &tauri::Webview) {
    #[cfg(windows)]
    {
        let app = app.clone();
        let _ = wv.with_webview(move |pw| unsafe { watch_platform(app, pw) });
    }
    #[cfg(not(windows))]
    {
        let _ = (app, wv);
    }
}

#[cfg(windows)]
unsafe fn watch_platform(app: AppHandle, pw: tauri::webview::PlatformWebview) {
    use tauri::Emitter;
    use webview2_com::Microsoft::Web::WebView2::Win32::{
        ICoreWebView2ProcessFailedEventArgs2, COREWEBVIEW2_PROCESS_FAILED_KIND, COREWEBVIEW2_PROCESS_FAILED_REASON,
    };
    use webview2_com::ProcessFailedEventHandler;
    use windows_core::Interface;
    unsafe {
        let Ok(core) = pw.controller().CoreWebView2() else { return };
        let handler = ProcessFailedEventHandler::create(Box::new(move |_, args| {
            let Some(args) = args else { return Ok(()) };
            let mut kind = COREWEBVIEW2_PROCESS_FAILED_KIND::default();
            args.ProcessFailedKind(&mut kind)?;
            let mut reason = COREWEBVIEW2_PROCESS_FAILED_REASON::default();
            let mut code = 0i32;
            if let Ok(a2) = args.cast::<ICoreWebView2ProcessFailedEventArgs2>() {
                let _ = a2.Reason(&mut reason);
                let _ = a2.ExitCode(&mut code);
            }
            let _ = app.emit("process-failed", Failed { kind: kind.0, reason: reason.0, code });
            Ok(())
        }));
        let mut token = 0i64;
        let _ = core.add_ProcessFailed(&handler, &mut token);
    }
}

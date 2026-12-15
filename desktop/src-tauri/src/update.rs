//! Atualização automática pelo GitHub (mesmo esquema do Bateria Tray):
//! o `versao.json` na raiz do repositório diz qual é a versão nova, de onde baixar
//! o .exe e o SHA-256 dele. O app baixa, confere o SHA-256, troca o próprio .exe e reinicia.

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use tauri::AppHandle;

const MANIFEST_URL: &str = "https://raw.githubusercontent.com/KrulTepesk/krul-idle/main/versao.json";
/// Só baixa de endereços do próprio repositório.
const ALLOWED_PREFIX: &str = "https://github.com/KrulTepesk/krul-idle/releases/download/";

#[derive(Deserialize, Clone)]
struct Asset {
    url: String,
    sha256: String,
}

#[derive(Deserialize, Clone)]
struct Manifest {
    versao: String,
    #[serde(default)]
    novidades: String,
    windows: Option<Asset>,
}

#[derive(Serialize)]
pub struct UpdateInfo {
    current: String,
    latest: String,
    available: bool,
    notes: String,
}

pub fn current_version() -> &'static str {
    env!("CARGO_PKG_VERSION")
}

fn parse_ver(v: &str) -> (u64, u64, u64) {
    let mut it = v.trim().trim_start_matches('v').split('.').map(|p| {
        p.chars().take_while(|c| c.is_ascii_digit()).collect::<String>().parse::<u64>().unwrap_or(0)
    });
    (it.next().unwrap_or(0), it.next().unwrap_or(0), it.next().unwrap_or(0))
}

fn fetch_manifest() -> Result<Manifest, String> {
    // parâmetro extra pra fugir do cache do GitHub (ele guarda o arquivo por ~5 min)
    let url = format!("{MANIFEST_URL}?t={}", std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0));
    ureq::get(&url)
        .header("User-Agent", "KrulIdle")
        .call()
        .map_err(|e| format!("sem conexão com o GitHub ({e})"))?
        .body_mut()
        .read_json::<Manifest>()
        .map_err(|e| format!("versao.json inválido ({e})"))
}

#[tauri::command]
pub async fn check_update() -> Result<UpdateInfo, String> {
    let m = tauri::async_runtime::spawn_blocking(fetch_manifest).await.map_err(|e| e.to_string())??;
    let available = m.windows.is_some() && parse_ver(&m.versao) > parse_ver(current_version());
    Ok(UpdateInfo { current: current_version().into(), latest: m.versao, available, notes: m.novidades })
}

#[tauri::command]
pub fn app_version() -> String {
    current_version().into()
}

/// Baixa a versão nova, confere o SHA-256, troca o .exe e reinicia o app.
#[tauri::command]
pub async fn install_update(app: AppHandle) -> Result<(), String> {
    let result = tauri::async_runtime::spawn_blocking(download_and_swap).await.map_err(|e| e.to_string())?;
    let exe = result?;
    relaunch_later(&exe)?;
    app.exit(0);
    Ok(())
}

fn download_and_swap() -> Result<std::path::PathBuf, String> {
    let m = fetch_manifest()?;
    if parse_ver(&m.versao) <= parse_ver(current_version()) {
        return Err("você já está na versão mais nova".into());
    }
    let asset = m.windows.ok_or("essa versão não tem .exe pra Windows")?;
    if !asset.url.starts_with(ALLOWED_PREFIX) {
        return Err("endereço de download fora do repositório oficial".into());
    }
    let bytes = ureq::get(&asset.url)
        .header("User-Agent", "KrulIdle")
        .call()
        .map_err(|e| format!("falha ao baixar ({e})"))?
        .body_mut()
        .with_config()
        .limit(300 * 1024 * 1024)
        .read_to_vec()
        .map_err(|e| format!("falha ao baixar ({e})"))?;
    let hash: String = Sha256::digest(&bytes).iter().map(|b| format!("{b:02x}")).collect();
    if !hash.eq_ignore_ascii_case(asset.sha256.trim()) {
        return Err("o arquivo baixado não confere (SHA-256 diferente). Tente de novo mais tarde.".into());
    }

    let exe = std::env::current_exe().map_err(|e| e.to_string())?;
    let dir = exe.parent().ok_or("pasta do app não encontrada")?;
    let new_path = dir.join("krul-idle.novo.exe");
    let old_path = exe.with_extension("antigo.exe");
    std::fs::write(&new_path, &bytes).map_err(|e| format!("não consegui salvar a atualização ({e})"))?;
    let _ = std::fs::remove_file(&old_path);
    // o Windows deixa renomear o .exe que está rodando (só não deixa apagar)
    std::fs::rename(&exe, &old_path).map_err(|e| format!("não consegui trocar o app ({e})"))?;
    if let Err(e) = std::fs::rename(&new_path, &exe) {
        let _ = std::fs::rename(&old_path, &exe); // desfaz
        return Err(format!("não consegui trocar o app ({e})"));
    }
    Ok(exe)
}

/// Abre o app de novo daqui a ~2 s (dá tempo desta cópia fechar e liberar a instância única).
#[cfg(windows)]
fn relaunch_later(exe: &std::path::Path) -> Result<(), String> {
    use std::os::windows::process::CommandExt;
    const CREATE_NO_WINDOW: u32 = 0x0800_0000;
    let cmd = format!("/C ping 127.0.0.1 -n 3 >nul & start \"\" \"{}\"", exe.display());
    std::process::Command::new("cmd")
        .raw_arg(cmd)
        .creation_flags(CREATE_NO_WINDOW)
        .spawn()
        .map(|_| ())
        .map_err(|e| e.to_string())
}

#[cfg(not(windows))]
fn relaunch_later(exe: &std::path::Path) -> Result<(), String> {
    std::process::Command::new(exe).spawn().map(|_| ()).map_err(|e| e.to_string())
}

/// Apaga o .exe antigo que sobrou da última atualização.
pub fn cleanup_old() {
    if let Ok(exe) = std::env::current_exe() {
        let _ = std::fs::remove_file(exe.with_extension("antigo.exe"));
        if let Some(dir) = exe.parent() {
            let _ = std::fs::remove_file(dir.join("krul-idle.novo.exe"));
        }
    }
}

//! Atualização automática pelo GitHub (mesmo esquema do Bateria Tray):
//! o `versao.json` na raiz do repositório diz qual é a versão nova, de onde baixar
//! o .exe e o SHA-256 dele. O app baixa, confere o SHA-256, troca o próprio .exe e reinicia.

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use tauri::AppHandle;

const MANIFEST_URL: &str = "https://raw.githubusercontent.com/KrulTepesk/idlebox/main/versao.json";
/// Só baixa de endereços do próprio repositório.
const ALLOWED_PREFIX: &str = "https://github.com/KrulTepesk/idlebox/releases/download/";
/// Página da versão mais nova (pra baixar na mão se a troca automática falhar).
const RELEASES_URL: &str = "https://github.com/KrulTepesk/idlebox/releases/latest";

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
        .header("User-Agent", "IdleBox")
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

/// Baixa a versão nova, confere o SHA-256, fecha o app e um ajudante troca o .exe e reabre.
#[tauri::command]
pub async fn install_update(app: AppHandle) -> Result<(), String> {
    let (exe, new_path) = tauri::async_runtime::spawn_blocking(download).await.map_err(|e| e.to_string())??;
    swap_after_exit(&exe, &new_path)?;
    app.exit(0);
    Ok(())
}

/// Baixa e confere a versão nova. Devolve (exe atual, exe novo baixado ao lado).
fn download() -> Result<(std::path::PathBuf, std::path::PathBuf), String> {
    let m = fetch_manifest()?;
    if parse_ver(&m.versao) <= parse_ver(current_version()) {
        return Err("você já está na versão mais nova".into());
    }
    let asset = m.windows.ok_or("essa versão não tem .exe pra Windows")?;
    if !asset.url.starts_with(ALLOWED_PREFIX) {
        return Err("endereço de download fora do repositório oficial".into());
    }
    let bytes = ureq::get(&asset.url)
        .header("User-Agent", "IdleBox")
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

    let exe = std::env::current_exe().map_err(|e| format!("não achei o próprio .exe ({e})"))?;
    let dir = exe.parent().ok_or("pasta do app não encontrada")?.to_path_buf();
    let new_path = dir.join("IdleBox.novo.exe");
    std::fs::write(&new_path, &bytes).map_err(|e| format!("não consegui salvar a atualização em {} ({e})", dir.display()))?;

    // dá um tempo pro antivírus olhar o arquivo e confere se ele continua lá
    std::thread::sleep(std::time::Duration::from_millis(2500));
    match std::fs::metadata(&new_path) {
        Ok(meta) if meta.len() == bytes.len() as u64 => Ok((exe, new_path)),
        _ => {
            let _ = std::fs::remove_file(&new_path);
            Err(ANTIVIRUS_MSG.into())
        }
    }
}

/// Ajudante invisível (PowerShell): espera o IdleBox fechar, troca o .exe e abre de novo.
/// Se a troca não der certo, abre a versão antiga (nada se perde).
#[cfg(windows)]
fn swap_after_exit(exe: &std::path::Path, new_path: &std::path::Path) -> Result<(), String> {
    use std::os::windows::process::CommandExt;
    const CREATE_NO_WINDOW: u32 = 0x0800_0000;
    let q = |p: &std::path::Path| format!("'{}'", p.display().to_string().replace('\'', "''"));
    let script = format!(
        "$ErrorActionPreference='SilentlyContinue'; \
         try {{ Wait-Process -Id {pid} -Timeout 30 }} catch {{}}; \
         for ($i = 0; $i -lt 20; $i++) {{ \
           try {{ Move-Item -LiteralPath {new} -Destination {exe} -Force -ErrorAction Stop; break }} \
           catch {{ Start-Sleep -Milliseconds 500 }} \
         }}; \
         Start-Process -FilePath {exe}",
        pid = std::process::id(),
        new = q(new_path),
        exe = q(exe),
    );
    // -EncodedCommand (UTF-16 em base64) aceita qualquer caractere no caminho (acentos, espaços, &)
    let utf16: Vec<u8> = script.encode_utf16().flat_map(|c| c.to_le_bytes()).collect();
    std::process::Command::new("powershell.exe")
        .args(["-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", &base64(&utf16)])
        .creation_flags(CREATE_NO_WINDOW)
        .spawn()
        .map(|_| ())
        .map_err(|e| format!("não consegui iniciar o ajudante da atualização ({e})"))
}

#[cfg(not(windows))]
fn swap_after_exit(exe: &std::path::Path, new_path: &std::path::Path) -> Result<(), String> {
    std::fs::rename(new_path, exe).map_err(|e| e.to_string())?;
    std::process::Command::new(exe).spawn().map(|_| ()).map_err(|e| e.to_string())
}

#[cfg(windows)]
fn base64(data: &[u8]) -> String {
    const T: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(data.len().div_ceil(3) * 4);
    for c in data.chunks(3) {
        let n = (c[0] as u32) << 16 | (*c.get(1).unwrap_or(&0) as u32) << 8 | *c.get(2).unwrap_or(&0) as u32;
        out.push(T[(n >> 18) as usize & 63] as char);
        out.push(T[(n >> 12) as usize & 63] as char);
        out.push(if c.len() > 1 { T[(n >> 6) as usize & 63] as char } else { '=' });
        out.push(if c.len() > 2 { T[n as usize & 63] as char } else { '=' });
    }
    out
}

const ANTIVIRUS_MSG: &str = "o antivírus (provavelmente o Windows Defender) apagou o arquivo baixado. \
Baixe a versão nova na página do GitHub e troque o IdleBox.exe na mão.";

/// Abre a página da versão mais nova no navegador padrão.
#[tauri::command]
pub fn open_releases() -> Result<(), String> {
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        std::process::Command::new("explorer").raw_arg(RELEASES_URL).creation_flags(0x0800_0000).spawn().map(|_| ()).map_err(|e| e.to_string())
    }
    #[cfg(not(windows))]
    {
        std::process::Command::new("xdg-open").arg(RELEASES_URL).spawn().map(|_| ()).map_err(|e| e.to_string())
    }
}

/// Apaga o .exe antigo que sobrou da última atualização.
pub fn cleanup_old() {
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            for f in ["IdleBox.antigo.exe", "IdleBox.novo.exe", "idlebox.novo.exe"] {
                let _ = std::fs::remove_file(dir.join(f));
            }
        }
        let _ = std::fs::remove_file(exe.with_extension("antigo.exe")); // nome usado na 0.4.0
    }
}

@echo off
cd /d "%~dp0src-tauri"
where cargo-tauri >nul 2>nul || cargo install tauri-cli --version "^2" --locked
cargo tauri dev
pause

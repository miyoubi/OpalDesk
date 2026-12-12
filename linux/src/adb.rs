//! ADB device discovery and local port forwarding for OpalCast USB / Wi-Fi-ADB transports.

use anyhow::{anyhow, bail, Context, Result};
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::Duration;

pub const REMOTE_FORWARD_SPEC: &str = "localabstract:opaldesk_stream";

#[derive(Debug, Clone)]
pub struct AdbForward {
    pub adb: PathBuf,
    pub serial: String,
    pub port: u16,
}

impl Drop for AdbForward {
    fn drop(&mut self) {
        let _ = Command::new(&self.adb)
            .args(["-s", &self.serial, "forward", "--remove", &format!("tcp:{}", self.port)])
            .stdout(std::process::Stdio::null())
            .stderr(std::process::Stdio::null())
            .spawn();
    }
}

pub fn locate_adb(custom: Option<&str>) -> Result<PathBuf> {
    if let Some(path) = custom.filter(|p| !p.trim().is_empty()) {
        let candidate = PathBuf::from(path);
        if candidate.is_file() {
            return Ok(candidate);
        }
    }
    let home = std::env::var("HOME").unwrap_or_default();
    let mut candidates = vec![
        PathBuf::from("/usr/bin/adb"),
        PathBuf::from("/usr/local/bin/adb"),
    ];
    if let Ok(sdk) = std::env::var("ANDROID_HOME") {
        candidates.push(PathBuf::from(sdk).join("platform-tools/adb"));
    }
    if let Ok(sdk) = std::env::var("ANDROID_SDK_ROOT") {
        candidates.push(PathBuf::from(sdk).join("platform-tools/adb"));
    }
    if !home.is_empty() {
        candidates.push(PathBuf::from(&home).join("Android/Sdk/platform-tools/adb"));
    }
    candidates
        .into_iter()
        .find(|path| path.is_file())
        .ok_or_else(|| anyhow!("adb not found; install platform-tools or pass --adb"))
}

pub fn list_devices(adb: &Path) -> Result<Vec<String>> {
    let output = Command::new(adb)
        .arg("devices")
        .arg("-l")
        .output()
        .context("run adb devices")?;
    if !output.status.success() {
        bail!("adb devices failed: {}", String::from_utf8_lossy(&output.stderr).trim());
    }
    let stdout = String::from_utf8_lossy(&output.stdout);
    Ok(stdout
        .lines()
        .filter_map(|line| {
            let mut parts = line.split_whitespace();
            let serial = parts.next()?;
            if parts.next() == Some("device") { Some(serial.to_string()) } else { None }
        })
        .collect())
}

pub fn forward(adb: &Path, serial: &str) -> Result<AdbForward> {
    let output = Command::new(adb)
        .args(["-s", serial, "forward", "tcp:0", REMOTE_FORWARD_SPEC])
        .output()
        .context("run adb forward")?;
    if !output.status.success() {
        bail!("adb forward failed: {}", String::from_utf8_lossy(&output.stderr).trim());
    }
    let stdout = String::from_utf8_lossy(&output.stdout);
    let port = stdout
        .split_whitespace()
        .next()
        .and_then(|raw| raw.parse::<u16>().ok())
        .context("adb forward did not return a local port")?;
    Ok(AdbForward { adb: adb.to_path_buf(), serial: serial.to_string(), port })
}

pub fn transport_hint(serial: &str) -> &'static str {
    if serial.contains("._adb-tls-connect._tcp") || serial.contains("adb-tls-connect") {
        "wifi_adb"
    } else {
        "usb"
    }
}

pub fn check_daemon(adb: &Path, serial: &str) -> bool {
    let script = "test -S /data/local/tmp/opaldesk/bin/opaldesk.jar || true; pgrep -f OpalDeskDaemon >/dev/null 2>&1 && echo 1 || echo 0";
    let output = Command::new(adb)
        .args(["-s", serial, "shell", script])
        .output();
    match output {
        Ok(out) => String::from_utf8_lossy(&out.stdout).trim() == "1",
        Err(_) => false,
    }
}

pub fn timeout() -> Duration {
    Duration::from_secs(6)
}

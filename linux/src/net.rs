//! TLS/Wi-Fi and ADB/USB transports, TOFU pinning, and HELLO/AUTH_RESULT handshake.

use crate::adb::{self, AdbForward};
use crate::protocol::{parse_auth_result, AuthResult, Frame, Hello, HELLO, now_us};
use anyhow::{anyhow, bail, Context, Result};
use native_tls::TlsConnector;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::path::PathBuf;
use tokio::io::{AsyncRead, AsyncWrite};
use tokio::net::TcpStream;
use tokio::time::{timeout, Duration};
use tokio_native_tls::TlsStream;

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct HostRecord {
    pub fingerprint: String,
    #[serde(default)]
    pub token: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
struct Store {
    hosts: BTreeMap<String, HostRecord>,
}

fn store_path() -> Result<PathBuf> {
    let home = std::env::var("HOME").unwrap_or_else(|_| "/tmp".into());
    Ok(PathBuf::from(home).join(".config/opalcast-linux/hosts.json"))
}

fn load_store() -> Store {
    let path = match store_path() {
        Ok(p) => p,
        Err(_) => return Store::default(),
    };
    std::fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str(&raw).ok())
        .unwrap_or_default()
}

fn save_store(store: &Store) {
    if let Ok(path) = store_path() {
        if let Some(parent) = path.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        if let Ok(raw) = serde_json::to_string_pretty(store) {
            let _ = std::fs::write(path, raw);
        }
    }
}

fn fingerprint(cert_der: &[u8]) -> String {
    use sha2::{Digest, Sha256};
    let digest = Sha256::digest(cert_der);
    digest.iter().map(|b| format!("{:02x}", b)).collect()
}

pub trait StreamIo: AsyncRead + AsyncWrite + Unpin + Send {}
impl<T: AsyncRead + AsyncWrite + Unpin + Send> StreamIo for T {}

pub type Stream = Box<dyn StreamIo>;

pub struct Session {
    pub stream: Option<Stream>,
    pub fingerprint: String,
    pub auth: AuthResult,
    pub key: String,
    _forward: Option<AdbForward>,
}

async fn handshake(
    mut stream: Stream,
    fingerprint_value: String,
    key: String,
    hello: &Hello<'_>,
    forward: Option<AdbForward>,
) -> Result<Session> {
    let payload = serde_json::to_vec(hello)?;
    Frame::new(HELLO, 0, now_us(), payload)?
        .write(&mut *stream)
        .await?;

    let auth_frame = timeout(Duration::from_secs(10), Frame::read(&mut *stream))
        .await
        .context("AUTH_RESULT timed out")??;
    let auth = parse_auth_result(&auth_frame)?;
    if !auth.ok {
        bail!("authentication rejected: {}", auth.message);
    }

    if auth.permanent && !auth.auth_token.is_empty() {
        let mut store = load_store();
        let record = store.hosts.entry(key.clone()).or_default();
        record.token = auth.auth_token.clone();
        save_store(&store);
    }

    Ok(Session { stream: Some(stream), fingerprint: fingerprint_value, auth, key, _forward: forward })
}

pub async fn connect(host: &str, port: u16, hello: &Hello<'_>) -> Result<Session> {
    let tcp = timeout(Duration::from_secs(6), TcpStream::connect((host, port)))
        .await
        .context("TCP connect timed out")??;

    let connector = TlsConnector::builder()
        .danger_accept_invalid_certs(true)
        .danger_accept_invalid_hostnames(true)
        .build()
        .context("TLS connector")?;
    let connector = tokio_native_tls::TlsConnector::from(connector);
    let tls = connector
        .connect(host, tcp)
        .await
        .context("TLS handshake")?;

    let der = tls
        .get_ref()
        .peer_certificate()?
        .ok_or_else(|| anyhow!("server certificate missing"))?
        .to_der()
        .context("certificate DER")?;
    let fp = fingerprint(&der);

    let mut store = load_store();
    match store.hosts.get(host) {
        Some(record) if !record.fingerprint.is_empty() && record.fingerprint != fp => {
            bail!("certificate fingerprint mismatch for {} (expected {}, got {})",
                host, record.fingerprint, fp);
        }
        _ => {
            store.hosts.insert(host.to_string(), HostRecord { fingerprint: fp.clone(), token: String::new() });
            save_store(&store);
        }
    }

    let stream: Stream = Box::new(tls);
    handshake(stream, fp, host.to_string(), hello, None).await
}

pub async fn connect_adb(
    adb_path: Option<&str>,
    serial: &str,
    hello: &Hello<'_>,
) -> Result<Session> {
    let serial = serial.trim();
    if serial.is_empty() {
        bail!("select an ADB device first");
    }
    let adb = adb::locate_adb(adb_path)?;
    let forward = adb::forward(&adb, serial)?;
    let tcp = timeout(adb::timeout(), TcpStream::connect(("127.0.0.1", forward.port)))
        .await
        .context("ADB forward connect timed out")??;
    tcp.set_nodelay(true)?;
    let stream: Stream = Box::new(tcp);
    let key = format!("adb:{serial}");
    handshake(stream, String::new(), key, hello, Some(forward)).await
}

pub fn remember_token(host: &str, token: &str) {
    let mut store = load_store();
    let record = store.hosts.entry(host.to_string()).or_default();
    record.token = token.to_string();
    save_store(&store);
}

pub fn saved_token(host: &str) -> Option<String> {
    load_store().hosts.get(host).map(|r| r.token.clone()).filter(|t| !t.is_empty())
}

pub async fn read_frame<S: AsyncRead + Unpin + ?Sized>(stream: &mut S) -> Result<Frame> {
    Frame::read(stream).await
}

pub async fn write_frame<S: AsyncWrite + Unpin + ?Sized>(stream: &mut S, frame: &Frame) -> Result<()> {
    frame.write(stream).await
}

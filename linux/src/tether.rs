//! Experimental USB-tethering discovery for Linux.
//!
//! Finds RNDIS/CDC-NCM/Android USB network adapters, reads their gateway from
//! the kernel route table, and probes the OpalCast TCP port directly.

use std::fs;
use std::net::{IpAddr, Ipv4Addr, SocketAddr, TcpStream};
use std::path::Path;
use std::time::Duration;

#[derive(Clone, Debug)]
pub struct UsbTetherDevice {
    pub host: String,
    pub interface: String,
    pub driver: String,
}

const EXCLUDED: &[&str] = &[
    "loopback", "wireguard", "tailscale", "zerotier", "openvpn", "wintun",
    "bluetooth", "hyper-v", "vmware", "virtualbox", "vbox", "clash",
];
const USB_TOKENS: &[&str] = &[
    "rndis", "cdc_ncm", "cdc_ncm", "cdc_ecm", "usbnet", "usb", "tether",
    "android", "ncm", "ecm",
];

pub fn scan(port: u16) -> Vec<UsbTetherDevice> {
    let Ok(entries) = fs::read_dir("/sys/class/net") else { return Vec::new() };
    let routes = fs::read_to_string("/proc/net/route").unwrap_or_default();
    let mut found = Vec::new();

    for entry in entries.flatten() {
        let iface = entry.file_name().to_string_lossy().to_string();
        if iface == "lo" || iface.starts_with("wlan") || iface.starts_with("wl") {
            continue;
        }
        let lower = iface.to_ascii_lowercase();
        if EXCLUDED.iter().any(|token| lower.contains(token)) {
            continue;
        }
        let driver = driver_for(&entry.path());
        let combined = format!("{} {}", lower, driver.to_ascii_lowercase());
        if !USB_TOKENS.iter().any(|token| combined.contains(token)) {
            continue;
        }
        let Some(host) = gateway_for(&routes, &iface) else { continue };
        let addr = SocketAddr::new(IpAddr::V4(host), port);
        if TcpStream::connect_timeout(&addr, Duration::from_millis(700)).is_err() {
            continue;
        }
        found.push(UsbTetherDevice { host: host.to_string(), interface: iface, driver });
    }
    found
}

fn driver_for(path: &Path) -> String {
    let Ok(uevent) = fs::read_to_string(path.join("device/uevent")) else { return String::new() };
    uevent.lines()
        .find_map(|line| line.strip_prefix("DRIVER="))
        .unwrap_or_default()
        .to_string()
}

fn gateway_for(routes: &str, iface: &str) -> Option<Ipv4Addr> {
    for line in routes.lines().skip(1) {
        let fields: Vec<_> = line.split_whitespace().collect();
        if fields.len() < 3 || fields[0] != iface || fields[1] != "00000000" {
            continue;
        }
        let hex = fields[2];
        if hex.len() != 8 { continue; }
        let bytes = (0..4).map(|i| u8::from_str_radix(&hex[i * 2..i * 2 + 2], 16).ok()).collect::<Option<Vec<_>>>()?;
        return Some(Ipv4Addr::new(bytes[3], bytes[2], bytes[1], bytes[0]));
    }
    None
}

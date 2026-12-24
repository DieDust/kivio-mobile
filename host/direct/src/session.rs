//! UI-owned listener. Closing the window drops the runtime and every
//! in-flight connection. Nothing runs at login or modifies firewall rules.
use crate::{
    desktop::{Desktop, Pairing, Running},
    gateway::{self, Interface, Presence},
    identity::{self, Identity},
};
use mdns_sd::{IfKind, ServiceDaemon, ServiceInfo};
use std::{
    net::{IpAddr, Ipv4Addr},
    sync::Arc,
};
use tokio::runtime::Runtime;

const PORT: u16 = 4946;
const SERVICE: &str = "_kivio-direct._tcp.local.";

#[derive(Clone)]
pub struct Network {
    pub nic: Interface,
    pub label: String,
}

pub fn networks() -> Vec<Network> {
    let mut list = Vec::new();
    for interface in if_addrs::get_if_addrs().unwrap_or_default() {
        if !interface.is_oper_up() || interface.is_loopback() {
            continue;
        }
        let if_addrs::IfAddr::V4(info) = interface.addr else {
            continue;
        };
        if !info.ip.is_private() || info.netmask.is_unspecified() {
            continue;
        }
        if list.iter().any(|n: &Network| n.nic.ip == info.ip) {
            continue;
        }
        list.push(Network {
            nic: Interface {
                ip: info.ip,
                mask: info.netmask,
            },
            label: interface.name,
        });
    }
    list.sort_by_key(|n| {
        let title = n.label.to_lowercase();
        let virtual_device = [
            "virtual",
            "vmware",
            "hyper-v",
            "wsl",
            "蓝牙",
            "bluetooth",
            "docker",
            "vpn",
            "vethernet",
            "loopback",
        ]
        .iter()
        .any(|s| title.contains(s));
        let wifi = ["wi-fi", "wlan", "无线", "wifi"]
            .iter()
            .any(|s| title.contains(s));
        (virtual_device, !wifi, n.nic.ip)
    });
    list
}

// No grant or authentication material is advertised. Discovery may be blocked
// by the Wi-Fi router. Camera pairing works without the advertisement.
struct Listing(ServiceDaemon, String);
impl Listing {
    fn publish(lan: Interface, host: &Running, port: u16) -> Option<Self> {
        let daemon = ServiceDaemon::new().ok()?;
        let listing = (|| {
            daemon.disable_interface(IfKind::All).ok()?;
            daemon
                .enable_interface(IfKind::Addr(IpAddr::V4(lan.ip)))
                .ok()?;
            let props = [
                ("env_id", host.environment.as_str()),
                ("label", host.label.as_str()),
                ("os", "windows"),
                ("mobile_tls", "1"),
            ];
            let short = &host.environment[..host.environment.len().min(10)];
            let service = ServiceInfo::new(
                SERVICE,
                &format!("Kivio Direct {short}"),
                &format!("kivio-{short}.local."),
                IpAddr::V4(lan.ip),
                port,
                &props[..],
            )
            .ok()?;
            let name = service.get_fullname().to_string();
            daemon.register(service).ok()?;
            Some(name)
        })();
        match listing {
            Some(name) => Some(Self(daemon, name)),
            None => {
                let _ = daemon.shutdown();
                None
            }
        }
    }
}
impl Drop for Listing {
    fn drop(&mut self) {
        let _ = self.0.unregister(&self.1);
        let _ = self.0.shutdown();
    }
}

pub struct Card {
    pub host: String,
    pub network: String,
    pub ip: Ipv4Addr,
    pub more: bool,
    pub pairing: Pairing,
    pub presence: Arc<Presence>,
}

pub struct Session {
    desktop: Desktop,
    host: Running,
    network: Network,
    port: u16,
    identity: Identity,
    presence: Arc<Presence>,
    _listing: Option<Listing>,
    server: tokio::task::JoinHandle<std::io::Result<()>>,
    runtime: Runtime,
}

impl Session {
    pub fn open(desktop: Desktop, network: Network) -> Result<Self, String> {
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
            .map_err(|_| "无法启动本机连接")?;
        let host = runtime.block_on(desktop.running())?;
        let identity = identity::load_or_create(&host.environment)?;
        let listener = runtime.block_on(async {
            for port in PORT..PORT + 6 {
                if port == host.port {
                    continue;
                }
                let Ok(listener) = tokio::net::TcpListener::bind((network.nic.ip, port)).await
                else {
                    continue;
                };
                return Ok(listener);
            }
            Err("局域网端口不可用，请关闭其他直连窗口或切换网卡。")
        })?;
        let port = listener.local_addr().map_err(|_| "无法读取端口")?.port();
        let presence = Arc::new(Presence::default());
        let tls = Identity {
            name: identity.name.clone(),
            pin: identity.pin.clone(),
            tls: identity.tls.clone(),
        };
        let server = runtime.spawn(gateway::serve(
            listener,
            network.nic,
            tls,
            host.port,
            presence.clone(),
        ));
        let listing = Listing::publish(network.nic, &host, port);
        Ok(Self {
            desktop,
            host,
            network,
            port,
            identity,
            presence,
            _listing: listing,
            server,
            runtime,
        })
    }

    fn card(&self, more: bool) -> Result<Card, String> {
        let pairing = self.runtime.block_on(self.desktop.issue(
            &self.host,
            &self.identity,
            self.network.nic.ip,
            self.port,
            &self.presence,
        ))?;
        Ok(Card {
            host: self.host.label.clone(),
            network: self.network.label.clone(),
            ip: self.network.nic.ip,
            more,
            pairing,
            presence: self.presence.clone(),
        })
    }

    fn still_valid(&self, next: &Network) -> bool {
        !self.server.is_finished()
            && next.nic.ip == self.network.nic.ip
            && self.network.nic.mask == next.nic.mask
            && self
                .runtime
                .block_on(self.desktop.running())
                .is_ok_and(|h| h.port == self.host.port && h.environment == self.host.environment)
    }
}
impl Drop for Session {
    fn drop(&mut self) {
        self.presence.clear_grant();
        self.server.abort();
        // The runtime belongs only to this listener. Its drop also closes WS upgrades.
    }
}

pub fn prepare(
    current: &mut Option<Session>,
    switch: bool,
    discover: impl FnOnce() -> Result<Desktop, String>,
) -> Result<Card, String> {
    let choices = networks();
    if choices.is_empty() {
        return Err("请连接 Wi-Fi 或有线局域网，然后重试。".into());
    }
    let selected = current
        .as_ref()
        .and_then(|s| choices.iter().position(|n| n.nic.ip == s.network.nic.ip));
    let index = selected
        .map(|i| if switch { (i + 1) % choices.len() } else { i })
        .unwrap_or(0);
    let network = choices[index].clone();
    if !current.as_ref().is_some_and(|s| s.still_valid(&network)) {
        *current = None;
        *current = Some(Session::open(discover()?, network)?);
    }
    current.as_ref().unwrap().card(choices.len() > 1)
}

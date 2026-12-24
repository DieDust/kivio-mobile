use crate::{gateway::Presence, identity::Identity};
use qrcodegen::{QrCode, QrCodeEcc};
use serde_json::Value;
use std::{
    net::Ipv4Addr,
    path::PathBuf,
    process::Stdio,
    time::{Duration, SystemTime},
};

pub(crate) struct Desktop {
    pub binary: PathBuf,
    #[cfg(test)]
    pub fixture: Option<PathBuf>,
}

pub(crate) struct Running {
    pub environment: String,
    pub port: u16,
    pub label: String,
}

pub(crate) struct Pairing {
    pub qr: QrCode,
    pub fingerprint: String,
    pub expires_ms: u64,
}

pub(crate) fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(SystemTime::UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as u64
}

fn valid_id(s: &str) -> bool {
    !s.is_empty()
        && s.len() <= 128
        && s.bytes()
            .all(|x| x.is_ascii_alphanumeric() || x == b'_' || x == b'-')
}

impl Desktop {
    async fn call(&self, args: &[&str]) -> Result<Value, String> {
        if !self.binary.is_absolute() || !self.binary.is_file() {
            return Err("请先打开 Kivio 电脑版。".into());
        }
        let mut cmd = tokio::process::Command::new(&self.binary);
        cmd.args(args)
            .arg("--json")
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::null())
            .kill_on_drop(true);
        #[cfg(windows)]
        cmd.creation_flags(0x0800_0000);
        #[cfg(test)]
        if let Some(fixture) = &self.fixture {
            cmd.arg("--data-dir").arg(fixture);
        }
        // The CLI asks the running application to perform the operation. We
        // don't read its database, master token, local admin key or Link login.
        let output = tokio::time::timeout(Duration::from_secs(12), cmd.output())
            .await
            .map_err(|_| "Kivio 暂时没有响应，请在电脑上打开 Kivio 后重试。")?
            .map_err(|_| "无法启动 Kivio 的本地配对功能。")?;
        if !output.status.success() {
            return Err("Kivio 还未就绪，请确认电脑端已打开。".into());
        }
        let text = std::str::from_utf8(&output.stdout).map_err(|_| "无法读取 Kivio 连接信息。")?;
        serde_json::from_str(text.trim().trim_start_matches('\u{feff}'))
            .map_err(|_| "此版本的 Kivio 未提供配对信息，请升级电脑端。".to_owned())
    }

    pub async fn running(&self) -> Result<Running, String> {
        let status = self.call(&["status"]).await?;
        let id = status["environmentId"].as_str().unwrap_or_default();
        if status["running"] != true
            || !valid_id(id)
            || status["runtime"]["environmentId"] != id
            || status["descriptor"]["environmentId"] != id
            || status["descriptor"]["protocolVersion"] != 1
        {
            return Err("请先打开 Kivio 电脑版，等待本机就绪后重试。".into());
        }
        let port = status["runtime"]["port"]
            .as_u64()
            .filter(|p| (1..=65535).contains(p))
            .ok_or("电脑端未提供本机端口。")? as u16;
        let label = status["descriptor"]["label"]
            .as_str()
            .unwrap_or("Kivio")
            .chars()
            .filter(|c| !c.is_control())
            .take(48)
            .collect();
        Ok(Running {
            environment: id.to_string(),
            port,
            label,
        })
    }

    pub async fn issue(
        &self,
        running: &Running,
        identity: &Identity,
        ip: Ipv4Addr,
        port: u16,
        presence: &Presence,
    ) -> Result<Pairing, String> {
        if !ip.is_private() || port < 1024 || port == running.port {
            return Err("请选择一张局域网网卡。".into());
        }
        let origin = format!("https://{}:{port}", identity.name);
        let result = self.call(&["pair", "--url", &origin]).await?;
        let code = result["code"].as_str().unwrap_or_default();
        let expires_ms = result["expiresAt"].as_u64().unwrap_or(0);
        let wait = expires_ms.saturating_sub(now_ms());
        if code.len() != 16
            || !valid_id(code)
            || result["pairingUrl"] != format!("{origin}/#pair={code}")
            || !(1..=300_000).contains(&wait)
        {
            return Err("配对码已失效，请重新生成。".into());
        }
        let data = format!(
            "kivio-lan://{ip}:{port}/v1/{}#{}.{}",
            running.environment, identity.pin, code
        );
        let qr = QrCode::encode_text(&data, QrCodeEcc::Medium).map_err(|_| "配对信息过长。")?;
        presence.set_grant(code.into(), Duration::from_millis(wait));
        let fingerprint = format!("{} {}", &identity.pin[..4], &identity.pin[4..8]).to_uppercase();
        Ok(Pairing {
            qr,
            fingerprint,
            expires_ms,
        })
    }
}

use rcgen::{
    CertificateParams, DistinguishedName, DnType, ExtendedKeyUsagePurpose, KeyPair,
    KeyUsagePurpose, PublicKeyData,
};
use rustls::{pki_types::PrivatePkcs8KeyDer, ServerConfig};
use sha2::{Digest, Sha256};
use std::sync::Arc;

pub(crate) struct Identity {
    pub name: String,
    pub pin: String,
    pub tls: Arc<ServerConfig>,
}

impl Identity {
    pub fn new(seed: &[u8]) -> Result<Self, String> {
        let der = PrivatePkcs8KeyDer::from(seed);
        let key = KeyPair::from_pkcs8_der_and_sign_algo(&der, &rcgen::PKCS_ECDSA_P256_SHA256)
            .map_err(|_| "无法加载这台电脑的直连身份")?;
        let pin = format!("{:x}", Sha256::digest(key.subject_public_key_info()));
        let name = format!("k{}.kivio.invalid", &pin[..40]);
        let mut params =
            CertificateParams::new(vec![name.clone()]).map_err(|_| "无法生成直连证书")?;
        params.distinguished_name = DistinguishedName::new();
        params
            .distinguished_name
            .push(DnType::CommonName, "Kivio Direct");
        params.key_usages = vec![KeyUsagePurpose::DigitalSignature];
        params.extended_key_usages = vec![ExtendedKeyUsagePurpose::ServerAuth];
        let cert = params.self_signed(&key).map_err(|_| "无法签发直连证书")?;
        let mut tls = ServerConfig::builder_with_provider(Arc::new(
            rustls::crypto::aws_lc_rs::default_provider(),
        ))
        .with_safe_default_protocol_versions()
        .map_err(|_| "当前系统无法建立安全连接")?
        .with_no_client_auth()
        .with_single_cert(vec![cert.der().clone()], der.clone_key().into())
        .map_err(|_| "直连证书不可用")?;
        tls.alpn_protocols = vec![b"http/1.1".to_vec()];
        Ok(Self {
            name,
            pin,
            tls: Arc::new(tls),
        })
    }

    pub fn create_key() -> Result<Vec<u8>, String> {
        KeyPair::generate_for(&rcgen::PKCS_ECDSA_P256_SHA256)
            .map(|key| key.serialize_der())
            .map_err(|_| "无法生成直连身份".into())
    }
}

#[cfg(windows)]
pub(crate) fn load_or_create(environment: &str) -> Result<Identity, String> {
    use std::{env, fs, io::Write, path::PathBuf};
    use windows_sys::Win32::{
        Foundation::LocalFree,
        Security::Cryptography::{
            CryptProtectData, CryptUnprotectData, CRYPTPROTECT_UI_FORBIDDEN, CRYPT_INTEGER_BLOB,
        },
    };
    // The identity is per Windows user and Kivio environment. No private key
    // is exchanged over the LAN or put in the phone APK.
    fn protect(input: &mut [u8], encrypt: bool) -> Result<Vec<u8>, String> {
        use std::ptr::{null, null_mut};
        let data = CRYPT_INTEGER_BLOB {
            cbData: input.len() as u32,
            pbData: input.as_mut_ptr(),
        };
        let mut output = CRYPT_INTEGER_BLOB {
            cbData: 0,
            pbData: null_mut(),
        };
        // SAFETY: DPAPI owns output until LocalFree. The input slice remains
        // live and immutable for the whole synchronous invocation.
        unsafe {
            let ok = if encrypt {
                CryptProtectData(
                    &data,
                    null(),
                    null(),
                    null_mut(),
                    null(),
                    CRYPTPROTECT_UI_FORBIDDEN,
                    &mut output,
                )
            } else {
                CryptUnprotectData(
                    &data,
                    null_mut(),
                    null(),
                    null_mut(),
                    null(),
                    CRYPTPROTECT_UI_FORBIDDEN,
                    &mut output,
                )
            };
            if ok == 0 || output.pbData.is_null() {
                return Err("Windows 无法读取直连身份，请使用原 Windows 账号重试。".into());
            }
            let bytes = std::slice::from_raw_parts(output.pbData, output.cbData as usize).to_vec();
            LocalFree(output.pbData.cast());
            Ok(bytes)
        }
    }
    let mut path = PathBuf::from(env::var_os("LOCALAPPDATA").ok_or("找不到应用数据目录")?);
    path.push("Kivio Direct");
    fs::create_dir_all(&path).map_err(|_| "无法创建直连身份目录")?;
    path.push(format!(
        "{:x}.dpapi",
        Sha256::digest(environment.as_bytes())
    ));
    let seed = match fs::metadata(&path) {
        Ok(info) if info.len() < 16384 && info.is_file() => {
            let mut wrapped = fs::read(&path).map_err(|_| "请检查直连身份文件权限")?;
            protect(&mut wrapped, false)?
        }
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
            let mut key = Identity::create_key()?;
            let wrapped = protect(&mut key, true)?;
            let mut first = fs::OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(path)
                .map_err(|_| "无法保存直连身份，请确认只打开了一个直连窗口")?;
            first
                .write_all(&wrapped)
                .and_then(|_| first.sync_all())
                .map_err(|_| "保存直连身份失败")?;
            key
        }
        _ => return Err("Windows 直连身份不可用".into()),
    };
    Identity::new(&seed)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn restart_has_same_qr_identity_but_another_key_cannot_serve_this_origin() {
        let a = Identity::create_key().unwrap();
        let b = Identity::create_key().unwrap();
        let left = Identity::new(&a).unwrap();
        let again = Identity::new(&a).unwrap();
        let other = Identity::new(&b).unwrap();
        assert_eq!(left.name, again.name);
        assert_eq!(left.pin, again.pin);
        assert_ne!(left.name, other.name);
        assert_ne!(left.pin, other.pin);
        assert!(Identity::new(&[1; 32]).is_err());
    }
}

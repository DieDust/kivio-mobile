//! Opt-in Android integration helper (compiled only into the Rust test target).
//! Binds exclusively to loopback and uses an explicit disposable Host data dir.
//! Write the matrix to a private test folder for the synthetic AVD camera.
use crate::{
    desktop::Desktop,
    gateway::{self, Interface, Presence},
    identity::Identity,
};
use std::{env, fs, net::Ipv4Addr, path::PathBuf, sync::Arc};

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
#[ignore = "requires a disposable Host and an emulator"]
async fn local_camera() {
    let root = PathBuf::from(env::var_os("KIVIO_ANDROID_FIXTURE").expect("isolated data fixture"))
        .canonicalize()
        .unwrap();
    assert!(root.ends_with("LAN-QA/data"));
    let binary = PathBuf::from(env::var_os("KIVIO_TEST_BINARY").unwrap())
        .canonicalize()
        .unwrap();
    let desktop = Desktop {
        binary,
        fixture: Some(root.clone()),
    };
    let running = desktop.running().await.unwrap();
    let auth = Arc::new(Presence::default());
    let seed = Identity::create_key().unwrap();
    let listener = tokio::net::TcpListener::bind((Ipv4Addr::LOCALHOST, 4946))
        .await
        .unwrap();
    let policy = Interface {
        ip: Ipv4Addr::LOCALHOST,
        mask: Ipv4Addr::new(255, 0, 0, 0),
    };
    let handle = tokio::spawn(gateway::serve(
        listener,
        policy,
        Identity::new(&seed).unwrap(),
        running.port,
        auth.clone(),
    ));
    let file = root.parent().unwrap().join("camera.txt");
    loop {
        let qr = desktop
            .issue(
                &running,
                &Identity::new(&seed).unwrap(),
                Ipv4Addr::new(10, 0, 2, 2),
                4946,
                &auth,
            )
            .await
            .unwrap();
        let mut pixels = String::new();
        for y in 0..qr.qr.size() {
            for x in 0..qr.qr.size() {
                pixels.push(if qr.qr.get_module(x, y) { '1' } else { '0' });
            }
            pixels.push('\n');
        }
        fs::write(&file, pixels).unwrap();
        println!(
            "loopback QR ready {} / {} modules",
            qr.fingerprint,
            qr.qr.size()
        );
        let mut line = String::new();
        loop {
            line.clear();
            if std::io::stdin().read_line(&mut line).unwrap() == 0 {
                break;
            }
            match line.trim() {
                "end" => break,
                "qr" => break,
                _ => println!(
                    "live={} unused={} listener={}",
                    auth.live(),
                    auth.pairing(),
                    !handle.is_finished()
                ),
            }
        }
        if line.trim() != "qr" {
            break;
        }
    }
    handle.abort();
    fs::remove_file(&file).unwrap();
}

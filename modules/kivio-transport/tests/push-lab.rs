// Test binary only. Copy to an isolated kivio-link-server/src/bin/ directory.
// Same production Axum handlers. Replace the provider trust store and resolver only in this process.
use kivio_link_server::{build_router, AppState, CloudMintSigner, LinkDatabase, ServerConfig};
use std::sync::Arc;

#[tokio::main]
async fn main() {
    let config = ServerConfig::from_env().unwrap();
    assert!(config.bind_addr.ip().is_loopback());
    let bind = config.bind_addr;
    let signer = CloudMintSigner::load_or_generate(&config.signing_key_path).unwrap();
    let db = LinkDatabase::open(&config.db_path).unwrap();
    let mut state = AppState::new(config, signer, db);
    let ca = reqwest::Certificate::from_pem(&std::fs::read("provider-ca.pem").unwrap()).unwrap();
    Arc::get_mut(&mut state).unwrap().http_client = reqwest::Client::builder()
        .no_proxy()
        .tls_certs_only([ca])
        .resolve("push.example.invalid", "127.0.0.1:18457".parse().unwrap())
        .redirect(reqwest::redirect::Policy::none())
        .build()
        .unwrap();
    let socket = tokio::net::TcpListener::bind(bind).await.unwrap();
    axum::serve(socket, build_router(state).into_make_service_with_connect_info::<std::net::SocketAddr>())
        .await.unwrap();
}

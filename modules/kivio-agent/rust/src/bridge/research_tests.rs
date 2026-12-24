use super::*;
use serde_json::Value;
use std::{
    io::{BufRead, BufReader, Read, Write},
    net::{TcpListener, TcpStream},
    time::{Duration, Instant},
};

fn request(endpoint: &str, text: &str) -> Value {
    json!({
        "provider": {"endpoint":endpoint,"model":"offline-fixture","key":"fixture"},
        "system": "Check this branch only.",
        "input": text
    })
}

fn live(id: jlong) -> bool {
    RESEARCH.lock().unwrap().slots.contains_key(&id)
}

#[tokio::test]
async fn handles_are_single_use_and_old_stops_cannot_kill_the_next_child() {
    let queued = prepare_research();
    stop_research(queued);
    assert!(ResearchCall::claim(queued).is_none());
    assert!(!live(queued));
    let old = prepare_research();
    let call = ResearchCall::claim(old).unwrap();
    assert!(ResearchCall::claim(old).is_none());
    stop_research(old);
    let next = prepare_research();
    let pending = ResearchCall::claim(next).unwrap();
    stop_research(old);
    assert_ne!(next, old);
    assert!(live(next));
    assert!(!live(old));
    tokio::time::timeout(Duration::from_millis(100), call.stop.notified())
        .await
        .unwrap();
    assert!(
        tokio::time::timeout(Duration::from_millis(10), pending.stop.notified())
            .await
            .is_err()
    );
    drop(pending);
    assert!(!live(next));
}

#[tokio::test]
async fn invalid_research_does_not_start_a_provider_or_retain_handles() {
    let base = request("http://127.0.0.1:1/v1/chat/completions", "query");
    let mut bad = vec!["{".to_owned()];
    for (key, value) in [
        ("image", "data:image/jpeg;base64,YQ==".to_owned()),
        ("system", "x".repeat(4801)),
        ("input", "字".repeat(8001)),
        ("input", "  ".to_owned()),
    ] {
        let mut item = base.clone();
        item[key] = json!(value);
        bad.push(item.to_string());
    }
    for raw in bad {
        let id = prepare_research();
        let call = ResearchCall::claim(id).unwrap();
        assert_eq!(call.run(&raw).await.unwrap_err(), "request");
        assert!(!live(id));
    }
}

fn read_request(socket: &TcpStream) -> Value {
    socket.set_nonblocking(false).unwrap();
    socket
        .set_read_timeout(Some(Duration::from_secs(5)))
        .unwrap();
    let mut reader = BufReader::new(socket);
    let mut size = 0;
    loop {
        let mut line = String::new();
        assert!(reader.read_line(&mut line).unwrap() > 0);
        if line == "\r\n" {
            break;
        }
        if let Some(n) = line.to_ascii_lowercase().strip_prefix("content-length: ") {
            size = n.trim().parse().unwrap();
        }
    }
    let mut bytes = vec![0; size];
    reader.read_exact(&mut bytes).unwrap();
    serde_json::from_slice(&bytes).unwrap()
}

// Don't send a single reply until the requests overlap at the local provider.
// A serialized implementation or a shared cancellation slot cannot pass.
#[tokio::test]
async fn sdk_children_overlap_and_isolate_history_cancellation_and_failure() {
    let server = TcpListener::bind("127.0.0.1:0").unwrap();
    server.set_nonblocking(true).unwrap();
    let endpoint = format!(
        "http://{}/v1/chat/completions",
        server.local_addr().unwrap()
    );
    let labels = [
        "WEB_ONE",
        "WEB_TWO",
        "CANCEL_ME",
        "BAD_PROVIDER",
        "PHONE_ONLY",
    ];
    let [one, two, cancel, bad] = [(); 4].map(|_| prepare_research());
    let stub = std::thread::spawn(move || {
        let mut requests = BTreeMap::new();
        let deadline = Instant::now() + Duration::from_secs(6);
        while requests.len() < labels.len() {
            assert!(Instant::now() < deadline, "requests did not overlap");
            let socket = match server.accept() {
                Ok((socket, _)) => socket,
                Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                    std::thread::sleep(Duration::from_millis(5));
                    continue;
                }
                Err(e) => panic!("{e}"),
            };
            let body = read_request(&socket);
            let messages = body["messages"].to_string();
            let found = labels
                .iter()
                .copied()
                .filter(|label| messages.contains(*label))
                .collect::<Vec<_>>();
            assert_eq!(found.len(), 1);
            let label = found[0];
            assert_eq!(
                body["max_tokens"],
                if label == "PHONE_ONLY" { 4096 } else { 1200 }
            );
            assert!(body.get("tools").is_none() || body["tools"] == json!([]));
            assert_ne!(body["stream"], true);
            assert!(!messages.contains("data:image"));
            assert!(requests.insert(label, socket).is_none());
        }
        stop_research(cancel);
        for (label, mut socket) in requests {
            if label == "CANCEL_ME" {
                continue;
            }
            let (status, body) = if label == "BAD_PROVIDER" {
                (
                    "401 Unauthorized",
                    json!({"error":{"message":"private upstream detail"}}),
                )
            } else {
                (
                    "200 OK",
                    json!({"choices":[{"index":0,"message":{"role":"assistant","content":label},"finish_reason":"stop"}]}),
                )
            };
            let body = body.to_string();
            write!(socket, "HTTP/1.1 {status}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len()).unwrap();
        }
    });
    let payloads = labels.map(|label| request(&endpoint, label).to_string());
    let child = |id| ResearchCall::claim(id).unwrap();
    let phone_stop = super::super::Notify::new();
    let phone = serde_json::from_str(&payloads[4]).unwrap();
    let (a, b, c, d, x) = tokio::join!(
        child(one).run(&payloads[0]),
        child(two).run(&payloads[1]),
        child(cancel).run(&payloads[2]),
        child(bad).run(&payloads[3]),
        super::super::mobile::android_decision(phone, &phone_stop),
    );
    stub.join().unwrap();
    assert_eq!(a.unwrap()["content"], labels[0]);
    assert_eq!(b.unwrap()["content"], labels[1]);
    assert_eq!(c.unwrap_err(), "cancelled");
    assert_eq!(d.unwrap(), json!({"error":"auth"}));
    assert_eq!(x.unwrap()["content"], labels[4]);
    for id in [one, two, cancel, bad] {
        assert!(!live(id));
    }
}

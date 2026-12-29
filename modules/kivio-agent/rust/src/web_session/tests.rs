use super::*;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;
use std::thread;
use std::time::Instant;

// Only the provider is scripted. Capture the SDK's actual HTTP request bodies
// so a JSON action in user text cannot stand in for a native tool exchange.
fn loopback(deltas: Vec<Value>) -> (String, thread::JoinHandle<Vec<Value>>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    listener.set_nonblocking(true).unwrap();
    let url = format!(
        "http://{}/v1/chat/completions",
        listener.local_addr().unwrap()
    );
    let worker = thread::spawn(move || {
        let mut requests = Vec::new();
        for delta in deltas {
            let deadline = Instant::now() + Duration::from_secs(6);
            let mut socket = loop {
                match listener.accept() {
                    Ok((socket, _)) => break socket,
                    Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                        assert!(Instant::now() < deadline, "missing model request");
                        thread::sleep(Duration::from_millis(5));
                    }
                    Err(e) => panic!("{e}"),
                }
            };
            socket.set_nonblocking(false).unwrap();
            socket
                .set_read_timeout(Some(Duration::from_secs(5)))
                .unwrap();
            let mut reader = BufReader::new(&socket);
            let mut line = String::new();
            reader.read_line(&mut line).unwrap();
            assert_eq!(line.trim_end(), "POST /v1/chat/completions HTTP/1.1");
            let mut size = None;
            loop {
                line.clear();
                assert!(reader.read_line(&mut line).unwrap() > 0);
                if line == "\r\n" {
                    break;
                }
                let (key, value) = line.split_once(':').unwrap();
                if key.eq_ignore_ascii_case("content-length") {
                    size = Some(value.trim().parse::<usize>().unwrap());
                }
            }
            let mut bytes = vec![0; size.unwrap()];
            reader.read_exact(&mut bytes).unwrap();
            requests.push(serde_json::from_slice::<Value>(&bytes).unwrap());
            let reason = if delta.get("tool_calls").is_some() {
                "tool_calls"
            } else {
                "stop"
            };
            let data = json!({"choices":[{"index":0,"delta":delta,"finish_reason":null}]});
            let end = json!({"choices":[{"index":0,"delta":{},"finish_reason":reason}]});
            let body = format!("data: {data}\n\ndata: {end}\n\ndata: [DONE]\n\n");
            write!(socket, "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len()).unwrap();
        }
        requests
    });
    (url, worker)
}

fn call(id: &str, name: &str, args: Value) -> Value {
    json!({"role":"assistant","tool_calls":[{"index":0,"id":id,"type":"function",
        "function":{"name":name,"arguments":args.to_string()}}]})
}

#[tokio::test]
async fn search_then_read_replays_paired_receipts_and_only_the_live_passages() {
    let goal = "Find the departure pier for the Alder ferry.";
    let original = "Alder ferry guide";
    let query = "Alder ferry departure pier";
    let old = "The ferry carries bicycles on weekdays.";
    let fresh = "The ferry departs from Willow Pier.";
    let answer = format!("{fresh}[[S3]]\n[[ANSWERED]]");
    let search = call("lookup_41", "search_web", json!({"query":query}));
    let read = call(
        "open_67",
        "read_source",
        json!({"source_id":3,"find":null,"mode":null}),
    );
    let (endpoint, worker) = loopback(vec![
        search.clone(),
        read.clone(),
        json!({"role":"assistant","content":answer}),
    ]);
    let first = json!({
        "goal":goal,"originalQuery":original,"query":original,"remaining":5,
        "canQuery":true,"requireBody":true,
        "sources":[{"id":1,"title":"Bicycle policy","body":old}],
        "attempts":[{"searched":original},{"read":[{"id":1,"outcome":"PASSAGE"}]}]
    });
    let mut second = first.clone();
    second["query"] = json!(query);
    second["remaining"] = json!(3);
    second["sources"]
        .as_array_mut()
        .unwrap()
        .push(json!({"id":3,"title":"Pier guide","snippet":"Boarding details","canRead":true}));
    let failure = json!({"read":[{"attemptedSource":2,"outcome":"DOCUMENT_RESTRICTED"}]});
    second["attempts"]
        .as_array_mut()
        .unwrap()
        .extend([json!({"searched":query}), failure.clone()]);
    let mut third = second.clone();
    third["remaining"] = json!(2);
    third["canFinish"] = json!(true);
    third["sources"] = json!([{"id":3,"title":"Pier guide","body":fresh}]);
    third["attempts"]
        .as_array_mut()
        .unwrap()
        .push(json!({"read":[{"id":3,"outcome":"PASSAGE"}]}));

    let mut session = Session::default();
    let stop = Notify::new();
    let observation = |packet: &Value| Observation {
        provider: Provider {
            endpoint: endpoint.clone(),
            model: "phone-test".into(),
            key: "loopback".into(),
            effort: None,
            nested_effort: false,
            chatgpt: false,
        },
        system: "Use the available web tools and cite the current passages.".into(),
        input: packet.to_string(),
        image: None,
    };
    for (packet, action) in [
        (&first, json!({"tool":"search_web","query":query})),
        (&second, json!({"tool":"read_source","source_id":3})),
    ] {
        let response = session.step(observation(packet), &stop).await.unwrap();
        assert_eq!(response["nativeAction"], true);
        let value: Value = serde_json::from_str(response["content"].as_str().unwrap()).unwrap();
        assert_eq!(value, action);
    }
    let final_reply = session.step(observation(&third), &stop).await.unwrap();
    assert_eq!(final_reply["nativeAction"], false);
    assert_eq!(final_reply["content"], answer);

    let requests = worker.join().unwrap();
    assert_eq!(requests.len(), 3);
    let calls = [&search["tool_calls"][0], &read["tool_calls"][0]];
    for (turn, packet) in [&first, &second, &third].into_iter().enumerate() {
        let request = &requests[turn];
        assert_eq!(request["stream"], true);
        let tools = request["tools"].as_array().unwrap();
        assert!(tools.iter().any(|t| t["function"]["name"] == "search_web"));
        assert_eq!(
            tools.iter().any(|t| t["function"]["name"] == "read_source"),
            turn == 1
        );
        let messages = request["messages"].as_array().unwrap();
        assert_eq!(messages.len(), 2 + 2 * turn);
        assert_eq!(messages[0]["role"], "system");
        assert_eq!(messages[1]["role"], "user");
        let content =
            |m: &Value| serde_json::from_str::<Value>(m["content"].as_str().unwrap()).unwrap();
        assert_eq!(content(&messages[1])["goal"], goal);
        assert_eq!(content(messages.last().unwrap()), *packet);
        for (i, pair) in messages[2..].chunks_exact(2).enumerate() {
            assert_eq!(pair[0]["role"], "assistant");
            let replayed = pair[0]["tool_calls"].as_array().unwrap();
            assert_eq!(replayed.len(), 1);
            assert_eq!(replayed[0]["id"], calls[i]["id"]);
            assert_eq!(replayed[0]["function"], calls[i]["function"]);
            assert_eq!(pair[1]["role"], "tool");
            assert_eq!(pair[1]["tool_call_id"], calls[i]["id"]);
        }
        let wire = request["messages"].to_string();
        assert_eq!(wire.matches(old).count(), usize::from(turn < 2));
        assert_eq!(wire.matches(fresh).count(), usize::from(turn == 2));
        if turn == 2 {
            assert_eq!(content(&messages[3])["receipt"], failure);
        }
    }
}

#[test]
fn provider_errors_do_not_collapse_into_a_single_retry_or_expose_payloads() {
    use ModelErrorKind::*;
    for (kind, expected) in [
        (Timeout, "timeout"),
        (ProviderUnavailable, "service"),
        (Transport, "network"),
        (ContextOverflow, "context"),
        (TruncationRecoveryFailed, "truncated"),
        (InvalidRequest, "request"),
        (ToolsUnsupported, "tools_unsupported"),
        (Other, "protocol"),
        (Auth, "auth"),
        (Cancelled, "cancelled"),
    ] {
        let err = ModelError::with_kind("private body: test".to_string(), kind);
        assert_eq!(failure(&err), expected);
    }
}

#[tokio::test]
async fn stopped_or_changed_provider_cannot_resume_a_public_session() {
    let stop = Notify::new();
    let mut session = Session::default();
    let observation = |token: &str| Observation {
        provider: Provider {
            endpoint: "http://127.0.0.1:1/v1/chat/completions".into(),
            model: "model".into(),
            key: token.into(),
            effort: None,
            nested_effort: false,
            chatgpt: false,
        },
        input: r#"{"goal":"one","sources":[]}"#.into(),
        system: "a".into(),
        image: None,
    };
    stop.notify_one();
    assert_eq!(
        session.step(observation("a"), &stop).await,
        Err("cancelled")
    );
    assert_eq!(
        session.step(observation("b"), &stop).await,
        Err("cancelled")
    );
    assert!(session.pending.is_empty() && session.history.is_empty());
}

#[tokio::test]
async fn mixed_calls_share_one_observation_and_keep_their_individual_receipts() {
    let query = "Linden museum bag storage";
    let passage = "Lockers are beside the west entrance.";
    let answer = format!("{passage}[[S7]]\n[[ANSWERED]]");
    // Both calls belong to one goal. Android rejects the repeated query
    // while still opening the independent, previously discovered source.
    let mut batch = call("search_again", "search_web", json!({"query":query}));
    let read = call(
        "open_guide",
        "read_source",
        json!({"source_id":7,"find":null,"mode":null}),
    );
    batch["tool_calls"]
        .as_array_mut()
        .unwrap()
        .push(read["tool_calls"][0].clone());
    batch["tool_calls"][1]["index"] = json!(1);
    let (endpoint, worker) = loopback(vec![
        batch.clone(),
        json!({"role":"assistant","content":answer}),
    ]);
    let observation = |packet: &Value| Observation {
        provider: Provider {
            endpoint: endpoint.clone(),
            model: "phone-test".into(),
            key: "loopback".into(),
            effort: None,
            nested_effort: false,
            chatgpt: false,
        },
        system: "Locate the lockers using the current sources.".into(),
        input: packet.to_string(),
        image: None,
    };
    let initial = json!({
        "goal":"Where are the museum lockers?","originalQuery":query,"query":query,
        "canQuery":true,"remaining":4,"requireBody":true,"attempts":[{"searched":query}],
        "sources":[{"id":7,"title":"Visitor guide","snippet":"Bag storage","canRead":true}]
    });
    let mut session = Session::default();
    let stop = Notify::new();
    let reply = session
        .exchange(observation(&initial), &stop, &[])
        .await
        .unwrap();
    assert_eq!(
        reply["nativeCalls"],
        json!([
            {"tool":"search_web","query":query},
            {"tool":"read_source","source_id":7}
        ])
    );

    let mut current = initial.clone();
    current["remaining"] = json!(3);
    current["canFinish"] = json!(true);
    current["sources"] = json!([{"id":7,"title":"Visitor guide","body":passage}]);
    current["attempts"].as_array_mut().unwrap().extend([
        json!({"tool":"rejected","issue":"UNAVAILABLE"}),
        json!({"read":[{"id":7,"outcome":"PASSAGE"}]}),
    ]);
    let receipts = [json!({"status":"rejected"}), json!({"status":"returned"})];
    let result = session
        .exchange(observation(&current), &stop, &receipts)
        .await
        .unwrap();
    assert_eq!(result["content"], answer);

    let requests = worker.join().unwrap();
    assert_eq!(requests.len(), 2);
    assert!(requests.iter().all(|r| r["stream"] == true));
    let tools = requests[0]["tools"].as_array().unwrap();
    for name in ["search_web", "read_source"] {
        assert!(tools.iter().any(|t| t["function"]["name"] == name));
    }
    let history = requests[1]["messages"].as_array().unwrap();
    assert_eq!(history.len(), 5);
    assert_eq!(history[0]["role"], "system");
    assert_eq!(history[1]["role"], "user");
    assert_eq!(history[2]["role"], "assistant");
    let replayed = history[2]["tool_calls"].as_array().unwrap();
    assert_eq!(replayed.len(), 2);
    for (i, message) in history[3..].iter().enumerate() {
        let original = &batch["tool_calls"][i];
        assert_eq!(replayed[i]["id"], original["id"]);
        assert_eq!(replayed[i]["function"], original["function"]);
        assert_eq!(message["role"], "tool");
        assert_eq!(message["tool_call_id"], original["id"]);
        let content: Value = serde_json::from_str(message["content"].as_str().unwrap()).unwrap();
        assert_eq!(content["status"], receipts[i]["status"]);
        if i == 0 {
            assert!(content.get("observation").is_none());
        } else {
            assert_eq!(content["observation"], current);
        }
    }
    assert_eq!(
        requests[1]["messages"].to_string().matches(passage).count(),
        1
    );
}

#[tokio::test]
async fn streaming_progress_outlives_one_idle_period() {
    let stop = Notify::new();
    let last = Mutex::new(Instant::now());
    let idle = Duration::from_millis(110);
    let mut sink = Progress(&last);
    let generation = async {
        for part in [
            StreamPart::ReasoningDelta {
                delta: "check".into(),
            },
            StreamPart::ToolCallDelta {
                id: "a".into(),
                delta: "{}".into(),
            },
            StreamPart::TextDelta {
                delta: "done".into(),
            },
        ] {
            tokio::time::sleep(Duration::from_millis(40)).await;
            let before = *last.lock().unwrap();
            sink.emit(part)?;
            assert!(*last.lock().unwrap() > before);
        }
        tokio::time::sleep(Duration::from_millis(40)).await;
        Ok("finished")
    };
    assert_eq!(
        await_output(&stop, &last, idle, generation).await,
        Ok("finished")
    );
}

#[tokio::test]
async fn empty_frames_do_not_postpone_idle_and_cancellation_wins() {
    let stop = Notify::new();
    let start = Instant::now();
    let last = Mutex::new(start);
    let mut sink = Progress(&last);
    let stalled = async {
        tokio::time::sleep(Duration::from_millis(5)).await;
        sink.emit(StreamPart::TextDelta {
            delta: String::new(),
        })?;
        sink.emit(StreamPart::ReasoningDelta {
            delta: " \n".into(),
        })?;
        sink.emit(StreamPart::ToolCallDelta {
            id: "a".into(),
            delta: String::new(),
        })?;
        sink.emit(StreamPart::ContextUsage {
            input_tokens: 8,
            output_tokens: 0,
        })?;
        std::future::pending::<Result<(), ModelError>>().await
    };
    let idle = Duration::from_millis(40);
    assert_eq!(
        await_output(&stop, &last, idle, stalled).await,
        Err("idle_timeout")
    );
    assert_eq!(*last.lock().unwrap(), start);
    stop.notify_one();
    assert_eq!(
        await_output(&stop, &last, idle, async { Ok(()) }).await,
        Err("cancelled")
    );
    for status in [408, 504] {
        let err = ModelError::from_provider_http(status, "", String::new());
        assert_eq!(failure(&err), "timeout");
    }
}

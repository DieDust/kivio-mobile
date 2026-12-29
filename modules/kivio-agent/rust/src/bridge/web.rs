//! An ephemeral handle owns only one public research transcript. Main chat,
//! device and background review slots have independent cancellation domains.
use super::*;
use crate::{web_session::Session, Notify};
use std::sync::atomic::{AtomicBool, AtomicI64, Ordering};
use tokio::runtime::{Builder, Runtime};

#[derive(Default)]
struct Active {
    session: Mutex<Session>,
    stopped: AtomicBool,
    stop: Notify,
}

static NEXT: AtomicI64 = AtomicI64::new(1);
static LIVE: LazyLock<Mutex<BTreeMap<jlong, Arc<Active>>>> = LazyLock::new(Default::default);
static WORKERS: LazyLock<Option<Runtime>> = LazyLock::new(|| {
    Builder::new_multi_thread()
        .worker_threads(2)
        .enable_all()
        .build()
        .ok()
});

fn prepare() -> jlong {
    let mut live = LIVE.lock().unwrap_or_else(|p| p.into_inner());
    if live.len() >= 64 {
        return 0;
    }
    let Ok(id) = NEXT.fetch_update(Ordering::Relaxed, Ordering::Relaxed, |v| v.checked_add(1))
    else {
        return 0;
    };
    live.insert(id, Arc::default());
    id
}

fn stop(id: jlong) {
    let owner = LIVE.lock().unwrap_or_else(|p| p.into_inner()).remove(&id);
    if let Some(owner) = owner {
        owner.stopped.store(true, Ordering::Release);
        owner.stop.notify_one();
    }
}

fn step(id: jlong, raw: &str) -> Result<serde_json::Value, &'static str> {
    let owner = LIVE
        .lock()
        .unwrap_or_else(|p| p.into_inner())
        .get(&id)
        .cloned()
        .ok_or("cancelled")?;
    let mut session = owner.session.try_lock().map_err(|_| "cancelled")?;
    if owner.stopped.load(Ordering::Acquire) {
        return Err("cancelled");
    }
    #[derive(serde::Deserialize)]
    struct Request {
        #[serde(flatten)]
        observation: crate::mobile::Observation,
        #[serde(default)]
        receipts: Vec<serde_json::Value>,
    }
    let req: Request = serde_json::from_str(raw).map_err(|_| "request")?;
    if !session.accepts(req.receipts.len()) {
        return Err("protocol");
    }

    let rt = WORKERS.as_ref().ok_or("runtime")?;
    let reply = rt.block_on(session.exchange(req.observation, &owner.stop, &req.receipts));
    if owner.stopped.load(Ordering::Acquire) {
        return Err("cancelled");
    }
    reply
}

#[no_mangle]
pub extern "system" fn Java_app_kivio_agent_NativeAgent_prepareWebSession(
    _: JNIEnv,
    _: JObject,
) -> jlong {
    catch_unwind(prepare).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_app_kivio_agent_NativeAgent_stopWebSession(
    _: JNIEnv,
    _: JObject,
    id: jlong,
) {
    let _ = catch_unwind(|| stop(id));
}

#[no_mangle]
pub extern "system" fn Java_app_kivio_agent_NativeAgent_webResearch(
    mut env: JNIEnv,
    _: JObject,
    id: jlong,
    request: JString,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let raw: String = env.get_string(&request).map_err(|_| "request")?.into();
        step(id, &raw)
    }))
    .unwrap_or(Err("runtime"))
    .unwrap_or_else(|code| json!({"error":code,"errorKind":code}));
    safe_jstring(&mut env, result.to_string())
}

#[test]
fn isolated_handles_cannot_reopen_cancelled_work_or_run_two_steps_at_once() {
    let a = prepare();
    let b = prepare();
    assert!(a > 0 && b > 0 && a != b);
    let busy = LIVE.lock().unwrap().get(&a).unwrap().clone();
    let _guard = busy.session.lock().unwrap();
    assert_eq!(step(a, "{}"), Err("cancelled"));
    stop(a);
    assert!(busy.stopped.load(Ordering::Acquire));
    assert_eq!(step(a, "{}"), Err("cancelled"));
    assert_eq!(step(b, "{}"), Err("request"));
    stop(b);
    stop(a);
}

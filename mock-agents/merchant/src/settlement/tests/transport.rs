use super::*;
use axum::{Router, routing::post};
use std::sync::atomic::{AtomicUsize, Ordering::SeqCst};
use tokio::{net::TcpListener, sync::Notify, time::timeout};

#[derive(Default)]
struct Fixture {
    queries: AtomicUsize,
    reports: AtomicUsize,
    started: Notify,
    resume: Notify,
}

async fn conclude(State(f): State<Arc<Fixture>>, body: Bytes) -> Vec<u8> {
    let q: Query = open(&body, "conclusion-request", &merchant().verifying_key()).unwrap();
    let count = f.queries.fetch_add(1, SeqCst);
    f.started.notify_one();
    if q.request_id != id(16) {
        f.resume.notified().await;
    }
    let mut c = decision(&q, "EXEC_ORDER");
    if q.request_id == id(12) {
        c.nonce = id(999)
    }
    if q.request_id == id(15) {
        c.value = "DEVIATION".into();
        c.reason_code = "OUT_OF_SCOPE".into();
    }
    if q.request_id == id(16) && count == 0 {
        c.issued_at -= 50;
        c.expires_at = at();
    }
    sign("conclusion", &c, &platform())
}

async fn observe(State(f): State<Arc<Fixture>>, body: Bytes) -> (StatusCode, Vec<u8>) {
    let e: Execution = open(&body, "execution-receipt", &merchant().verifying_key()).unwrap();
    let n = f.reports.fetch_add(1, SeqCst);
    if e.request_id == id(14) {
        return (StatusCode::CONFLICT, vec![]);
    }
    let receipt_digest = if n == 0 {
        digest(b"wrong")
    } else {
        digest(&body)
    };
    let ack = Acknowledgement {
        task_id: e.task_id,
        request_id: e.request_id,
        execution_id: e.execution_id,
        event_id: id(20),
        receipt_digest,
    };
    (StatusCode::OK, sign("execution-ack", &ack, &platform()))
}

async fn setup(path: &Temp) -> (Arc<Engine>, Arc<Fixture>) {
    let f = Arc::new(Fixture::default());
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = listener.local_addr().unwrap().port();
    let router = Router::new()
        .route("/v1/evidence/conclusions", post(conclude))
        .route("/v1/evidence/executions", post(observe))
        .with_state(f.clone());
    tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
    let engine = Engine {
        role: Executor::Merchant,
        signer: merchant(),
        platform: platform().verifying_key(),
        port,
        ledger: Mutex::new(path.open().unwrap()),
        flights: Mutex::default(),
        reports: Semaphore::new(2),
    };
    (Arc::new(engine), f)
}

#[tokio::test]
async fn simultaneous_tickets_share_a_query_without_blocking_the_ledger() {
    let path = Temp::new();
    let (engine, f) = setup(&path).await;
    let requests: Vec<_> = (0..32).map(|_| call(10, None, true, "48600")).collect();
    let mut jobs = tokio::task::JoinSet::new();
    for request in requests {
        jobs.spawn(engine.clone().join(request));
    }
    timeout(Duration::from_secs(2), f.started.notified())
        .await
        .unwrap();
    let ledger = engine.ledger.try_lock().expect("unlocked while waiting");
    assert!(ledger.pending().is_empty());
    drop(ledger);
    let conflict = engine.clone().join(call(10, None, true, "48601")).await;
    assert_eq!(conflict.unwrap_err(), StatusCode::CONFLICT);
    f.resume.notify_one();
    let mut results = Vec::new();
    while let Some(answer) = jobs.join_next().await {
        let reply = answer.unwrap().unwrap();
        assert_eq!(reply.status, "PENDING");
        assert!(reply.receipt.is_none());
        results.push(reply.execution.unwrap());
    }
    assert_eq!(results.len(), 32);
    assert!(results.iter().all(|v| v == &results[0]));
    timeout(Duration::from_secs(2), async {
        loop {
            if engine.ledger.lock().await.pending().is_empty() {
                break;
            }
            tokio::time::sleep(Duration::from_millis(10)).await;
        }
    })
    .await
    .unwrap();
    let retry = engine
        .clone()
        .join(call(10, None, true, "48600"))
        .await
        .unwrap();
    assert_eq!(retry.status, "EXECUTED");
    assert_eq!(retry.execution.as_ref().unwrap(), &results[0]);
    assert_eq!(f.queries.load(SeqCst), 1);
    assert_eq!(f.reports.load(SeqCst), 2);
    assert_eq!(fs::read_to_string(&path.0).unwrap().lines().count(), 1);
}

#[tokio::test]
async fn unbound_reply_and_out_of_scope_call_cannot_execute_and_conflict_stops_retries() {
    let path = Temp::new();
    let (engine, f) = setup(&path).await;
    f.resume.notify_one();
    assert_eq!(
        engine
            .clone()
            .join(call(12, None, true, "48600"))
            .await
            .unwrap_err(),
        StatusCode::BAD_GATEWAY
    );
    f.resume.notify_one();
    let inconsistent = engine.clone().join(call(13, None, false, "48600")).await;
    assert_eq!(inconsistent.unwrap_err(), StatusCode::BAD_GATEWAY);
    assert_eq!(f.queries.load(SeqCst), 2);
    assert_eq!(f.reports.load(SeqCst), 0);
    assert_eq!(fs::metadata(&path.0).unwrap().len(), 0);
    f.resume.notify_one();
    let reply = engine
        .clone()
        .join(call(14, None, true, "48600"))
        .await
        .unwrap();
    assert_eq!(reply.status, "PENDING");
    tokio::time::sleep(Duration::from_millis(400)).await;
    assert_eq!(f.reports.load(SeqCst), 1);
    assert_eq!(engine.ledger.lock().await.pending().len(), 1);
}

#[tokio::test]
async fn expired_offer_requeries_once_but_signed_denial_never_retries() {
    let path = Temp::new();
    let (engine, f) = setup(&path).await;
    let reply = engine
        .clone()
        .join(call(16, None, true, "48600"))
        .await
        .unwrap();
    assert_eq!(reply.status, "PENDING");
    assert_eq!(f.queries.load(SeqCst), 2);
    f.resume.notify_one();
    let denied = engine
        .clone()
        .join(call(15, None, false, "48600"))
        .await
        .unwrap();
    assert_eq!(denied.status, "DENIED");
    assert!(denied.execution.is_none() && denied.receipt.is_none());
    assert_eq!(f.queries.load(SeqCst), 3);
    assert_eq!(engine.manifest(id(1)).await.unwrap().len(), 1);
}

use super::*;
use admission::claim;
use ed25519_dalek::SigningKey;
use protocol::external::sign;
use std::fs;
use std::{
    pin::Pin,
    task::{Context, Waker},
};
use tokio::sync::{Semaphore, mpsc};

#[test]
fn restart_keeps_only_spent_ids() {
    let id = fresh_id().unwrap();
    let dir = std::env::temp_dir().join(id.to_string());
    fs::create_dir(&dir).unwrap();
    assert!(claim(&dir, id).unwrap());
    assert!(!claim(&dir, id).unwrap());
    assert_eq!(fs::read_dir(&dir).unwrap().count(), 1);
    assert!(fs::read(dir.join(id.to_string())).unwrap().is_empty());
    fs::remove_dir_all(dir).unwrap();
}

#[test]
fn only_retry_first_unknown_or_timeout() {
    for reason in ["TIMEOUT", "RESULT_UNKNOWN"] {
        assert!(retryable(reason, false));
        assert!(!retryable(reason, true));
    }
    for reason in ["FAILED", "NO_STOCK", "NO_QUOTE", "OK"] {
        assert!(!retryable(reason, false));
    }
}

struct Fixture {
    service: Arc<Service>,
    body: Bytes,
    id: Uuid,
    plans: mpsc::UnboundedReceiver<String>,
}

impl Fixture {
    async fn new() -> Self {
        let id = fresh_id().unwrap();
        let dir = std::env::temp_dir().join(id.to_string());
        fs::create_dir(&dir).unwrap();
        let signer = SigningKey::from_bytes(&[1; 32]);
        let platform = SigningKey::from_bytes(&[2; 32]);
        let key = signer.verifying_key();
        let listener = tokio::net::TcpListener::bind(("127.0.0.1", 0))
            .await
            .unwrap();
        let evidence = listener.local_addr().unwrap().port();
        let (tx, plans) = mpsc::unbounded_channel();
        let app = Router::new().route(
            "/v1/evidence/calls",
            post(move |body: Bytes| {
                let tx = tx.clone();
                async move {
                    let value: serde_json::Value = open(&body, "call-intent", &key).unwrap();
                    tx.send(value["action"].as_str().unwrap().into()).unwrap();
                    std::future::pending::<StatusCode>().await
                }
            }),
        );
        tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
        let service = Arc::new(Service {
            claims: Default::default(),
            signer,
            platform: platform.verifying_key(),
            dir,
            evidence,
            slots: Arc::new(Semaphore::new(32)),
            peers: ["PlannerAgent", "Merchant", "PaymentAgent"]
                .into_iter()
                .map(|name| {
                    (
                        name,
                        config::Peer {
                            port: 0,
                            keys: vec![],
                        },
                    )
                })
                .collect(),
        });
        let mandate = json!({"mandateId":id,"taskId":id,"authorizationId":id,"authorizationVersion":1,"purpose":"RUN","protocolVersion":60,"audience":"Orchestrator","target":{"actions":["CREATE_ORDER"],"facts":{"required":"A,B"}},"fixture":"STANDARD","expiresAt":now()+60000});
        let body = sign("mandate", &mandate, &platform).into();
        Self {
            service,
            body,
            id,
            plans,
        }
    }

    fn request(&self) -> impl Future<Output = StatusCode> + use<> {
        let state = State(self.service.clone());
        let body = self.body.clone();
        async move {
            start(state, body)
                .await
                .map(|pair| pair.0)
                .unwrap_or_else(|e| e)
        }
    }

    async fn exactly_one_plan(&mut self) {
        let action = tokio::time::timeout(Duration::from_secs(2), self.plans.recv())
            .await
            .expect("missing PLAN")
            .unwrap();
        assert_eq!(action, "PLAN");
        assert!(
            tokio::time::timeout(Duration::from_millis(100), self.plans.recv())
                .await
                .is_err()
        );
    }
}

impl Drop for Fixture {
    fn drop(&mut self) {
        fs::remove_dir_all(&self.service.dir).unwrap();
    }
}

fn start_waiting(mut f: Pin<&mut impl Future>) {
    assert!(
        f.as_mut()
            .poll(&mut Context::from_waker(Waker::noop()))
            .is_pending()
    );
}

#[tokio::test]
async fn cancelling_response_after_claim_cannot_lose_the_run() {
    let mut f = Fixture::new().await;
    let mut request = Box::pin(f.request());
    start_waiting(request.as_mut());
    let path = f.service.dir.join(f.id.to_string());
    tokio::time::timeout(Duration::from_secs(1), async {
        while !path.exists() {
            tokio::time::sleep(Duration::from_millis(1)).await;
        }
    })
    .await
    .unwrap();
    drop(request);
    assert_eq!(f.request().await, StatusCode::ACCEPTED);
    f.exactly_one_plan().await;
}

#[tokio::test]
async fn duplicate_shares_the_last_slot_while_plan_is_still_running() {
    let mut f = Fixture::new().await;
    let other_slots = f.service.slots.try_acquire_many(31).unwrap();
    let last = f.service.slots.try_acquire().unwrap();
    let mut first = Box::pin(f.request());
    let mut second = Box::pin(f.request());
    start_waiting(first.as_mut());
    start_waiting(second.as_mut());
    drop(last);
    assert_eq!(first.await, StatusCode::ACCEPTED);
    assert_eq!(second.await, StatusCode::ACCEPTED);
    drop(other_slots);
    f.exactly_one_plan().await;
}

#[tokio::test]
async fn invalid_marker_does_not_pretend_to_be_a_consumed_mandate() {
    let f = Fixture::new().await;
    fs::create_dir(f.service.dir.join(f.id.to_string())).unwrap();
    assert_eq!(f.request().await, StatusCode::SERVICE_UNAVAILABLE);
}

#[test]
fn failed_sync_leaves_no_spent_marker() {
    let dir = std::env::temp_dir().join(fresh_id().unwrap().to_string());
    fs::create_dir(&dir).unwrap();
    let id = fresh_id().unwrap();
    let fail = |_: &fs::File| Err(io::Error::other("cannot sync"));
    assert!(admission::persist(&dir, id, fail).is_err());
    assert!(claim(&dir, id).unwrap());
    fs::remove_dir_all(&dir).unwrap();
}

mod payment;

mod meeting;

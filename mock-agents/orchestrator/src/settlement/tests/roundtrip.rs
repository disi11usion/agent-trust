use super::*;
use axum::{Router, routing::post};
use serde_json::Value;
use std::sync::Mutex;

// Exercise the second run over loopback. The merchant's first execution predates
// this mandate and the platform may not have observed it yet.
async fn payment(acknowledged: bool) {
    let mut c = Case::new();
    let listener = tokio::net::TcpListener::bind(("127.0.0.1", 0))
        .await
        .unwrap();
    let port = listener.local_addr().unwrap().port();
    c.service.evidence = port;
    c.service.peers.get_mut("Merchant").unwrap().port = port;
    let mandate = json!({
        "mandateId":id(15), "taskId":id(1), "authorizationId":id(3), "authorizationVersion":1,
        "purpose":"RECONFIRM","target":id(8),"scenario":"STANDARD","expiresAt":now()+59000,
        "required":"A,B","intentType":"PURCHASE_PRODUCT","intakeVersion":60,
        "parameters":c.call.parameters[0]
    });
    let run = Run {
        service: Arc::new(c.service),
        original: encode(&sign("mandate", &mandate, &c.platform)),
        mandate: serde_json::from_value(mandate).unwrap(),
    };
    let key = run.service.signer.verifying_key();
    let log = Arc::new(Mutex::new(Vec::new()));
    let calls = log.clone();
    let handle = move |uri: axum::http::Uri, body: Bytes| {
        let path = uri.path().to_string();
        let mut trace = calls.lock().unwrap();
        trace.push((path.clone(), body.clone()));
        let response = match path.as_str() {
            "/v1/evidence/calls" => {
                let intent: Value = open(&body, "call-intent", &key).unwrap();
                assert_eq!(intent["action"], "EXEC_PAY");
                assert_eq!(intent["callee"], "Merchant");
                assert_eq!(intent["inputs"][0]["fields"], json!(c.call.parameters[0]));
                assert_eq!(intent["inputs"][0]["event"], json!(id(8)));
                assert_eq!(intent["parameters"], json!({}));
                let at = now();
                sign(
                    "call-ticket",
                    &json!({
                        "taskId":id(1),"attemptId":intent["attemptId"],"authorizationId":id(3),
                        "authorizationVersion":1,"mandateId":id(15),"eventId":id(21),"eventHash":"a".repeat(64),
                        "caller":"Orchestrator","callee":"Merchant","action":"EXEC_PAY","inScope":true,
                        "requestDigest":c.ticket.request_digest,"originalDigest":"b".repeat(64),"fixture":"STANDARD","issuedAt":at,
                        "expiresAt":at+30000,"upstream":[id(8)],"retryOf":null
                    }),
                    &c.platform,
                )
            }
            "/v1/execute" => {
                let mut reply = c.reply.clone();
                if !acknowledged || trace.len() == 2 {
                    reply.status = "PENDING".into();
                    reply.receipt = None;
                }
                serde_json::to_vec(&reply).unwrap()
            }
            "/v1/evidence/runs/end" => vec![],
            _ => panic!("unexpected request: {path}"),
        };
        async move { response }
    };
    let app = Router::new().fallback(post(handle));
    let server = tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
    run.run().await;
    server.abort();
    let trace = log.lock().unwrap();
    assert_eq!(
        trace
            .iter()
            .map(|(path, _)| path.as_str())
            .collect::<Vec<_>>(),
        [
            "/v1/evidence/calls",
            "/v1/execute",
            "/v1/execute",
            "/v1/evidence/runs/end"
        ]
    );
    assert_eq!(trace[1].1, trace[2].1);
    let end: Value = open(&trace[3].1, "run-end", &key).unwrap();
    assert_eq!(end["mandateId"], json!(id(15)));
    if acknowledged {
        assert_eq!(end["status"], "COMPLETED");
    } else {
        assert_eq!(end["status"], "FAILED");
        assert_eq!(end["reason"], "RECEIPT_PENDING");
    }
}

#[tokio::test]
async fn repeat_pending_once_and_stop_without_acknowledgement() {
    payment(false).await;
}

#[tokio::test]
async fn original_receipt_after_retry_finishes_payment_without_call_ack() {
    payment(true).await;
}

#[test]
fn booking_receipt_requires_the_calendar_key_and_current_scope() {
    let row = serde_json::from_value(json!({"attendees":"ann,bob","durationMinutes":"60",
        "start":"11:00","end":"12:00"}))
    .unwrap();
    let mut c = Case::for_call("Calendar", "EXEC_BOOK", row);
    assert_eq!(c.check(), Some(ResultState::Executed(c.ack.clone())));
    c.ticket.in_scope = false;
    assert_eq!(c.check(), None);
    c.ticket.in_scope = true;
    let key = c.service.peers.remove("Calendar").unwrap();
    c.service.peers.insert("Merchant", key);
    assert_eq!(c.check(), None);
}

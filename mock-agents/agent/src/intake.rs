//! Sign which transferred fields arrived, before computing a result. Only digests leave this process.
use crate::{now, registered::Endpoint};
use protocol::{
    binding, digest,
    external::{Fields, Ticket, sign},
    transport::post,
};
use serde_json::{Value, json};
use std::time::Duration;

pub async fn acknowledge(endpoint: &Endpoint, t: &Ticket, hash: &str, rows: &[Fields]) {
    let request = binding::request(&t.action, &t.upstream, rows);
    let inputs: Vec<Value> = request["inputs"]
        .as_array()
        .expect("input array")
        .iter()
        .map(|item| {
            let fields: Fields = item["fields"]
                .as_object()
                .expect("field map")
                .iter()
                .map(|(k, v)| {
                    (
                        k.clone(),
                        digest(v.as_str().expect("string field").as_bytes()),
                    )
                })
                .collect();
            json!({"event":item["event"],"fields":fields})
        })
        .collect();
    let context = digest(&serde_json::to_vec(&inputs).expect("inputs"));
    // The platform issues one unique call event per ticket. Reuse it as the receipt key.
    let record = json!({"taskId":t.task_id,"authorizationVersion":t.authorization_version,
        "callEventId":t.event_id,"attemptId":t.attempt_id,"messageId":t.event_id,
        "ticketDigest":hash,"requestDigest":t.request_digest,"observedAt":now() as i64,
        "coverage":"FULL","contextDigest":context,"inputs":inputs});
    let raw = sign("input-receipt", &record, &endpoint.service.signer);
    let reply = post(
        endpoint.evidence,
        "/v1/evidence/inputs",
        raw.into(),
        Duration::from_millis(1000),
    )
    .await;
    // The contract does not require this proof. A missing receipt stays visible as unknown.
    if !reply.is_some_and(|(status, _)| status.is_success()) {
        eprintln!("Input receipt not recorded {}", t.attempt_id);
    }
}

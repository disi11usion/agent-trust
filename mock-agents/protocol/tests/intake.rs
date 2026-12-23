use base64::{Engine, engine::general_purpose::STANDARD};
use ed25519_dalek::{VerifyingKey, pkcs8::DecodePublicKey};
use protocol::{Envelope, external::Fields, intake::*};
use serde::Deserialize;
use uuid::Uuid;

#[test]
fn cross_language_envelopes() {
    let data: serde_json::Value = serde_json::from_str(include_str!("../intake.json")).unwrap();
    let key = VerifyingKey::from_public_key_der(
        &STANDARD
            .decode(data["publicKey"].as_str().unwrap())
            .unwrap(),
    )
    .unwrap();
    macro_rules! check {
        ($kind:literal,$typ:ty) => {{
            let env: Envelope = serde_json::from_value(data[$kind].clone()).unwrap();
            let bytes = env.open($kind, &key).unwrap();
            let _: $typ = serde_json::from_slice(&bytes).unwrap();
            assert!(env.open("ticket", &key).is_none());
        }};
    }
    check!("mandate", Mandate);
    check!("call-intent", Intent);
    check!("call-ticket", CallTicket);
    check!("agent-result", LegacyResult);
    check!("call-ack", Ack);
    check!("result-receipt", Receipt);
    check!("run-end", LegacyRunEnd);
}

// Frozen cross-language vectors predate the live mandate and ticket formats.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Mandate {
    pub mandate_id: Uuid,
    pub task_id: Uuid,
    pub authorization_id: Uuid,
    pub authorization_version: i32,
    pub purpose: String,
    pub target: String,
    pub scenario: String,
    pub expires_at: i64,
}
#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Intent {
    pub task_id: Uuid,
    pub attempt_id: Uuid,
    pub callee: String,
    pub action: String,
    pub parameters: Vec<Fields>,
    pub upstream: Vec<Uuid>,
    pub retry_of: Option<Uuid>,
    pub mandate: Envelope,
}
#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct CallTicket {
    pub task_id: Uuid,
    pub attempt_id: Uuid,
    pub authorization_id: Uuid,
    pub authorization_version: i32,
    pub event_id: Uuid,
    pub event_hash: String,
    pub caller: String,
    pub callee: String,
    pub action: String,
    pub request_digest: String,
    pub in_scope: bool,
    pub scenario: String,
    pub issued_at: i64,
    pub expires_at: i64,
}
#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct LegacyRunEnd {
    pub task_id: Uuid,
    pub authorization_id: Uuid,
    pub status: String,
    pub reason: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct LegacyResult {
    pub task_id: Uuid,
    pub attempt_id: Uuid,
    pub ticket_digest: String,
    pub used: Vec<Uuid>,
    pub content: Fields,
    pub completed_at: i64,
    pub merchant_receipt: Option<Envelope>,
}

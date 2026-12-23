//! Decode these payloads only after Envelope::open verifies the original bytes.
use crate::Envelope;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use uuid::Uuid;
type Fields = BTreeMap<String, String>;

#[derive(Serialize, Deserialize, Debug)]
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
#[derive(Serialize, Deserialize, Debug)]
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
#[derive(Serialize, Deserialize, Debug)]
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
#[derive(Serialize, Deserialize, Debug)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ResultMessage {
    pub task_id: Uuid,
    pub attempt_id: Uuid,
    pub ticket_digest: String,
    pub used: Vec<Uuid>,
    pub content: Fields,
    pub completed_at: i64,
    pub merchant_receipt: Option<Envelope>,
}
#[derive(Serialize, Deserialize, Debug)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Ack {
    pub task_id: Uuid,
    pub attempt_id: Uuid,
    pub ticket_digest: String,
    pub result_digest: String,
}
#[derive(Serialize, Deserialize, Debug)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Receipt {
    pub task_id: Uuid,
    pub attempt_id: Uuid,
    pub ticket_digest: String,
    pub event_id: Uuid,
    pub event_hash: String,
    pub result_digest: String,
}
#[derive(Serialize, Deserialize, Debug)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct RunEnd {
    pub task_id: Uuid,
    pub authorization_id: Uuid,
    pub status: String,
    pub reason: String,
}

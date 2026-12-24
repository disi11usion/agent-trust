//! Decode these payloads only after Envelope::open verifies the original bytes.

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use uuid::Uuid;
type Fields = BTreeMap<String, String>;

#[derive(Serialize, Deserialize, Debug)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ResultMessage {
    pub task_id: Uuid,
    pub attempt_id: Uuid,
    pub ticket_digest: String,
    pub used: Vec<Uuid>,
    pub content: Fields,
    pub completed_at: i64,
    pub witness: Option<String>,
    pub selected: Option<Uuid>,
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
    pub mandate_id: Uuid,
    pub task_id: Uuid,
    pub authorization_id: Uuid,
    pub status: String,
    pub reason: String,
}

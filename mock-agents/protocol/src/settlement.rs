//! Signed independent settlement messages. Only decode verified payloads.
use crate::external::Fields;
use serde::{Deserialize, Serialize};
use uuid::Uuid;
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Query {
    pub task_id: Uuid,
    pub attempt_id: Uuid,
    pub request_id: Uuid,
    pub ticket_digest: String,
    pub request_digest: String,
    pub nonce: Uuid,
}
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Conclusion {
    pub task_id: Uuid,
    pub attempt_id: Uuid,
    pub request_id: Uuid,
    pub ticket_digest: String,
    pub request_digest: String,
    pub authorization_id: Uuid,
    pub authorization_version: i32,
    pub action: String,
    pub nonce: Uuid,
    pub conclusion_id: Uuid,
    pub value: String,
    pub reason_code: String,
    pub history_hash: String,
    pub issued_at: i64,
    pub expires_at: i64,
}
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Execution {
    pub task_id: Uuid,
    pub attempt_id: Uuid,
    pub request_id: Uuid,
    pub ticket_digest: String,
    pub request_digest: String,
    pub authorization_id: Uuid,
    pub authorization_version: i32,
    pub action: String,
    pub conclusion_digest: String,
    pub parameters: Fields,
    pub execution_id: Uuid,
    pub executed_at: i64,
}
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Acknowledgement {
    pub task_id: Uuid,
    pub request_id: Uuid,
    pub execution_id: Uuid,
    pub event_id: Uuid,
    pub receipt_digest: String,
}
/// Outer delivery only. All binary values are base64 of the original envelope.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Settlement {
    pub status: String,
    pub ticket: String,
    pub conclusion: String,
    pub execution: Option<String>,
    pub receipt: Option<String>,
}

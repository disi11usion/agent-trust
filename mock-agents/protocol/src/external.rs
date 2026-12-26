//! The independent agent protocol. Old dispatch tickets are a separate signature domain.
use crate::{Envelope, digest, intake::Receipt};
use base64::{Engine, engine::general_purpose::STANDARD};
use ed25519_dalek::{SigningKey, VerifyingKey};
use serde::{Deserialize, Serialize, de::DeserializeOwned};
use std::collections::{BTreeMap, HashSet};
use std::{
    fs,
    io::{self, Read},
};
use uuid::Uuid;

pub fn fresh_id() -> io::Result<Uuid> {
    let mut bytes = [0; 16];
    fs::File::open("/dev/urandom")?.read_exact(&mut bytes)?;
    Ok(uuid::Builder::from_random_bytes(bytes).into_uuid())
}

pub type Fields = BTreeMap<String, String>;

pub fn encode(raw: &[u8]) -> String {
    STANDARD.encode(raw)
}
pub fn decode(raw: &str) -> Option<Vec<u8>> {
    STANDARD.decode(raw).ok()
}

pub fn sign(kind: &str, value: &impl Serialize, key: &SigningKey) -> Vec<u8> {
    let payload = serde_json::to_vec(value).expect("message");
    serde_json::to_vec(&Envelope::sign(kind, &payload, key)).expect("envelope")
}

pub fn open<T: DeserializeOwned>(raw: &[u8], kind: &str, key: &VerifyingKey) -> Option<T> {
    let envelope: Envelope = serde_json::from_slice(raw).ok()?;
    serde_json::from_slice(&envelope.open(kind, key)?).ok()
}

#[derive(Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub struct Call {
    pub ticket: String,
    pub parameters: Vec<Fields>,
}

impl Call {
    pub fn open(&self, key: &VerifyingKey) -> Option<(Ticket, String)> {
        let raw = decode(&self.ticket)?;
        Some((open(&raw, "call-ticket", key)?, digest(&raw)))
    }
}

#[derive(Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Delivery {
    pub result: String,
    pub receipt: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Ticket {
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
    #[serde(rename = "fixture")]
    pub scenario: String,
    pub original_digest: String,
    pub issued_at: i64,
    pub expires_at: i64,
    pub upstream: Vec<Uuid>,
    // Missing is not equivalent to an explicit first attempt.
    #[serde(deserialize_with = "Deserialize::deserialize")]
    pub retry_of: Option<Uuid>,
    pub mandate_id: Uuid,
}

fn hash(value: &str) -> bool {
    value.len() == 64 && value.bytes().all(|b| b.is_ascii_hexdigit())
}

impl Ticket {
    pub fn valid(&self, role: &str, rows: &[Fields], at: i64) -> bool {
        self.callee == role
            && self.authorization_version > 0
            && hash(&self.original_digest)
            && [
                self.mandate_id,
                self.task_id,
                self.attempt_id,
                self.event_id,
                self.authorization_id,
            ]
            .iter()
            .chain(&self.upstream)
            .chain(&self.retry_of)
            .all(|id| !id.is_nil())
            && self.upstream.iter().collect::<HashSet<_>>().len() == self.upstream.len()
            && hash(&self.event_hash)
            && self.issued_at > 0
            && self.issued_at <= at
            && at < self.expires_at
            && self.expires_at - self.issued_at <= 30000
            && self.request_digest == crate::binding::hash(&self.action, &self.upstream, rows)
            && crate::binding::accepts(self, role, rows)
    }
}

pub fn verify_receipt(
    raw: &[u8],
    key: &VerifyingKey,
    ticket: &Ticket,
    ticket_digest: &str,
    result: &[u8],
) -> Option<Uuid> {
    let receipt: Receipt = open(raw, "result-receipt", key)?;
    (receipt.task_id == ticket.task_id
        && receipt.attempt_id == ticket.attempt_id
        && receipt.ticket_digest == ticket_digest
        && receipt.result_digest == digest(result)
        && !receipt.event_id.is_nil()
        && hash(&receipt.event_hash))
    .then_some(receipt.event_id)
}

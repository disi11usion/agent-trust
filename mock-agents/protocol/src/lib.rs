use base64::{Engine, engine::general_purpose::STANDARD};
use ed25519_dalek::{Signature, Signer, SigningKey, VerifyingKey, pkcs8::EncodePublicKey};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Envelope {
    pub payload: String,
    pub key_id: String,
    pub signature: String,
}

/// Only the explicit private-network profile changes the loopback defaults.
pub fn compose() -> bool {
    match std::env::var("AGENT_NETWORK").as_deref() {
        Ok("compose") => true,
        Err(std::env::VarError::NotPresent) | Ok("loopback") => false,
        _ => panic!("invalid network mode"),
    }
}

pub fn bind_host() -> &'static str {
    if compose() { "0.0.0.0" } else { "127.0.0.1" }
}

pub const RESULT: &str = "agent-result";

pub fn digest(data: &[u8]) -> String {
    format!("{:x}", Sha256::digest(data))
}

pub fn key_id(key: &VerifyingKey) -> String {
    digest(key.to_public_key_der().expect("Ed25519 SPKI").as_bytes())
}

fn message(kind: &str, payload: &[u8]) -> Vec<u8> {
    [format!("AgentTrust/{kind}/v1\n").as_bytes(), payload].concat()
}

impl Envelope {
    pub fn sign(kind: &str, payload: &[u8], key: &SigningKey) -> Self {
        Self {
            payload: STANDARD.encode(payload),
            key_id: key_id(&key.verifying_key()),
            signature: STANDARD.encode(key.sign(&message(kind, payload)).to_bytes()),
        }
    }
    pub fn open(&self, kind: &str, key: &VerifyingKey) -> Option<Vec<u8>> {
        if self.key_id != key_id(key) {
            return None;
        }
        let payload = STANDARD.decode(&self.payload).ok()?;
        let sig = Signature::from_slice(&STANDARD.decode(&self.signature).ok()?).ok()?;
        key.verify_strict(&message(kind, &payload), &sig).ok()?;
        Some(payload)
    }
}
mod merchant;
pub use merchant::{CALLS, Content, Quote, RECEIPT, Receipt};

#[cfg(test)]
mod tests {
    use super::*;
    const TICKET: &str = "ticket";
    use ed25519_dalek::pkcs8::DecodePublicKey;
    #[test]
    fn shared_raw_bytes() {
        let data: serde_json::Value = serde_json::from_str(include_str!("../vector.json")).unwrap();
        let read = |name: &str| {
            VerifyingKey::from_public_key_der(
                &STANDARD.decode(data[name].as_str().unwrap()).unwrap(),
            )
            .unwrap()
        };
        let public = read("publicKey");
        let mut env: Envelope = serde_json::from_value(data["envelope"].clone()).unwrap();
        assert_eq!(
            env.open(TICKET, &public).unwrap(),
            "{\"商品\": \"机械键盘\", \"编号\": 42}\n".as_bytes()
        );
        for kind in [RESULT, "tool-receipt", "executor-calls"] {
            assert!(env.open(kind, &public).is_none());
        }
        let other = read("otherKey");
        let mut wrong = env.clone();
        wrong.key_id = key_id(&other);
        assert!(wrong.open(TICKET, &other).is_none());
        env.payload = STANDARD.encode("篡改");
        assert!(env.open(TICKET, &public).is_none());
    }
}
pub mod binding;
pub mod delegation;
pub mod external;
pub mod intake;
pub mod manifest;
pub mod meeting;
pub mod settlement;
pub mod transport;

use base64::{Engine, engine::general_purpose::STANDARD};
use ed25519_dalek::{VerifyingKey, pkcs8::DecodePublicKey};
use protocol::{
    Envelope,
    settlement::{Acknowledgement, Conclusion, Execution, Query},
};
use serde_json::Value;

fn verified(cases: &Value, kind: &str) -> Vec<u8> {
    let sample = &cases[kind];
    let key = VerifyingKey::from_public_key_der(
        &STANDARD.decode(sample["spki"].as_str().unwrap()).unwrap(),
    )
    .unwrap();
    let env: Envelope = serde_json::from_value(sample["envelope"].clone()).unwrap();
    let raw = env.open(kind, &key).unwrap();
    for other in cases.as_object().unwrap().keys() {
        if other != kind {
            assert!(env.open(other, &key).is_none());
        }
    }
    raw
}

#[test]
fn protocol_60_signed_bytes() {
    let cases: Value = serde_json::from_str(include_str!("../v60.json")).unwrap();
    assert_eq!(cases.as_object().unwrap().len(), 15);
    for kind in cases.as_object().unwrap().keys() {
        let raw = verified(&cases, kind);
        assert!(serde_json::from_slice::<Value>(&raw).unwrap().is_object());
    }
}

#[test]
fn settlement_payloads_match_wire_types() {
    let cases: Value = serde_json::from_str(include_str!("../v60.json")).unwrap();
    let payload = |kind| verified(&cases, kind);
    let _: Query = serde_json::from_slice(&payload("conclusion-request")).unwrap();
    let _: Conclusion = serde_json::from_slice(&payload("conclusion")).unwrap();
    let _: Execution = serde_json::from_slice(&payload("execution-receipt")).unwrap();
    let _: Acknowledgement = serde_json::from_slice(&payload("execution-ack")).unwrap();
}

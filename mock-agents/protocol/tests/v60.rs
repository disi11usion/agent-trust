use base64::{Engine, engine::general_purpose::STANDARD};
use ed25519_dalek::{VerifyingKey, pkcs8::DecodePublicKey};
use protocol::Envelope;

#[test]
fn protocol_60_signed_bytes() {
    let cases: serde_json::Value = serde_json::from_str(include_str!("../v60.json")).unwrap();
    assert_eq!(cases.as_object().unwrap().len(), 15);
    for (kind, v) in cases.as_object().unwrap() {
        let key = VerifyingKey::from_public_key_der(
            &STANDARD.decode(v["spki"].as_str().unwrap()).unwrap(),
        )
        .unwrap();
        let env: Envelope = serde_json::from_value(v["envelope"].clone()).unwrap();
        let raw = env.open(kind, &key).unwrap();
        assert!(
            serde_json::from_slice::<serde_json::Value>(&raw)
                .unwrap()
                .is_object()
        );
        assert!(env.open("wrong", &key).is_none());
    }
}

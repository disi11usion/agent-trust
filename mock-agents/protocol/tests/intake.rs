use base64::{Engine, engine::general_purpose::STANDARD};
use ed25519_dalek::{VerifyingKey, pkcs8::DecodePublicKey};
use protocol::{Envelope, intake::*};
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
    check!("agent-result", ResultMessage);
    check!("call-ack", Ack);
    check!("result-receipt", Receipt);
    check!("run-end", RunEnd);
}

use ed25519_dalek::{VerifyingKey, pkcs8::DecodePublicKey};
use protocol::{Envelope, external::decode, settlement::*};

#[test]
fn shared_signed_bytes_and_distinct_domains() {
    let data: serde_json::Value = serde_json::from_str(include_str!("../settlement.json")).unwrap();
    let key =
        VerifyingKey::from_public_key_der(&decode(data["publicKey"].as_str().unwrap()).unwrap())
            .unwrap();
    let kinds = [
        "conclusion-request",
        "conclusion",
        "execution-receipt",
        "execution-ack",
    ];
    macro_rules! check {
        ($kind:literal,$t:ty) => {{
            let env: Envelope = serde_json::from_value(data[$kind].clone()).unwrap();
            let raw = env.open($kind, &key).unwrap();
            let _: $t = serde_json::from_slice(&raw).unwrap();
            for other in kinds {
                if other != $kind {
                    assert!(env.open(other, &key).is_none());
                }
            }
        }};
    }
    check!("conclusion-request", Query);
    check!("conclusion", Conclusion);
    check!("execution-receipt", Execution);
    check!("execution-ack", Acknowledgement);
}
#[test]
fn ticket_roles() {
    use protocol::external::{Fields, Ticket};
    let id = uuid::Uuid::from_u128(42);
    let params = vec![Fields::from([
        ("productId".into(), "KB-1".into()),
        ("merchantId".into(), "A".into()),
        ("quantity".into(), "1".into()),
        ("amountMinor".into(), "48600".into()),
        ("currency".into(), "CNY".into()),
        ("payee".into(), "A".into()),
    ])];
    let ticket = serde_json::json!({"taskId":id,"attemptId":id,"authorizationId":id,"authorizationVersion":1,"eventId":id,"eventHash":"a".repeat(64),"caller":"Orchestrator","callee":"Merchant","action":"EXEC_ORDER","requestDigest":protocol::binding::hash("EXEC_ORDER",&[id],&params),"inScope":false,"originalDigest":"b".repeat(64),"fixture":"STANDARD","issuedAt":1,"expiresAt":2001,"upstream":[id],"retryOf":null,"mandateId":id});
    let t: Ticket = serde_json::from_value(ticket).unwrap();
    assert!(t.valid("Merchant", &params, 2));
    assert!(!t.valid("OrderAgent", &params, 2));
}

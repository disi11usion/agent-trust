use super::*;
use serde_json::json;
use std::fs;
use std::time::{SystemTime, UNIX_EPOCH};

fn ticket() -> Ticket {
    let id = Uuid::from_u128(42);
    serde_json::from_value(json!({"version":2,"taskId":id,"rootEventId":id,"startEventId":id,
        "startHash":"a".repeat(64),"attemptId":id,"delegationId":id,"authorizationId":id,
        "authorizationVersion":1,"agentId":"SearchAgent-A","action":"SEARCH","tool":"catalog_search",
        "parameters":{"planId":id,"merchantId":"A","productId":"KB-1"},
        "requestDigest":digest(format!("AgentTrust/search-params/v1\nSEARCH\ncatalog_search\n{id}\nA\nKB-1").as_bytes()),
        "issuedAt":10,"expiresAt":1010,"fixture":{"scenario":"STANDARD","retry":false,"probe":false}})).unwrap()
}

#[test]
fn replay_counts_and_validates_every_record() {
    let stamp = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap()
        .as_nanos();
    let path = std::env::temp_dir().join(format!("merchant-{}-{stamp}", std::process::id()));
    let key = SigningKey::from_bytes(&[7; 32]);
    let t = ticket();
    let mut journal = Journal::open(&path, &key).unwrap();
    assert!(Journal::open(&path, &key).is_err());
    let first = journal.quote(&t, &"a".repeat(64), 23, &key).unwrap();
    assert!(matches!(
        journal.quote(&t, &"b".repeat(64), 24, &key),
        Err(Error::Conflict)
    ));
    drop(journal);
    let mut journal = Journal::open(&path, &key).unwrap();
    let again = journal.quote(&t, &"a".repeat(64), 25, &key).unwrap();
    assert_eq!(
        first.merchant_receipt.signature,
        again.merchant_receipt.signature
    );
    assert_eq!(journal.calls(t.task_id).unwrap()[0].count, 2);
    drop(journal);
    assert!(Journal::open(&path, &SigningKey::from_bytes(&[8; 32])).is_err());
    let data = fs::read_to_string(&path).unwrap();
    fs::write(&path, data.replace("45000", "44000")).unwrap();
    assert!(Journal::open(&path, &key).is_err());
    fs::write(&path, &data[..data.len() - 1]).unwrap();
    assert!(Journal::open(&path, &key).is_err());
    fs::remove_file(path).unwrap();
}

#[test]
fn receipt_covers_status_and_content() {
    let key = SigningKey::from_bytes(&[9; 32]);
    let t = ticket();
    let mut quote = catalog::issue(&t, &"a".repeat(64), 42, &key);
    let public = key.verifying_key();
    assert!(
        quote
            .merchant_receipt
            .open(protocol::CALLS, &public)
            .is_none()
    );
    let bytes = quote.merchant_receipt.open(RECEIPT, &public).unwrap();
    let receipt: Receipt = serde_json::from_slice(&bytes).unwrap();
    assert_eq!(receipt.request_digest, t.request_digest);
    assert_eq!(receipt.response_digest, quote.content.response_digest("OK"));
    assert_ne!(
        receipt.response_digest,
        quote.content.response_digest("NO_STOCK")
    );
    quote.content.price_minor += 1;
    assert_ne!(receipt.response_digest, quote.content.response_digest("OK"));
}

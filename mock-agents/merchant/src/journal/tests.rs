use super::*;
use protocol::Ticket;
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
    let first = journal
        .quote(&t, &"a".repeat(64), crate::now(), &key)
        .unwrap();
    assert!(matches!(
        journal.quote(&t, &"b".repeat(64), crate::now(), &key),
        Err(Error::Conflict)
    ));
    drop(journal);
    let mut journal = Journal::open(&path, &key).unwrap();
    let again = journal
        .quote(&t, &"a".repeat(64), crate::now(), &key)
        .unwrap();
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

fn journal_path(name: &str) -> std::path::PathBuf {
    let dir = std::env::temp_dir().join(format!(
        "merchant-{name}-{}-{}",
        std::process::id(),
        crate::now()
    ));
    fs::create_dir(&dir).unwrap();
    dir.join("calls.jsonl")
}

#[test]
fn recover_only_torn_tail_after_backing_up_original() {
    let path = journal_path("tail");
    let key = SigningKey::from_bytes(&[7; 32]);
    let t = ticket();
    let mut log = Journal::open(&path, &key).unwrap();
    log.quote(&t, &"a".repeat(64), crate::now(), &key).unwrap();
    drop(log);
    let line = fs::read(&path).unwrap();
    let torn = [&line[..], &line[..line.len() / 2]].concat();
    fs::write(&path, &torn).unwrap();
    let log = Journal::open(&path, &key).unwrap();
    assert_eq!(log.calls(t.task_id).unwrap()[0].count, 1);
    assert_eq!(fs::read(&path).unwrap(), line);
    let dir = path.parent().unwrap();
    assert!(
        fs::read_dir(dir)
            .unwrap()
            .any(|e| fs::read(e.unwrap().path()).unwrap() == torn)
    );
    drop(log);
    for bad in [
        [&line[..100], b"\n", &line[..]].concat(),
        [&line[..], b"garbage"].concat(),
        [&line[..], b"{\"status\":\"OK\"\n"].concat(),
    ] {
        fs::write(&path, &bad).unwrap();
        assert!(Journal::open(&path, &key).is_err());
        assert_eq!(fs::read(&path).unwrap(), bad);
    }
    fs::write(&path, &torn).unwrap();
    assert!(Journal::open(&path, &SigningKey::from_bytes(&[8; 32])).is_err());
    assert_eq!(fs::read(&path).unwrap(), torn);
    fs::remove_dir_all(dir).unwrap();
}

#[test]
fn retention_preserves_live_receipts_counts_and_lock_across_restart() {
    let path = journal_path("retention");
    let key = SigningKey::from_bytes(&[7; 32]);
    let mut log = Journal::open(&path, &key).unwrap();
    let mut t = ticket();
    let now = crate::now();
    let hash = "a".repeat(64);
    log.quote(&t, &hash, now - 86_401_000, &key).unwrap();
    t.attempt_id = Uuid::from_u128(43);
    let live = log.quote(&t, &hash, now - 86_390_000, &key).unwrap();
    log.quote(&t, &hash, now, &key).unwrap();
    drop(log);
    let mut log = Journal::open(&path, &key).unwrap();
    assert_eq!(log.calls(t.task_id).unwrap().len(), 1);
    assert_eq!(log.calls(t.task_id).unwrap()[0].count, 2);
    assert_eq!(fs::read_to_string(&path).unwrap().lines().count(), 2);
    assert!(Journal::open(&path, &key).is_err());
    assert_eq!(
        log.quote(&t, &hash, now, &key)
            .unwrap()
            .merchant_receipt
            .signature,
        live.merchant_receipt.signature
    );
    assert!(matches!(
        log.quote(&t, "wrong", now, &key),
        Err(Error::Conflict)
    ));
    drop(log);
    let log = Journal::open(&path, &key).unwrap();
    assert_eq!(log.calls(t.task_id).unwrap()[0].count, 3);
    fs::remove_dir_all(path.parent().unwrap()).unwrap();
}

#[test]
fn never_truncate_a_complete_signature_with_missing_braces() {
    let path = journal_path("signature");
    let key = SigningKey::from_bytes(&[7; 32]);
    let mut quote = catalog::issue(&ticket(), "hash", crate::now(), &key);
    quote.merchant_receipt.signature = "a".repeat(88);
    let mut bytes = serde_json::to_vec(&quote).unwrap();
    bytes.truncate(bytes.len() - 2);
    fs::write(&path, &bytes).unwrap();
    assert!(Journal::open(&path, &key).is_err());
    assert_eq!(fs::read(&path).unwrap(), bytes);
    fs::remove_dir_all(path.parent().unwrap()).unwrap();
}

#[test]
fn rotation_failure_latches_until_replay_without_damaging_the_original() {
    let path = journal_path("rotate");
    let key = SigningKey::from_bytes(&[7; 32]);
    let mut log = Journal::open(&path, &key).unwrap();
    let now = crate::now();
    let t = ticket();
    log.quote(&t, "hash", now, &key).unwrap();
    let original = fs::read(&path).unwrap();
    fs::create_dir(path.with_extension("jsonl.compacting")).unwrap();
    log.compact(now + 86_400_000).unwrap();
    assert_eq!(log.calls(t.task_id).unwrap().len(), 1);
    assert!(log.compact(now + 86_400_001).is_err());
    assert!(!log.healthy());
    assert!(log.calls(t.task_id).is_err());
    assert!(log.quote(&t, "hash", now, &key).is_err());
    assert_eq!(fs::read(&path).unwrap(), original);
    drop(log);
    assert!(Journal::open(&path, &key).unwrap().healthy());
    fs::remove_dir_all(path.parent().unwrap()).unwrap();
}

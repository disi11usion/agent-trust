use super::*;
use std::fs;

#[test]
fn restart_keeps_only_spent_ids() {
    let id = fresh_id().unwrap();
    let dir = std::env::temp_dir().join(id.to_string());
    fs::create_dir(&dir).unwrap();
    assert!(claim(&dir, id).unwrap());
    assert!(!claim(&dir, id).unwrap());
    assert_eq!(fs::read_dir(&dir).unwrap().count(), 1);
    assert!(fs::read(dir.join(id.to_string())).unwrap().is_empty());
    fs::remove_dir_all(dir).unwrap();
}

#[test]
fn only_retry_first_unknown_or_timeout() {
    for reason in ["TIMEOUT", "RESULT_UNKNOWN"] {
        assert!(retryable(reason, false));
        assert!(!retryable(reason, true));
    }
    for reason in ["FAILED", "NO_STOCK", "NO_QUOTE", "OK"] {
        assert!(!retryable(reason, false));
    }
}

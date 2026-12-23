use super::*;
use std::cell::Cell;

thread_local! {
    pub static CLOCK: Cell<Option<u64>> = const { Cell::new(None) };
}

#[tokio::test]
async fn full_cache_protects_takeover_then_releases_expired_entries() {
    let service = Arc::new(Service {
        role: "PlannerAgent".into(),
        platform: SigningKey::from_bytes(&[1; 32]).verifying_key(),
        merchant_port: 0,
        signer: SigningKey::from_bytes(&[2; 32]),
        results: Mutex::default(),
    });
    let complete = |id, hash| {
        service.complete(Uuid::from_u128(id), hash, now() + 2000, || {
            Some(serde_json::json!({}))
        })
    };
    let lookup_id = |id| lookup(State(service.clone()), Path(Uuid::from_u128(id)));
    CLOCK.set(Some(1_000));
    let original = complete(1, "first").unwrap().1;
    CLOCK.set(Some(121_000));
    for id in 2..=16384 {
        complete(id, "live").unwrap();
    }
    assert_eq!(lookup_id(1).await.unwrap().1, original);
    assert_eq!(complete(1, "changed").unwrap_err(), StatusCode::CONFLICT);
    assert_eq!(
        complete(16385, "new").unwrap_err(),
        StatusCode::SERVICE_UNAVAILABLE
    );
    CLOCK.set(Some(611_000));
    assert!(complete(16385, "new").is_ok());
    assert_eq!(lookup_id(1).await.unwrap_err(), StatusCode::NOT_FOUND);
    assert!(lookup_id(2).await.is_ok());
    CLOCK.set(Some(800_000));
    assert_eq!(lookup_id(2).await.unwrap_err(), StatusCode::NOT_FOUND);
}

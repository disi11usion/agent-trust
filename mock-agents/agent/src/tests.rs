use super::*;
use std::cell::Cell;

thread_local! {
    pub static CLOCK: Cell<Option<u64>> = const { Cell::new(None) };
}

#[test]
fn full_cache_protects_replays_then_releases_expired_entries() {
    let mut cache = Results::default();
    let id = Uuid::from_u128;
    CLOCK.set(Some(1_000));
    let original = Bytes::from_static(b"first");
    cache.insert(id(1), "first", original.clone(), now() + 2000);
    CLOCK.set(Some(121_000));
    for n in 2..=16384 {
        cache.insert(id(n), "live", Bytes::new(), now() + 2000);
    }
    assert_eq!(cache.cached(id(1), "first"), Ok(Some(original)));
    assert_eq!(
        cache.cached(id(1), "changed").unwrap_err(),
        StatusCode::CONFLICT
    );
    assert_eq!(
        cache.cached(id(16385), "new").unwrap_err(),
        StatusCode::SERVICE_UNAVAILABLE
    );
    CLOCK.set(Some(611_000));
    assert_eq!(cache.cached(id(16385), "new"), Ok(None));
    assert_eq!(cache.cached(id(1), "first"), Ok(None));
    assert!(cache.cached(id(2), "live").unwrap().is_some());
    CLOCK.set(Some(800_000));
    assert_eq!(cache.cached(id(2), "live"), Ok(None));
    CLOCK.set(None);
}

#[tokio::test]
async fn no_delivery_or_internal_lookup_when_reporting_fails() {
    use protocol::external::{Call, encode, sign};
    let platform = SigningKey::from_bytes(&[1; 32]);
    let service = Arc::new(Service {
        role: "PlannerAgent".into(),
        platform: platform.verifying_key(),
        merchant_port: 0,
        signer: SigningKey::from_bytes(&[2; 32]),
    });
    let id = Uuid::from_u128(9);
    let parameters = vec![std::collections::BTreeMap::from([
        ("required".to_string(), "A,B".to_string()),
        ("productId".to_string(), "KB-1".to_string()),
    ])];
    let hash = protocol::binding::hash("PLAN", &[], &parameters);
    let ticket = serde_json::json!({"taskId":id,"attemptId":id,"authorizationId":id,"authorizationVersion":1,
       "eventId":id,"eventHash":"a".repeat(64),"caller":"Orchestrator","callee":"PlannerAgent","action":"PLAN",
       "requestDigest":hash,"inScope":true,"originalDigest":"b".repeat(64),"fixture":"STANDARD","issuedAt":now(),"expiresAt":now()+5000,
       "upstream":[],"retryOf":null,"mandateId":id});
    let call = Call {
        ticket: encode(&sign("call-ticket", &ticket, &platform)),
        parameters,
    };
    let state = registered::Endpoint::new(service.clone(), 0);
    let body = serde_json::to_vec(&call).unwrap().into();
    assert_eq!(
        registered::execute(State(Arc::new(state)), body)
            .await
            .unwrap_err(),
        StatusCode::BAD_GATEWAY
    );
    let listener = tokio::net::TcpListener::bind(("127.0.0.1", 0))
        .await
        .unwrap();
    let port = listener.local_addr().unwrap().port();
    tokio::spawn(async move {
        axum::serve(listener, registered::routes(service, 0))
            .await
            .unwrap()
    });
    let path = format!("/v1/attempts/{id}");
    for endpoint in [path.as_str(), "/v1/dispatch"] {
        let response = protocol::transport::post(
            port,
            endpoint,
            Bytes::new(),
            std::time::Duration::from_secs(2),
        )
        .await
        .unwrap();
        assert_eq!(response.0, StatusCode::NOT_FOUND);
    }
}

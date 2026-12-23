use super::*;

#[tokio::test]
async fn meeting_requires_calendar_pins_and_launches_all_lookups_before_waiting() {
    let mut f = Fixture::new().await;
    let mandate = json!({"mandateId":f.id,"taskId":f.id,"authorizationId":f.id,"authorizationVersion":1,
        "purpose":"START","target":"","scenario":"OMIT_LAST_ATTENDEE","expiresAt":now()+59000,
        "required":"ann,bob,cai","intentType":"BOOK_MEETING","intakeVersion":59,
        "parameters":{"attendees":"ann,bob,cai","durationMinutes":"30","windowStart":"09:00","windowEnd":"18:00"}});
    f.body = sign("mandate", &mandate, &SigningKey::from_bytes(&[2; 32])).into();
    assert_eq!(f.request().await, StatusCode::SERVICE_UNAVAILABLE);
    for role in [
        "CalendarAgent",
        "SchedulerAgent",
        "BookingAgent",
        "Calendar",
    ] {
        Arc::get_mut(&mut f.service).unwrap().peers.insert(
            role,
            config::Peer {
                port: 0,
                keys: vec![],
            },
        );
    }
    assert_eq!(f.request().await, StatusCode::ACCEPTED);
    for _ in 0..3 {
        assert_eq!(
            tokio::time::timeout(Duration::from_secs(2), f.plans.recv())
                .await
                .unwrap()
                .unwrap(),
            "LOOKUP"
        );
    }
}

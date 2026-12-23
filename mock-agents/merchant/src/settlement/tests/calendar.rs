use super::*;

fn booking(request: u128, scope: bool) -> Call {
    let parameters = vec![
        serde_json::from_value(json!({
            "attendees":"ann,bob","durationMinutes":"30","start":"11:00","end":"11:30"
        }))
        .unwrap(),
    ];
    let issued = at() - 100;
    let ticket = json!({"taskId":id(1),"attemptId":random_id().unwrap(),"authorizationId":id(3),
        "authorizationVersion":1,"eventId":id(4),"eventHash":"a".repeat(64),"caller":"Orchestrator",
        "callee":"Calendar","action":"EXEC_BOOK",
        "requestDigest":protocol::binding::hash("EXEC_ORDER",&[id(request)],&parameters),"inScope":scope,
        "originalDigest":"b".repeat(64),"fixture":"STANDARD","issuedAt":issued,"expiresAt":issued+30000,
        "upstream":[id(request)],"retryOf":null,"mandateId":random_id().unwrap()});
    Call {
        ticket: encode(&sign("call-ticket", &ticket, &platform())),
        parameters,
    }
}

#[test]
fn one_booking_per_version_survives_replay() {
    let path = Temp::new();
    let mut log = path.open_as(Executor::Calendar).unwrap();
    let request = |id, scope| {
        Request::new(
            booking(id, scope),
            &platform().verifying_key(),
            at(),
            Executor::Calendar,
        )
        .unwrap()
    };
    assert_eq!(
        commit(&mut log, &request(9, false)).err(),
        Some(StatusCode::FORBIDDEN)
    );
    let (_, row) = commit(&mut log, &request(10, true)).unwrap();
    drop(log);
    assert!(path.open().is_err());
    let mut log = path.open_as(Executor::Calendar).unwrap();
    let prior = log.prior(&request(10, true)).unwrap().unwrap();
    assert_eq!(prior.execution.unwrap(), row.execution);
    assert_eq!(
        commit(&mut log, &request(11, true)).err(),
        Some(StatusCode::CONFLICT)
    );
    assert_eq!(log.pending().len(), 1);
    assert_eq!(log.manifest(id(1)).unwrap(), vec![row.execution]);
}

#[test]
fn executor_rejects_tickets_and_records_for_the_other_role_even_with_a_shared_test_key() {
    let key = platform().verifying_key();
    let order = call(1, None, true, "48600");
    let raw = Call {
        ticket: order.original.clone(),
        parameters: vec![order.parameters.clone()],
    };
    assert_eq!(
        Request::new(raw, &key, at(), Executor::Calendar).err(),
        Some(StatusCode::FORBIDDEN)
    );
    assert_eq!(
        Request::new(booking(2, true), &key, at(), Executor::Merchant).err(),
        Some(StatusCode::FORBIDDEN)
    );
    let path = Temp::new();
    commit(&mut path.open().unwrap(), &order).unwrap();
    assert!(path.open_as(Executor::Calendar).is_err());
}

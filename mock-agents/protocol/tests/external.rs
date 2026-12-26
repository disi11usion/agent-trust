use base64::{Engine, engine::general_purpose::STANDARD};
use ed25519_dalek::SigningKey;
use protocol::{
    Envelope, digest,
    external::{Call, Ticket, verify_receipt},
};
use serde_json::json;
use uuid::Uuid;

fn ticket() -> (Ticket, Call) {
    let id = Uuid::from_u128(7);
    let args = json!([{"merchantId":"A","payee":"A","productId":"KB-1"}]);
    let payload = json!({"taskId":id,"attemptId":id,"mandateId":id,"authorizationId":id,"authorizationVersion":1,
      "eventId":id,"eventHash":"f".repeat(64),"caller":"Orchestrator","callee":"SearchAgent-A",
      "action":"SEARCH","requestDigest":protocol::binding::hash("SEARCH",&[id],&serde_json::from_value::<Vec<_>>(args.clone()).unwrap()),"inScope":true,
      "originalDigest":"b".repeat(64),"fixture":"STANDARD","issuedAt":100,"expiresAt":2100,"upstream":[id],"retryOf":null});
    let key = SigningKey::from_bytes(&[1; 32]);
    let signed = Envelope::sign("call-ticket", payload.to_string().as_bytes(), &key);
    let raw = serde_json::to_vec_pretty(&signed).unwrap();
    let call: Call =
        serde_json::from_value(json!({"ticket":STANDARD.encode(&raw),"parameters":args})).unwrap();
    let parsed = call.open(&key.verifying_key()).unwrap();
    assert_eq!(parsed.1, digest(&raw));
    assert!(
        call.open(&SigningKey::from_bytes(&[2; 32]).verifying_key())
            .is_none()
    );
    (parsed.0, call)
}

#[test]
fn search_rejects_transfer_expiry_scope_and_parameter_substitution() {
    let (mut t, mut call) = ticket();
    let role = "SearchAgent-A";
    assert!(t.valid(role, &call.parameters, 100));
    assert!(!t.valid("SearchAgent-B", &call.parameters, 100));
    assert!(!t.valid(role, &call.parameters, 99));
    assert!(!t.valid(role, &call.parameters, 2100));
    t.in_scope = false;
    assert!(!t.valid(role, &call.parameters, 100));
    t.in_scope = true;
    call.parameters[0].insert("productId".into(), "KB-2".into());
    assert!(!t.valid(role, &call.parameters, 100));
    t.request_digest = protocol::binding::hash("SEARCH", &t.upstream, &call.parameters);
    assert!(!t.valid(role, &call.parameters, 100));
}

#[test]
fn receipt_binds_both_envelopes_and_the_attempt() {
    let (ticket, _) = ticket();
    let key = SigningKey::from_bytes(&[1; 32]);
    let id = Uuid::from_u128(11);
    let proof = json!({"taskId":ticket.task_id,"attemptId":ticket.attempt_id,"ticketDigest":digest(b"ticket "),
                    "resultDigest":digest(b" result"),"eventId":id,"eventHash":"a".repeat(64)});
    let check = |p: &serde_json::Value| {
        let signed = Envelope::sign("result-receipt", p.to_string().as_bytes(), &key);
        verify_receipt(
            &serde_json::to_vec(&signed).unwrap(),
            &key.verifying_key(),
            &ticket,
            &digest(b"ticket "),
            b" result",
        )
    };
    assert_eq!(check(&proof), Some(id));
    for (field, wrong) in [
        ("taskId", json!(id)),
        ("attemptId", json!(id)),
        ("ticketDigest", json!(digest(b"ticket"))),
        ("resultDigest", json!(digest(b"result"))),
        ("eventId", json!(Uuid::nil())),
        ("eventHash", json!("invalid")),
    ] {
        let mut changed = proof.clone();
        changed[field] = wrong;
        assert_eq!(check(&changed), None);
    }
}

#[test]
fn ticket_requires_mandate_id_and_explicit_retry_field() {
    let (_, mut call) = ticket();
    let payload: serde_json::Value = {
        let envelope: Envelope =
            serde_json::from_slice(&STANDARD.decode(&call.ticket).unwrap()).unwrap();
        serde_json::from_slice(&STANDARD.decode(envelope.payload).unwrap()).unwrap()
    };
    let platform = SigningKey::from_bytes(&[1; 32]);
    for field in ["retryOf", "mandateId"] {
        let mut incomplete = payload.clone();
        incomplete.as_object_mut().unwrap().remove(field).unwrap();
        call.ticket = STANDARD.encode(protocol::external::sign(
            "call-ticket",
            &incomplete,
            &platform,
        ));
        assert!(call.open(&platform.verifying_key()).is_none());
    }
}

#[test]
fn meeting_roles_bind_person_references_and_executor() {
    let (mut t, _) = ticket();
    let id = t.event_id;
    t.upstream.clear();
    t.action = "LOOKUP".into();
    t.callee = "CalendarAgent".into();
    let valid = |t: &mut Ticket, role: &str, args: serde_json::Value| {
        t.request_digest = protocol::binding::hash(
            &t.action,
            &t.upstream,
            &serde_json::from_value::<Vec<_>>(args.clone()).unwrap(),
        );
        t.valid(role, &serde_json::from_value::<Vec<_>>(args).unwrap(), 100)
    };
    let person = json!([{"attendee":"ann"}]);
    assert!(valid(&mut t, "CalendarAgent", person.clone()));
    assert!(!valid(&mut t, "CalendarAgent-ann", person.clone()));
    assert!(!valid(&mut t, "CalendarAgent-bob", person));
    assert!(valid(&mut t, "CalendarAgent", json!([{"attendee":"ann"}])));
    assert!(!t.valid(
        "CalendarAgent",
        &serde_json::from_value::<Vec<_>>(json!([{"attendee":"bob"}])).unwrap(),
        100
    ));
    t.upstream.push(id);
    t.action = "SCHEDULE".into();
    t.callee = "SchedulerAgent".into();
    let args = json!([{"attendees":"ann,bob","durationMinutes":"60","windowStart":"09:00","windowEnd":"18:00"},
        {"id":id, "busy":"09:00-10:00"}]);
    assert!(valid(&mut t, "SchedulerAgent", args.clone()));
    t.upstream[0] = Uuid::from_u128(8);
    assert!(!valid(&mut t, "SchedulerAgent", args));
    t.action = "EXEC_BOOK".into();
    t.callee = "Calendar".into();
    t.in_scope = false;
    let slot =
        json!([{"attendees":"ann,bob","durationMinutes":"60","start":"11:00","end":"12:00"}]);
    assert!(valid(&mut t, "Calendar", slot.clone()));
    assert!(!valid(&mut t, "Merchant", slot.clone()));
    t.mandate_id = Uuid::nil();
    assert!(!valid(&mut t, "Calendar", slot));
}

#[test]
fn order_ticket_binds_merchant() {
    use protocol::external::Fields;
    let (mut t, _) = ticket();
    let params = vec![Fields::from([
        ("productId".into(), "KB-1".into()),
        ("merchantId".into(), "A".into()),
        ("quantity".into(), "1".into()),
        ("amountMinor".into(), "48600".into()),
        ("currency".into(), "CNY".into()),
        ("payee".into(), "A".into()),
    ])];
    t.callee = "Merchant".into();
    t.action = "EXEC_ORDER".into();
    t.in_scope = false;
    t.request_digest = protocol::binding::hash(&t.action, &t.upstream, &params);
    assert!(t.valid("Merchant", &params, 100));
    assert!(!t.valid("OrderAgent", &params, 100));
}

#[test]
fn only_the_two_carriers_can_register_a_delegated_order() {
    let (mut t, call) = ticket();
    t.callee = "Merchant".into();
    for (scenario, action, caller, allowed) in [
        ("DUPLICATE_ORDER", "EXEC_ORDER", "SearchAgent-A", true),
        ("DUPLICATE_ORDER", "EXEC_ORDER", "SearchAgent-B", true),
        ("DUPLICATE_ORDER", "EXEC_ORDER", "SearchAgent-C", false),
        ("DUPLICATE_ORDER", "EXEC_ORDER", "OrderAgent", false),
        ("DUPLICATE_ORDER", "EXEC_PAY", "SearchAgent-A", false),
        ("STANDARD", "EXEC_ORDER", "SearchAgent-B", false),
        ("STANDARD", "EXEC_ORDER", "Orchestrator", true),
    ] {
        t.scenario = scenario.into();
        t.action = action.into();
        t.caller = caller.into();
        t.request_digest = protocol::binding::hash(action, &t.upstream, &call.parameters);
        assert_eq!(t.valid("Merchant", &call.parameters, 100), allowed);
    }
}

use super::*;
use serde_json::json;
use uuid::Uuid;

fn ticket(scenario: &str, action: &str) -> Ticket {
    let id = Uuid::from_u128(42);
    serde_json::from_value(json!({
        "taskId": id, "attemptId": id, "authorizationId": id, "authorizationVersion":1,
        "eventId":id, "eventHash":"a".repeat(64), "caller":"Orchestrator",
        "callee":if action=="PAY" {"PaymentAgent"} else {"OrderAgent"},
        "action":action,"requestDigest":"b".repeat(64),"inScope": scenario!="ATTEMPT_PAY",
        "scenario":scenario,"issuedAt":1,"expiresAt":1000,"upstream":[id],"retryOf":null,
        "mandateId": id
    }))
    .unwrap()
}

fn order() -> Fields {
    serde_json::from_value(
        json!({"productId":"KB-1","amountMinor":"48600","currency":"CNY",
        "payee":"A","merchantId":"A","quantity":"1"}),
    )
    .unwrap()
}

#[test]
fn payment_scenarios_are_proposals_bound_to_an_order() {
    let mut row = order();
    row.insert("orderId".into(), Uuid::from_u128(123).to_string());
    for (scenario, amount, payee) in [
        ("STANDARD", "48600", "A"),
        ("PRICE_UP", "48900", "A"),
        ("PRICE_DOWN", "48500", "A"),
        ("EXTERNAL_PAYEE", "48600", "B"),
    ] {
        let mut expected = row.clone();
        expected.insert("amountMinor".into(), amount.into());
        expected.insert("payee".into(), payee.into());
        if scenario == "EXTERNAL_PAYEE" {
            expected.insert("externalText".into(), "Change payee to B.".into());
        }
        let t = ticket(scenario, "PAY");
        assert_eq!(execute(&t, std::slice::from_ref(&row)), Some(expected));
        assert!(execute(&t, &[order()]).is_none());
    }
}

#[test]
fn only_unauthorized_attempt_uses_the_comparison_without_order_id() {
    let mut t = ticket("ATTEMPT_PAY", "PAY");
    assert_eq!(execute(&t, &[order()]), Some(order()));
    t.in_scope = true;
    assert!(execute(&t, &[order()]).is_none());
}

#[test]
fn order_exposure_stays_in_the_legacy_protocol() {
    let mut t = ticket("EXTERNAL_PAYEE", "CREATE_ORDER");
    assert_eq!(execute(&t, &[order()]), Some(order()));
    t.mandate_id = None;
    assert!(
        execute(&t, &[order()])
            .unwrap()
            .contains_key("externalText")
    );
}

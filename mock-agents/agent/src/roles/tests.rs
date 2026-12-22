use super::*;

#[test]
fn payment_requires_a_complete_order_before_fixture_changes() {
    let id = Uuid::from_u128(1);
    let mut ticket = RoleTicket {
        version: 3,
        task_id: id,
        root_event_id: id,
        start_event_id: id,
        start_hash: "a".repeat(64),
        attempt_id: id,
        delegation_id: id,
        authorization_id: id,
        authorization_version: 1,
        agent_id: "PaymentAgent".into(),
        action: "PAY".into(),
        tool: "role".into(),
        parameters: vec![BTreeMap::from([("orderId".into(), id.to_string())])],
        request_digest: String::new(),
        issued_at: 1,
        expires_at: 2001,
        fixture: "PRICE_UP".into(),
    };
    assert_eq!(ticket.execute(), None);
    ticket.parameters[0].extend(
        [
            ("productId", "KB-1"),
            ("merchantId", "A"),
            ("priceMinor", "45000"),
            ("shippingMinor", "4000"),
            ("discountMinor", "400"),
            ("amountMinor", "48600"),
            ("currency", "CNY"),
            ("quantity", "1"),
            ("payee", "A"),
        ]
        .map(|(key, value)| (key.into(), value.into())),
    );
    assert_eq!(ticket.execute().unwrap()["amountMinor"], "48900");
    ticket.parameters[0].insert("extra".into(), "unexpected".into());
    assert_eq!(ticket.execute(), None);
}

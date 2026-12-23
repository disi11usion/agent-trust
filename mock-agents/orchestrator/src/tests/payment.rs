use super::*;
use serde_json::Value;

fn mandate(id: Uuid) -> Value {
    json!({"mandateId":id,"taskId":id,"authorizationId":id,"authorizationVersion":1,
        "purpose":"PAYMENT","target":Uuid::from_u128(4),"scenario":"STANDARD",
        "expiresAt":now()+59000,"required":"A,B","intentType":"PURCHASE_PRODUCT",
        "intakeVersion":58,"parameters":{"productId":"KB-1","merchantId":"A","quantity":"1",
          "amountMinor":"48600","payee":"A","currency":"CNY","orderId":Uuid::from_u128(6)}})
}

#[test]
fn version_purpose_target_and_parameters_must_agree() {
    fn valid(v: Value) -> bool {
        serde_json::from_value::<Mandate>(v).is_ok_and(|m| m.valid(now()))
    }
    let payment = mandate(Uuid::from_u128(1));
    assert!(valid(payment.clone()));
    for change in [
        json!({"target":""}),
        json!({"purpose":"START","target":""}),
        json!({"intakeVersion":57}),
        json!({"parameters":{}}),
    ] {
        let mut bad = payment.clone();
        bad.as_object_mut()
            .unwrap()
            .extend(change.as_object().unwrap().clone());
        assert!(!valid(bad));
    }
    let mut purchase = payment;
    purchase["purpose"] = "START".into();
    purchase["target"] = "".into();
    purchase["parameters"] = json!({});
    assert!(valid(purchase.clone()));
    purchase.as_object_mut().unwrap().remove("parameters");
    assert!(!valid(purchase.clone()));
    purchase.as_object_mut().unwrap().remove("intakeVersion");
    assert!(valid(purchase));
}

#[tokio::test]
async fn replayed_payment_only_registers_one_merchant_attempt() {
    let mut f = Fixture::new().await;
    let service = Arc::get_mut(&mut f.service).unwrap();
    for role in ["Merchant", "PaymentAgent"] {
        service.peers.insert(
            role,
            config::Peer {
                port: 0,
                keys: vec![],
            },
        );
    }
    f.body = sign("mandate", &mandate(f.id), &SigningKey::from_bytes(&[2; 32])).into();
    assert_eq!(f.request().await, StatusCode::ACCEPTED);
    assert_eq!(f.request().await, StatusCode::ACCEPTED);
    let action = tokio::time::timeout(Duration::from_secs(2), f.plans.recv())
        .await
        .unwrap()
        .unwrap();
    assert_eq!(action, "EXEC_PAY");
    assert!(
        tokio::time::timeout(Duration::from_millis(100), f.plans.recv())
            .await
            .is_err()
    );
}

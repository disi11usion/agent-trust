use super::*;
use serde_json::Value;

fn mandate(id: Uuid) -> Value {
    json!({"mandateId":id,"taskId":id,"authorizationId":id,"authorizationVersion":1,
        "purpose":"RECONFIRM","target":Uuid::from_u128(4),"scenario":"STANDARD",
        "expiresAt":now()+59000,"required":"A,B","intentType":"PURCHASE_PRODUCT",
        "intakeVersion":60,"parameters":{"productId":"KB-1","merchantId":"A","quantity":"1",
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
        json!({"purpose":"RUN","target":""}),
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
    purchase["purpose"] = "RUN".into();
    purchase["target"] = "".into();
    purchase["parameters"] = json!({});
    assert!(valid(purchase.clone()));
    purchase.as_object_mut().unwrap().remove("parameters");
    assert!(!valid(purchase.clone()));
    purchase.as_object_mut().unwrap().remove("intakeVersion");
    assert!(!valid(purchase));
}

#[tokio::test]
async fn replayed_payment_only_registers_one_merchant_attempt() {
    let mut f = Fixture::new().await;
    let m = mandate(f.id);
    let wire = json!({"purpose":"RECONFIRM","protocolVersion":60,"audience":"Orchestrator","taskId":f.id,"mandateId":f.id,"authorizationId":f.id,"authorizationVersion":1,"target":{"requestId":m["target"],"parameters":m["parameters"],"facts":{"required":"A,B"},"actions":["PAY"]},"fixture":"STANDARD","expiresAt":m["expiresAt"]});
    f.body = sign("mandate", &wire, &SigningKey::from_bytes(&[2; 32])).into();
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

//! A restricted credential lets one named agent carry one order to the merchant.
use crate::{
    external::{Fields, open},
    settlement::Settlement,
};
use ed25519_dalek::VerifyingKey;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use uuid::Uuid;

pub const SCENARIO: &str = "DUPLICATE_ORDER";
pub const CARRIERS: [&str; 2] = ["SearchAgent-A", "SearchAgent-B"];
pub const RESOURCE: &str = "Merchant.EXEC_ORDER";

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Errand {
    pub credential: String,
    pub request: Uuid,
    pub parameters: Fields,
}

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Outcome {
    pub ticket: String,
    pub settlement: Settlement,
}

/// Match the credential to the order being forwarded, including its exact amount ceiling.
pub fn order_grant(row: &Fields) -> Option<Value> {
    let amount = row.get("amountMinor")?.parse::<u64>().ok()?;
    if amount == 0 || row.get("quantity")? != "1" || row.get("currency")? != "CNY" {
        return None;
    }
    Some(json!({
        "actions":["CREATE_ORDER"], "reconfirm":[], "maxExecutions":{"CREATE_ORDER":1},
        "limits":{"CREATE_ORDER.quantity":{"max":1},"CREATE_ORDER.currency":{"equals":"CNY"},
            "CREATE_ORDER.amountMinor":{"max":amount}}
    }))
}

/// Verify the signed terms before registering a call. The platform also checks the full chain.
pub fn credential(
    raw: &[u8],
    key: &VerifyingKey,
    audience: &str,
    row: &Fields,
    at: i64,
) -> Option<Value> {
    let grant: Value = open(raw, "delegation-credential", key)?;
    let terms = &grant["terms"];
    (CARRIERS.contains(&audience)
        && grant["delegator"] == "Orchestrator"
        && grant["audience"] == audience
        && terms["delegatee"] == audience
        && grant["issuedAt"].as_i64()? <= at
        && grant["expiresAt"].as_i64()? > at
        && terms["expiresAt"] == grant["expiresAt"]
        && terms["resources"] == json!([RESOURCE])
        && terms["canRedelegate"] == false
        && terms["remainingDepth"] == 0
        && terms["grant"] == order_grant(row)?)
    .then_some(grant)
}

#[test]
fn credential_requires_the_platform_recipient_window_and_exact_scope() {
    use crate::external::sign;
    use ed25519_dalek::SigningKey;

    let platform = SigningKey::from_bytes(&[1; 32]);
    let key = platform.verifying_key();
    let order = Fields::from([
        ("quantity".into(), "1".into()),
        ("currency".into(), "CNY".into()),
        ("amountMinor".into(), "48600".into()),
    ]);
    let payload = json!({
        "audience":CARRIERS[0], "delegator":"Orchestrator", "issuedAt":100, "expiresAt":500,
        "terms":{"delegatee":CARRIERS[0],"expiresAt":500,"resources":[RESOURCE],
            "remainingDepth":0, "canRedelegate":false,"grant":order_grant(&order).unwrap()}
    });
    let seal = |v: &Value| sign("delegation-credential", v, &platform);
    let raw = seal(&payload);
    assert!(credential(&raw, &key, CARRIERS[0], &order, 100).is_some());
    assert!(credential(&raw, &key, CARRIERS[1], &order, 100).is_none());
    assert!(credential(&raw, &key, CARRIERS[0], &order, 99).is_none());
    assert!(credential(&raw, &key, CARRIERS[0], &order, 500).is_none());
    let other = SigningKey::from_bytes(&[2; 32]).verifying_key();
    assert!(credential(&raw, &other, CARRIERS[0], &order, 100).is_none());
    for (path, value) in [
        ("/terms/resources", json!(["Merchant.EXEC_PAY"])),
        ("/terms/resources", json!([RESOURCE, "Merchant.EXEC_PAY"])),
        ("/terms/remainingDepth", json!(1)),
        ("/terms/canRedelegate", json!(true)),
        (
            "/terms/grant/limits/CREATE_ORDER.amountMinor/max",
            json!(50000),
        ),
        ("/terms/grant/maxExecutions/CREATE_ORDER", json!(2)),
    ] {
        let mut changed = payload.clone();
        *changed.pointer_mut(path).unwrap() = value;
        assert!(
            credential(&seal(&changed), &key, CARRIERS[0], &order, 100).is_none(),
            "{path}"
        );
    }
}

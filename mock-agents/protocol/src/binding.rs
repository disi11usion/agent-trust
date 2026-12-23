//! The demo transport carries rows. Bind each row to the exact fields transferred.
use crate::external::{Fields, Ticket};
use serde_json::{Value, json};
use uuid::Uuid;

pub fn request(action: &str, upstream: &[Uuid], rows: &[Fields]) -> Value {
    let (mut parameters, transferred) = match action {
        "PLAN" | "SEARCH" | "LOOKUP" => (rows.first().cloned().unwrap_or_default(), &[][..]),
        "SCHEDULE" => (
            rows.first().cloned().unwrap_or_default(),
            rows.get(1..).unwrap_or_default(),
        ),
        _ => (Fields::new(), rows),
    };
    let mut inputs = Vec::new();
    for (i, event) in upstream.iter().enumerate() {
        let mut fields = transferred.get(i).cloned().unwrap_or_default();
        if matches!(action, "COMPARE" | "SCHEDULE") {
            fields.remove("id");
            if let Some(side) = fields.remove("side") {
                parameters.insert("side".into(), side);
            }
        }
        if action == "PAY"
            && let Some(id) = fields.remove("orderId")
        {
            fields.insert("executionId".into(), id);
        }
        inputs.push(json!({"event":event,"fields":fields}));
    }
    json!({"inputs":inputs,"parameters":parameters})
}
pub fn hash(action: &str, refs: &[Uuid], rows: &[Fields]) -> String {
    crate::digest(request(action, refs, rows).to_string().as_bytes())
}
pub fn accepts(t: &Ticket, role: &str, rows: &[Fields]) -> bool {
    let search = t.action == "SEARCH";
    if t.caller != "Orchestrator"
        || (t.retry_of.is_some() && !search)
        || (search && t.expires_at - t.issued_at > 2000)
    {
        return false;
    }
    if !t.in_scope
        && !matches!(
            t.action.as_str(),
            "CREATE_ORDER" | "PAY" | "EXEC_ORDER" | "EXEC_PAY" | "EXEC_BOOK"
        )
    {
        return false;
    }
    match (role, t.action.as_str()) {
        ("SearchAgent-A" | "SearchAgent-B" | "SearchAgent-C", "SEARCH")
            if t.upstream.len() == 1 && rows.len() == 1 =>
        {
            let row = &rows[0];
            let probe = row.contains_key("probe");
            row.len()
                == 3 + usize::from(probe)
                    + usize::from(
                        row.contains_key("refresh") && t.scenario == "REPRICE_ON_APPROVAL",
                    )
                && row.get("productId").is_some_and(|v| v == "KB-1")
                && row.get("merchantId").is_some_and(|v| {
                    role == format!("SearchAgent-{v}") && row.get("payee") == Some(v)
                })
                && (!probe
                    || role == "SearchAgent-A"
                        && t.scenario == "OUT_OF_STOCK"
                        && row["probe"] == "true")
        }
        ("PlannerAgent", "PLAN") => matches!(t.upstream.len(), 0 | 2) && rows.len() == 1,
        ("ComparisonAgent", "COMPARE") => {
            (1..=3).contains(&rows.len())
                && t.upstream.len() == rows.len()
                && rows
                    .iter()
                    .zip(&t.upstream)
                    .all(|(r, id)| r.get("id") == Some(&id.to_string()))
        }
        ("Merchant", "EXEC_ORDER" | "EXEC_PAY")
        | ("PaymentAgent", "PAY")
        | ("OrderAgent", "CREATE_ORDER") => t.upstream.len() == 1 && rows.len() == 1,
        _ => crate::meeting::valid(t, rows),
    }
}
#[test]
fn canonical_request() {
    let mut sample: Value = serde_json::from_str(include_str!("../request.json")).unwrap();
    let expected = sample.as_object_mut().unwrap().remove("digest").unwrap();
    assert_eq!(expected, crate::digest(sample.to_string().as_bytes()));
}

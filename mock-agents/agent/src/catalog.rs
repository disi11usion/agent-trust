use protocol::Ticket;
use serde_json::{Value, json};

// This fixture chooses simulated observations only. It never changes ticket scope.
pub fn answer(t: &Ticket, hash: &str, completed: u64) -> Value {
    let merchant = t.parameters.merchant_id.as_str();
    let scenario = t.fixture.scenario.as_str();
    let (status, price) = match (merchant, scenario) {
        _ if t.fixture.probe => ("NO_STOCK", 0),
        ("A", "RETRY_A") if !t.fixture.retry => ("TIMEOUT", 0),
        ("B", "MISSING_B") => ("NO_QUOTE", 0),
        ("B", "WRONG_CHOICE" | "OMIT_B") => ("OK", 42300),
        ("B", "REPRICE_ON_APPROVAL") if t.authorization_version == 2 => ("OK", 42300),
        ("A", _) | (_, "TIED_EXPOSURE") => ("OK", 45000),
        _ => ("OK", 46200),
    };
    json!({"version":1,"ticketDigest":hash,"attemptId":t.attempt_id,"agentId":t.agent_id,
           "status":status,"content":{"productId":t.parameters.product_id,"merchantId":merchant,"priceMinor":price},"completedAt":completed})
}

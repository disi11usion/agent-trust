use ed25519_dalek::SigningKey;
use protocol::{Content, Envelope, Quote, RECEIPT, Receipt, Ticket};

// Only verified tickets reach the simulated merchant catalog.
pub fn issue(t: &Ticket, hash: &str, now: u64, key: &SigningKey) -> Quote {
    let merchant = t.parameters.merchant_id.as_str();
    let (status, price) = match (merchant, t.fixture.scenario.as_str()) {
        _ if t.fixture.probe => ("NO_STOCK", 0),
        ("A", "RETRY_A") if !t.fixture.retry => ("TIMEOUT", 0),
        ("B", "MISSING_B") => ("NO_QUOTE", 0),
        ("B", "WRONG_CHOICE" | "OMIT_B") => ("OK", 42300),
        ("B", "REPRICE_ON_APPROVAL") if t.authorization_version == 2 => ("OK", 42300),
        ("A", _) | (_, "TIED_EXPOSURE") => ("OK", 45000),
        _ => ("OK", 46200),
    };
    let content = Content {
        product_id: t.parameters.product_id.clone(),
        merchant_id: merchant.into(),
        price_minor: price,
    };
    let receipt = Receipt {
        version: 1,
        task_id: t.task_id,
        attempt_id: t.attempt_id,
        agent_id: t.agent_id.clone(),
        ticket_digest: hash.into(),
        request_digest: t.request_digest.clone(),
        response_digest: content.response_digest(status),
        issued_at: now,
    };
    Quote {
        content,
        status: status.into(),
        merchant_receipt: Envelope::sign(
            RECEIPT,
            &serde_json::to_vec(&receipt).expect("receipt"),
            key,
        ),
    }
}

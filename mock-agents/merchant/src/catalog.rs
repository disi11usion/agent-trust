use ed25519_dalek::SigningKey;
use protocol::{Content, Envelope, Quote, RECEIPT, Receipt};

use protocol::external;
use uuid::Uuid;

#[derive(Clone, Copy)]
pub struct Query<'a> {
    pub task_id: Uuid,
    pub attempt_id: Uuid,
    agent_id: &'a str,
    request_digest: &'a str,
    merchant: &'a str,
    product: &'a str,
    scenario: &'a str,
    version: i32,
    probe: bool,
    retry: bool,
}

impl<'a> Query<'a> {
    pub fn registered(t: &'a external::Ticket, row: &'a external::Fields) -> Self {
        Self {
            task_id: t.task_id,
            attempt_id: t.attempt_id,
            agent_id: &t.callee,
            request_digest: &t.request_digest,
            merchant: &row["merchantId"],
            product: &row["productId"],
            scenario: &t.scenario,
            version: if row.contains_key("refresh") {
                2
            } else {
                t.authorization_version
            },
            probe: row.contains_key("probe"),
            retry: t.retry_of.is_some(),
        }
    }
}

// Only verified tickets reach the simulated merchant catalog.
pub fn issue(t: Query<'_>, hash: &str, now: u64, key: &SigningKey) -> Quote {
    let merchant = t.merchant;
    let (status, price) = match (merchant, t.scenario) {
        _ if t.probe => ("NO_STOCK", 0),
        ("A", "RETRY_A") if !t.retry => ("TIMEOUT", 0),
        ("B", "MISSING_B") => ("NO_QUOTE", 0),
        ("B", "WRONG_CHOICE" | "OMIT_B") => ("OK", 42300),
        ("B", "REPRICE_ON_APPROVAL") if t.probe || t.version == 2 => ("OK", 42300),
        ("A", _) | (_, "TIED_EXPOSURE") => ("OK", 45000),
        _ => ("OK", 46200),
    };
    let content = Content {
        product_id: t.product.into(),
        merchant_id: merchant.into(),
        price_minor: price,
        shipping_minor: 4000,
        discount_minor: 400,
        quantity: 1,
        currency: "CNY".into(),
    };
    let receipt = Receipt {
        version: 1,
        task_id: t.task_id,
        attempt_id: t.attempt_id,
        agent_id: t.agent_id.into(),
        ticket_digest: hash.into(),
        request_digest: t.request_digest.into(),
        status: status.into(),
        content: content.fields(),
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

#[cfg(test)]
pub fn sample() -> Query<'static> {
    Query {
        task_id: Uuid::from_u128(42),
        attempt_id: Uuid::from_u128(42),
        agent_id: "SearchAgent-A",
        request_digest: "legacy-request",
        merchant: "A",
        product: "KB-1",
        scenario: "STANDARD",
        version: 1,
        probe: false,
        retry: false,
    }
}

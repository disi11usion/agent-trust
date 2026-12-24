use crate::{Envelope, digest};
use serde::{Deserialize, Serialize};
use uuid::Uuid;
pub const RECEIPT: &str = "tool-receipt";
pub const CALLS: &str = "executor-calls";

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Content {
    pub product_id: String,
    pub merchant_id: String,
    pub price_minor: i32,
    pub shipping_minor: i32,
    pub discount_minor: i32,
    pub quantity: i32,
    pub currency: String,
}
impl Content {
    pub fn fields(&self) -> crate::external::Fields {
        crate::external::Fields::from([
            ("priceMinor".into(), self.price_minor.to_string()),
            ("shippingMinor".into(), self.shipping_minor.to_string()),
            ("discountMinor".into(), self.discount_minor.to_string()),
            ("quantity".into(), self.quantity.to_string()),
            ("currency".into(), self.currency.clone()),
        ])
    }

    pub fn response_digest(&self, status: &str) -> String {
        digest(
            format!(
                "AgentTrust/quote/v1\n{status}\n{}\n{}\n{}",
                self.merchant_id, self.product_id, self.price_minor
            )
            .as_bytes(),
        )
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Receipt {
    pub version: u8,
    pub task_id: Uuid,
    pub attempt_id: Uuid,
    pub agent_id: String,
    pub ticket_digest: String,
    pub request_digest: String,
    pub response_digest: String,
    pub status: String,
    pub content: crate::external::Fields,
    pub issued_at: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Quote {
    pub status: String,
    pub content: Content,
    pub merchant_receipt: Envelope,
}

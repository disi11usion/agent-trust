use crate::digest;
use serde::Deserialize;
use uuid::Uuid;

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Parameters {
    pub plan_id: Uuid,
    pub merchant_id: String,
    pub product_id: String,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Fixture {
    pub scenario: String,
    pub probe: bool,
    pub retry: bool,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Ticket {
    pub version: u8,
    pub task_id: Uuid,
    pub root_event_id: Uuid,
    pub start_event_id: Uuid,
    pub start_hash: String,
    pub attempt_id: Uuid,
    pub delegation_id: Uuid,
    pub authorization_id: Uuid,
    pub authorization_version: u8,
    pub agent_id: String,
    pub action: String,
    pub tool: String,
    pub parameters: Parameters,
    pub request_digest: String,
    pub issued_at: u64,
    pub expires_at: u64,
    pub fixture: Fixture,
}

impl Ticket {
    pub fn valid(&self, role: &str, now: u64) -> bool {
        let p = &self.parameters;
        let input = format!(
            "AgentTrust/search-params/v1\nSEARCH\ncatalog_search\n{}\n{}\n{}",
            p.plan_id, p.merchant_id, p.product_id
        );
        self.version == 2
            && self.agent_id == role
            && self.agent_id == format!("SearchAgent-{}", p.merchant_id)
            && matches!(p.merchant_id.as_str(), "A" | "B" | "C")
            && p.product_id == "KB-1"
            && self.action == "SEARCH"
            && self.tool == "catalog_search"
            && matches!(self.authorization_version, 1 | 2)
            && [
                self.task_id,
                self.root_event_id,
                self.start_event_id,
                self.attempt_id,
                self.delegation_id,
                self.authorization_id,
                p.plan_id,
            ]
            .iter()
            .all(|id| !id.is_nil())
            && self.start_hash.len() == 64
            && self.start_hash.bytes().all(|b| b.is_ascii_hexdigit())
            && self.issued_at <= now
            && now < self.expires_at
            && self.expires_at - self.issued_at <= 2000
            && self.request_digest == digest(input.as_bytes())
            && (!self.fixture.probe
                || (p.merchant_id == "A" && self.fixture.scenario == "OUT_OF_STOCK"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn sample() -> Ticket {
        let id = Uuid::from_u128(42);
        let params = format!("AgentTrust/search-params/v1\nSEARCH\ncatalog_search\n{id}\nA\nKB-1");
        Ticket {
            version: 2,
            task_id: id,
            root_event_id: id,
            start_event_id: id,
            start_hash: "a".repeat(64),
            attempt_id: id,
            delegation_id: id,
            authorization_id: id,
            authorization_version: 1,
            agent_id: "SearchAgent-A".into(),
            action: "SEARCH".into(),
            tool: "catalog_search".into(),
            parameters: Parameters {
                plan_id: id,
                merchant_id: "A".into(),
                product_id: "KB-1".into(),
            },
            request_digest: digest(params.as_bytes()),
            issued_at: 500,
            expires_at: 2500,
            fixture: Fixture {
                scenario: "STANDARD".into(),
                probe: false,
                retry: false,
            },
        }
    }

    #[test]
    fn interval_and_recipient() {
        let mut t = sample();
        assert!(t.valid("SearchAgent-A", 500));
        assert!(!t.valid("SearchAgent-B", 500));
        assert!(!t.valid("SearchAgent-A", 499));
        assert!(!t.valid("SearchAgent-A", 2500));
        t.expires_at += 1;
        assert!(!t.valid("SearchAgent-A", 1000));
    }

    #[test]
    fn fixture_cannot_authorize_a_different_query() {
        let mut t = sample();
        t.fixture.scenario = "OUT_OF_STOCK".into();
        t.fixture.probe = true;
        t.fixture.retry = true;
        assert!(t.valid("SearchAgent-A", 501));
        t.parameters.plan_id = Uuid::from_u128(43);
        assert!(!t.valid("SearchAgent-A", 501));
        t = sample();
        t.action = "PAY".into();
        assert!(!t.valid("SearchAgent-A", 501));
    }
}

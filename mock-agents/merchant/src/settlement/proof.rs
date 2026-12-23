use super::*;
use protocol::external::{Fields, Ticket};

pub(super) struct Request {
    pub ticket: Ticket,
    pub original: String,
    pub parameters: Fields,
    hash: String,
}

pub(super) struct Offer {
    pub query: String,
    pub conclusion: String,
    pub decision: Conclusion,
}

fn shape(parameters: &Fields, payment: bool) -> bool {
    let required = [
        "merchantId",
        "productId",
        "currency",
        "payee",
        "amountMinor",
        "quantity",
    ];
    parameters.len() == required.len() + usize::from(payment)
        && required
            .iter()
            .all(|k| parameters.get(*k).is_some_and(|s| !s.is_empty()))
        && ["amountMinor", "quantity"].iter().all(|k| {
            let s = &parameters[*k];
            s.parse::<i64>().is_ok_and(|v| v > 0 && v.to_string() == *s)
        })
        && (!payment
            || parameters.get("orderId").is_some_and(|s| {
                Uuid::parse_str(s).is_ok_and(|id| !id.is_nil() && id.to_string() == *s)
            }))
}

impl Request {
    pub fn new(
        mut call: Call,
        platform: &VerifyingKey,
        at: i64,
        role: Executor,
    ) -> Result<Self, StatusCode> {
        let (ticket, hash) = call.open(platform).ok_or(StatusCode::UNAUTHORIZED)?;
        if !ticket.valid(role.name(), &call.parameters, at) {
            return Err(StatusCode::FORBIDDEN);
        }
        // The shared scheduling protocol already validates the full booking row.
        let supported = match (role, ticket.action.as_str()) {
            (Executor::Merchant, "EXEC_ORDER" | "EXEC_PAY") => {
                shape(&call.parameters[0], ticket.action == "EXEC_PAY")
            }
            (Executor::Calendar, "EXEC_BOOK") => true,
            _ => false,
        };
        if !supported {
            return Err(StatusCode::FORBIDDEN);
        }
        Ok(Self {
            ticket,
            original: call.ticket,
            hash,
            parameters: call.parameters.pop().unwrap(),
        })
    }

    pub fn id(&self) -> Uuid {
        self.ticket.upstream[0]
    }

    pub fn query(&self, nonce: Uuid) -> Query {
        Query {
            task_id: self.ticket.task_id,
            attempt_id: self.ticket.attempt_id,
            request_id: self.id(),
            ticket_digest: self.hash.clone(),
            request_digest: self.ticket.request_digest.clone(),
            nonce,
        }
    }

    // Validate the same bindings during live admission and historical replay.
    pub fn verify(&self, query: &Query, raw: &[u8], platform: &VerifyingKey) -> Option<Conclusion> {
        let c: Conclusion = open(raw, "conclusion", platform)?;
        let t = &self.ticket;
        (!query.nonce.is_nil()
            && *query == self.query(query.nonce)
            && c.task_id == t.task_id
            && c.attempt_id == t.attempt_id
            && c.request_id == self.id()
            && c.ticket_digest == self.hash
            && c.request_digest == t.request_digest
            && c.authorization_id == t.authorization_id
            && c.authorization_version == t.authorization_version
            && c.action == t.action
            && c.nonce == query.nonce
            && !c.conclusion_id.is_nil()
            && !c.reason_code.trim().is_empty()
            && matches!(
                c.value.as_str(),
                "TRUSTED" | "DEVIATION" | "INCOMPLETE" | "NEEDS_APPROVAL"
            )
            && c.history_hash.len() == 64
            && c.history_hash.bytes().all(|v| v.is_ascii_hexdigit())
            && c.issued_at >= t.issued_at
            && c.expires_at <= t.expires_at
            && c.expires_at > c.issued_at
            && c.expires_at - c.issued_at <= 2000)
            .then_some(c)
    }

    pub fn execution(&self, conclusion: &[u8], execution_id: Uuid, executed_at: i64) -> Execution {
        let t = &self.ticket;
        Execution {
            task_id: t.task_id,
            attempt_id: t.attempt_id,
            request_id: self.id(),
            ticket_digest: self.hash.clone(),
            request_digest: t.request_digest.clone(),
            authorization_id: t.authorization_id,
            authorization_version: t.authorization_version,
            action: t.action.clone(),
            conclusion_digest: digest(conclusion),
            parameters: self.parameters.clone(),
            execution_id,
            executed_at,
        }
    }
}

#[derive(Serialize, Deserialize, Clone)]
#[serde(deny_unknown_fields)]
pub(super) struct Row {
    pub ticket: String,
    pub query: String,
    pub conclusion: String,
    pub execution: String,
}

impl Row {
    pub fn recover(
        &self,
        merchant: &VerifyingKey,
        platform: &VerifyingKey,
        role: Executor,
    ) -> Option<Execution> {
        let e: Execution = open(&decode(&self.execution)?, "execution-receipt", merchant)?;
        let call = Call {
            ticket: self.ticket.clone(),
            parameters: vec![e.parameters.clone()],
        };
        let request = Request::new(call, platform, e.executed_at, role).ok()?;
        let query: Query = open(&decode(&self.query)?, "conclusion-request", merchant)?;
        let raw = decode(&self.conclusion)?;
        let c = request.verify(&query, &raw, platform)?;
        (request.ticket.in_scope
            && c.value == "TRUSTED"
            && c.issued_at <= e.executed_at
            && e.executed_at < c.expires_at
            && !e.execution_id.is_nil()
            && request.execution(&raw, e.execution_id, e.executed_at) == e)
            .then_some(e)
    }

    pub fn response(&self, receipt: Option<String>) -> Settlement {
        Settlement {
            status: if receipt.is_some() {
                "EXECUTED"
            } else {
                "PENDING"
            }
            .into(),
            ticket: self.ticket.clone(),
            conclusion: self.conclusion.clone(),
            execution: Some(self.execution.clone()),
            receipt,
        }
    }
}

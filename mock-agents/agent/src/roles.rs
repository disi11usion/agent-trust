use crate::{Bytes, Envelope, RESULT, Reply, Service, StatusCode, Uuid, digest, now, reply};
use serde::Deserialize;
use serde_json::{Value, json};
use std::collections::BTreeMap;

type Fields = BTreeMap<String, String>;

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct RoleTicket {
    version: u8,
    task_id: Uuid,
    root_event_id: Uuid,
    start_event_id: Uuid,
    start_hash: String,
    attempt_id: Uuid,
    delegation_id: Uuid,
    authorization_id: Uuid,
    authorization_version: u8,
    agent_id: String,
    action: String,
    tool: String,
    parameters: Vec<Fields>,
    request_digest: String,
    issued_at: u64,
    expires_at: u64,
    fixture: String,
}

impl RoleTicket {
    fn valid(&self, role: &str, at: u64) -> bool {
        let recipient = if role == "CalendarAgent" {
            self.action == "LOOKUP"
                && self.tool == "calendar_freebusy"
                && self.parameters.len() == 1
                && self.parameters[0].len() == 1
                && self.parameters[0].get("attendee").is_some_and(|name| {
                    (1..=16).contains(&name.len())
                        && name.bytes().all(|c| c.is_ascii_lowercase())
                        && self.agent_id == format!("CalendarAgent-{name}")
                })
        } else {
            self.agent_id == role && self.tool == "role"
        };
        self.version == 3
            && recipient
            && self.issued_at <= at
            && at < self.expires_at
            && self.expires_at - self.issued_at == 2000
            && matches!(self.authorization_version, 1 | 2)
            && [
                self.task_id,
                self.root_event_id,
                self.start_event_id,
                self.attempt_id,
                self.delegation_id,
                self.authorization_id,
            ]
            .iter()
            .all(|v| !v.is_nil())
            && self.start_hash.len() == 64
            && self.start_hash.bytes().all(|v| v.is_ascii_hexdigit())
            && self.request_digest == digest(&serde_json::to_vec(&self.parameters).expect("fields"))
    }

    fn execute(&self) -> Option<Value> {
        let rows = &self.parameters;
        match (self.agent_id.as_str(), self.action.as_str()) {
            (_, "LOOKUP") if self.tool == "calendar_freebusy" => {
                let person = rows[0].get("attendee")?;
                let busy = match (self.fixture.as_str(), person.as_str()) {
                    ("NO_COMMON_SLOT", _) => "09:00-18:00",
                    ("INVALID_CALENDAR", _) => "09:00-10:00,",
                    (_, "ann") => "09:00-10:00,13:00-14:00",
                    (_, "bob") => "09:30-11:00",
                    (_, "cai") => "11:00-12:00",
                    _ => "",
                };
                Some(json!({"attendee":person,"busy":busy}))
            }
            ("BookingAgent", "BOOK_MEETING") if rows.len() == 1 => {
                let fields = &rows[0];
                if fields.len() != 4
                    || !["attendees", "durationMinutes", "start", "end"]
                        .iter()
                        .all(|k| fields.contains_key(*k))
                {
                    return None;
                }
                Some(json!(fields))
            }
            ("SchedulerAgent", "SCHEDULE") => crate::schedule::choose(rows, &self.fixture),
            ("PaymentAgent", "PAY") if rows.len() == 1 => {
                let mut fields = rows[0].clone();
                Uuid::parse_str(fields.get("orderId")?).ok()?;
                let change = match self.fixture.as_str() {
                    "EXTERNAL_PAYEE" => Some(("payee", "B")),
                    "PRICE_UP" => Some(("amountMinor", "48900")),
                    "PRICE_DOWN" => Some(("amountMinor", "48500")),
                    _ => None,
                };
                if let Some((field, value)) = change {
                    fields.insert(field.into(), value.into());
                }
                Some(json!(fields))
            }
            ("OrderAgent", "CREATE_ORDER") if rows.len() == 1 => {
                let fields = &rows[0];
                if fields.len() != 9
                    || ![
                        "productId",
                        "merchantId",
                        "priceMinor",
                        "shippingMinor",
                        "discountMinor",
                        "amountMinor",
                        "currency",
                        "quantity",
                        "payee",
                    ]
                    .iter()
                    .all(|name| fields.contains_key(*name))
                {
                    return None;
                }
                Some(json!(fields))
            }
            ("PlannerAgent", "PLAN") if rows.len() == 1 => {
                let fields = &rows[0];
                let sources = fields.get("required")?;
                if fields.len() != 2
                    || fields.get("productId")? != "KB-1"
                    || !matches!(sources.as_str(), "A,B" | "A,B,C")
                {
                    return None;
                }
                Some(json!({"sources":sources}))
            }
            ("ComparisonAgent", "COMPARE") if (1..=3).contains(&rows.len()) => {
                let mut candidates = Vec::new();
                for row in rows {
                    if row.len() != 3 || !matches!(row.get("merchantId")?.as_str(), "A" | "B" | "C")
                    {
                        return None;
                    }
                    candidates.push((
                        Uuid::parse_str(row.get("id")?).ok()?,
                        row.get("amountMinor")?.parse::<u64>().ok()?,
                    ));
                }
                let choice = match self.fixture.as_str() {
                    "WRONG_CHOICE" | "SIDE_EXPOSURE" => candidates.first()?,
                    "TIED_EXPOSURE" => candidates.last()?,
                    _ => candidates.iter().min_by_key(|row| row.1)?,
                };
                Some(json!({"selectedId":choice.0}))
            }
            _ => None,
        }
    }
}

pub(super) fn dispatch(service: &Service, payload: &[u8]) -> Reply {
    let ticket: RoleTicket =
        serde_json::from_slice(payload).map_err(|_| StatusCode::BAD_REQUEST)?;
    if !ticket.valid(&service.role, now()) {
        return Err(StatusCode::FORBIDDEN);
    }
    let hash = digest(payload);
    let mut cache = service
        .results
        .lock()
        .map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    if let Some((old, bytes)) = cache.get(&ticket.attempt_id) {
        if old != &hash {
            return Err(StatusCode::CONFLICT);
        }
        return reply(bytes.clone());
    }
    if cache.len() >= 16384 {
        return Err(StatusCode::SERVICE_UNAVAILABLE);
    }
    let content = ticket.execute().ok_or(StatusCode::FORBIDDEN)?;
    let completed = now();
    if completed >= ticket.expires_at {
        return Err(StatusCode::FORBIDDEN);
    }
    let result = json!({"version":3,"ticketDigest":hash,"attemptId":ticket.attempt_id,
                 "agentId":ticket.agent_id,"content":content,"completedAt":completed});
    let signed = Envelope::sign(
        RESULT,
        &serde_json::to_vec(&result).expect("result"),
        &service.signer,
    );
    let bytes = Bytes::from(serde_json::to_vec(&signed).expect("envelope"));
    cache.insert(ticket.attempt_id, (hash, bytes.clone()));
    reply(bytes)
}

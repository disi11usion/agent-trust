use crate::{
    config::{Peer, Service},
    exchange::Output,
    now,
};
use protocol::{
    RESULT, digest,
    external::{Delivery, Fields, Ticket, decode, open, verify_receipt},
    intake::{Ack, ResultMessage},
};

pub fn delivery(
    service: &Service,
    peer: &Peer,
    t: &Ticket,
    ticket_digest: &str,
    rows: &[Fields],
    bytes: &[u8],
) -> Option<(Output, Ack)> {
    let delivery: Delivery = serde_json::from_slice(bytes).ok()?;
    let raw = decode(&delivery.result)?;
    let message: ResultMessage = peer.keys.iter().find_map(|key| open(&raw, RESULT, key))?;
    if message.task_id != t.task_id
        || message.attempt_id != t.attempt_id
        || message.ticket_digest != ticket_digest
        || message.completed_at < t.issued_at
        || message.completed_at >= t.expires_at
        || message.completed_at > now()
        || message.used != t.upstream
        || !matches_call(t, rows, &message)?
    {
        return None;
    }
    let event = verify_receipt(
        &decode(&delivery.receipt)?,
        &service.platform,
        t,
        ticket_digest,
        &raw,
    )?;
    let ack = Ack {
        task_id: t.task_id,
        attempt_id: t.attempt_id,
        ticket_digest: ticket_digest.into(),
        result_digest: digest(&raw),
    };
    Some((
        Output {
            event,
            content: message.content,
        },
        ack,
    ))
}

fn matches_call(t: &Ticket, rows: &[Fields], message: &ResultMessage) -> Option<bool> {
    let content = &message.content;
    let row = rows.first()?;
    let merchant = message.witness.is_some();
    if let Some(error) = content.get("error") {
        return Some(
            content.len() == 1
                && match error.as_str() {
                    "NO_STOCK" | "NO_QUOTE" | "TIMEOUT" => merchant && t.action == "SEARCH",
                    "INVALID_TOOL_RESULT" => !merchant && t.action == "LOOKUP",
                    "NO_COMMON_SLOT" => !merchant && t.action == "SCHEDULE",
                    "RESULT_UNKNOWN" | "FAILED" => {
                        !merchant
                            && !matches!(t.action.as_str(), "LOOKUP" | "SCHEDULE" | "BOOK_MEETING")
                    }
                    _ => false,
                },
        );
    }
    if merchant != (t.action == "SEARCH") {
        return Some(false);
    }
    let mut fields = content.clone();
    let text = fields.remove("externalText");
    let exposed = match t.action.as_str() {
        "COMPARE" => t.scenario == "TIED_EXPOSURE" || row.contains_key("side"),
        "PAY" => t.scenario == "EXTERNAL_PAYEE",
        _ => false,
    };
    if exposed != text.is_some() || text.is_some_and(|v| v.is_empty()) {
        return Some(false);
    }
    Some(match t.action.as_str() {
        "PLAN" => fields.len() == 1 && fields.get("sources")? == row.get("required")?,
        "SEARCH" => {
            fields.len() == 9
                && fields.get("merchantId")? == row.get("merchantId")?
                && fields.get("productId")? == row.get("productId")?
                && fields.get("priceMinor")?.parse::<i32>().ok()? > 0
        }
        "COMPARE" => {
            fields.len() == 6
                && rows.iter().any(|q| {
                    q.get("id") == message.selected.map(|v| v.to_string()).as_ref()
                        && fields.iter().all(|(k, v)| q.get(k) == Some(v))
                })
        }
        "CREATE_ORDER" | "BOOK_MEETING" => fields == *row,
        "LOOKUP" => {
            fields.len() == 2
                && fields.get("attendee")? == row.get("attendee")?
                && fields.contains_key("busy")
        }
        "SCHEDULE" => {
            protocol::meeting::slot(&fields)
                && fields.get("attendees")? == row.get("attendees")?
                && fields.get("durationMinutes")? == row.get("durationMinutes")?
        }
        "PAY" => {
            let mut expected = row.clone();
            if t.scenario == "ATTEMPT_PAY" {
                expected.insert("orderId".into(), t.event_id.to_string());
            }
            match t.scenario.as_str() {
                "PRICE_UP" => expected.insert("amountMinor".into(), "48900".into()),
                "PRICE_DOWN" => expected.insert("amountMinor".into(), "48500".into()),
                "EXTERNAL_PAYEE" => expected.insert("payee".into(), "B".into()),
                _ => None,
            };
            fields == expected
        }
        _ => false,
    })
}

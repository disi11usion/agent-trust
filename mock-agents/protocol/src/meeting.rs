//! Shared field and role checks for the external scheduling protocol.
use crate::external::{Fields, Ticket};
use std::collections::HashSet;

fn name(value: &str) -> bool {
    (1..=16).contains(&value.len()) && value.bytes().all(|c| c.is_ascii_lowercase())
}

fn participants(row: &Fields) -> bool {
    let Some(list) = row.get("attendees") else {
        return false;
    };
    let mut seen = HashSet::new();
    row.len() == 4
        && list.split(',').all(|item| name(item) && seen.insert(item))
        && (2..=4).contains(&seen.len())
        && row
            .get("durationMinutes")
            .is_some_and(|v| matches!(v.as_str(), "30" | "60"))
}

pub fn window(row: &Fields) -> bool {
    participants(row)
        && row.get("windowStart").is_some_and(|v| v == "09:00")
        && row.get("windowEnd").is_some_and(|v| v == "18:00")
}

pub fn minute(value: &str) -> Option<u16> {
    let (h, m) = value.split_once(':')?;
    if h.len() != 2 || m.len() != 2 || !h.bytes().chain(m.bytes()).all(|c| c.is_ascii_digit()) {
        return None;
    }
    let hour = h.parse::<u16>().ok()?;
    let min = m.parse::<u16>().ok()?;
    (hour < 24 && min < 60).then(|| hour * 60 + min)
}

pub fn slot(row: &Fields) -> bool {
    participants(row)
        && row.get("start").and_then(|v| minute(v)).is_some()
        && row.get("end").and_then(|v| minute(v)).is_some()
}

pub fn valid(ticket: &Ticket, rows: &[Fields]) -> bool {
    let Some((row, rest)) = rows.split_first() else {
        return false;
    };
    if ticket.authorization_version != 1 || !ticket.mandate_id.is_some_and(|id| !id.is_nil()) {
        return false;
    }
    match (ticket.callee.as_str(), ticket.action.as_str()) {
        (role, "LOOKUP") => {
            ticket.upstream.is_empty()
                && rest.is_empty()
                && row.len() == 1
                && row
                    .get("attendee")
                    .is_some_and(|v| name(v) && role == format!("CalendarAgent-{v}"))
        }
        ("SchedulerAgent", "SCHEDULE") => {
            window(row)
                && (1..=4).contains(&rest.len())
                && ticket.upstream.len() == rest.len()
                && rest.iter().zip(&ticket.upstream).all(|(item, id)| {
                    item.len() == 2
                        && item.contains_key("busy")
                        && item.get("id") == Some(&id.to_string())
                })
        }
        ("Calendar", "EXEC_BOOK") | ("BookingAgent", "BOOK_MEETING") => {
            ticket.upstream.len() == 1 && rest.is_empty() && slot(row)
        }
        _ => false,
    }
}

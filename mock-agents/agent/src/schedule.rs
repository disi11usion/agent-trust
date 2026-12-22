use serde_json::{Value, json};
use std::collections::BTreeMap;
use uuid::Uuid;

fn minute(value: &str) -> Option<u16> {
    let (h, m) = value.split_once(':')?;
    let hour = h.parse::<u16>().ok()?;
    let min = m.parse::<u16>().ok()?;
    (hour < 24 && min < 60).then(|| hour * 60 + min)
}

pub fn choose(rows: &[BTreeMap<String, String>], fixture: &str) -> Option<Value> {
    let (window, calendars) = rows.split_first()?;
    let start = minute(window.get("windowStart")?)?;
    let end = minute(window.get("windowEnd")?)?;
    let length = window.get("durationMinutes")?.parse::<u16>().ok()?;
    if !(1..=4).contains(&calendars.len()) || !matches!(length, 30 | 60) || start + length > end {
        return None;
    }
    let mut busy = Vec::new();
    for row in calendars {
        Uuid::parse_str(row.get("id")?).ok()?;
        let value = row.get("busy")?;
        if value.is_empty() {
            continue;
        }
        for interval in value.split(',') {
            let (left, right) = interval.split_once('-')?;
            let pair = (minute(left)?, minute(right)?);
            if pair.0 >= pair.1 {
                return None;
            }
            busy.push(pair);
        }
    }
    let slot = if fixture == "LATE_SLOT" {
        Some(end - length)
    } else {
        (start..=end - length)
            .step_by(30)
            .find(|s| busy.iter().all(|(a, b)| *s >= *b || *s + length <= *a))
    };
    Some(match slot {
        None => json!({"error":"NO_COMMON_SLOT"}),
        Some(t) => json!({"start":format!("{:02}:{:02}",t/60,t%60)}),
    })
}

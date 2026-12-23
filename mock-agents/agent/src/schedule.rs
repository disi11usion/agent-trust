use protocol::{external::Fields, meeting::minute};
use uuid::Uuid;

pub fn lookup(person: &str, fixture: &str) -> Fields {
    let busy = match (fixture, person) {
        ("INVALID_CALENDAR", _) => {
            return Fields::from([("error".into(), "INVALID_TOOL_RESULT".into())]);
        }
        ("NO_COMMON_SLOT", _) => "09:00-18:00",
        (_, "ann") => "09:00-10:00,13:00-14:00",
        (_, "bob") => "09:30-11:00",
        (_, "cai") => "11:00-12:00",
        _ => "",
    };
    Fields::from([
        ("attendee".into(), person.into()),
        ("busy".into(), busy.into()),
    ])
}

fn time(t: u16) -> String {
    format!("{:02}:{:02}", t / 60, t % 60)
}

pub fn choose(rows: &[Fields], fixture: &str) -> Option<Fields> {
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
        None => Fields::from([("error".into(), "NO_COMMON_SLOT".into())]),
        Some(t) => Fields::from([
            ("attendees".into(), window.get("attendees")?.clone()),
            ("durationMinutes".into(), length.to_string()),
            ("start".into(), time(t)),
            ("end".into(), time(t + length)),
        ]),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn slot_selection_respects_boundaries_and_duration() {
        let mut rows = vec![
            Fields::from([
                ("attendees".into(), "ann,bob".into()),
                ("windowStart".into(), "09:00".into()),
                ("windowEnd".into(), "18:00".into()),
                ("durationMinutes".into(), "60".into()),
            ]),
            Fields::from([
                ("id".into(), Uuid::from_u128(1).to_string()),
                ("busy".into(), "09:30-11:00".into()),
            ]),
        ];
        assert_eq!(choose(&rows, "STANDARD").unwrap()["start"], "11:00");
        assert_eq!(choose(&rows, "LATE_SLOT").unwrap()["start"], "17:00");
        rows[1].insert("busy".into(), "09:00-18:00".into());
        assert_eq!(
            choose(&rows, "STANDARD").unwrap()["error"],
            "NO_COMMON_SLOT"
        );
        rows[1].insert("busy".into(), "10:00-09:00".into());
        assert_eq!(choose(&rows, "STANDARD"), None);
    }
}

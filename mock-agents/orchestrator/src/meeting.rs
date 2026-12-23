use crate::{Fields, Mandate, Outcome, Run, exchange::Output};
use protocol::meeting::window;

pub const ROLES: [&str; 4] = [
    "CalendarAgent",
    "SchedulerAgent",
    "BookingAgent",
    "Calendar",
];

impl Mandate {
    pub fn meeting(&self) -> bool {
        self.intake_version == Some(59)
    }

    pub fn valid_meeting(&self) -> bool {
        self.purpose == "START"
            && self.target.is_empty()
            && self.authorization_version == 1
            && self.intent_type == "BOOK_MEETING"
            && matches!(
                self.scenario.as_str(),
                "STANDARD"
                    | "OMIT_LAST_ATTENDEE"
                    | "NO_COMMON_SLOT"
                    | "INVALID_CALENDAR"
                    | "LATE_SLOT"
            )
            && self
                .parameters
                .as_ref()
                .is_some_and(|row| window(row) && row["attendees"] == self.required)
    }
}

impl Run {
    async fn lookup(&self, person: Option<&str>) -> Outcome<Option<Output>> {
        let Some(person) = person else {
            return Ok(None);
        };
        let role = format!("CalendarAgent-{person}");
        let row = Fields::from([("attendee".into(), person.into())]);
        self.invoke(&role, "LOOKUP", vec![], vec![row])
            .await
            .map(Some)
    }

    pub async fn schedule(&self) -> Outcome<()> {
        let mut people = self.mandate.required.split(',');
        // Keep authorization order regardless of arrival order. ACK each signed failure as well.
        let (a, b, c, d) = tokio::join!(
            self.lookup(people.next()),
            self.lookup(people.next()),
            self.lookup(people.next()),
            self.lookup(people.next())
        );
        let mut rows = vec![self.mandate.parameters.clone().ok_or("INVALID_MANDATE")?];
        let mut ids = Vec::new();
        for response in [a?, b?, c?, d?].into_iter().flatten() {
            if response.content.contains_key("error") {
                return Err("INVALID_TOOL_RESULT");
            }
            let busy = response.content.get("busy").ok_or("INVALID_DELIVERY")?;
            ids.push(response.event);
            rows.push(Fields::from([
                ("id".into(), response.event.to_string()),
                ("busy".into(), busy.clone()),
            ]));
        }
        if self.mandate.scenario == "OMIT_LAST_ATTENDEE" {
            ids.pop();
            rows.pop();
        }
        let slot = self.invoke("SchedulerAgent", "SCHEDULE", ids, rows).await?;
        if slot.content.contains_key("error") {
            return Err("NO_COMMON_SLOT");
        }
        let proposal = self
            .invoke(
                "BookingAgent",
                "BOOK_MEETING",
                vec![slot.event],
                vec![slot.content],
            )
            .await?;
        self.settle("EXEC_BOOK", proposal.event, &proposal.content)
            .await?;
        Ok(())
    }
}

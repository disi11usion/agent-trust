use std::env::{self, VarError};

// Select a role at startup, never from a caller's ticket or a stored receipt.
#[derive(Clone, Copy, PartialEq, Eq)]
pub(crate) enum Executor {
    Merchant,
    Calendar,
}

impl Executor {
    pub(crate) fn configured() -> Result<(Self, u16), Box<dyn std::error::Error>> {
        let (role, expected) = match env::var("EXECUTOR_ROLE").as_deref() {
            Err(VarError::NotPresent) if !protocol::compose() => (Self::Merchant, 19084),
            Ok("Merchant") => (Self::Merchant, 19084),
            Ok("Calendar") => (Self::Calendar, 19097),
            _ => return Err("Invalid executor role".into()),
        };
        let port = env::var("MERCHANT_PORT")?.parse()?;
        if protocol::compose() && port != expected {
            return Err("Invalid executor port".into());
        }
        Ok((role, port))
    }

    pub(crate) fn name(self) -> &'static str {
        match self {
            Self::Merchant => "Merchant",
            Self::Calendar => "Calendar",
        }
    }
}

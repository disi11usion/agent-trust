use std::env::{self, VarError};

// Select a role at startup, never from a caller's ticket or a stored receipt.
#[derive(Clone, Copy, PartialEq, Eq)]
pub(crate) enum Executor {
    Merchant,
    Calendar,
}

impl Executor {
    pub(crate) fn configured() -> Result<Self, &'static str> {
        match env::var("EXECUTOR_ROLE").as_deref() {
            Err(VarError::NotPresent) | Ok("Merchant") => Ok(Self::Merchant),
            Ok("Calendar") => Ok(Self::Calendar),
            _ => Err("Invalid executor role"),
        }
    }

    pub(crate) fn name(self) -> &'static str {
        match self {
            Self::Merchant => "Merchant",
            Self::Calendar => "Calendar",
        }
    }
}

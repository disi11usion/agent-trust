use crate::{Bytes, StatusCode, Uuid, now};
use std::collections::{BTreeSet, HashMap};

// Keep the exact signed bytes beyond the 10-second lease, even for a delayed JVM restart.
const TAKEOVER_MS: u64 = 600_000;

#[derive(Default)]
pub struct Results {
    entries: HashMap<Uuid, (String, Bytes)>,
    expiry: BTreeSet<(u64, Uuid)>,
}

impl Results {
    fn prune(&mut self) {
        let at = now();
        while let Some(&(until, id)) = self.expiry.first() {
            if until > at {
                break;
            }
            self.expiry.pop_first();
            self.entries.remove(&id);
        }
    }

    pub fn lookup(&mut self, attempt: Uuid) -> Option<Bytes> {
        self.prune();
        self.entries.get(&attempt).map(|(_, bytes)| bytes.clone())
    }

    pub fn cached(&mut self, attempt: Uuid, hash: &str) -> Result<Option<Bytes>, StatusCode> {
        self.prune();
        match self.entries.get(&attempt) {
            Some((old, bytes)) if old == hash => Ok(Some(bytes.clone())),
            Some(_) => Err(StatusCode::CONFLICT),
            None if self.entries.len() >= 16384 => Err(StatusCode::SERVICE_UNAVAILABLE),
            None => Ok(None),
        }
    }

    pub fn insert(&mut self, attempt: Uuid, hash: &str, bytes: Bytes, expires: u64) {
        self.entries.insert(attempt, (hash.to_owned(), bytes));
        self.expiry
            .insert((expires.saturating_add(TAKEOVER_MS), attempt));
    }
}

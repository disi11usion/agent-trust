use crate::catalog;
use ed25519_dalek::SigningKey;
use protocol::{Quote, RECEIPT, Receipt, Ticket, digest};
use serde::Serialize;
use std::{
    collections::HashMap,
    fs::{File, OpenOptions},
    io::{self, BufRead, BufReader, Write},
    path::Path,
};
use uuid::Uuid;

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Call {
    receipt: Receipt,
    receipt_digest: String,
    count: u64,
}

struct Entry {
    call: Call,
    quote: Quote,
}

#[derive(Debug)]
pub enum Error {
    Conflict,
    Full,
    Unavailable,
}

// One locked append-only file. A write failure blocks further service until replay.
pub struct Journal {
    file: File,
    healthy: bool,
    attempts: HashMap<Uuid, Entry>,
    tasks: HashMap<Uuid, Vec<Uuid>>,
}

impl Journal {
    pub fn open(path: &Path, key: &SigningKey) -> io::Result<Self> {
        let file = OpenOptions::new()
            .create(true)
            .read(true)
            .append(true)
            .open(path)?;
        file.try_lock().map_err(io::Error::other)?;
        let mut reader = BufReader::new(file.try_clone()?);
        let mut journal = Self {
            file,
            healthy: true,
            attempts: HashMap::new(),
            tasks: HashMap::new(),
        };
        let mut line = Vec::new();
        while reader.read_until(b'\n', &mut line)? != 0 {
            if !line.ends_with(b"\n") {
                return Err(io::Error::other("Incomplete merchant journal"));
            }
            let quote: Quote = serde_json::from_slice(&line)?;
            journal.remember(quote, key)?;
            line.clear();
        }
        Ok(journal)
    }

    fn remember(&mut self, quote: Quote, key: &SigningKey) -> io::Result<()> {
        let raw = quote
            .merchant_receipt
            .open(RECEIPT, &key.verifying_key())
            .ok_or_else(|| io::Error::other("Invalid journal signature"))?;
        let receipt: Receipt = serde_json::from_slice(&raw)?;
        if receipt.version != 1
            || receipt.response_digest != quote.content.response_digest(&quote.status)
        {
            return Err(io::Error::other("Invalid journal content"));
        }
        if let Some(old) = self.attempts.get_mut(&receipt.attempt_id) {
            if old.call.receipt != receipt || old.call.receipt_digest != digest(&raw) {
                return Err(io::Error::other("Conflicting merchant journal"));
            }
            old.call.count += 1;
        } else {
            self.tasks
                .entry(receipt.task_id)
                .or_default()
                .push(receipt.attempt_id);
            let call = Call {
                receipt,
                receipt_digest: digest(&raw),
                count: 1,
            };
            self.attempts
                .insert(call.receipt.attempt_id, Entry { call, quote });
        }
        Ok(())
    }

    pub fn quote(
        &mut self,
        t: &Ticket,
        hash: &str,
        now: u64,
        key: &SigningKey,
    ) -> Result<Quote, Error> {
        if !self.healthy {
            return Err(Error::Unavailable);
        }
        let quote = if let Some(entry) = self.attempts.get(&t.attempt_id) {
            if entry.call.receipt.ticket_digest != hash {
                return Err(Error::Conflict);
            }
            entry.quote.clone()
        } else {
            if self.tasks.get(&t.task_id).is_some_and(|v| v.len() >= 128) {
                return Err(Error::Full);
            }
            catalog::issue(t, hash, now, key)
        };
        let mut bytes = serde_json::to_vec(&quote).map_err(|_| Error::Unavailable)?;
        bytes.push(b'\n');
        self.healthy = false;
        self.file
            .write_all(&bytes)
            .and_then(|_| self.file.sync_data())
            .map_err(|_| Error::Unavailable)?;
        self.remember(quote.clone(), key)
            .map_err(|_| Error::Unavailable)?;
        self.healthy = true;
        Ok(quote)
    }

    pub fn calls(&self, task: Uuid) -> Result<Vec<Call>, Error> {
        if !self.healthy {
            return Err(Error::Unavailable);
        }
        Ok(self
            .tasks
            .get(&task)
            .into_iter()
            .flatten()
            .map(|id| self.attempts[id].call.clone())
            .collect())
    }
}

#[cfg(test)]
mod tests;

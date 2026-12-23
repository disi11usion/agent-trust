mod storage;
use crate::catalog;
use ed25519_dalek::SigningKey;
use protocol::{Quote, RECEIPT, Receipt, digest};
use serde::Serialize;
use std::{
    collections::HashMap,
    fs::{File, OpenOptions},
    io::{self, BufRead, BufReader, Write},
    os::unix::fs::{MetadataExt, OpenOptionsExt},
    path::{Path, PathBuf},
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

// Both append and rotation run under the same journal mutex.
pub struct Journal {
    path: PathBuf,
    file: File,
    healthy: bool,
    attempts: HashMap<Uuid, Entry>,
    tasks: HashMap<Uuid, Vec<Uuid>>,
}

impl Journal {
    pub fn open(path: &Path, key: &SigningKey) -> io::Result<Self> {
        let file = OpenOptions::new()
            .mode(0o600)
            .create(true)
            .read(true)
            .append(true)
            .open(path)?;
        file.try_lock().map_err(io::Error::other)?;
        // A concurrent rotation may have replaced the inode between open and lock.
        let locked = file.metadata()?;
        let active = path.metadata()?;
        if (locked.dev(), locked.ino()) != (active.dev(), active.ino()) {
            return Err(io::Error::other("Merchant journal replaced"));
        }
        let mut reader = BufReader::new(file.try_clone()?);
        let mut journal = Self {
            path: path.to_owned(),
            file,
            healthy: true,
            attempts: HashMap::new(),
            tasks: HashMap::new(),
        };
        let mut line = Vec::new();
        while reader.read_until(b'\n', &mut line)? != 0 {
            if !line.ends_with(b"\n") {
                journal.recover_tail(&line)?;
                break;
            }
            let quote: Quote = serde_json::from_slice(&line)?;
            journal.remember(quote, key)?;
            line.clear();
        }
        journal.compact(crate::now())?;
        Ok(journal)
    }

    pub fn healthy(&self) -> bool {
        self.healthy
    }

    fn remember(&mut self, quote: Quote, key: &SigningKey) -> io::Result<()> {
        let raw = quote
            .merchant_receipt
            .open(RECEIPT, &key.verifying_key())
            .ok_or_else(|| io::Error::other("Invalid journal signature"))?;
        let receipt: Receipt = serde_json::from_slice(&raw)?;
        if receipt.version != 1
            || receipt.status != quote.status
            || receipt.content != quote.content.fields()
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
        t: catalog::Query<'_>,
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

    pub fn receipts(&self, task: Uuid) -> Result<Vec<String>, Error> {
        if !self.healthy {
            return Err(Error::Unavailable);
        }
        Ok(self
            .tasks
            .get(&task)
            .into_iter()
            .flatten()
            .map(|id| {
                protocol::external::encode(
                    &serde_json::to_vec(&self.attempts[id].quote.merchant_receipt)
                        .expect("receipt"),
                )
            })
            .collect())
    }
    #[cfg(test)]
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

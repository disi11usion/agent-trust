use super::*;
use std::{
    fs,
    io::{BufWriter, Seek},
};

const DAY_MS: u64 = 86_400_000;

impl Journal {
    fn sibling(&self, suffix: &str) -> PathBuf {
        let mut name = self.path.as_os_str().to_owned();
        name.push(suffix);
        name.into()
    }

    fn sync_directory(&self) -> io::Result<()> {
        let parent = self.path.parent().filter(|p| !p.as_os_str().is_empty());
        File::open(parent.unwrap_or(Path::new(".")))?.sync_all()
    }

    // Only the canonical writer's unfinished JSON at EOF is repairable. A complete
    // object without LF is ambiguous; never discard a possibly committed receipt.
    pub(super) fn recover_tail(&mut self, tail: &[u8]) -> io::Result<()> {
        let start = br#"{"status":""#;
        // A complete Ed25519 signature is 88 Base64 characters. Missing closing
        // braces must not turn a bad signature into an apparently torn write.
        let text = std::str::from_utf8(tail).map_err(io::Error::other)?;
        let signed = text
            .split_once(r#""signature":""#)
            .is_some_and(|(_, value)| value.len() >= 88 || value.contains('"'));
        if signed
            || !(tail.starts_with(start) || start.starts_with(tail))
            || !serde_json::from_slice::<Quote>(tail).is_err_and(|e| e.is_eof())
        {
            return Err(io::Error::other("Invalid merchant journal tail"));
        }
        let backup = self.sibling(&format!(".torn-{}-{}", crate::now(), std::process::id()));
        let mut copy = OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(0o600)
            .open(&backup)?;
        self.file.rewind()?;
        let size = io::copy(&mut self.file, &mut copy)?;
        if size != self.file.metadata()?.len() {
            return Err(io::Error::other("Incomplete merchant journal backup"));
        }
        copy.sync_all()?;
        self.sync_directory()?;
        eprintln!(
            "WARN incomplete merchant journal: saved {backup:?} before removing {} trailing bytes",
            tail.len()
        );
        self.file.set_len(size - tail.len() as u64)?;
        self.file.sync_all()
    }

    pub fn compact(&mut self, now: u64) -> io::Result<()> {
        if !self.healthy {
            return Err(io::Error::other("Merchant journal unavailable"));
        }
        let cutoff = now.saturating_sub(DAY_MS);
        let keep = |entry: &Entry| entry.call.receipt.issued_at >= cutoff;
        if self.attempts.values().all(keep) {
            return Ok(());
        }
        self.healthy = false;
        let temp = self.sibling(".compacting");
        // An interrupted rotation never makes the staging file authoritative.
        match fs::remove_file(&temp) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
            _ => {}
        }
        let next = OpenOptions::new()
            .read(true)
            .append(true)
            .create_new(true)
            .mode(0o600)
            .open(&temp)?;
        next.try_lock().map_err(io::Error::other)?;
        let mut writer = BufWriter::new(&next);
        for id in self.tasks.values().flatten() {
            let entry = &self.attempts[id];
            if keep(entry) {
                let mut bytes = serde_json::to_vec(&entry.quote)?;
                bytes.push(b'\n');
                for _ in 0..entry.call.count {
                    writer.write_all(&bytes)?;
                }
            }
        }
        writer.flush()?;
        drop(writer);
        next.sync_all()?;
        fs::rename(temp, &self.path)?;
        self.sync_directory()?;
        self.file = next;
        self.attempts.retain(|_, e| keep(e));
        self.tasks.retain(|_, ids| {
            ids.retain(|id| self.attempts.contains_key(id));
            !ids.is_empty()
        });
        self.healthy = true;
        Ok(())
    }
}

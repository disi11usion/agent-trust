use super::*;
use std::{
    fs::{File, OpenOptions},
    io::{BufRead, BufReader, Seek},
    os::unix::fs::{MetadataExt, OpenOptionsExt},
    path::Path,
};

// Validate before opening the quote journal: its startup compaction may
// unlink a stale staging file even if the ledger is already locked.
pub(super) fn separate(ledger: &Path, journal: &str) -> io::Result<()> {
    fn slot(path: &Path) -> io::Result<std::path::PathBuf> {
        let absolute = std::path::absolute(path)?;
        let name = absolute
            .file_name()
            .ok_or_else(|| io::Error::other("Invalid journal slot"))?;
        Ok(absolute.parent().unwrap().canonicalize()?.join(name))
    }
    let file = slot(ledger)?;
    let staging = format!("{journal}.compacting");
    for reserved in [journal, staging.as_str()] {
        let path = Path::new(reserved);
        if slot(path)? == file || path.canonicalize().is_ok_and(|p| p == file) {
            return Err(io::Error::other("Ledger conflicts with quote journal"));
        }
    }
    Ok(())
}

// The lock follows the open descriptor for the whole lifetime of the merchant.
pub(super) fn replay(
    path: &Path,
    merchant: &VerifyingKey,
    platform: &VerifyingKey,
    role: Executor,
    mut remember: impl FnMut(Row, Execution) -> io::Result<()>,
) -> io::Result<File> {
    if !path.is_absolute() || path.is_symlink() {
        return Err(io::Error::other("Invalid ledger path"));
    }
    let file = OpenOptions::new()
        .mode(0o600)
        .create(true)
        .read(true)
        .append(true)
        .open(path)?;
    file.try_lock().map_err(io::Error::other)?;
    let active = path.metadata()?;
    let locked = file.metadata()?;
    if !locked.is_file() || (locked.dev(), locked.ino()) != (active.dev(), active.ino()) {
        return Err(io::Error::other("Invalid ledger file"));
    }
    let parent = File::open(
        path.parent()
            .ok_or_else(|| io::Error::other("No ledger directory"))?,
    )?;
    parent.sync_all()?;
    let mut reader = BufReader::new(&file);
    // Four bounded transport envelopes plus Base64 and JSON framing.
    const LIMIT: u64 = 128 * 1024;
    let mut line = Vec::new();
    while reader
        .by_ref()
        .take(LIMIT + 1)
        .read_until(b'\n', &mut line)?
        != 0
    {
        if line.len() as u64 > LIMIT {
            return Err(io::Error::other("Oversized execution ledger entry"));
        }
        if !line.ends_with(b"\n") {
            if !torn(&line, merchant, platform) {
                return Err(io::Error::other("Ambiguous execution ledger tail"));
            }
            let mut name = path.as_os_str().to_owned();
            name.push(format!(".torn-{}-{}", crate::now(), std::process::id()));
            let mut copy = OpenOptions::new()
                .write(true)
                .create_new(true)
                .mode(0o600)
                .open(&name)?;
            reader.rewind()?;
            let size = io::copy(&mut reader, &mut copy)?;
            if size != file.metadata()?.len() {
                return Err(io::Error::other("Incomplete ledger backup"));
            }
            copy.sync_all()?;
            parent.sync_all()?;
            eprintln!("WARN saved unfinished execution ledger to {name:?} before truncation");
            file.set_len(size - line.len() as u64)?;
            break;
        }
        let row: Row = serde_json::from_slice(&line)?;
        let execution = row
            .recover(merchant, platform, role)
            .ok_or_else(|| io::Error::other("Invalid execution proof"))?;
        remember(row, execution)?;
        line.clear();
    }
    // Complete lines that survived interruption may still be in the page cache.
    file.sync_all()?;
    Ok(file)
}

// Only repair an interrupted canonical append. A complete execution signature
// without its closing delimiter may already represent an execution.
fn torn(tail: &[u8], merchant: &VerifyingKey, platform: &VerifyingKey) -> bool {
    if !serde_json::from_slice::<Row>(tail).is_err_and(|e| e.is_eof()) {
        return false;
    }
    let Ok(mut text) = std::str::from_utf8(tail) else {
        return false;
    };
    for (prefix, kind, key) in [
        (r#"{"ticket":""#, "call-ticket", platform),
        (r#","query":""#, "conclusion-request", merchant),
        (r#","conclusion":""#, "conclusion", platform),
        (r#","execution":""#, "execution-receipt", merchant),
    ] {
        if prefix.starts_with(text) {
            return true;
        }
        let Some(rest) = text.strip_prefix(prefix) else {
            return false;
        };
        let Some((encoded, next)) = rest.split_once('"') else {
            if !rest
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b"+/=".contains(&b))
            {
                return false;
            }
            let Some(bytes) = decode(&rest[..rest.len() / 4 * 4]) else {
                return false;
            };
            let Ok(partial) = std::str::from_utf8(&bytes) else {
                return false;
            };
            let start = r#"{"payload":""#;
            return serde_json::from_slice::<protocol::Envelope>(&bytes).is_err_and(|e| e.is_eof())
                && (start.starts_with(partial) || partial.starts_with(start))
                && !partial
                    .split_once(r#""signature":""#)
                    .is_some_and(|(_, s)| s.len() >= 86 || s.contains('"'));
        };
        if kind == "execution-receipt"
            || decode(encoded)
                .and_then(|raw| open::<serde_json::Value>(&raw, kind, key))
                .is_none()
        {
            return false;
        }
        text = next;
    }
    false
}

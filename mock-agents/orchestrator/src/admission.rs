use crate::{Duration, Run, StatusCode, Uuid, now};
use std::{
    collections::HashMap,
    fs, io,
    path::Path,
    sync::{Arc, Mutex, Weak},
};
use tokio::{sync::Mutex as Gate, time::timeout};

const UNAVAILABLE: StatusCode = StatusCode::SERVICE_UNAVAILABLE;

// Serialize admission per mandate, not per run. Weak entries expire with the last waiter.
#[derive(Default)]
pub struct Claims(Mutex<HashMap<Uuid, Weak<Gate<()>>>>);

impl Claims {
    fn gate(&self, id: Uuid) -> Result<Arc<Gate<()>>, StatusCode> {
        let mut gates = self.0.lock().map_err(|_| UNAVAILABLE)?;
        gates.retain(|_, weak| weak.strong_count() > 0);
        if let Some(existing) = gates.get(&id).and_then(Weak::upgrade) {
            return Ok(existing);
        }
        let gate = Arc::new(Gate::new(()));
        gates.insert(id, Arc::downgrade(&gate));
        Ok(gate)
    }
}

fn spent(dir: &Path, id: Uuid) -> io::Result<bool> {
    match fs::symlink_metadata(dir.join(id.to_string())) {
        Ok(m) if m.is_file() && m.len() == 0 => Ok(true),
        Ok(_) => Err(io::Error::other("invalid run marker")),
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(false),
        Err(e) => Err(e),
    }
}

pub(super) fn persist(
    dir: &Path,
    id: Uuid,
    sync: impl FnOnce(&fs::File) -> io::Result<()>,
) -> io::Result<bool> {
    let path = dir.join(id.to_string());
    match fs::File::create_new(&path) {
        Ok(file) => {
            if let Err(error) = sync(&file) {
                fs::remove_file(&path)?;
                return Err(error);
            }
            Ok(true)
        }
        Err(e) if e.kind() == io::ErrorKind::AlreadyExists && spent(dir, id)? => Ok(false),
        Err(e) => Err(e),
    }
}

pub(super) fn claim(dir: &Path, id: Uuid) -> io::Result<bool> {
    persist(dir, id, |file| {
        file.sync_all()?;
        fs::File::open(dir)?.sync_all()
    })
}

impl Run {
    pub async fn accept(self) -> Result<(), StatusCode> {
        let id = self.mandate.mandate_id;
        let gate = self.service.claims.gate(id)?;
        let guard = timeout(Duration::from_secs(3), gate.lock_owned())
            .await
            .map_err(|_| UNAVAILABLE)?;
        if !self.mandate.valid(now()) {
            return Err(StatusCode::FORBIDDEN);
        }
        if spent(&self.service.dir, id).map_err(|_| UNAVAILABLE)? {
            return Ok(());
        }
        let permit = timeout(
            Duration::from_millis(1500),
            self.service.slots.clone().acquire_owned(),
        )
        .await
        .map_err(|_| StatusCode::TOO_MANY_REQUESTS)?
        .map_err(|_| UNAVAILABLE)?;
        // The worker owns both admission and launch even if the HTTP waiter disappears.
        tokio::task::spawn_blocking(move || {
            let _guard = guard;
            if !self.mandate.valid(now()) {
                return Err(StatusCode::FORBIDDEN);
            }
            if claim(&self.service.dir, id).map_err(|_| UNAVAILABLE)? {
                tokio::spawn(async move {
                    let _permit = permit;
                    self.run().await;
                });
            }
            Ok(())
        })
        .await
        .map_err(|_| UNAVAILABLE)?
    }
}

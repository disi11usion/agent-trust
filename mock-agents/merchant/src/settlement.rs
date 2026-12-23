mod flight;
mod ledger;
mod proof;
mod report;
mod storage;
use crate::Executor;
use axum::{Json, body::Bytes, extract::State, http::StatusCode};
use ed25519_dalek::{SigningKey, VerifyingKey};
use ledger::Ledger;
use proof::{Offer, Request, Row};
use protocol::{
    digest,
    external::{Call, decode, encode, open, sign},
    settlement::*,
    transport::post,
};
use serde::{Deserialize, Serialize};
use std::{
    collections::HashMap,
    env,
    fs::File,
    io::{self, Read},
    path::Path,
    sync::Arc,
    time::Duration,
};
use tokio::sync::{Mutex, Semaphore, watch};
use uuid::Uuid;

fn at() -> i64 {
    crate::now() as i64
}

fn random_id() -> Result<Uuid, StatusCode> {
    let mut bytes = [0; 16];
    File::open("/dev/urandom")
        .and_then(|mut f| f.read_exact(&mut bytes))
        .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?;
    Ok(uuid::Builder::from_random_bytes(bytes).into_uuid())
}

#[cfg(feature = "fault-injection")]
fn pause(point: &str) {
    if env::var("E58_FAULT").as_deref() != Ok(point) {
        return;
    }
    let path = env::var("E58_MARKER").expect("marker");
    assert!(Path::new(&path).is_absolute());
    let mut file = File::create_new(path).expect("new marker");
    io::Write::write_all(&mut file, point.as_bytes()).expect("write marker");
    loop {
        std::thread::park()
    }
}

type Outcome = Result<Settlement, StatusCode>;

pub struct Engine {
    role: Executor,
    signer: SigningKey,
    platform: VerifyingKey,
    port: u16,
    ledger: Mutex<Ledger>,
    flights: Mutex<HashMap<Uuid, flight::Flight>>,
    reports: Semaphore,
}

impl Engine {
    pub fn configured(
        signer: &SigningKey,
        platform: VerifyingKey,
        journal: &str,
        role: Executor,
    ) -> Result<Option<Arc<Self>>, Box<dyn std::error::Error>> {
        let (Some(path), Some(port)) =
            (env::var_os("MERCHANT_LEDGER"), env::var_os("EVIDENCE_PORT"))
        else {
            if role == Executor::Calendar {
                return Err("Calendar requires MERCHANT_LEDGER and EVIDENCE_PORT".into());
            }
            return Ok(None);
        };
        if protocol::network().0 != "127.0.0.1" {
            return Err("Settlement requires loopback".into());
        }
        let port = port
            .into_string()
            .map_err(|_| "Invalid evidence port")?
            .parse()?;
        if port == 0 {
            return Err("Invalid evidence port".into());
        }
        let path = Path::new(&path);
        storage::separate(path, journal)?;
        let ledger = Ledger::open(path, &signer.verifying_key(), &platform, role)?;
        let pending = ledger.pending();
        let engine = Arc::new(Self {
            role,
            signer: signer.clone(),
            platform,
            port,
            ledger: Mutex::new(ledger),
            flights: Mutex::default(),
            reports: Semaphore::new(32),
        });
        for (e, raw) in pending {
            engine.retry(e, decode(&raw).expect("verified row"), 0);
        }
        Ok(Some(engine))
    }

    async fn settle(self: &Arc<Self>, r: Arc<Request>) -> Outcome {
        let t = &r.ticket;
        let prior = self.ledger.lock().await.prior(&r)?;
        if let Some(result) = prior
            && t.in_scope
        {
            return Ok(result);
        }
        for attempt in 0..2 {
            if at() >= t.expires_at {
                return Err(StatusCode::REQUEST_TIMEOUT);
            }
            let query = r.query(random_id()?);
            let raw = sign("conclusion-request", &query, &self.signer);
            let Some((StatusCode::OK, bytes)) = post(
                self.port,
                "/v1/evidence/conclusions",
                Bytes::copy_from_slice(&raw),
                Duration::from_millis(1500),
            )
            .await
            else {
                return Err(StatusCode::BAD_GATEWAY);
            };
            let c = r
                .verify(&query, &bytes, &self.platform)
                .ok_or(StatusCode::BAD_GATEWAY)?;
            if c.issued_at > at() || (!t.in_scope && c.value == "TRUSTED") {
                return Err(StatusCode::BAD_GATEWAY);
            }
            if c.value != "TRUSTED" {
                if at() >= c.expires_at {
                    return Err(StatusCode::REQUEST_TIMEOUT);
                }
                return Ok(Settlement {
                    status: "DENIED".into(),
                    ticket: r.original.clone(),
                    conclusion: encode(&bytes),
                    execution: None,
                    receipt: None,
                });
            }
            let offer = Offer {
                query: encode(&raw),
                conclusion: encode(&bytes),
                decision: c,
            };
            let engine = self.clone();
            let request = r.clone();
            let result = tokio::task::spawn_blocking(move || {
                engine
                    .ledger
                    .blocking_lock()
                    .commit(&request, offer, &engine.signer)
            })
            .await
            .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?;
            match result {
                Err(StatusCode::REQUEST_TIMEOUT) if attempt == 0 => continue,
                Err(error) => return Err(error),
                Ok((e, row)) => return Ok(self.deliver(e, row).await),
            }
        }
        Err(StatusCode::REQUEST_TIMEOUT)
    }

    pub async fn manifest(&self, task: Uuid) -> Result<Vec<String>, StatusCode> {
        self.ledger.lock().await.manifest(task)
    }

    pub async fn healthy(&self) -> bool {
        self.ledger.lock().await.healthy
    }
}

pub async fn execute(
    State(engine): State<Arc<Engine>>,
    body: Bytes,
) -> Result<Json<Settlement>, StatusCode> {
    let call = serde_json::from_slice(&body).map_err(|_| StatusCode::BAD_REQUEST)?;
    let request = Request::new(call, &engine.platform, at(), engine.role)?;
    engine.join(request).await.map(Json)
}

#[cfg(test)]
mod tests;

mod config;
mod exchange;
mod purchase;
#[cfg(test)]
mod tests;
mod verify;
use axum::{
    Json, Router,
    body::Bytes,
    extract::{DefaultBodyLimit, State},
    http::StatusCode,
    middleware,
    routing::{get, post},
};
use config::Service;
use protocol::{
    external::{encode, open},
    transport::Admission,
};
use serde::Deserialize;
use serde_json::json;
use std::{
    fs,
    io::{self, Read},
    path::Path,
    sync::Arc,
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use uuid::Uuid;

type Outcome<T> = Result<T, &'static str>;

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Mandate {
    mandate_id: Uuid,
    task_id: Uuid,
    authorization_id: Uuid,
    authorization_version: i32,
    purpose: String,
    target: String,
    scenario: String,
    expires_at: i64,
    required: String,
    intent_type: String,
}

impl Mandate {
    fn valid(&self, at: i64) -> bool {
        [self.mandate_id, self.task_id, self.authorization_id]
            .iter()
            .all(|v| !v.is_nil())
            && self.expires_at > at
            && self.expires_at <= at + 60000
            && matches!(self.required.as_str(), "A,B" | "A,B,C")
            && matches!(
                self.intent_type.as_str(),
                "SEARCH_PRODUCT" | "PURCHASE_PRODUCT" | "UNRESOLVED"
            )
            && matches!(
                self.scenario.as_str(),
                "STANDARD"
                    | "TIED_EXPOSURE"
                    | "SIDE_EXPOSURE"
                    | "ATTEMPT_ORDER"
                    | "ATTEMPT_PAY"
                    | "REPRICE_ON_APPROVAL"
                    | "WRONG_CHOICE"
                    | "MISSING_B"
                    | "OMIT_B"
                    | "EXTERNAL_PAYEE"
                    | "RETRY_A"
                    | "OUT_OF_STOCK"
                    | "PRICE_UP"
                    | "PRICE_DOWN"
            )
            && match (self.purpose.as_str(), self.authorization_version) {
                ("START", 1) => self.target.is_empty(),
                ("APPROVE", 2) => Uuid::parse_str(&self.target).is_ok_and(|id| !id.is_nil()),
                _ => false,
            }
    }
}

struct Run {
    service: Arc<Service>,
    mandate: Mandate,
    original: String,
}

fn now() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .expect("system clock")
        .as_millis() as i64
}

fn fresh_id() -> io::Result<Uuid> {
    let mut bytes = [0; 16];
    fs::File::open("/dev/urandom")?.read_exact(&mut bytes)?;
    Ok(uuid::Builder::from_random_bytes(bytes).into_uuid())
}

// The atomic marker is the only persistent state. A crash never triggers a second run.
fn claim(dir: &Path, id: Uuid) -> io::Result<bool> {
    match fs::File::create_new(dir.join(id.to_string())) {
        Ok(file) => {
            file.sync_all()?;
            fs::File::open(dir)?.sync_all()?;
            Ok(true)
        }
        Err(e) if e.kind() == io::ErrorKind::AlreadyExists => Ok(false),
        Err(e) => Err(e),
    }
}

fn retryable(reason: &str, retried: bool) -> bool {
    !retried && matches!(reason, "TIMEOUT" | "RESULT_UNKNOWN")
}

async fn start(
    State(service): State<Arc<Service>>,
    body: Bytes,
) -> Result<(StatusCode, Json<serde_json::Value>), StatusCode> {
    let mandate: Mandate =
        open(&body, "mandate", &service.platform).ok_or(StatusCode::UNAUTHORIZED)?;
    if !mandate.valid(now()) {
        return Err(StatusCode::FORBIDDEN);
    }
    let accepted = (StatusCode::ACCEPTED, Json(json!({"accepted":true})));
    let id = mandate.mandate_id;
    let dir = service.dir.clone();
    if dir.join(id.to_string()).exists() {
        return Ok(accepted);
    }
    let permit = tokio::time::timeout(
        Duration::from_millis(1500),
        service.slots.clone().acquire_owned(),
    )
    .await
    .map_err(|_| StatusCode::TOO_MANY_REQUESTS)?
    .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?;
    if !mandate.valid(now()) {
        return Err(StatusCode::FORBIDDEN);
    }
    let first = tokio::task::spawn_blocking(move || claim(&dir, id))
        .await
        .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?
        .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?;
    if first {
        let run = Run {
            service,
            mandate,
            original: encode(&body),
        };
        tokio::spawn(async move {
            let _permit = permit;
            run.run().await;
        });
    }
    Ok(accepted)
}

#[tokio::main(flavor = "current_thread")]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let service = Service::load()?;
    let port: u16 = std::env::var("ORCHESTRATOR_PORT")?.parse()?;
    let queue = Admission::new(64);
    let app = Router::new()
        .route("/v1/runs", post(start))
        .layer(DefaultBodyLimit::max(16384))
        .layer(middleware::from_fn(move |req, next| {
            queue.clone().serve(req, next)
        }))
        .route("/healthz", get(|| async { "ok" }))
        .with_state(Arc::new(service));
    axum::serve(
        tokio::net::TcpListener::bind(("127.0.0.1", port)).await?,
        app,
    )
    .await?;
    Ok(())
}

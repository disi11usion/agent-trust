mod admission;
mod config;
mod declaration;
mod exchange;
mod gateway;
mod meeting;
mod purchase;
mod settlement;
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
    external::{Fields, encode, open},
    transport::Admission,
};
use serde::Deserialize;
use serde_json::json;
use std::{
    fs,
    io::{self, Read},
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
    intake_version: u16,
    parameters: Fields,
}

impl Mandate {
    fn valid(&self, at: i64) -> bool {
        if [self.mandate_id, self.task_id, self.authorization_id]
            .iter()
            .any(|v| v.is_nil())
            || self.expires_at <= at
            || self.expires_at > at + 60000
        {
            return false;
        }
        self.intake_version == 60
            && self.authorization_version > 0
            && match self.purpose.as_str() {
                "RUN" => {
                    self.target.is_empty()
                        && if self.meeting() {
                            protocol::meeting::window(&self.parameters)
                        } else {
                            self.parameters.is_empty()
                        }
                }
                "RECONFIRM" => {
                    Uuid::parse_str(&self.target).is_ok_and(|id| !id.is_nil())
                        && (settlement::valid_payment(&self.parameters)
                            || self.parameters.len() == 6)
                }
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

fn retryable(reason: &str, retried: bool) -> bool {
    !retried && matches!(reason, "TIMEOUT" | "RESULT_UNKNOWN")
}

async fn start(
    State(service): State<Arc<Service>>,
    body: Bytes,
) -> Result<(StatusCode, Json<serde_json::Value>), StatusCode> {
    let n: serde_json::Value =
        open(&body, "mandate", &service.platform).ok_or(StatusCode::UNAUTHORIZED)?;
    if n["protocolVersion"] != 60
        || n["audience"] != "Orchestrator"
        || n["expiresAt"].as_i64().unwrap_or(0) <= now()
    {
        return Err(StatusCode::FORBIDDEN);
    }
    if n["purpose"] == "DECLARE" {
        return declaration::declare(&service, &n).await;
    }
    let mandate = declaration::run(&n).ok_or(StatusCode::FORBIDDEN)?;
    if !mandate.valid(now()) {
        return Err(StatusCode::FORBIDDEN);
    }
    let peers: &[&str] = if mandate.meeting() {
        &meeting::ROLES
    } else {
        &["Merchant", "PaymentAgent"]
    };
    if peers.iter().any(|role| !service.peers.contains_key(role)) {
        return Err(StatusCode::SERVICE_UNAVAILABLE);
    }
    Run {
        service,
        mandate,
        original: encode(&body),
    }
    .accept()
    .await?;
    Ok((StatusCode::ACCEPTED, Json(json!({"accepted":true}))))
}

#[tokio::main(flavor = "current_thread")]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let service = Service::load()?;
    protocol::manifest::announce("Orchestrator", &service.signer)?;
    let port: u16 = std::env::var("ORCHESTRATOR_PORT")?.parse()?;
    let queue = Admission::new(64);
    let app = Router::new()
        .route("/v1/runs", post(start))
        .layer(DefaultBodyLimit::max(16384))
        .layer(middleware::from_fn(move |req, next| {
            queue.clone().serve(req, next)
        }))
        .with_state(Arc::new(service));
    let health = Router::new().route("/healthz", get(|| async { "ok" }));
    gateway::serve(app, health, port).await
}

mod admission;
mod config;
mod exchange;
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
    #[serde(default, deserialize_with = "present")]
    intake_version: Option<u16>,
    #[serde(default, deserialize_with = "present")]
    parameters: Option<Fields>,
}

// Legacy mandates omit both fields. Explicit null cannot select the older protocol.
fn present<'de, D: serde::Deserializer<'de>, T: Deserialize<'de>>(
    d: D,
) -> Result<Option<T>, D::Error> {
    T::deserialize(d).map(Some)
}

impl Mandate {
    fn settlement(&self) -> bool {
        matches!(self.intake_version, Some(58 | 59))
    }

    fn valid(&self, at: i64) -> bool {
        if [self.mandate_id, self.task_id, self.authorization_id]
            .iter()
            .any(|v| v.is_nil())
            || self.expires_at <= at
            || self.expires_at > at + 60000
        {
            return false;
        }
        if self.meeting() {
            return self.valid_meeting();
        }
        let payment = self.purpose == "PAYMENT";
        match (self.intake_version, &self.parameters) {
            (None, None) if !payment => {}
            (Some(58), Some(fields)) if !payment && fields.is_empty() => {}
            (Some(58), Some(fields)) if payment && settlement::valid_payment(fields) => {}
            _ => return false,
        }
        matches!(self.required.as_str(), "A,B" | "A,B,C")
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
                ("APPROVE", 2) | ("PAYMENT", 1 | 2) => {
                    Uuid::parse_str(&self.target).is_ok_and(|id| !id.is_nil())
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
    let mandate: Mandate =
        open(&body, "mandate", &service.platform).ok_or(StatusCode::UNAUTHORIZED)?;
    if !mandate.valid(now()) {
        return Err(StatusCode::FORBIDDEN);
    }
    let peers: &[&str] = if mandate.meeting() {
        &meeting::ROLES
    } else if mandate.settlement() {
        &["Merchant", "PaymentAgent"]
    } else {
        &[]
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

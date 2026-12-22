mod catalog;
mod journal;
use axum::{
    Json, Router,
    body::Bytes,
    extract::{DefaultBodyLimit, Path, State},
    http::{HeaderMap, StatusCode},
    middleware::{self, Next},
    response::IntoResponse,
    routing::{get, post},
};
use ed25519_dalek::{
    SigningKey, VerifyingKey,
    pkcs8::{DecodePrivateKey, DecodePublicKey},
};
use journal::Journal;
use protocol::{CALLS, Envelope, Quote, TICKET, Ticket, digest};
use std::{
    env, fs,
    sync::{Arc, Mutex},
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use tokio::sync::Semaphore;
use uuid::Uuid;

struct Merchant {
    signer: SigningKey,
    platform: VerifyingKey,
    journal: Mutex<Journal>,
    reader: String,
}
fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .expect("system time")
        .as_millis() as u64
}

async fn quotes(
    State(service): State<Arc<Merchant>>,
    body: Bytes,
) -> Result<Json<Quote>, StatusCode> {
    let envelope: Envelope = serde_json::from_slice(&body).map_err(|_| StatusCode::BAD_REQUEST)?;
    let raw = envelope
        .open(TICKET, &service.platform)
        .ok_or(StatusCode::UNAUTHORIZED)?;
    let t: Ticket = serde_json::from_slice(&raw).map_err(|_| StatusCode::BAD_REQUEST)?;
    if !t.valid(&t.agent_id, now()) {
        return Err(StatusCode::FORBIDDEN);
    }
    tokio::task::spawn_blocking(move || {
        let mut log = service
            .journal
            .lock()
            .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?;
        let at = now();
        if !t.valid(&t.agent_id, at) {
            return Err(StatusCode::FORBIDDEN);
        }
        log.quote(&t, &digest(&raw), at, &service.signer)
            .map(Json)
            .map_err(|e| match e {
                journal::Error::Conflict => StatusCode::CONFLICT,
                journal::Error::Full => StatusCode::TOO_MANY_REQUESTS,
                journal::Error::Unavailable => StatusCode::SERVICE_UNAVAILABLE,
            })
    })
    .await
    .map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?
}

async fn calls(
    State(service): State<Arc<Merchant>>,
    Path(task): Path<Uuid>,
    headers: HeaderMap,
) -> Result<Json<Envelope>, StatusCode> {
    if headers.get("authorization").and_then(|h| h.to_str().ok()) != Some(service.reader.as_str()) {
        return Err(StatusCode::UNAUTHORIZED);
    }
    let nonce = headers
        .get("x-request-id")
        .and_then(|v| v.to_str().ok())
        .and_then(|s| Uuid::parse_str(s).ok())
        .ok_or(StatusCode::BAD_REQUEST)?;
    tokio::task::spawn_blocking(move || {
        let rows = service
            .journal
            .lock()
            .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?
            .calls(task)
            .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?;
        let payload = serde_json::json!({"version":1,"taskId":task,"nonce":nonce,"calls":rows});
        Ok(Json(Envelope::sign(
            CALLS,
            &serde_json::to_vec(&payload).expect("manifest"),
            &service.signer,
        )))
    })
    .await
    .map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?
}

#[tokio::main(flavor = "current_thread")]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let signer = SigningKey::from_pkcs8_der(&fs::read(env::var("MERCHANT_PRIVATE")?)?)?;
    let platform = VerifyingKey::from_public_key_der(&fs::read(env::var("PLATFORM_PUBLIC")?)?)?;
    let token = fs::read_to_string(env::var("MERCHANT_READER_FILE")?)?;
    let token = token.trim();
    if signer.verifying_key() == platform
        || token.len() != 64
        || !token.bytes().all(|b| b.is_ascii_hexdigit())
    {
        return Err("Invalid merchant credentials".into());
    }
    let journal = Journal::open(
        std::path::Path::new(&env::var("MERCHANT_JOURNAL")?),
        &signer,
    )?;
    let state = Arc::new(Merchant {
        signer,
        platform,
        journal: Mutex::new(journal),
        reader: format!("Bearer {token}"),
    });
    let slots = Arc::new(Semaphore::new(32));
    let app = Router::new()
        .route("/healthz", get(|| async { "ok" }))
        .route("/v1/quotes", post(quotes))
        .route("/v1/calls/{task}", get(calls))
        .layer(DefaultBodyLimit::max(16384))
        .layer(middleware::from_fn(
            move |req: axum::extract::Request, next: Next| {
                let limit = slots.clone();
                async move {
                    let Ok(_permit) = limit.try_acquire() else {
                        return StatusCode::TOO_MANY_REQUESTS.into_response();
                    };
                    tokio::time::timeout(Duration::from_secs(1), next.run(req))
                        .await
                        .unwrap_or_else(|_| StatusCode::REQUEST_TIMEOUT.into_response())
                }
            },
        ))
        .with_state(state);
    let port: u16 = env::var("MERCHANT_PORT")?.parse()?;
    axum::serve(
        tokio::net::TcpListener::bind((protocol::network().0, port)).await?,
        app,
    )
    .await?;
    Ok(())
}

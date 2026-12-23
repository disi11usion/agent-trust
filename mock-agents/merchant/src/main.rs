mod admission;
mod catalog;
mod executor;
mod journal;
mod registered;
mod settlement;
use admission::Admission;
use axum::{
    Json, Router,
    body::Bytes,
    extract::{DefaultBodyLimit, Path, State},
    http::{HeaderMap, StatusCode},
    middleware,
    routing::{get, post},
};
use ed25519_dalek::{
    SigningKey, VerifyingKey,
    pkcs8::{DecodePrivateKey, DecodePublicKey},
};
use executor::Executor;
use journal::Journal;
use protocol::{CALLS, Envelope, Quote, TICKET, Ticket, digest};
use std::{
    env, fs,
    sync::Arc,
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use tokio::sync::Mutex;
use uuid::Uuid;

struct Merchant {
    signer: SigningKey,
    platform: VerifyingKey,
    journal: Arc<Mutex<Journal>>,
    reader: String,
    admission: Admission,
    engine: Option<Arc<settlement::Engine>>,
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
    let (permit, mut log) = service
        .admission
        .worker(&service.journal, t.expires_at)
        .await?;
    tokio::task::spawn_blocking(move || {
        let _permit = permit;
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
    let (permit, log) = service.admission.worker(&service.journal, u64::MAX).await?;
    let rows = log
        .calls(task)
        .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?;
    drop(log);
    let executions = match &service.engine {
        Some(engine) => Some(engine.manifest(task).await?),
        None => None,
    };
    tokio::task::spawn_blocking(move || {
        let _permit = permit;
        let mut payload = serde_json::json!({"version":1,"taskId":task,"nonce":nonce,"calls":rows});
        if let Some(executions) = executions {
            payload["executions"] = executions.into();
        }
        Ok(Json(Envelope::sign(
            CALLS,
            &serde_json::to_vec(&payload).expect("manifest"),
            &service.signer,
        )))
    })
    .await
    .map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?
}

async fn health(State(service): State<Arc<Merchant>>) -> Result<&'static str, StatusCode> {
    if let Some(engine) = &service.engine
        && !engine.healthy().await
    {
        return Err(StatusCode::SERVICE_UNAVAILABLE);
    }
    service
        .journal
        .lock()
        .await
        .healthy()
        .then_some("ok")
        .ok_or(StatusCode::SERVICE_UNAVAILABLE)
}

// Exit on a latched failure even if the runtime only marks unhealthy containers.
async fn maintain(service: Arc<Merchant>) -> std::io::Result<()> {
    loop {
        tokio::time::sleep(Duration::from_secs(60)).await;
        let mut log = service.journal.clone().lock_owned().await;
        tokio::task::spawn_blocking(move || log.compact(now())).await??;
    }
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
    let journal_path = env::var("MERCHANT_JOURNAL")?;
    let role = Executor::configured()?;
    let engine = settlement::Engine::configured(&signer, platform, &journal_path, role)?;
    let journal = Journal::open(std::path::Path::new(&journal_path), &signer)?;
    let state = Arc::new(Merchant {
        engine: engine.clone(),
        signer,
        platform,
        admission: Admission::new(),
        journal: Arc::new(Mutex::new(journal)),
        reader: format!("Bearer {token}"),
    });
    let admission = state.admission.clone();
    let mut app = Router::new().route("/v1/calls/{task}", get(calls));
    if role == Executor::Merchant {
        app = app.route("/v1/quotes", post(quotes));
        if protocol::network().0 == "127.0.0.1" {
            app = app.route("/v1/catalog", post(registered::catalog));
        }
    }
    let app = app
        .layer(DefaultBodyLimit::max(16384))
        .layer(middleware::from_fn(move |req, next| {
            admission.clone().serve(req, next)
        }))
        .route("/healthz", get(health))
        .with_state(state.clone());
    let app = if let Some(engine) = engine {
        let admission = protocol::transport::Admission::new(32);
        app.merge(
            Router::new()
                .route("/v1/execute", post(settlement::execute))
                .layer(DefaultBodyLimit::max(16384))
                .layer(middleware::from_fn(move |req, next| {
                    admission.clone().serve(req, next)
                }))
                .with_state(engine),
        )
    } else {
        app
    };
    let port: u16 = env::var("MERCHANT_PORT")?.parse()?;
    let listener = tokio::net::TcpListener::bind((protocol::network().0, port)).await?;
    tokio::select! {
        result = axum::serve(listener, app) => result?,
        result = maintain(state) => result?,
    }
    Ok(())
}

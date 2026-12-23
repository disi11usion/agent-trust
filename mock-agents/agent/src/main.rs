mod cache;
mod catalog;
use cache::Results;
mod proposal;
mod registered;
mod roles;
mod schedule;
use axum::{
    Router,
    body::Bytes,
    extract::{DefaultBodyLimit, Path, State},
    http::{StatusCode, header},
    middleware::{self, Next},
    response::IntoResponse,
    routing::{get, post},
};
use ed25519_dalek::{
    SigningKey, VerifyingKey,
    pkcs8::{DecodePrivateKey, DecodePublicKey},
};
use protocol::{Envelope, RESULT, TICKET, Ticket, digest};
use std::{
    env, fs,
    sync::{Arc, Mutex},
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use tokio::sync::Semaphore;
use uuid::Uuid;

struct Service {
    role: String,
    platform: VerifyingKey,
    merchant_port: u16,
    signer: SigningKey,
    results: Mutex<Results>,
}

#[cfg(test)]
mod tests;

fn now() -> u64 {
    #[cfg(test)]
    if let Some(at) = tests::CLOCK.get() {
        return at;
    }
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .expect("system time")
        .as_millis() as u64
}

type Reply = Result<([(header::HeaderName, &'static str); 1], Bytes), StatusCode>;
fn reply(bytes: Bytes) -> Reply {
    Ok(([(header::CONTENT_TYPE, "application/json")], bytes))
}

impl Service {
    // Recheck after any network wait, then sign and store only the winning result.
    fn complete(
        &self,
        attempt: Uuid,
        hash: &str,
        expires: u64,
        build: impl FnOnce() -> Option<serde_json::Value>,
    ) -> Reply {
        let mut cache = self
            .results
            .lock()
            .map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
        if let Some(bytes) = cache.cached(attempt, hash)? {
            return reply(bytes);
        }
        let mut result = build().ok_or(StatusCode::FORBIDDEN)?;
        let completed = now();
        if completed >= expires {
            return Err(StatusCode::FORBIDDEN);
        }
        result["completedAt"] = completed.into();
        let signed = Envelope::sign(
            RESULT,
            &serde_json::to_vec(&result).expect("result"),
            &self.signer,
        );
        let bytes = Bytes::from(serde_json::to_vec(&signed).expect("envelope"));
        cache.insert(attempt, hash, bytes.clone(), expires);
        reply(bytes)
    }
}

async fn dispatch(State(service): State<Arc<Service>>, body: Bytes) -> Reply {
    let envelope: Envelope = serde_json::from_slice(&body).map_err(|_| StatusCode::BAD_REQUEST)?;
    let payload = envelope
        .open(TICKET, &service.platform)
        .ok_or(StatusCode::UNAUTHORIZED)?;
    if !service.role.starts_with("SearchAgent-") {
        return roles::dispatch(&service, &payload);
    }
    let ticket: Ticket = serde_json::from_slice(&payload).map_err(|_| StatusCode::BAD_REQUEST)?;
    if !ticket.valid(&service.role, now()) {
        return Err(StatusCode::FORBIDDEN);
    }
    let hash = digest(&payload);
    {
        let mut cache = service
            .results
            .lock()
            .map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
        if let Some(bytes) = cache.cached(ticket.attempt_id, &hash)? {
            return reply(bytes);
        }
    }
    // No cache lock crosses an HTTP wait. A concurrent duplicate must reuse the winning result.
    let quote = catalog::fetch(service.merchant_port, body)
        .await
        .ok_or(StatusCode::BAD_GATEWAY)?;
    service.complete(ticket.attempt_id, &hash, ticket.expires_at, || {
        Some(
            serde_json::json!({"version":2,"ticketDigest":hash,"attemptId":ticket.attempt_id,
          "agentId":ticket.agent_id,"status":quote.status,"content":quote.content,
          "merchantReceipt":quote.merchant_receipt}),
        )
    })
}

async fn lookup(State(service): State<Arc<Service>>, Path(attempt): Path<Uuid>) -> Reply {
    let mut cache = service
        .results
        .lock()
        .map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
    reply(cache.lookup(attempt).ok_or(StatusCode::NOT_FOUND)?)
}

#[tokio::main(flavor = "current_thread")]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let role = env::var("AGENT_ID")?;
    if !matches!(
        role.as_str(),
        "SearchAgent-A"
            | "SearchAgent-B"
            | "SearchAgent-C"
            | "ComparisonAgent"
            | "PlannerAgent"
            | "OrderAgent"
            | "PaymentAgent"
            | "SchedulerAgent"
            | "BookingAgent"
            | "CalendarAgent"
    ) {
        return Err("invalid role".into());
    }
    let service = Service {
        merchant_port: if role.starts_with("SearchAgent-") {
            env::var("MERCHANT_PORT")?.parse()?
        } else {
            0
        },
        role,
        platform: VerifyingKey::from_public_key_der(&fs::read(env::var("PLATFORM_PUBLIC")?)?)?,
        signer: SigningKey::from_pkcs8_der(&fs::read(env::var("AGENT_PRIVATE")?)?)?,
        results: Mutex::default(),
    };
    if service.platform == service.signer.verifying_key() {
        return Err("shared key".into());
    }
    let service = Arc::new(service);
    let slots = Arc::new(Semaphore::new(32));
    let app = Router::new()
        .route("/healthz", get(|| async { "ok" }))
        .route("/v1/dispatch", post(dispatch))
        .route("/v1/attempts/{attempt}", get(lookup))
        .layer(DefaultBodyLimit::max(16384))
        .layer(middleware::from_fn(
            move |req: axum::extract::Request, next: Next| {
                let limit = slots.clone();
                async move {
                    let Ok(_permit) = limit.try_acquire() else {
                        return StatusCode::TOO_MANY_REQUESTS.into_response();
                    };
                    tokio::time::timeout(Duration::from_secs(2), next.run(req))
                        .await
                        .unwrap_or_else(|_| StatusCode::REQUEST_TIMEOUT.into_response())
                }
            },
        ))
        .with_state(service.clone());
    let app = match env::var("EVIDENCE_PORT") {
        Ok(port) if protocol::network().0 == "127.0.0.1" => {
            app.merge(registered::routes(service, port.parse()?))
        }
        Err(env::VarError::NotPresent) => app,
        _ => return Err("invalid evidence endpoint".into()),
    };
    let port: u16 = env::var("AGENT_PORT")?.parse()?;
    axum::serve(
        tokio::net::TcpListener::bind((protocol::network().0, port)).await?,
        app,
    )
    .await?;
    Ok(())
}

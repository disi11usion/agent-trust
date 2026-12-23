mod cache;
mod proposal;
mod registered;
mod schedule;
use axum::{
    body::Bytes,
    extract::State,
    http::{StatusCode, header},
    routing::get,
};
use cache::Results;
use ed25519_dalek::{
    SigningKey, VerifyingKey,
    pkcs8::{DecodePrivateKey, DecodePublicKey},
};
use std::{
    env, fs,
    sync::Arc,
    time::{SystemTime, UNIX_EPOCH},
};
use uuid::Uuid;

struct Service {
    role: String,
    platform: VerifyingKey,
    merchant_port: u16,
    signer: SigningKey,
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

#[tokio::main(flavor = "current_thread")]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let role = env::var("AGENT_ID")?;
    let port: u16 = env::var("AGENT_PORT")?.parse()?;
    if !protocol::transport::AGENTS
        .iter()
        .any(|&(name, expected, ..)| name == role && (!protocol::compose() || port == expected))
    {
        return Err("invalid role or port".into());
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
    };
    if service.platform == service.signer.verifying_key() {
        return Err("shared key".into());
    }
    protocol::manifest::announce(&service.role, &service.signer)?;
    let evidence = env::var("EVIDENCE_PORT")?.parse()?;
    if protocol::compose()
        && (evidence != 19100
            || (service.role.starts_with("SearchAgent-") && service.merchant_port != 19084))
    {
        return Err("invalid container endpoint".into());
    }
    let app =
        registered::routes(Arc::new(service), evidence).route("/healthz", get(|| async { "ok" }));
    axum::serve(
        tokio::net::TcpListener::bind((protocol::bind_host(), port)).await?,
        app,
    )
    .await?;
    Ok(())
}

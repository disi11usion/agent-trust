use super::{Merchant, StatusCode, catalog::Query, journal, now};
use axum::{Json, body::Bytes, extract::State};
use protocol::{Quote, external::Call};
use std::sync::Arc;

pub async fn catalog(
    State(service): State<Arc<Merchant>>,
    body: Bytes,
) -> Result<Json<Quote>, StatusCode> {
    let call: Call = serde_json::from_slice(&body).map_err(|_| StatusCode::BAD_REQUEST)?;
    let (ticket, hash) = call
        .open(&service.platform)
        .ok_or(StatusCode::UNAUTHORIZED)?;
    if ticket.action != "SEARCH" || !ticket.valid(&ticket.callee, &call.parameters, now() as i64) {
        return Err(StatusCode::FORBIDDEN);
    }
    let (permit, mut log) = service
        .admission
        .worker(&service.journal, ticket.expires_at as u64)
        .await?;
    tokio::task::spawn_blocking(move || {
        let _permit = permit;
        let at = now();
        if !ticket.valid(&ticket.callee, &call.parameters, at as i64) {
            return Err(StatusCode::FORBIDDEN);
        }
        let query = Query::registered(&ticket, &call.parameters[0]);
        log.quote(query, &hash, at, &service.signer)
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

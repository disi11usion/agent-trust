use super::{Bytes, Reply, Results, Service, State, StatusCode, now, reply};
use axum::{Router, extract::DefaultBodyLimit, middleware, routing::post};
use protocol::{
    Quote, RESULT,
    external::{Call, Delivery, Fields, Ticket, encode, sign, verify_receipt},
    intake::ResultMessage,
    transport::{self, Admission},
};
use std::{
    sync::{Arc, Mutex},
    time::Duration,
};

// Let the merchant finish its one-second admission window. Leave time for result intake.
fn catalog_budget(expires_at: u64, at: u64) -> Duration {
    Duration::from_millis(expires_at.saturating_sub(at).min(1050))
}

#[test]
fn catalog_wait_respects_both_deadlines() {
    assert_eq!(catalog_budget(3000, 1000), Duration::from_millis(1050));
    assert_eq!(catalog_budget(1800, 1000), Duration::from_millis(800));
    assert_eq!(catalog_budget(999, 1000), Duration::ZERO);
}

pub struct Endpoint {
    pub(crate) service: Arc<Service>,
    pub(crate) evidence: u16,
    // Reuse the exact signed bytes when a delivery or platform receipt is lost.
    reports: Mutex<Results>,
}

impl Endpoint {
    pub fn new(service: Arc<Service>, evidence: u16) -> Self {
        Self {
            service,
            evidence,
            reports: Mutex::default(),
        }
    }

    fn cached(&self, t: &Ticket, hash: &str) -> Result<Option<Bytes>, StatusCode> {
        self.reports
            .lock()
            .map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?
            .cached(t.attempt_id, hash)
    }

    async fn prepare(
        &self,
        t: &Ticket,
        hash: &str,
        rows: &[Fields],
        body: Bytes,
    ) -> Result<Bytes, StatusCode> {
        if let Some(result) = self.cached(t, hash)? {
            return Ok(result);
        }
        if t.action == "COMPARE" {
            crate::intake::acknowledge(self, t, hash, rows).await;
        }
        let mut merchant_receipt = None;
        let mut content = if t.action == "SEARCH" {
            let response = transport::post(
                self.service.merchant_port,
                "/v1/catalog",
                body,
                catalog_budget(t.expires_at as u64, now()),
            )
            .await;
            if let Some((StatusCode::OK, bytes)) = response {
                let quote: Quote =
                    serde_json::from_slice(&bytes).map_err(|_| StatusCode::BAD_GATEWAY)?;
                let value = quote.content;
                if value.merchant_id != rows[0]["merchantId"] || value.product_id != "KB-1" {
                    return Err(StatusCode::BAD_GATEWAY);
                }
                // The platform validates the merchant signature and bindings before signing a receipt.
                merchant_receipt = Some(quote.merchant_receipt);
                if quote.status == "OK" {
                    let mut data = value.fields();
                    data.insert(
                        "amountMinor".into(),
                        (value.price_minor + value.shipping_minor - value.discount_minor)
                            .to_string(),
                    );
                    data.insert("payee".into(), rows[0]["payee"].clone());
                    data.insert("productId".into(), value.product_id);
                    data.insert("merchantId".into(), value.merchant_id);
                    data
                } else {
                    Fields::from([("error".into(), quote.status)])
                }
            } else {
                let status = response.map_or(0, |(code, _)| code.as_u16());
                eprintln!("Catalog response unavailable, HTTP status: {status}");
                Fields::from([("error".into(), "RESULT_UNKNOWN".into())])
            }
        } else {
            crate::proposal::execute(t, rows).ok_or(StatusCode::FORBIDDEN)?
        };
        let mut reports = self
            .reports
            .lock()
            .map_err(|_| StatusCode::INTERNAL_SERVER_ERROR)?;
        if let Some(result) = reports.cached(t.attempt_id, hash)? {
            return Ok(result);
        }
        let completed_at = now() as i64;
        if completed_at >= t.expires_at {
            return Err(StatusCode::FORBIDDEN);
        }
        let selected = content.remove("selectedId").and_then(|v| v.parse().ok());
        let message = ResultMessage {
            task_id: t.task_id,
            attempt_id: t.attempt_id,
            ticket_digest: hash.into(),
            used: protocol::binding::used(&t.scenario, &t.action, &t.upstream, rows),
            content,
            selected,
            witness: merchant_receipt.map(|w| encode(&serde_json::to_vec(&w).expect("receipt"))),
            completed_at,
        };
        let bytes = Bytes::from(sign(RESULT, &message, &self.service.signer));
        reports.insert(t.attempt_id, hash, bytes.clone(), t.expires_at as u64);
        Ok(bytes)
    }
}

pub async fn execute(State(endpoint): State<Arc<Endpoint>>, body: Bytes) -> Reply {
    let service = &endpoint.service;
    let call: Call = serde_json::from_slice(&body).map_err(|_| StatusCode::BAD_REQUEST)?;
    let (ticket, hash) = call
        .open(&service.platform)
        .ok_or(StatusCode::UNAUTHORIZED)?;
    if !ticket.valid(&service.role, &call.parameters, now() as i64) {
        return Err(StatusCode::FORBIDDEN);
    }
    let result = endpoint
        .prepare(&ticket, &hash, &call.parameters, body)
        .await?;
    let budget = (ticket.expires_at as u64).saturating_sub(now()).min(3500);
    let Some((StatusCode::OK, receipt)) = transport::post(
        endpoint.evidence,
        "/v1/evidence/results",
        result.clone(),
        Duration::from_millis(budget),
    )
    .await
    else {
        return Err(StatusCode::BAD_GATEWAY);
    };
    verify_receipt(&receipt, &service.platform, &ticket, &hash, &result)
        .ok_or(StatusCode::BAD_GATEWAY)?;
    reply(
        serde_json::to_vec(&Delivery {
            result: encode(&result),
            receipt: encode(&receipt),
        })
        .expect("delivery")
        .into(),
    )
}

pub fn routes(service: Arc<Service>, port: u16) -> Router {
    let queue = Admission::new(32);
    let mut router = Router::new().route("/v1/calls", post(execute));
    if protocol::delegation::CARRIERS.contains(&service.role.as_str()) {
        router = router.route("/v1/orders", post(crate::carrier::carry));
    }
    router
        .layer(DefaultBodyLimit::max(16384))
        .layer(middleware::from_fn(move |req, next| {
            queue.clone().serve(req, next)
        }))
        .with_state(Arc::new(Endpoint::new(service, port)))
}

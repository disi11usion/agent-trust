//! Bounded HTTP to loopback or fixed container peers. No redirects, cookies or retries.
use axum::{
    body::Bytes,
    extract::Request,
    http::StatusCode,
    middleware::Next,
    response::{IntoResponse, Response},
};
use http_body_util::{BodyExt, Full, Limited};
use hyper::client::conn::http1;
use hyper_util::rt::TokioIo;
use std::{sync::Arc, time::Duration};
use tokio::{net::TcpStream, sync::Semaphore, time::timeout};

// Role, fixed port, DNS name, loopback offset. Local test stacks allocate their own base.
pub const AGENTS: &[(&str, u16, &str, u16)] = &[
    ("SearchAgent-A", 19081, "searchagent-a", 0),
    ("SearchAgent-B", 19082, "searchagent-b", 1),
    ("SearchAgent-C", 19083, "searchagent-c", 2),
    ("ComparisonAgent", 19086, "comparisonagent", 5),
    ("PlannerAgent", 19087, "planneragent", 6),
    ("OrderAgent", 19088, "orderagent", 7),
    ("PaymentAgent", 19089, "paymentagent", 12),
    ("SchedulerAgent", 19090, "scheduleragent", 14),
    ("BookingAgent", 19091, "bookingagent", 15),
    ("CalendarAgent", 19092, "calendaragent", 13),
];

fn compose_host(port: u16, path: &str) -> Option<&'static str> {
    match (port, path) {
        (
            19100,
            "/v1/evidence/declarations"
            | "/v1/evidence/manifests"
            | "/v1/evidence/delegations"
            | "/v1/evidence/inputs"
            | "/v1/evidence/calls"
            | "/v1/evidence/results"
            | "/v1/evidence/acks"
            | "/v1/evidence/runs/end"
            | "/v1/evidence/conclusions"
            | "/v1/evidence/executions",
        ) => Some("api"),
        (19084, "/v1/catalog" | "/v1/execute") => Some("merchant"),
        (19097, "/v1/execute") => Some("calendar"),
        (19081 | 19082, "/v1/orders") => AGENTS.iter().find(|a| a.1 == port).map(|a| a.2),
        (_, "/v1/calls") => AGENTS.iter().find(|a| a.1 == port).map(|a| a.2),
        _ => None,
    }
}

pub async fn post(
    port: u16,
    path: &str,
    body: Bytes,
    budget: Duration,
) -> Option<(StatusCode, Bytes)> {
    timeout(budget, async {
        let host = if crate::compose() {
            compose_host(port, path)?
        } else {
            "127.0.0.1"
        };
        let socket = TcpStream::connect((host, port)).await.ok()?;
        let (mut sender, connection) = http1::handshake(TokioIo::new(socket)).await.ok()?;
        let mut driver = tokio::task::JoinSet::new();
        driver.spawn(connection);
        let request = hyper::Request::post(path)
            .header("host", format!("{host}:{port}"))
            .header("content-type", "application/json")
            .header("connection", "close")
            .body(Full::new(body))
            .ok()?;
        let response = sender.send_request(request).await.ok()?;
        let status = response.status();
        let bytes = Limited::new(response.into_body(), 16384)
            .collect()
            .await
            .ok()?
            .to_bytes();
        Some((status, bytes))
    })
    .await
    .ok()
    .flatten()
}

#[derive(Clone)]
pub struct Admission {
    requests: Arc<Semaphore>,
    active: Arc<Semaphore>,
}

impl Admission {
    pub fn new(active: usize) -> Self {
        Self {
            requests: Arc::new(Semaphore::new(active * 3)),
            active: Arc::new(Semaphore::new(active)),
        }
    }

    pub async fn serve(self, req: Request, next: Next) -> Response {
        let Ok(_request) = self.requests.try_acquire() else {
            return StatusCode::TOO_MANY_REQUESTS.into_response();
        };
        timeout(Duration::from_secs(5), async {
            let Ok(Ok(_permit)) = timeout(Duration::from_millis(1500), self.active.acquire()).await
            else {
                return StatusCode::TOO_MANY_REQUESTS.into_response();
            };
            next.run(req).await
        })
        .await
        .unwrap_or_else(|_| StatusCode::REQUEST_TIMEOUT.into_response())
    }
}

#[test]
fn compose_routes_require_matching_path_and_port() {
    for (port, path, host) in [
        (19100, "/v1/evidence/calls", "api"),
        (19100, "/v1/evidence/delegations", "api"),
        (19100, "/v1/evidence/inputs", "api"),
        (19081, "/v1/orders", "searchagent-a"),
        (19082, "/v1/orders", "searchagent-b"),
        (19084, "/v1/catalog", "merchant"),
        (19084, "/v1/execute", "merchant"),
        (19097, "/v1/execute", "calendar"),
        (19081, "/v1/calls", "searchagent-a"),
        (19089, "/v1/calls", "paymentagent"),
        (19092, "/v1/calls", "calendaragent"),
    ] {
        assert_eq!(compose_host(port, path), Some(host));
    }
    for &(role, port, _, _) in AGENTS {
        if !crate::delegation::CARRIERS.contains(&role) {
            assert_eq!(compose_host(port, "/v1/orders"), None);
        }
    }
    for (port, path) in [
        (19100, "/v1/orders"),
        (19100, "/v1/evidence/observations"),
        (19081, "/v1/orders/"),
        (19081, "/v1/evidence/delegations"),
        (19082, "/v1/evidence/inputs"),
        (19100, "/v1/evidence/../admin"),
        (19084, "/v1/calls"),
        (19097, "/v1/catalog"),
        (19085, "/v1/calls"),
        (19092, "/v1/execute"),
    ] {
        assert_eq!(compose_host(port, path), None);
    }
}

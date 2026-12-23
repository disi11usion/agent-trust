//! Bounded, loopback-only HTTP for independent procurement. No redirects, cookies or retries.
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

pub async fn post(
    port: u16,
    path: &str,
    body: Bytes,
    budget: Duration,
) -> Option<(StatusCode, Bytes)> {
    timeout(budget, async {
        let socket = TcpStream::connect((std::net::Ipv4Addr::LOCALHOST, port))
            .await
            .ok()?;
        let (mut sender, connection) = http1::handshake(TokioIo::new(socket)).await.ok()?;
        let mut driver = tokio::task::JoinSet::new();
        driver.spawn(connection);
        let request = hyper::Request::post(path)
            .header("host", format!("127.0.0.1:{port}"))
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

use axum::body::Bytes;
use http_body_util::{BodyExt, Full, Limited};
use hyper::{Request, client::conn::http1};
use hyper_util::rt::TokioIo;
use protocol::Quote;
use std::time::Duration;
use tokio::net::TcpStream;

// Forward the original signed ticket, never caller-provided URLs or unsigned parameters.
pub async fn fetch(port: u16, ticket: Bytes) -> Option<Quote> {
    tokio::time::timeout(Duration::from_millis(800), async {
        let host = protocol::network().1;
        let socket = TcpStream::connect((host, port)).await.ok()?;
        let (mut sender, connection) = http1::handshake(TokioIo::new(socket)).await.ok()?;
        // Drop the connection task on every return path, including the outer timeout.
        let mut driver = tokio::task::JoinSet::new();
        driver.spawn(connection);
        let request = Request::post("/v1/quotes")
            .header("host", format!("{host}:{port}"))
            .header("content-type", "application/json")
            .header("connection", "close")
            .body(Full::new(ticket))
            .ok()?;
        let response = sender.send_request(request).await.ok()?;
        if response.status() != 200 {
            return None;
        }
        let bytes = Limited::new(response.into_body(), 8192)
            .collect()
            .await
            .ok()?
            .to_bytes();
        serde_json::from_slice(&bytes).ok()
    })
    .await
    .ok()
    .flatten()
}

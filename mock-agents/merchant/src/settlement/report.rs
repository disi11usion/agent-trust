use super::*;
use protocol::transport::post;
use std::time::Duration;

enum Response {
    Received(String),
    Retry,
    Rejected,
}

fn delay(attempt: u32) -> Duration {
    let base = (200u64 << attempt.min(7)).min(20_000);
    let jitter = random_id().map_or(base / 4, |id| id.as_u128() as u64 % (base / 2));
    Duration::from_millis(base + jitter)
}

impl Engine {
    async fn report(&self, e: &Execution, raw: &[u8], live: bool) -> Response {
        let _permit = self.reports.acquire().await.expect("report queue");
        let Some((status, bytes)) = post(
            self.port,
            "/v1/evidence/executions",
            Bytes::copy_from_slice(raw),
            Duration::from_secs(1),
        )
        .await
        else {
            return Response::Retry;
        };
        if status.is_client_error() && !matches!(status.as_u16(), 408 | 425 | 429) {
            eprintln!(
                "ERROR permanent execution rejection {} ({status})",
                e.request_id
            );
            return Response::Rejected;
        }
        if status != StatusCode::OK {
            return Response::Retry;
        }
        #[cfg(feature = "fault-injection")]
        if live {
            pause("before-ack")
        }
        #[cfg(not(feature = "fault-injection"))]
        let _ = live;
        let ack: Option<Acknowledgement> = open(&bytes, "execution-ack", &self.platform);
        if ack.is_some_and(|a| {
            a.task_id == e.task_id
                && a.request_id == e.request_id
                && a.execution_id == e.execution_id
                && !a.event_id.is_nil()
                && a.receipt_digest == digest(raw)
        }) {
            Response::Received(encode(&bytes))
        } else {
            eprintln!("WARN invalid execution acknowledgement {}", e.request_id);
            Response::Retry
        }
    }

    pub(super) async fn deliver(self: &Arc<Self>, e: Execution, row: Row) -> Settlement {
        #[cfg(feature = "fault-injection")]
        pause("before-report");
        let raw = decode(&row.execution).expect("signed execution");
        match self.report(&e, &raw, true).await {
            Response::Received(receipt) => {
                return self.ledger.lock().await.acknowledge(e.request_id, receipt);
            }
            Response::Retry => self.retry(e, raw, 1),
            Response::Rejected => (),
        }
        row.response(None)
    }

    // Startup replays exact original envelopes. Receipts are an in-memory cache;
    // even a crash after remote commit only causes an idempotent resubmission.
    pub(super) fn retry(self: &Arc<Self>, e: Execution, raw: Vec<u8>, mut attempt: u32) {
        let engine = self.clone();
        tokio::spawn(async move {
            loop {
                if attempt > 0 {
                    tokio::time::sleep(delay(attempt - 1)).await;
                }
                match engine.report(&e, &raw, false).await {
                    Response::Rejected => break,
                    Response::Retry => attempt = attempt.saturating_add(1),
                    Response::Received(receipt) => {
                        engine
                            .ledger
                            .lock()
                            .await
                            .acknowledge(e.request_id, receipt);
                        break;
                    }
                }
            }
        });
    }
}

use crate::now;
use axum::{
    extract::Request,
    http::StatusCode,
    middleware::Next,
    response::{IntoResponse, Response},
};
use std::{sync::Arc, time::Duration};
use tokio::{
    sync::{Mutex, OwnedMutexGuard, OwnedSemaphorePermit, Semaphore},
    time::timeout,
};

const ACTIVE: usize = 32;
const WAITING: usize = 64;

#[derive(Clone)]
pub struct Admission {
    requests: Arc<Semaphore>,
    workers: Arc<Semaphore>,
}

impl Admission {
    pub fn new() -> Self {
        Self {
            requests: Arc::new(Semaphore::new(ACTIVE + WAITING)),
            workers: Arc::new(Semaphore::new(ACTIVE)),
        }
    }

    // Bound even slow request bodies. Health checks bypass the business queue.
    pub async fn serve(self, req: Request, next: Next) -> Response {
        let Ok(_request) = self.requests.try_acquire() else {
            return StatusCode::TOO_MANY_REQUESTS.into_response();
        };
        timeout(Duration::from_secs(1), next.run(req))
            .await
            .unwrap_or_else(|_| StatusCode::REQUEST_TIMEOUT.into_response())
    }

    // Hold this permit inside the blocking job, even if the HTTP client disconnects.
    pub async fn worker<T>(
        &self,
        journal: &Arc<Mutex<T>>,
        expires: u64,
    ) -> Result<(OwnedSemaphorePermit, OwnedMutexGuard<T>), StatusCode> {
        let budget = expires.saturating_sub(now()).min(700);
        if budget == 0 {
            return Err(StatusCode::REQUEST_TIMEOUT);
        }
        // A single deadline covers both FIFO waits. Cancellation removes the
        // waiter before it can schedule a blocking write.
        timeout(Duration::from_millis(budget), async {
            let permit = self
                .workers
                .clone()
                .acquire_owned()
                .await
                .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?;
            let guard = journal.clone().lock_owned().await;
            Ok((permit, guard))
        })
        .await
        .map_err(|_| StatusCode::REQUEST_TIMEOUT)?
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn full_workers_wait_only_within_the_ticket_window() {
        let queue = Admission::new();
        let journal = Arc::new(Mutex::new(()));
        let held = queue.workers.try_acquire_many(32).unwrap();
        let pending = queue.worker(&journal, now() + 500);
        tokio::pin!(pending);
        assert!(
            timeout(Duration::from_millis(10), &mut pending)
                .await
                .is_err()
        );
        assert_eq!(
            queue.worker(&journal, now() + 10).await.unwrap_err(),
            StatusCode::REQUEST_TIMEOUT
        );
        drop(held);
        let (_, guard) = pending.await.unwrap();
        assert_eq!(
            queue.worker(&journal, now() + 10).await.unwrap_err(),
            StatusCode::REQUEST_TIMEOUT
        );
        drop(guard);
        assert_eq!(
            queue.worker(&journal, now() - 1).await.unwrap_err(),
            StatusCode::REQUEST_TIMEOUT
        );
    }
}

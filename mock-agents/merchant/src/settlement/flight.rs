use super::*;

// An application has one in-flight decision, even across renewed permits.
// Keep the full binding to reject parameter conflicts before a second query.
pub(super) struct Flight {
    request: Arc<Request>,
    result: watch::Receiver<Option<Outcome>>,
}

impl Flight {
    fn matches(&self, r: &Request) -> bool {
        let first = &self.request.ticket;
        let t = &r.ticket;
        first.task_id == t.task_id
            && first.authorization_id == t.authorization_id
            && first.authorization_version == t.authorization_version
            && first.action == t.action
            && first.scenario == t.scenario
            && first.in_scope == t.in_scope
            && self.request.parameters == r.parameters
    }
}

impl Engine {
    // The task outlives any one HTTP client, including disconnects during fsync.
    pub(super) async fn join(self: Arc<Self>, request: Request) -> Outcome {
        let id = request.id();
        let mut flights = self.flights.lock().await;
        let mut rx = if let Some(existing) = flights.get(&id) {
            if !existing.matches(&request) {
                return Err(StatusCode::CONFLICT);
            }
            existing.result.clone()
        } else {
            if flights.len() >= 96 {
                return Err(StatusCode::TOO_MANY_REQUESTS);
            }
            let request = Arc::new(request);
            let (tx, rx) = watch::channel(None);
            flights.insert(
                id,
                Flight {
                    request: request.clone(),
                    result: rx.clone(),
                },
            );
            let engine = self.clone();
            tokio::spawn(async move {
                let result = engine.settle(request).await;
                let mut flights = engine.flights.lock().await;
                tx.send_replace(Some(result));
                flights.remove(&id);
            });
            rx
        };
        drop(flights);
        rx.changed()
            .await
            .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?;
        rx.borrow().clone().ok_or(StatusCode::SERVICE_UNAVAILABLE)?
    }
}

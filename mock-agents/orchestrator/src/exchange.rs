use crate::{Bytes, Duration, Outcome, Run, StatusCode, Uuid, fresh_id, now, retryable, verify};
use protocol::{
    digest,
    external::{Call, Fields, Ticket, encode, open, sign},
    intake::RunEnd,
    transport::post,
};
use serde_json::json;

pub struct Output {
    pub event: Uuid,
    pub content: Fields,
}

// Recover a missing delivery under the same ticket, before considering a new search attempt.
// A received reply (including an explicit refusal) is never replaced by a second one.
async fn deliver(port: u16, body: Bytes, expires_at: i64) -> Option<(StatusCode, Bytes)> {
    let remaining = || (expires_at - now()).max(0) as u64;
    let first = (remaining() * 3 / 5).min(2000);
    if first == 0 {
        return None;
    }
    let response = post(
        port,
        "/v1/calls",
        body.clone(),
        Duration::from_millis(first),
    )
    .await;
    let second = remaining().min(3000);
    if response.is_some() || second == 0 {
        return response;
    }
    post(port, "/v1/calls", body, Duration::from_millis(second)).await
}

impl Run {
    pub(crate) async fn submit(
        &self,
        path: &str,
        kind: &str,
        value: &impl serde::Serialize,
    ) -> Outcome<Bytes> {
        let bytes = sign(kind, value, &self.service.signer);
        match post(
            self.service.evidence,
            path,
            bytes.into(),
            Duration::from_secs(4),
        )
        .await
        {
            Some((StatusCode::OK, bytes)) => Ok(bytes),
            Some((StatusCode::GONE, bytes))
                if serde_json::from_slice::<serde_json::Value>(&bytes)
                    .is_ok_and(|v| v["reason"] == "REVOKED") =>
            {
                Err("REVOKED")
            }
            Some(_) => Err("EVIDENCE_REJECTED"),
            None => Err("EVIDENCE_UNAVAILABLE"),
        }
    }

    pub async fn run(&self) {
        let result = if self.mandate.meeting() {
            self.schedule().await
        } else if self.mandate.purpose == "RECONFIRM" {
            self.pay().await
        } else {
            self.purchase().await
        };
        if result == Err("REVOKED") {
            return;
        }
        let message = RunEnd {
            mandate_id: self.mandate.mandate_id,
            task_id: self.mandate.task_id,
            authorization_id: self.mandate.authorization_id,
            status: if result.is_ok() {
                "COMPLETED"
            } else {
                "FAILED"
            }
            .into(),
            reason: result.err().unwrap_or("").into(),
        };
        if let Err(reason) = self
            .submit("/v1/evidence/runs/end", "run-end", &message)
            .await
        {
            eprintln!("Run end rejected: {reason}");
        }
    }

    pub async fn register(
        &self,
        role: &str,
        action: &str,
        upstream: &[Uuid],
        parameters: &[Fields],
        retry_of: Option<Uuid>,
    ) -> Outcome<(Ticket, Bytes)> {
        let service = &self.service;
        let mandate = &self.mandate;
        if now() >= mandate.expires_at {
            return Err("EXPIRED");
        }
        let attempt = fresh_id().map_err(|_| "ATTEMPT_ID")?;
        let binding = protocol::binding::request(action, upstream, parameters);
        let intent = json!({"taskId":mandate.task_id,"attemptId":attempt,"callee":role,"action":action,
                "inputs":binding["inputs"],"parameters":binding["parameters"],"retryOf":retry_of,"mandate":self.original});
        let raw = self
            .submit("/v1/evidence/calls", "call-intent", &intent)
            .await?;
        let ticket: Ticket =
            open(&raw, "call-ticket", &service.platform).ok_or("INVALID_TICKET")?;
        if !ticket.valid(role, parameters, now())
            || ticket.mandate_id != mandate.mandate_id
            || ticket.action != action
            || ticket.task_id != mandate.task_id
            || ticket.attempt_id != attempt
            || ticket.authorization_id != mandate.authorization_id
            || ticket.authorization_version != mandate.authorization_version
            || ticket.scenario != mandate.scenario
            || ticket.expires_at > mandate.expires_at
            || ticket.upstream != upstream
            || ticket.retry_of != retry_of
        {
            return Err("INVALID_TICKET");
        }
        Ok((ticket, raw))
    }

    pub async fn invoke(
        &self,
        role: &str,
        action: &str,
        upstream: Vec<Uuid>,
        parameters: Vec<Fields>,
    ) -> Outcome<Output> {
        let service = &self.service;
        let signer = if action == "LOOKUP" {
            "CalendarAgent"
        } else {
            role
        };
        let peer = service.peers.get(signer).ok_or("UNKNOWN_AGENT")?;
        let mut retry_of = None;
        loop {
            let (ticket, raw) = self
                .register(role, action, &upstream, &parameters, retry_of)
                .await?;
            let call = Call {
                ticket: encode(&raw),
                parameters: parameters.clone(),
            };
            let body = Bytes::from(serde_json::to_vec(&call).expect("call"));
            let reply = deliver(peer.port, body, ticket.expires_at).await;
            let Some((StatusCode::OK, bytes)) = reply else {
                // Silence proves neither a result nor a failure. Wait for the original registration to expire.
                if action != "SEARCH" || retry_of.is_some() {
                    return Err("RESULT_UNKNOWN");
                }
                while now() < ticket.expires_at {
                    let wait = (ticket.expires_at - now()).max(1) as u64;
                    tokio::time::sleep(Duration::from_millis(wait)).await;
                }
                retry_of = Some(ticket.event_id);
                continue;
            };
            let (output, ack) =
                verify::delivery(service, peer, &ticket, &digest(&raw), &parameters, &bytes)
                    .ok_or("INVALID_DELIVERY")?;
            // This fixture keeps the signed quote but never confirms receiving it.
            let withheld = action == "SEARCH"
                && role
                    .strip_prefix("SearchAgent-")
                    .is_some_and(|shop| self.withhold_quote(shop));
            if !withheld {
                self.submit("/v1/evidence/acks", "call-ack", &ack).await?;
            }
            if action == "SEARCH"
                && output
                    .content
                    .get("error")
                    .is_some_and(|error| retryable(error, retry_of.is_some()))
            {
                retry_of = Some(output.event);
                continue;
            }
            return Ok(output);
        }
    }
}

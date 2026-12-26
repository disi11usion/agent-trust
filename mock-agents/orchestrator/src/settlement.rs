use crate::{Bytes, Duration, Outcome, Run, StatusCode, Uuid, now};
use protocol::{
    external::{Call, Fields, encode},
    settlement::{Acknowledgement, Settlement},
    transport::post,
};

pub(crate) mod proofs;

#[derive(Debug, PartialEq)]
pub(crate) enum ResultState {
    Denied(String),
    Pending(String),
    Executed(Acknowledgement),
}

impl ResultState {
    fn receipt_digest(&self) -> Option<&str> {
        match self {
            Self::Denied(_) => None,
            Self::Pending(hash) => Some(hash),
            Self::Executed(ack) => Some(&ack.receipt_digest),
        }
    }
}

pub fn valid_payment(row: &Fields) -> bool {
    row.len() == 7
        && row
            .get("orderId")
            .and_then(|v| Uuid::parse_str(v).ok())
            .is_some_and(|v| !v.is_nil())
        && row.get("productId").is_some_and(|v| v == "KB-1")
        && row.get("quantity").is_some_and(|v| v == "1")
        && row.get("currency").is_some_and(|v| v == "CNY")
        && row
            .get("merchantId")
            .is_some_and(|v| matches!(v.as_str(), "A" | "B" | "C"))
        && row.get("payee") == row.get("merchantId")
        && row
            .get("amountMinor")
            .is_some_and(|v| v.parse::<i64>().is_ok_and(|n| n > 0 && n.to_string() == *v))
}

impl Run {
    pub async fn pay(&self) -> Outcome<()> {
        let target = Uuid::parse_str(&self.mandate.target).map_err(|_| "INVALID_PAYMENT")?;
        if !self.mandate.parameters.contains_key("orderId") {
            if self.mandate.scenario == "REPRICE_ON_APPROVAL" {
                return self.purchase().await;
            }
            let mut row = self.mandate.parameters.clone();
            if let Some(proof) = self.settle("EXEC_ORDER", target, &row).await? {
                row.insert("orderId".into(), proof.execution_id.to_string());
                self.propose_payment(proof.event_id, row).await?;
            }
            return Ok(());
        }
        self.settle("EXEC_PAY", target, &self.mandate.parameters)
            .await?;
        Ok(())
    }

    pub async fn settle(
        &self,
        action: &str,
        request: Uuid,
        row: &Fields,
    ) -> Outcome<Option<Acknowledgement>> {
        let executor = if action == "EXEC_BOOK" {
            "Calendar"
        } else {
            "Merchant"
        };
        let (ticket, raw) = self
            .register(
                executor,
                action,
                &[request],
                std::slice::from_ref(row),
                None,
            )
            .await?;
        let peer = self.service.peers.get(executor).ok_or("UNKNOWN_AGENT")?;
        let call = Call {
            ticket: encode(&raw),
            parameters: vec![row.clone()],
        };
        let body = Bytes::from(serde_json::to_vec(&call).expect("execution call"));
        let mut pending: Option<String> = None;
        for attempt in 0..2 {
            let remaining = ticket.expires_at - now();
            if remaining <= 0 {
                break;
            }
            let budget = Duration::from_millis(remaining.min(4800) as u64);
            let Some((status, bytes)) = post(peer.port, "/v1/execute", body.clone(), budget).await
            else {
                continue;
            };
            if status != StatusCode::OK {
                break;
            }
            let reply: Settlement =
                serde_json::from_slice(&bytes).map_err(|_| "INVALID_SETTLEMENT")?;
            let result = proofs::verify(&self.service, &call, &ticket, &reply)
                .ok_or("INVALID_SETTLEMENT")?;
            if pending.is_some() && result.receipt_digest() != pending.as_deref() {
                return Err("CONFLICTING_RECEIPT");
            }
            match result {
                ResultState::Denied(_) => return Ok(None),
                ResultState::Executed(ack) => return Ok(Some(ack)),
                ResultState::Pending(hash) => {
                    pending = Some(hash);
                    if attempt == 0 {
                        // Allow a background report while leaving time to collect the receipt.
                        let delay = ((ticket.expires_at - now()) / 3).clamp(0, 500);
                        tokio::time::sleep(Duration::from_millis(delay as u64)).await;
                    }
                }
            }
        }
        Err(if pending.is_some() {
            "RECEIPT_PENDING"
        } else {
            "RESULT_UNKNOWN"
        })
    }
}

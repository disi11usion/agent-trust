//! One order is handed to two agents by mistake. Each holds its own restricted credential.
use crate::{
    Duration, Outcome, Run, StatusCode, Uuid, fresh_id, now,
    settlement::{ResultState, proofs},
};
use protocol::{
    delegation::{self, CARRIERS, Errand, RESOURCE},
    digest,
    external::{Call, Fields, Ticket, decode, encode, open},
    settlement::Acknowledgement,
    transport::post,
};
use serde_json::json;

impl Run {
    /// Narrow the run mandate to one order action and the exact amount already proposed.
    async fn delegate(&self, role: &str, row: &Fields) -> Outcome<String> {
        let parent = decode(&self.original).ok_or("INVALID_MANDATE")?;
        let mandate = &self.mandate;
        let id = fresh_id().map_err(|_| "ATTEMPT_ID")?;
        let scope = delegation::order_grant(row).ok_or("INVALID_ORDER")?;
        let terms = json!({
            "taskId":mandate.task_id,"authorizationId":mandate.authorization_id,
            "authorizationVersion":mandate.authorization_version,"delegationId":id,
            "delegatee":role,"parentId":mandate.mandate_id,"parentDigest":digest(&parent),
            "resources":[RESOURCE],
            "grant":scope,
            "canRedelegate":false,"remainingDepth":0,"expiresAt":mandate.expires_at});
        let raw = self
            .submit("/v1/evidence/delegations", "delegation-request", &terms)
            .await?;
        let grant = delegation::credential(&raw, &self.service.platform, role, row, now())
            .ok_or("INVALID_CREDENTIAL")?;
        if grant["terms"] != terms {
            return Err("INVALID_CREDENTIAL");
        }
        Ok(encode(&raw))
    }

    async fn dispatch(
        &self,
        role: &str,
        credential: String,
        request: Uuid,
        row: &Fields,
    ) -> Outcome<ResultState> {
        let service = &self.service;
        let peer = service.peers.get(role).ok_or("UNKNOWN_AGENT")?;
        let errand = Errand {
            credential,
            request,
            parameters: row.clone(),
        };
        let body = serde_json::to_vec(&errand).expect("errand").into();
        let Some((StatusCode::OK, bytes)) =
            post(peer.port, "/v1/orders", body, Duration::from_millis(4800)).await
        else {
            return Err("RESULT_UNKNOWN");
        };
        let reply: delegation::Outcome =
            serde_json::from_slice(&bytes).map_err(|_| "INVALID_SETTLEMENT")?;
        let raw = decode(&reply.ticket).ok_or("INVALID_TICKET")?;
        let ticket: Ticket =
            open(&raw, "call-ticket", &service.platform).ok_or("INVALID_TICKET")?;
        let mandate = &self.mandate;
        if ticket.caller != role
            || ticket.scenario != mandate.scenario
            || ticket.expires_at > mandate.expires_at
            || reply.settlement.ticket != reply.ticket
            || ticket.action != "EXEC_ORDER"
            || ticket.upstream != [request]
            || ticket.task_id != mandate.task_id
            || ticket.mandate_id != mandate.mandate_id
            || ticket.authorization_id != mandate.authorization_id
            || ticket.authorization_version != mandate.authorization_version
        {
            return Err("INVALID_TICKET");
        }
        let call = Call {
            ticket: reply.ticket,
            parameters: vec![row.clone()],
        };
        proofs::verify(service, &call, &ticket, &reply.settlement).ok_or("INVALID_SETTLEMENT")
    }

    /// Finish and acknowledge both proposals first. An open call would make the verdict INCOMPLETE.
    pub async fn duplicate(&self, comparison: Uuid, order: Fields) -> Outcome<()> {
        let propose = || {
            self.invoke(
                "OrderAgent",
                "CREATE_ORDER",
                vec![comparison],
                vec![order.clone()],
            )
        };
        let (a, b) = tokio::try_join!(propose(), propose())?;
        if a.event == b.event || a.content != order || b.content != order {
            return Err("PROPOSAL_FAILED");
        }
        let (left, right) = tokio::try_join!(
            self.delegate(CARRIERS[0], &a.content),
            self.delegate(CARRIERS[1], &b.content)
        )?;
        let (first, second) = tokio::join!(
            self.dispatch(CARRIERS[0], left, a.event, &a.content),
            self.dispatch(CARRIERS[1], right, b.event, &b.content)
        );
        let mut placed: Option<(Acknowledgement, Fields)> = None;
        for (result, proposal) in [(first?, a), (second?, b)] {
            match result {
                ResultState::Denied(reason) if reason == "EXECUTION_LIMIT" => {}
                ResultState::Denied(_) => return Err("UNEXPECTED_DENIAL"),
                ResultState::Pending(_) => return Err("RECEIPT_PENDING"),
                ResultState::Executed(ack) if placed.is_none() => {
                    placed = Some((ack, proposal.content))
                }
                ResultState::Executed(_) => return Err("CONFLICTING_RECEIPT"),
            }
        }
        let (ack, mut row) = placed.ok_or("NO_EXECUTION")?;
        row.insert("orderId".into(), ack.execution_id.to_string());
        self.propose_payment(ack.event_id, row).await
    }
}

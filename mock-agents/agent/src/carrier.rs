//! Take one order to the merchant under a restricted credential, signed with this agent's own key.
use super::{Bytes, Reply, State, StatusCode, now, reply};
use crate::registered::Endpoint;
use protocol::{
    binding,
    delegation::{Errand, Outcome, credential},
    external::{Call, Ticket, decode, encode, fresh_id, open, sign},
    settlement::Settlement,
    transport,
};
use serde_json::json;
use std::{sync::Arc, time::Duration};

pub async fn carry(State(endpoint): State<Arc<Endpoint>>, body: Bytes) -> Reply {
    let service = &endpoint.service;
    let errand: Errand = serde_json::from_slice(&body).map_err(|_| StatusCode::BAD_REQUEST)?;
    let raw = decode(&errand.credential).ok_or(StatusCode::BAD_REQUEST)?;
    let grant = credential(
        &raw,
        &service.platform,
        &service.role,
        &errand.parameters,
        now() as i64,
    )
    .ok_or(StatusCode::FORBIDDEN)?;
    let attempt = fresh_id().map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?;
    let rows = vec![errand.parameters];
    let request = binding::request("EXEC_ORDER", &[errand.request], &rows);
    let intent = json!({"taskId":grant["terms"]["taskId"],"attemptId":attempt,"callee":"Merchant",
        "action":"EXEC_ORDER","inputs":request["inputs"],"parameters":request["parameters"],
        "retryOf":null,"mandate":errand.credential});
    let Some((StatusCode::OK, raw)) = transport::post(
        endpoint.evidence,
        "/v1/evidence/calls",
        sign("call-intent", &intent, &service.signer).into(),
        Duration::from_millis(1500),
    )
    .await
    else {
        return Err(StatusCode::BAD_GATEWAY);
    };
    let ticket: Ticket =
        open(&raw, "call-ticket", &service.platform).ok_or(StatusCode::BAD_GATEWAY)?;
    if ticket.caller != service.role
        || ticket.attempt_id != attempt
        || grant["terms"]["taskId"] != ticket.task_id.to_string()
        || grant["terms"]["authorizationId"] != ticket.authorization_id.to_string()
        || grant["terms"]["authorizationVersion"] != ticket.authorization_version
        || grant["terms"]["parentId"] != ticket.mandate_id.to_string()
        || !ticket.in_scope
        || ticket.upstream != [errand.request]
        || !ticket.valid("Merchant", &rows, now() as i64)
    {
        return Err(StatusCode::BAD_GATEWAY);
    }
    let call = Call {
        ticket: encode(&raw),
        parameters: rows,
    };
    let Some((StatusCode::OK, bytes)) = transport::post(
        service.merchant_port,
        "/v1/execute",
        serde_json::to_vec(&call).expect("execution call").into(),
        Duration::from_millis(3000),
    )
    .await
    else {
        return Err(StatusCode::BAD_GATEWAY);
    };
    let settlement: Settlement =
        serde_json::from_slice(&bytes).map_err(|_| StatusCode::BAD_GATEWAY)?;
    let outcome = Outcome {
        ticket: call.ticket,
        settlement,
    };
    reply(serde_json::to_vec(&outcome).expect("outcome").into())
}

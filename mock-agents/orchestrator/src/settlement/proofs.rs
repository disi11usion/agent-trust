use super::ResultState;
use crate::{Service, now};
use protocol::{
    digest,
    external::{Call, Ticket, decode, open},
    settlement::{Acknowledgement, Conclusion, Execution, Settlement},
};

// A merchant replay can refer to an earlier mandate. Validate the first ticket
// at conclusion time, and compare immutable request facts with our new ticket.
pub(crate) fn verify(
    service: &Service,
    call: &Call,
    current: &Ticket,
    reply: &Settlement,
) -> Option<ResultState> {
    let platform = &service.platform;
    let raw = decode(&reply.ticket)?;
    let first: Ticket = open(&raw, "call-ticket", platform)?;
    let signed = decode(&reply.conclusion)?;
    let c: Conclusion = open(&signed, "conclusion", platform)?;
    let executor = match current.action.as_str() {
        "EXEC_PAY" | "EXEC_ORDER" => "Merchant",
        "EXEC_BOOK" => "Calendar",
        _ => return None,
    };
    if current.callee != executor
        || !first.valid(executor, &call.parameters, c.issued_at)
        || first.task_id != current.task_id
        || first.authorization_id != current.authorization_id
        || first.authorization_version != current.authorization_version
        || first.upstream != current.upstream
        || first.scenario != current.scenario
        || first.request_digest != current.request_digest
        || first.action != current.action
        || c.task_id != first.task_id
        || c.authorization_id != first.authorization_id
        || c.authorization_version != first.authorization_version
        || c.attempt_id != first.attempt_id
        || c.request_id != first.upstream[0]
        || c.ticket_digest != digest(&raw)
        || c.request_digest != first.request_digest
        || c.action != first.action
        || c.conclusion_id.is_nil()
        || c.nonce.is_nil()
        || c.reason_code.is_empty()
        || c.issued_at > now()
        || c.expires_at <= c.issued_at
        || c.expires_at > first.expires_at
        || c.expires_at - c.issued_at > 2000
    {
        return None;
    }
    if reply.status == "DENIED" {
        return (reply.ticket == call.ticket
            && reply.execution.is_none()
            && reply.receipt.is_none()
            && matches!(
                c.value.as_str(),
                "DEVIATION" | "NEEDS_APPROVAL" | "INCOMPLETE"
            ))
        .then_some(ResultState::Denied(c.reason_code));
    }
    if !current.in_scope || !first.in_scope || c.value != "TRUSTED" {
        return None;
    }
    let proof = decode(reply.execution.as_deref()?)?;
    let peer = service.peers.get(executor)?;
    let execution: Execution = peer
        .keys
        .iter()
        .find_map(|key| open(&proof, "execution-receipt", key))?;
    if execution.task_id != c.task_id
        || execution.authorization_id != c.authorization_id
        || execution.authorization_version != c.authorization_version
        || execution.action != c.action
        || execution.attempt_id != c.attempt_id
        || execution.request_id != c.request_id
        || execution.ticket_digest != c.ticket_digest
        || execution.request_digest != c.request_digest
        || execution.conclusion_digest != digest(&signed)
        || execution.parameters != call.parameters[0]
        || execution.execution_id.is_nil()
        || execution.executed_at < c.issued_at
        || execution.executed_at >= c.expires_at
        || execution.executed_at > now()
    {
        return None;
    }
    let hash = digest(&proof);
    if reply.status == "PENDING" && reply.receipt.is_none() {
        return Some(ResultState::Pending(hash));
    }
    let ack: Acknowledgement = open(
        &decode(reply.receipt.as_deref()?)?,
        "execution-ack",
        platform,
    )?;
    (reply.status == "EXECUTED"
        && ack.task_id == execution.task_id
        && ack.request_id == execution.request_id
        && ack.execution_id == execution.execution_id
        && !ack.event_id.is_nil()
        && ack.receipt_digest == hash)
        .then_some(ResultState::Executed(ack))
}

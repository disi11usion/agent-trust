use super::*;
use serde_json::json;
use std::{fs, path::PathBuf};

mod calendar;
mod replay;
mod transport;

fn merchant() -> SigningKey {
    SigningKey::from_bytes(&[2; 32])
}
fn platform() -> SigningKey {
    SigningKey::from_bytes(&[3; 32])
}
fn id(v: u128) -> Uuid {
    Uuid::from_u128(v)
}

struct Temp(PathBuf);
impl Temp {
    fn new() -> Self {
        let dir = env::temp_dir().join(format!("execution-{}", random_id().unwrap()));
        fs::create_dir(&dir).unwrap();
        Self(dir.join("ledger"))
    }
    fn open(&self) -> io::Result<Ledger> {
        self.open_as(Executor::Merchant)
    }
    fn open_as(&self, role: Executor) -> io::Result<Ledger> {
        Ledger::open(
            &self.0,
            &merchant().verifying_key(),
            &platform().verifying_key(),
            role,
        )
    }
}
impl Drop for Temp {
    fn drop(&mut self) {
        fs::remove_dir_all(self.0.parent().unwrap()).unwrap()
    }
}

fn call(request: u128, order: Option<Uuid>, scope: bool, amount: &str) -> Request {
    let mut fields = json!({"merchantId":"A","productId":"KB-1","currency":"CNY","payee":"A",
        "quantity":"1", "amountMinor":amount});
    if let Some(order) = order {
        fields["orderId"] = json!(order)
    }
    let parameters = vec![serde_json::from_value(fields).unwrap()];
    let issued = at() - 100;
    let ticket = json!({"taskId":id(1),"attemptId":random_id().unwrap(),"authorizationId":id(3),
        "authorizationVersion":1,"eventId":id(4),"eventHash":"a".repeat(64),"caller":"Orchestrator",
        "callee":"Merchant","action":if order.is_some(){"EXEC_PAY"}else{"EXEC_ORDER"},
        "requestDigest":protocol::binding::hash("EXEC_ORDER",&[id(request)],&parameters),"inScope":scope,
        "originalDigest":"b".repeat(64),"fixture":"STANDARD","issuedAt":issued,"expiresAt":issued+30000,
        "upstream":[id(request)],"retryOf":null,"mandateId":random_id().unwrap()});
    let ticket = encode(&sign("call-ticket", &ticket, &platform()));
    Request::new(
        Call { ticket, parameters },
        &platform().verifying_key(),
        at(),
        Executor::Merchant,
    )
    .unwrap()
}

fn decision(q: &Query, action: &str) -> Conclusion {
    let issued = at();
    Conclusion {
        task_id: q.task_id,
        attempt_id: q.attempt_id,
        request_id: q.request_id,
        ticket_digest: q.ticket_digest.clone(),
        request_digest: q.request_digest.clone(),
        authorization_id: id(3),
        authorization_version: 1,
        action: action.into(),
        nonce: q.nonce,
        conclusion_id: random_id().unwrap(),
        value: "TRUSTED".into(),
        reason_code: "VERIFIED".into(),
        history_hash: "d".repeat(64),
        issued_at: issued,
        expires_at: issued + 2000,
    }
}

fn offer(r: &Request) -> Offer {
    let query = r.query(random_id().unwrap());
    let decision = decision(&query, &r.ticket.action);
    Offer {
        query: encode(&sign("conclusion-request", &query, &merchant())),
        conclusion: encode(&sign("conclusion", &decision, &platform())),
        decision,
    }
}

fn commit(log: &mut Ledger, request: &Request) -> Result<(Execution, Row), StatusCode> {
    log.commit(request, offer(request), &merchant())
}

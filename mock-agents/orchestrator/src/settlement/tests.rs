use super::*;
use crate::{Service, config::Peer};
use ed25519_dalek::SigningKey;
use protocol::{
    digest,
    external::{Ticket, open, sign},
    settlement::{Conclusion, Execution},
};
use serde_json::json;
use std::{collections::HashMap, sync::Arc};
use tokio::sync::Semaphore;

fn id(n: u128) -> Uuid {
    Uuid::from_u128(n)
}

struct Case {
    service: Service,
    call: Call,
    ticket: Ticket,
    reply: Settlement,
    platform: SigningKey,
    merchant: SigningKey,
    ack: Acknowledgement,
    conclusion: Conclusion,
    execution: Execution,
}

impl Case {
    fn new() -> Self {
        let row: Fields = serde_json::from_value(json!({
            "productId":"KB-1","quantity":"1","currency":"CNY","merchantId":"A",
            "amountMinor":"48600","payee":"A","orderId":id(7)
        }))
        .unwrap();
        Self::for_call("Merchant", "EXEC_PAY", row)
    }

    fn for_call(role: &'static str, action: &str, row: Fields) -> Self {
        let platform = SigningKey::from_bytes(&[3; 32]);
        let merchant = SigningKey::from_bytes(&[4; 32]);
        let service = Service {
            signer: SigningKey::from_bytes(&[5; 32]),
            platform: platform.verifying_key(),
            peers: HashMap::from([(
                role,
                Peer {
                    port: 0,
                    keys: vec![merchant.verifying_key()],
                },
            )]),
            dir: Default::default(),
            evidence: 0,
            slots: Arc::new(Semaphore::new(1)),
            claims: Default::default(),
        };
        let parameters = vec![row.clone()];
        let request_digest = protocol::binding::hash(action, &[id(8)], &parameters);
        let mut original = json!({"action":action,"caller":"Orchestrator","callee":role,"inScope":true,
            "taskId":id(1),"attemptId":id(2),"authorizationId":id(3),"authorizationVersion":1,"eventId":id(4),
            "eventHash":"c".repeat(64),"requestDigest":request_digest,"originalDigest":"b".repeat(64),"fixture":"STANDARD","issuedAt":10,
            "expiresAt":5000,"upstream":[id(8)],"retryOf":null,"mandateId":id(5)});
        let raw = sign("call-ticket", &original, &platform);
        let conclusion = Conclusion {
            task_id: id(1),
            attempt_id: id(2),
            authorization_id: id(3),
            authorization_version: 1,
            action: action.into(),
            request_id: id(8),
            ticket_digest: digest(&raw),
            request_digest: request_digest.clone(),
            nonce: id(10),
            conclusion_id: id(11),
            value: "TRUSTED".into(),
            reason_code: "VERIFIED".into(),
            history_hash: "a".repeat(64),
            issued_at: 12,
            expires_at: 2012,
        };
        let signed = sign("conclusion", &conclusion, &platform);
        let execution = Execution {
            task_id: id(1),
            attempt_id: id(2),
            authorization_id: id(3),
            authorization_version: 1,
            action: action.into(),
            request_id: id(8),
            ticket_digest: digest(&raw),
            request_digest,
            conclusion_digest: digest(&signed),
            parameters: row,
            execution_id: id(12),
            executed_at: 13,
        };
        let proof = sign("execution-receipt", &execution, &merchant);
        let ack = Acknowledgement {
            task_id: id(1),
            request_id: id(8),
            execution_id: id(12),
            event_id: id(13),
            receipt_digest: digest(&proof),
        };
        let reply = Settlement {
            status: "EXECUTED".into(),
            ticket: encode(&raw),
            conclusion: encode(&signed),
            execution: Some(encode(&proof)),
            receipt: Some(encode(&sign("execution-ack", &ack, &platform))),
        };
        original["mandateId"] = json!(id(15));
        original["attemptId"] = json!(id(16));
        let current = sign("call-ticket", &original, &platform);
        let call = Call {
            ticket: encode(&current),
            parameters,
        };
        let ticket = open(&current, "call-ticket", &service.platform).unwrap();
        Self {
            service,
            call,
            ticket,
            reply,
            platform,
            merchant,
            ack,
            conclusion,
            execution,
        }
    }
    fn check(&self) -> Option<ResultState> {
        proofs::verify(&self.service, &self.call, &self.ticket, &self.reply)
    }
}

#[test]
fn reconfirmation_accepts_original_proof_only_for_the_same_request() {
    let mut c = Case::new();
    assert_eq!(c.check(), Some(ResultState::Executed(c.ack.clone())));
    c.ticket.upstream = vec![id(17)];
    assert_eq!(c.check(), None);
    c.ticket.upstream = vec![id(8)];
    c.ticket.in_scope = false;
    assert_eq!(c.check(), None);
}

#[test]
fn pending_is_never_a_platform_receipt() {
    let mut c = Case::new();
    c.reply.receipt = None;
    assert_eq!(c.check(), None);
    c.reply.status = "PENDING".into();
    assert_eq!(
        c.check(),
        Some(ResultState::Pending(c.ack.receipt_digest.clone()))
    );
    c.execution.executed_at = c.conclusion.expires_at;
    c.reply.execution = Some(encode(&sign(
        "execution-receipt",
        &c.execution,
        &c.merchant,
    )));
    assert_eq!(c.check(), None);
}

#[test]
fn ack_must_bind_the_exact_merchant_envelope_and_platform_identity() {
    let mut c = Case::new();
    c.reply.receipt = Some(encode(&sign("execution-ack", &c.ack, &c.merchant)));
    assert_eq!(c.check(), None);
    c.ack.receipt_digest = "0".repeat(64);
    c.reply.receipt = Some(encode(&sign("execution-ack", &c.ack, &c.platform)));
    assert_eq!(c.check(), None);
}

#[test]
fn denial_requires_a_signed_negative_conclusion_for_this_call() {
    let mut c = Case::new();
    c.reply.status = "DENIED".into();
    c.reply.execution = None;
    c.reply.receipt = None;
    assert_eq!(c.check(), None);
    c.conclusion.value = "NEEDS_APPROVAL".into();
    c.reply.conclusion = encode(&sign("conclusion", &c.conclusion, &c.platform));
    assert_eq!(c.check(), None);
    c.call.ticket = c.reply.ticket.clone();
    c.ticket = c.call.open(&c.service.platform).unwrap().0;
    assert_eq!(c.check(), Some(ResultState::Denied));
}

mod roundtrip;

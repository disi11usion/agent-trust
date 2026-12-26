//! One process, one operation and one private key. All payloads arrive through stdin.
use ed25519_dalek::{
    SigningKey, VerifyingKey,
    pkcs8::{DecodePrivateKey, DecodePublicKey},
};
use protocol::{
    digest,
    external::{Fields, Ticket, decode, open, sign},
    settlement::{Conclusion, Execution},
};
use serde::Deserialize;
use serde_json::{Value, json};
use std::{
    env, fs,
    io::{self, Write},
    time::{SystemTime, UNIX_EPOCH},
};
use uuid::Uuid;

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Input {
    event: Uuid,
    fields: Fields,
}
#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Invocation {
    ticket: String,
    message: Uuid,
    coverage: String,
    inputs: Vec<Input>,
}

fn main() {
    let args: Vec<_> = env::args().collect();
    let platform = VerifyingKey::from_public_key_der(&fs::read(&args[1]).unwrap()).unwrap();
    let signer = SigningKey::from_pkcs8_der(&fs::read(&args[2]).unwrap()).unwrap();
    let wire = match args[3].as_str() {
        "apply" => execute(&platform, &signer, &args[4]),
        "register" => register(&platform, &signer, &args[4]),
        mode => observe(&platform, &signer, mode),
    };
    io::stdout().write_all(&wire).unwrap();
}

fn now() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap()
        .as_millis() as i64
}

fn register(platform: &VerifyingKey, signer: &SigningKey, actor: &str) -> Vec<u8> {
    let intent: Value = serde_json::from_reader(io::stdin()).unwrap();
    let credential = decode(intent["mandate"].as_str().unwrap()).unwrap();
    let grant: Value = open(&credential, "delegation-credential", platform).expect("delegation");
    assert!(grant["audience"] == actor && grant["terms"]["taskId"] == intent["taskId"]);
    assert!(grant["expiresAt"].as_i64().unwrap() > now());
    let resource = format!(
        "{}.{}",
        intent["callee"].as_str().unwrap(),
        intent["action"].as_str().unwrap()
    );
    assert!(
        grant["terms"]["resources"]
            .as_array()
            .unwrap()
            .contains(&json!(resource))
    );
    sign("call-intent", &intent, signer)
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Order {
    ticket: String,
    conclusion: String,
    nonce: Uuid,
    execution: Uuid,
    parameters: Fields,
}

fn execute(platform: &VerifyingKey, signer: &SigningKey, ledger: &str) -> Vec<u8> {
    let order: Order = serde_json::from_reader(io::stdin()).unwrap();
    let raw = decode(&order.ticket).unwrap();
    let t: Ticket = open(&raw, "call-ticket", platform).expect("ticket");
    let envelope = decode(&order.conclusion).unwrap();
    let c: Conclusion = open(&envelope, "conclusion", platform).expect("verdict");
    let at = now();
    assert!(c.value == "TRUSTED" && c.reason_code == "VERIFIED" && c.nonce == order.nonce);
    assert!(t.callee == "Sink" && t.action == "APPLY" && t.in_scope && c.action == t.action);
    assert!(t.task_id == c.task_id && t.attempt_id == c.attempt_id && t.upstream == [c.request_id]);
    assert!(
        t.authorization_id == c.authorization_id
            && t.authorization_version == c.authorization_version
    );
    assert!(c.ticket_digest == digest(&raw) && c.request_digest == t.request_digest);
    assert!(
        c.request_digest
            == protocol::binding::hash(
                &t.action,
                &t.upstream,
                std::slice::from_ref(&order.parameters)
            )
    );
    assert!(
        t.issued_at <= c.issued_at
            && c.issued_at <= at
            && at < c.expires_at
            && c.expires_at <= t.expires_at
    );
    let receipt = sign(
        "execution-receipt",
        &Execution {
            task_id: c.task_id,
            attempt_id: c.attempt_id,
            request_id: c.request_id,
            ticket_digest: c.ticket_digest,
            request_digest: c.request_digest,
            authorization_id: c.authorization_id,
            authorization_version: c.authorization_version,
            action: c.action,
            conclusion_digest: digest(&envelope),
            parameters: order.parameters,
            execution_id: order.execution,
            executed_at: at,
        },
        signer,
    );
    let mut file =
        fs::File::create_new(std::path::Path::new(ledger).join(c.request_id.to_string())).unwrap();
    file.write_all(&receipt).unwrap();
    file.sync_all().unwrap();
    receipt
}

fn observe(platform: &VerifyingKey, signer: &SigningKey, mode: &str) -> Vec<u8> {
    let call: Invocation = serde_json::from_reader(io::stdin()).unwrap();
    let raw = decode(&call.ticket).unwrap();
    let ticket: Ticket = open(&raw, "call-ticket", platform).expect("platform ticket");
    let at = now();
    assert!(ticket.issued_at <= at && at < ticket.expires_at);
    let kind = match mode {
        "receive" => "input-receipt",
        "context" => "context-observation",
        _ => panic!("unknown boundary"),
    };
    let context: Vec<Value> = call
        .inputs
        .iter()
        .map(|item| {
            assert!(ticket.upstream.contains(&item.event));
            let fields: Fields = item
                .fields
                .iter()
                .map(|(k, v)| (k.clone(), digest(v.as_bytes())))
                .collect();
            json!({"event":item.event,"fields":fields})
        })
        .collect();
    let record = json!({"taskId":ticket.task_id,"authorizationVersion":ticket.authorization_version,
        "callEventId":ticket.event_id,"attemptId":ticket.attempt_id,"messageId":call.message,
        "ticketDigest":digest(&raw),"requestDigest":ticket.request_digest,"observedAt":at,
        "coverage":call.coverage,"contextDigest":digest(&serde_json::to_vec(&context).unwrap()),"inputs":context});
    sign(kind, &record, signer)
}

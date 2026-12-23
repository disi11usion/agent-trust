use ed25519_dalek::{
    SigningKey,
    pkcs8::{EncodePrivateKey, EncodePublicKey},
};
use std::{
    fs,
    io::{Read, Write},
    net::{TcpListener, TcpStream},
    process::{Child, Command},
    time::Duration,
};
struct Server(Child);
impl Drop for Server {
    fn drop(&mut self) {
        let _ = self.0.kill();
        let _ = self.0.wait();
    }
}

#[test]
fn missing_external_catalog_ticket_is_rejected() {
    assert_missing_ticket("catalog", false, 400);
}

#[test]
fn execution_requires_both_config_and_registered_ticket() {
    assert_missing_ticket("execute", false, 404);
    assert_missing_ticket("execute", true, 400);
}

#[test]
fn calendar_exposes_execution_without_quotes() {
    for (route, code) in [("execute", 400), ("catalog", 404), ("quotes", 404)] {
        check_route(route, true, code, "Calendar");
    }
}

fn assert_missing_ticket(route: &str, enabled: bool, expected: u16) {
    check_route(route, enabled, expected, "Merchant");
}

fn check_route(route: &str, enabled: bool, expected: u16, role: &str) {
    let dir = std::env::temp_dir().join(format!("{role}-{route}-{}", std::process::id()));
    fs::create_dir(&dir).unwrap();
    let signer = SigningKey::from_bytes(&[1; 32]);
    let platform = SigningKey::from_bytes(&[2; 32]).verifying_key();
    fs::write(
        dir.join("private"),
        signer.to_pkcs8_der().unwrap().as_bytes(),
    )
    .unwrap();
    fs::write(
        dir.join("public"),
        platform.to_public_key_der().unwrap().as_bytes(),
    )
    .unwrap();
    fs::write(dir.join("reader"), "a".repeat(64)).unwrap();
    let addr = TcpListener::bind("127.0.0.1:0")
        .unwrap()
        .local_addr()
        .unwrap();
    let mut command = Command::new(env!("CARGO_BIN_EXE_merchant"));
    let evidence = TcpListener::bind("127.0.0.1:0").unwrap();
    command
        .env_clear()
        .env(
            "AGENT_CONTRACT",
            format!("{}/../contracts/{role}.json", env!("CARGO_MANIFEST_DIR")),
        )
        .env(
            "EVIDENCE_PORT",
            evidence.local_addr().unwrap().port().to_string(),
        );
    if role == "Calendar" {
        command.env("EXECUTOR_ROLE", role);
    }
    if enabled {
        command.env("MERCHANT_LEDGER", dir.join("ledger"));
    }
    let server = Server(
        command
            .env("MERCHANT_PRIVATE", dir.join("private"))
            .env("PLATFORM_PUBLIC", dir.join("public"))
            .env("MERCHANT_PORT", addr.port().to_string())
            .env("MERCHANT_READER_FILE", dir.join("reader"))
            .env("MERCHANT_JOURNAL", dir.join("journal"))
            .spawn()
            .unwrap(),
    );
    let mut socket = (0..150)
        .find_map(|_| {
            std::thread::sleep(Duration::from_millis(10));
            TcpStream::connect(addr).ok()
        })
        .unwrap();
    socket
        .set_read_timeout(Some(Duration::from_secs(2)))
        .unwrap();
    write!(socket, "POST /v1/{route} HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{{}}").unwrap();
    let mut response = String::new();
    socket.read_to_string(&mut response).unwrap();
    drop(server);
    fs::remove_dir_all(&dir).unwrap();
    assert!(
        response.starts_with(&format!("HTTP/1.1 {expected}")),
        "{:?}",
        response.lines().next()
    );
}

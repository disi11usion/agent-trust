use crate::{Engine, Envelope, STANDARD, SigningKey, transport};
use serde_json::json;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

// Retry independently of request admission and executor recovery.
pub fn announce(agent: &str, signer: &SigningKey) -> Result<(), Box<dyn std::error::Error>> {
    let Some(path) = std::env::var_os("AGENT_CONTRACT") else {
        return Ok(());
    };
    let contract = std::fs::read(path)?;
    let value: serde_json::Value = serde_json::from_slice(&contract)?;
    if value["agentId"] != agent || contract.len() > 16384 {
        return Err("invalid contract".into());
    }
    let agent = agent.to_owned();
    let signer = signer.clone();
    let port = std::env::var("EVIDENCE_PORT")?.parse()?;
    tokio::spawn(async move {
        let mut retry = 1;
        loop {
            let now = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .expect("clock")
                .as_millis() as u64;
            let payload = json!({"manifestVersion":1,"agentId":agent,"protocolVersions":[60],"issuedAt":now,"expiresAt":now+600000,"contract":STANDARD.encode(&contract),"softwareVersion":env!("CARGO_PKG_VERSION")});
            let raw = serde_json::to_vec(&Envelope::sign(
                "agent-manifest",
                payload.to_string().as_bytes(),
                &signer,
            ))
            .expect("envelope");
            let ok = transport::post(
                port,
                "/v1/evidence/manifests",
                raw.into(),
                Duration::from_secs(4),
            )
            .await
            .is_some_and(|(status, _)| status.is_success());
            let delay = if ok {
                retry = 1;
                300
            } else {
                let wait = retry;
                retry = (retry * 2).min(30);
                wait
            };
            tokio::time::sleep(Duration::from_secs(delay)).await;
        }
    });
    Ok(())
}

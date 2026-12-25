use crate::{Engine, Envelope, STANDARD, SigningKey, transport};
use serde_json::json;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

// Retry independently of request admission and executor recovery.
pub fn announce(agent: &str, signer: &SigningKey) -> Result<(), Box<dyn std::error::Error>> {
    let path = std::env::var("AGENT_CONTRACT")?;
    let contract = std::fs::read(path)?;
    let value: serde_json::Value = serde_json::from_slice(&contract)?;
    if value["agentId"] != agent || contract.len() > 16384 {
        return Err("invalid contract".into());
    }
    let (name, description) = match agent {
        "Orchestrator" => (
            "编排方",
            "把你的原话整理成声明，再安排调用顺序、并行和重试。",
        ),
        "PlannerAgent" => ("规划", "决定要去问哪几家。"),
        "SearchAgent-A" => ("询价 A", "向 A 家商户询价，并算出到手价。"),
        "SearchAgent-B" => ("询价 B", "向 B 家商户询价，并算出到手价。"),
        "SearchAgent-C" => ("询价 C", "向 C 家商户询价，并算出到手价。"),
        "ComparisonAgent" => ("比价", "从收到的报价里选一份。"),
        "OrderAgent" => ("下单申请", "按比价结果提出下单申请。"),
        "PaymentAgent" => ("付款申请", "订单成立后提出付款申请。"),
        "Merchant" => ("商户", "查询调用链追溯结论后，自己决定接单和收款。"),
        "CalendarAgent" => ("查日程", "查一位参会人的日程。"),
        "SchedulerAgent" => ("排期", "根据日程选一个时段。"),
        "BookingAgent" => ("预订申请", "按排期结果提出预订申请。"),
        "Calendar" => ("日历", "查询调用链追溯结论后完成预订。"),
        _ => ("", ""),
    };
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
            let mut payload = json!({
                "manifestVersion":1, "agentId":agent, "protocolVersions":[60],
                "issuedAt":now, "expiresAt":now+600000,
                "contract":STANDARD.encode(&contract), "softwareVersion":env!("CARGO_PKG_VERSION")
            });
            // These optional claims are signed without changing the approved contract bytes.
            if !name.is_empty() {
                payload["displayName"] = name.into();
                payload["description"] = description.into();
            }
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

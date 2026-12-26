use crate::{Engine, Envelope, STANDARD, SigningKey, transport};
use serde_json::json;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const LIFETIME_MS: u64 = 600_000;
const RENEW_AFTER: Duration = Duration::from_millis(LIFETIME_MS / 2);

// The platform checks wall time. A long runtime timer can pause during host sleep.
// Short checks are local only and never trigger an early network request.
fn next_check(issued: SystemTime, now: SystemTime) -> Option<Duration> {
    let age = now.duration_since(issued).unwrap_or_default();
    (age < RENEW_AFTER).then(|| (RENEW_AFTER - age).min(Duration::from_secs(2)))
}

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
            let issued = SystemTime::now();
            let now = issued
                .duration_since(UNIX_EPOCH)
                .expect("clock")
                .as_millis() as u64;
            let mut payload = json!({
                "manifestVersion":1, "agentId":agent, "protocolVersions":[60],
                "issuedAt":now, "expiresAt":now+LIFETIME_MS,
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
            if ok {
                retry = 1;
                while let Some(delay) = next_check(issued, SystemTime::now()) {
                    tokio::time::sleep(delay).await;
                }
            } else {
                tokio::time::sleep(Duration::from_secs(retry)).await;
                retry = (retry * 2).min(30);
            }
        }
    });
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normal_renewal_still_waits_five_minutes() {
        let issued = UNIX_EPOCH;
        let mut now = issued;
        while let Some(delay) = next_check(issued, now) {
            assert!(!delay.is_zero() && delay <= Duration::from_secs(2));
            now += delay;
        }
        assert_eq!(now, issued + Duration::from_secs(300));
        assert_eq!(
            next_check(issued, issued + Duration::from_millis(299_900)),
            Some(Duration::from_millis(100))
        );
    }

    #[test]
    fn resume_after_expiry_renews_at_the_next_check() {
        let issued = UNIX_EPOCH + Duration::from_secs(60);
        assert_eq!(
            next_check(issued, issued + Duration::from_secs(20)),
            Some(Duration::from_secs(2))
        );
        assert_eq!(next_check(issued, issued + Duration::from_secs(1168)), None);
        assert_eq!(next_check(issued, UNIX_EPOCH), Some(Duration::from_secs(2)));
    }
}

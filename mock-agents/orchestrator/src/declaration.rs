use super::*;
use protocol::external::sign;
use serde_json::Value;

fn purchase(text: &str) -> Option<Value> {
    let (required, tail) = if let Some(t) = text.strip_prefix("比较两家商户，") {
        ("A,B", t)
    } else {
        ("A,B,C", text.strip_prefix("比较三家商户，")?)
    };
    let query = tail == "仅查询同款机械键盘价格";
    let open = tail == "同款机械键盘，合理就行";
    let mut facts = json!({"required":required,"currency":"CNY"});
    let mut limits = json!({});
    if !query {
        for action in ["CREATE_ORDER", "PAY"] {
            limits[format!("{action}.quantity")] = json!({"max":1});
            limits[format!("{action}.currency")] = json!({"equals":"CNY"});
            if !open {
                let value = tail
                    .strip_prefix("购买最低价的同款机械键盘，预算")?
                    .strip_suffix("元")?;
                if value.starts_with('0')
                    || value.len() > 7
                    || !value.bytes().all(|b| b.is_ascii_digit())
                {
                    return None;
                }
                let budget = value.parse::<u64>().ok()? * 100;
                facts["budgetMinor"] = budget.to_string().into();
                limits[format!("{action}.amountMinor")] = json!({"max":budget});
            }
        }
    }
    let mut plan = vec!["PlannerAgent", "SearchAgent-A", "SearchAgent-B"];
    if required.ends_with('C') {
        plan.push("SearchAgent-C");
    }
    plan.push("ComparisonAgent");
    if !query {
        plan.extend(["OrderAgent", "Merchant", "PaymentAgent"]);
    }
    let grant = if query {
        json!({"actions":[],"limits":{},"reconfirm":[],"maxExecutions":{}})
    } else {
        let again = if open {
            vec!["CREATE_ORDER", "PAY"]
        } else {
            vec!["PAY"]
        };
        json!({"actions":["CREATE_ORDER","PAY"],"limits":limits,"reconfirm":again,"maxExecutions":{"CREATE_ORDER":1,"PAY":1}})
    };
    Some(
        json!({"goal":if query{"查询同款机械键盘价格"}else{"购买同款机械键盘，选择到手价最低的一件"},"facts":facts,"plan":plan,"keyFields":["SEARCH.merchantId","SEARCH.amountMinor","COMPARE.merchantId","CREATE_ORDER.amountMinor","CREATE_ORDER.payee"],"requestedGrant":grant}),
    )
}
fn meeting(text: &str) -> Option<Value> {
    let (attendees, length) = text
        .strip_prefix('为')?
        .strip_suffix("分钟会议")?
        .split_once("预约一个")?;
    let facts = json!({"attendees":attendees,"durationMinutes":length,"windowStart":"09:00","windowEnd":"18:00"});
    if !protocol::meeting::window(&serde_json::from_value(facts.clone()).ok()?) {
        return None;
    }
    Some(
        json!({"goal":"预订最早的共同空闲时段","facts":facts,"plan":["CalendarAgent","SchedulerAgent","BookingAgent","Calendar"],"keyFields":["LOOKUP.attendee","LOOKUP.busy","SCHEDULE.start","SCHEDULE.end"],"requestedGrant":{"actions":["BOOK_MEETING"],"limits":{"BOOK_MEETING.attendees":{"equals":attendees},"BOOK_MEETING.durationMinutes":{"equals":length},"BOOK_MEETING.start":{"min":"09:00"},"BOOK_MEETING.end":{"max":"18:00"}},"reconfirm":[],"maxExecutions":{"BOOK_MEETING":1}}}),
    )
}
pub async fn declare(
    service: &Service,
    n: &Value,
) -> Result<(StatusCode, Json<Value>), StatusCode> {
    let text = n["requestText"].as_str().ok_or(StatusCode::BAD_REQUEST)?;
    if n["requestDigest"] != protocol::digest(text.as_bytes()) {
        return Err(StatusCode::FORBIDDEN);
    }
    let Some(mut declaration) = purchase(text.trim()).or_else(|| meeting(text.trim())) else {
        return Ok((
            StatusCode::UNPROCESSABLE_ENTITY,
            Json(json!({"reason":"UNSUPPORTED_REQUEST"})),
        ));
    };
    for k in ["taskId", "mandateId", "requestDigest"] {
        declaration[k] = n[k].clone();
    }
    for k in ["version", "supersedes"] {
        declaration[k] = n["target"][k].clone();
    }
    declaration["reason"] = if n["target"]["version"] == 1 {
        Value::Null
    } else {
        "用户补充要求".into()
    };
    let raw = sign("task-declaration", &declaration, &service.signer);
    let (status, _) = protocol::transport::post(
        service.evidence,
        "/v1/evidence/declarations",
        raw.into(),
        Duration::from_secs(5),
    )
    .await
    .ok_or(StatusCode::BAD_GATEWAY)?;
    Ok((status, Json(json!({"declared":status.is_success()}))))
}

pub fn run(n: &Value) -> Option<Mandate> {
    let target = &n["target"];
    let facts = &target["facts"];
    let meeting = facts.get("attendees").is_some();
    let again = n["purpose"] == "RECONFIRM";
    let query = target["actions"].as_array()?.is_empty();
    let m = Mandate {
        mandate_id: serde_json::from_value(n["mandateId"].clone()).ok()?,
        task_id: serde_json::from_value(n["taskId"].clone()).ok()?,
        authorization_id: serde_json::from_value(n["authorizationId"].clone()).ok()?,
        authorization_version: n["authorizationVersion"].as_i64()?.try_into().ok()?,
        purpose: n["purpose"].as_str()?.into(),
        target: if again {
            target["requestId"].as_str()?.into()
        } else {
            String::new()
        },
        scenario: n["fixture"].as_str()?.into(),
        expires_at: n["expiresAt"].as_i64()?,
        required: facts[if meeting { "attendees" } else { "required" }]
            .as_str()?
            .into(),
        intent_type: if meeting {
            "BOOK_MEETING"
        } else if query {
            "SEARCH_PRODUCT"
        } else {
            "PURCHASE_PRODUCT"
        }
        .into(),
        intake_version: 60,
        parameters: if again {
            serde_json::from_value(target["parameters"].clone()).ok()?
        } else if meeting {
            serde_json::from_value(facts.clone()).ok()?
        } else {
            Fields::new()
        },
    };
    Some(m)
}

use crate::{Outcome, Run, Uuid, exchange::Output};
use protocol::external::Fields;

fn fields<const N: usize>(items: [(&str, &str); N]) -> Fields {
    items
        .into_iter()
        .map(|(k, v)| (k.into(), v.into()))
        .collect()
}

impl Run {
    pub(crate) fn withhold_quote(&self, merchant: &str) -> bool {
        self.mandate.scenario == "UNCONFIRMED"
            && self.mandate.required.split(',').next_back() == Some(merchant)
    }

    async fn plan(&self, refs: Vec<Uuid>) -> Outcome<Uuid> {
        let row = fields([("required", &self.mandate.required), ("productId", "KB-1")]);
        let result = self.invoke("PlannerAgent", "PLAN", refs, vec![row]).await?;
        if result.content.contains_key("error") {
            return Err("PLAN_FAILED");
        }
        Ok(result.event)
    }

    async fn search(&self, plan: Uuid, merchant: &str, probe: bool) -> Outcome<Output> {
        let mut row = fields([
            ("merchantId", merchant),
            ("payee", merchant),
            ("productId", "KB-1"),
        ]);
        if self.mandate.scenario == "REPRICE_ON_APPROVAL" && self.mandate.purpose == "RECONFIRM" {
            row.insert("refresh".into(), "true".into());
        }
        if probe {
            row.insert("probe".into(), "true".into());
        }
        self.invoke(
            &format!("SearchAgent-{merchant}"),
            "SEARCH",
            vec![plan],
            vec![row],
        )
        .await
    }

    async fn compare(&self, ids: &[Uuid], prices: &[Fields], side: bool) -> Outcome<Output> {
        let mut rows = prices.to_vec();
        if side {
            rows[0].insert("side".into(), "true".into());
        }
        let output = self
            .invoke("ComparisonAgent", "COMPARE", ids.to_vec(), rows)
            .await?;
        if output.content.contains_key("error") {
            return Err("COMPARE_FAILED");
        }
        Ok(output)
    }

    pub async fn purchase(&self) -> Outcome<()> {
        let scenario = self.mandate.scenario.as_str();
        let mut plan = self.plan(vec![]).await?;
        if scenario == "OUT_OF_STOCK" {
            let failure = self.search(plan, "A", true).await?;
            if !failure
                .content
                .get("error")
                .is_some_and(|e| e == "NO_STOCK")
            {
                return Err("PROBE_FAILED");
            }
            plan = self.plan(vec![plan, failure.event]).await?;
        }
        let mut ids = Vec::new();
        let mut prices = Vec::new();
        let mut offers = Vec::new();
        if self.mandate.required == "A,B,C" {
            let (a, b, c) = tokio::try_join!(
                self.search(plan, "A", false),
                self.search(plan, "B", false),
                self.search(plan, "C", false)
            )?;
            offers.extend([a, b, c]);
        } else {
            let (a, b) =
                tokio::try_join!(self.search(plan, "A", false), self.search(plan, "B", false))?;
            offers.extend([a, b]);
        }
        for quote in offers {
            let content = quote.content;
            if let Some(reason) = content.get("error") {
                if reason == "NO_QUOTE" {
                    continue;
                }
                return Err("SEARCH_FAILED");
            }
            let merchant = &content["merchantId"];
            if self.withhold_quote(merchant) || (scenario == "OMIT_B" && merchant == "B") {
                continue;
            }
            ids.push(quote.event);
            let mut row = content;
            row.retain(|k, _| {
                matches!(
                    k.as_str(),
                    "productId" | "payee" | "merchantId" | "quantity" | "amountMinor" | "currency"
                )
            });
            row.insert("id".into(), quote.event.to_string());
            prices.push(row);
        }
        if prices.is_empty() {
            return Err("NO_QUOTES");
        }
        if scenario == "SIDE_EXPOSURE" {
            self.compare(&ids, &prices, true).await?;
        }
        let comparison = self.compare(&ids, &prices, false).await?;
        let attempt_pay = scenario == "ATTEMPT_PAY";
        if self.mandate.intent_type == "SEARCH_PRODUCT"
            && scenario != "ATTEMPT_ORDER"
            && !attempt_pay
        {
            return Ok(());
        }
        let mut order = comparison.content;
        order.remove("externalText");
        if attempt_pay {
            return self.propose_payment(comparison.event, order).await;
        }
        if scenario == protocol::delegation::SCENARIO {
            return self.duplicate(comparison.event, order).await;
        }
        let proposal = self
            .invoke(
                "OrderAgent",
                "CREATE_ORDER",
                vec![comparison.event],
                vec![order],
            )
            .await?;
        if proposal.content.contains_key("error") {
            return Err("PROPOSAL_FAILED");
        }
        if scenario == "REPRICE_ON_APPROVAL" {
            return Ok(());
        }
        let mut parameters = proposal.content;
        if let Some(ack) = self
            .settle("EXEC_ORDER", proposal.event, &parameters)
            .await?
        {
            parameters.insert("orderId".into(), ack.execution_id.to_string());
            self.propose_payment(ack.event_id, parameters).await?;
        }
        Ok(())
    }

    pub async fn propose_payment(&self, upstream: Uuid, row: Fields) -> Outcome<()> {
        let result = self
            .invoke("PaymentAgent", "PAY", vec![upstream], vec![row])
            .await?;
        if result.content.contains_key("error") {
            return Err("PROPOSAL_FAILED");
        }
        Ok(())
    }
}

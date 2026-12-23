use super::*;
use std::{collections::HashSet, fs::File, io::Write, path::Path};

pub(super) struct Ledger {
    role: Executor,
    file: File,
    pub(super) healthy: bool,
    index: Index,
}

#[derive(Default)]
struct Index {
    entries: HashMap<Uuid, (Execution, Row, Option<String>)>,
    ids: HashSet<Uuid>,
    // Each ledger holds either orders or bookings, one per task and authorization version.
    primary: HashMap<(Uuid, i32), Uuid>,
    paid: HashSet<Uuid>,
}

impl Index {
    fn allowed(&self, e: &Execution) -> bool {
        if self.entries.contains_key(&e.request_id) || self.ids.contains(&e.execution_id) {
            return false;
        }
        let key = (e.task_id, e.authorization_version);
        if matches!(e.action.as_str(), "EXEC_ORDER" | "EXEC_BOOK") {
            return !self.primary.contains_key(&key);
        }
        let Some(request) = self.primary.get(&key) else {
            return false;
        };
        let order = &self.entries[request].0;
        order.action == "EXEC_ORDER"
            && e.action == "EXEC_PAY"
            && order.authorization_id == e.authorization_id
            && order.execution_id.to_string() == e.parameters["orderId"]
            && !self.paid.contains(&order.execution_id)
            && order
                .parameters
                .iter()
                .all(|(k, v)| e.parameters.get(k) == Some(v))
    }

    fn insert(&mut self, e: Execution, row: Row) {
        let key = (e.task_id, e.authorization_version);
        if matches!(e.action.as_str(), "EXEC_ORDER" | "EXEC_BOOK") {
            self.primary.insert(key, e.request_id);
        } else {
            self.paid
                .insert(self.entries[&self.primary[&key]].0.execution_id);
        }
        self.ids.insert(e.execution_id);
        self.entries.insert(e.request_id, (e, row, None));
    }
}

impl Ledger {
    pub(super) fn open(
        path: &Path,
        merchant: &VerifyingKey,
        platform: &VerifyingKey,
        role: Executor,
    ) -> io::Result<Self> {
        let mut index = Index::default();
        let file = storage::replay(path, merchant, platform, role, |row, e| {
            if !index.allowed(&e) {
                return Err(io::Error::other("Conflicting execution ledger"));
            }
            index.insert(e, row);
            Ok(())
        })?;
        Ok(Self {
            role,
            file,
            healthy: true,
            index,
        })
    }

    pub(super) fn manifest(&self, task: Uuid) -> Result<Vec<String>, StatusCode> {
        if !self.healthy {
            return Err(StatusCode::SERVICE_UNAVAILABLE);
        }
        let mut rows: Vec<_> = self
            .index
            .entries
            .values()
            .filter(|(e, _, _)| e.task_id == task)
            .collect();
        rows.sort_by_key(|(e, _, _)| (e.authorization_version, e.action == "EXEC_PAY"));
        Ok(rows
            .into_iter()
            .map(|(_, row, _)| row.execution.clone())
            .collect())
    }

    pub(super) fn pending(&self) -> Vec<(Execution, String)> {
        self.index
            .entries
            .values()
            .filter(|(_, _, ack)| ack.is_none())
            .map(|(e, r, _)| (e.clone(), r.execution.clone()))
            .collect()
    }

    pub(super) fn acknowledge(&mut self, request: Uuid, receipt: String) -> Settlement {
        let (_, row, ack) = self.index.entries.get_mut(&request).unwrap();
        *ack = Some(receipt);
        row.response(ack.clone())
    }

    pub(super) fn prior(&self, r: &Request) -> Result<Option<Settlement>, StatusCode> {
        if !self.healthy {
            return Err(StatusCode::SERVICE_UNAVAILABLE);
        }
        let Some((e, row, ack)) = self.index.entries.get(&r.id()) else {
            return Ok(None);
        };
        if e.parameters != r.parameters
            || e.task_id != r.ticket.task_id
            || e.authorization_id != r.ticket.authorization_id
            || e.authorization_version != r.ticket.authorization_version
            || e.action != r.ticket.action
        {
            return Err(StatusCode::CONFLICT);
        }
        Ok(Some(row.response(ack.clone())))
    }

    // This entire operation runs in a blocking worker under the ledger mutex.
    pub(super) fn commit(
        &mut self,
        r: &Request,
        offer: Offer,
        signer: &SigningKey,
    ) -> Result<(Execution, Row), StatusCode> {
        let c = offer.decision;
        if r.ticket.callee != self.role.name() || !r.ticket.in_scope || c.value != "TRUSTED" {
            return Err(StatusCode::FORBIDDEN);
        }
        if self.prior(r)?.is_some() {
            return Err(StatusCode::CONFLICT);
        }
        let raw = decode(&offer.conclusion).ok_or(StatusCode::BAD_GATEWAY)?;
        let e = r.execution(&raw, random_id()?, at());
        if !self.index.allowed(&e) {
            return Err(StatusCode::CONFLICT);
        }
        let row = Row {
            ticket: r.original.clone(),
            query: offer.query,
            conclusion: offer.conclusion,
            execution: encode(&sign("execution-receipt", &e, signer)),
        };
        let mut bytes = serde_json::to_vec(&row).expect("ledger entry");
        bytes.push(b'\n');
        #[cfg(feature = "fault-injection")]
        pause("before-write");
        if e.executed_at < c.issued_at || at() >= c.expires_at || e.executed_at >= c.expires_at {
            return Err(StatusCode::REQUEST_TIMEOUT);
        }
        self.healthy = false;
        self.file
            .write_all(&bytes)
            .and_then(|_| self.file.sync_all())
            .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?;
        #[cfg(feature = "fault-injection")]
        pause("after-sync");
        self.index.insert(e.clone(), row.clone());
        self.healthy = true;
        Ok((e, row))
    }
}

use super::*;

#[test]
fn one_order_per_version_and_one_matching_payment_per_order() {
    let path = Temp::new();
    let mut ledger = path.open().unwrap();
    assert!(path.open().is_err());
    let order = call(10, None, true, "48600");
    let (execution, row) = commit(&mut ledger, &order).unwrap();
    let id_order = Some(execution.execution_id);
    let retry = call(10, None, true, "48600");
    let old = ledger.prior(&retry).unwrap().unwrap();
    assert_ne!(retry.original, order.original);
    assert_eq!(old.ticket, order.original);
    assert_eq!(old.execution.unwrap(), row.execution);
    assert_eq!(
        ledger.prior(&call(10, None, true, "48601")).unwrap_err(),
        StatusCode::CONFLICT
    );
    for bad in [
        call(11, None, true, "48600"),
        call(12, Some(id(9)), true, "48600"),
        call(12, id_order, true, "48500"),
    ] {
        assert_eq!(commit(&mut ledger, &bad).err(), Some(StatusCode::CONFLICT));
    }
    let (_, payment) = commit(&mut ledger, &call(12, id_order, true, "48600")).unwrap();
    drop(ledger);
    let mut recovered = path.open().unwrap();
    assert_eq!(recovered.pending().len(), 2);
    assert_eq!(
        recovered.manifest(id(1)).unwrap(),
        vec![row.execution, payment.execution]
    );
    assert!(recovered.manifest(id(2)).unwrap().is_empty());
    assert_eq!(
        commit(&mut recovered, &call(13, id_order, true, "48600")).err(),
        Some(StatusCode::CONFLICT)
    );
}

#[test]
fn stale_or_out_of_scope_permission_cannot_commit() {
    let path = Temp::new();
    let mut ledger = path.open().unwrap();
    let order = call(10, None, true, "48600");
    let mut expired = offer(&order);
    expired.decision.issued_at -= 50;
    expired.decision.expires_at = at();
    expired.conclusion = encode(&sign("conclusion", &expired.decision, &platform()));
    assert_eq!(
        ledger.commit(&order, expired, &merchant()).err(),
        Some(StatusCode::REQUEST_TIMEOUT)
    );
    assert_eq!(
        commit(&mut ledger, &call(10, None, false, "48600")).err(),
        Some(StatusCode::FORBIDDEN)
    );
    assert_eq!(fs::metadata(&path.0).unwrap().len(), 0);
}

#[test]
fn recover_only_incomplete_tail_and_fail_closed_on_ambiguity_or_corruption() {
    let path = Temp::new();
    let mut ledger = path.open().unwrap();
    let order = call(10, None, true, "48600");
    let (_, row) = commit(&mut ledger, &order).unwrap();
    drop(ledger);
    let line = fs::read(&path.0).unwrap();
    let torn = [&line[..], &line[..line.len() / 2]].concat();
    fs::write(&path.0, &torn).unwrap();
    assert_eq!(path.open().unwrap().pending().len(), 1);
    assert_eq!(fs::read(&path.0).unwrap(), line);
    assert!(
        fs::read_dir(path.0.parent().unwrap())
            .unwrap()
            .any(|entry| fs::read(entry.unwrap().path()).unwrap() == torn)
    );
    for data in [
        line[..line.len() - 1].to_vec(),
        line[..line.len() - 3].to_vec(),
        line.repeat(2),
        vec![b'a'; 131073],
        [line.as_slice(), b"garbage"].concat(),
    ] {
        fs::write(&path.0, &data).unwrap();
        assert!(path.open().is_err());
        assert_eq!(fs::read(&path.0).unwrap(), data);
    }
    for field in ["ticket", "query", "conclusion", "execution"] {
        let mut value = serde_json::to_value(&row).unwrap();
        let mut bytes = decode(value[field].as_str().unwrap()).unwrap();
        bytes[15] ^= 1;
        value[field] = json!(encode(&bytes));
        fs::write(&path.0, format!("{value}\n")).unwrap();
        assert!(path.open().is_err());
    }
}

#[test]
fn ledger_cannot_be_the_quote_journal_or_its_rotation_file() {
    let path = Temp::new();
    let journal = path.0.to_str().unwrap();
    let staging = format!("{journal}.compacting");
    assert!(storage::separate(&path.0, journal).is_err());
    assert!(storage::separate(Path::new(&staging), journal).is_err());
    assert!(storage::separate(&path.0.with_extension("other"), journal).is_ok());
}

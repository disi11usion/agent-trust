"""Run on disposable schemas only. A failed read must not become a settlement."""
import json
import subprocess
from scripts.integration.wire60 import exchange, test_psql, verified
from base64 import b64decode


def unavailable(payment):
    s=payment.s
    assert s.schema.startswith('isolated_') and s.schema[9:].isalnum()
    call=payment.register()
    path=payment.user.path+'/graph'
    ledger=s.state/'Merchant-executions.jsonl'
    before=ledger.read_bytes()
    def mutate(statement):
        subprocess.run(test_psql()+['-c',f'SET search_path TO {s.schema}; '+statement],check=True)
    # Fail the actual history JOIN after the header has already been read.
    mutate('ALTER TABLE client_messages RENAME TO offline_messages')
    try:
        assert b'UNAVAILABLE' in exchange(s.api,path,browser=payment.user.browser,expected=503)
        exchange(payment.port,'/v1/execute',call,expected=502)
        assert ledger.read_bytes()==before
    finally:
        mutate('ALTER TABLE offline_messages RENAME TO client_messages')
    mutate("CREATE TABLE saved_clients AS SELECT * FROM client_messages; DELETE FROM client_messages")
    try:
        failure=json.loads(exchange(s.api,path,browser=payment.user.browser,expected=422))
        assert failure['reason']=='UNTRUSTED_EVIDENCE'
        assert failure['check']=='MISSING' and failure['eventNo']==1 and failure['eventId']
        answer=json.loads(exchange(payment.port,'/v1/execute',call))
        assert answer['status']=='DENIED' and ledger.read_bytes()==before
        c=verified(s.platform,'conclusion',b64decode(answer['conclusion']))
        assert c['reasonCode']=='UNTRUSTED_EVIDENCE'
    finally:
        mutate("INSERT INTO client_messages SELECT * FROM saved_clients; DROP TABLE saved_clients")
    assert not payment.user.api()['proposals'][1]['executed']
    print('503 and 422 both prevented payment, ledger unchanged')

"""Independent signature, identity and database assertions for the business client."""
import json
import time
from concurrent.futures import ThreadPoolExecutor
from uuid import uuid4
from scripts.local.local_stack import generate
from scripts.integration.wire60 import sign, verified, exchange, digest, PURCHASE


def provision(s):
    for name, directory in [('Retired', 'retired')]:
        generate(s.identities / name)
        raw = (s.identities / name / 'platform.pub').read_bytes()
        dest = s.identities / 'client/BusinessApp' / directory
        dest.mkdir(parents=True)
        (dest / (digest(raw) + '.pub')).write_bytes(raw)


def verify_client(s):
    key = s.identities / 'BusinessApp'
    path = '/v1/client/requests'
    kind = 'task-request'
    task = str(uuid4())
    message = dict(clientVersion=1, messageId=str(uuid4()), subject=json.loads((s.root / 'apps/shared/vector.json').read_text())['subject'], issuedAt=int(time.time()*1000),
                   create=True, taskId=task, originalRequest=PURCHASE, entryAgent='Orchestrator')
    raw = sign(key, message, kind)
    for actor in ['Orchestrator', 'Retired']:
        assert b'IDENTITY' in exchange(s.evidence, path, sign(s.identities / actor, message, kind), expected=403)
    assert b'IDENTITY' in exchange(s.evidence, '/v1/evidence/calls', sign(key, message, 'call-intent'), expected=403)
    exchange(s.evidence, path, sign(key, message, 'grant-revocation'), expected=403)
    exchange(s.evidence, path, sign(key, message | dict(issuedAt=0), kind), expected=403)
    exchange(s.evidence, path, sign(key, message | dict(extra=True), kind), expected=400)
    assert s.sql("select count(*) from evidence_rejections where kind='task-request'") == '5'
    with ThreadPoolExecutor(8) as pool:
        answers = list(pool.map(lambda _: exchange(s.evidence, path, raw), range(8)))
    assert len(set(answers)) == 1 and json.loads(answers[0])['taskId'] == task
    for change in [dict(originalRequest='changed'), dict(messageId=str(uuid4()))]:
        exchange(s.evidence, path, sign(key, message | change, kind), expected=409)
    assert s.sql(f"select count(*) from execution_events where task_id='{task}'") == '1'
    stored = bytes.fromhex(s.sql(f"select encode(raw_body,'hex') from client_messages where task_id='{task}'"))
    assert stored == raw and verified(key, kind, stored) == message
    from scripts.integration.wire60 import client, test_psql
    import subprocess
    browser = client()
    browser.addheaders = [('Cookie', 'agent_trust_owner=' + 'a'*64)]
    url = f'/api/tasks/{task}/intent-view'
    assert json.loads(exchange(s.api,url,browser=browser))['originalRequest'] == PURCHASE
    second = sign(key, message | dict(messageId=str(uuid4()), create=False, entryAgent=None), kind)
    exchange(s.evidence,path,second)
    for change in [
        "UPDATE client_messages SET raw_body='x'",
        "UPDATE client_messages SET raw_body=CASE WHEN raw_body=decode('"+raw.hex()+"','hex') THEN decode('"+second.hex()+"','hex') ELSE decode('"+raw.hex()+"','hex') END",
        "DELETE FROM client_messages"
    ]:
        def sql(statement):
            subprocess.run(test_psql()+['-c',f'SET search_path TO {s.schema}; '+statement], check=True)
        sql("CREATE TABLE saved AS SELECT * FROM client_messages; " + change)
        assert b'UNTRUSTED_EVIDENCE' in exchange(s.api,url,browser=browser,expected=422)
        sql("DELETE FROM client_messages; INSERT INTO client_messages SELECT * FROM saved; DROP TABLE saved")
        exchange(s.api,url,browser=browser)
    plan=s.sql(f"explain analyze select e.id,c.raw_body from execution_events e left join client_messages c on c.task_id=e.task_id and c.event_id=e.id where e.task_id='{task}' order by e.event_no")
    print(plan)
    # A retired key may authenticate history but never a new operation or intake retry.
    active=s.identities / 'client/BusinessApp/keys'
    pin,=active.iterdir()
    pin.rename(active.parent / 'retired' / pin.name)
    s.restart('Platform')
    assert json.loads(exchange(s.api,url,browser=browser))['integrity']['trusted']
    exchange(s.evidence,path,raw,expected=403)
    print('Client identities, exact originals and 8-way retry verified', flush=True)


if __name__ == '__main__':
    from scripts.integration.manifest_test import running
    with running(setup=provision) as stack:
        verify_client(stack)

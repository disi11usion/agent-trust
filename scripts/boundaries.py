"""Exercise both platform sockets without disclosing tokens to the browser."""
import json
from wire60 import client, exchange, stop, verified
from scenarios60 import User


def verify_boundaries(s):
    query = s.base + 17
    for role in ('business','trace'):
        caller = client()
        caller.addheaders=[('Authorization','Bearer '+(s.identities/'query'/role).read_text()),
                           ('X-Subject','0'*64)]
        assert json.loads(exchange(query,'/v1/query/tasks',browser=caller)) == []
        exchange(query,'/v1/query/tasks',{},caller,405)
        exchange(query,'/api/tasks',{},caller,404)
        exchange(s.evidence,'/v1/client/requests',{},caller,400)
    exchange(query,'/v1/query/agents',expected=401)
    exchange(query,'/v1/query/tasks',expected=401)
    exchange(s.api,'/api/tasks',dict(originalRequest='a',domain='unknown'),expected=400)
    exchange(s.api,'/api/tasks',dict(originalRequest='a',entryAgent='Missing'),expected=403)
    u=User(s)
    other=User(s)
    exchange(s.api,u.path+'/graph',browser=other.browser,expected=404)
    u.launch(u.confirm())
    target=u.wait()['proposals'][1]
    count=lambda:s.sql(f"select count(*) from execution_events where task_id='{u.id}'")
    n=count()
    exchange(s.api,'/api/events/'+target['id']+'/confirm',dict(requestHash='0'*64),u.browser,409)
    u.api('/revoke',dict(version=2),409)
    assert n==count()
    u.launch(u.again(target))
    assert u.wait()['proposals'][1]['executed']
    u.api('/revoke',dict(version=1))
    originals=s.sql(f"select kind, encode(raw_body,'hex') from client_messages where task_id='{u.id}'")
    kinds=set()
    for row in originals.splitlines():
        kind,body=row.split('|')
        data=verified(s.identities/'BusinessApp',kind,bytes.fromhex(body))
        assert data.get('taskId')==u.id or data.get('requestId')==target['id']
        kinds.add(kind)
    assert kinds=={'task-request','grant-confirmation','execution-confirmation','grant-revocation'}
    stop(s.peers['Platform'])
    assert u.api(status=503)=={'reason':'PLATFORM_UNAVAILABLE'}
    print('Query tokens, session isolation, signed actions and platform outage verified')


if __name__=='__main__':
    from manifest_test import running
    with running() as s:
        verify_boundaries(s)

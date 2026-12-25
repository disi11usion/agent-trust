"""Interrupt the business process while the independent runner is collecting evidence."""
from base64 import b64decode
from urllib.request import HTTPCookieProcessor
import json
import time
import subprocess
import sys
from scripts.integration.scenarios60 import User
from scripts.integration.manifest_test import running
from scripts.integration.wire60 import exchange, client, stop, verified


def verify_queries(s):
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


def verify_originals(s, user, payment):
    user.api('/revoke',dict(version=1))
    originals=s.sql(f"select kind, encode(raw_body,'hex') from client_messages where task_id='{user.id}'")
    kinds=set()
    for row in originals.splitlines():
        kind,body=row.split('|')
        data=verified(s.identities/'BusinessApp',kind,bytes.fromhex(body))
        assert data.get('taskId')==user.id or data.get('requestId')==payment['id']
        kinds.add(kind)
    assert kinds=={'task-request','grant-confirmation','execution-confirmation','grant-revocation'}


def verify(s):
    verify_queries(s)
    app=s.apps['Business']
    trace=s.apps['Trace']
    for process in (app,trace):
        assert not any('DB_' in key or 'PASSWORD' in key for key in process.env)
        assert str(s.platform) not in repr(process)
    assert not any(k in trace.env for k in ['INTAKE_URL','RUN_URL','BUSINESS_KEY'])
    assert app.env['QUERY_TOKEN']!=trace.env['QUERY_TOKEN']
    user=User(s)
    other=User(s)
    exchange(s.api,user.path+'/graph',browser=other.browser,expected=404)
    path=f'/trace-api/tasks/{user.id}/view'
    def read():
        return json.loads(exchange(trace.port,path,browser=user.browser))
    exchange(trace.port,path,{},user.browser,405)
    exchange(trace.port,path,expected=401)
    cookies=next(h.cookiejar for h in user.browser.handlers if isinstance(h,HTTPCookieProcessor))
    sessions={c.name:c for c in cookies}
    assert sessions['agent_trust_owner'].path=='/api'
    viewer=sessions['agent_trust_viewer']
    assert viewer.path=='/trace-api'
    spoof=client()
    spoof.addheaders=[('Cookie','agent_trust_viewer='+viewer.value)]
    exchange(s.api,user.path+'/revoke',dict(version=1),spoof,401)
    exchange(s.api,user.path+'/intent-view',browser=spoof,expected=400)
    exchange(s.api,user.path+'/checkpoint',browser=user.browser,expected=404)
    permit=user.confirm()
    exchange(s.api,'/api/runs',b64decode(permit['mandate']),user.browser,202)
    proc=s.peers['Business']
    proc.kill()
    assert proc.wait(5)<0
    for _ in range(160):
        view=read()
        if view['state']=='ENDED':
            break
        time.sleep(.08)
    order,payment=view['proposals']
    assert order['executed'] and payment['canConfirm'] and not payment['executed']
    assert read()['integrity']['trusted']
    s.restart('Business')
    count=lambda:s.sql(f"select count(*) from execution_events where task_id='{user.id}'")
    n=count()
    exchange(s.api,'/api/events/'+payment['id']+'/confirm',dict(requestHash='0'*64),user.browser,409)
    user.api('/revoke',dict(version=2),409)
    assert n==count()
    user.launch(user.again(payment))
    result=user.wait()
    event=[e for e in result['events'] if e['eventType']=='EXEC_RESULT'][-1]
    assert event['action']=='EXEC_PAY'
    report=json.loads(exchange(trace.port,'/trace-api/events/'+event['id']+'/trace-report',browser=user.browser))
    assert report['backwardTrace']['focusEventId']==event['id'] and not report['gaps']
    assert report['authorizationContext']['userAction']['evidence']=='CLIENT_SIGNED'
    assert result["proposals"][1]["executed"]
    verify_originals(s, user, payment)
    if '--browser' in sys.argv:
        outage(s, user.id, event['id'], cookies)
    else:
        stop(s.peers['Platform'])
    for port,url in [(s.api,user.path+'/intent-view'),(trace.port,path)]:
        assert json.loads(exchange(port,url,browser=user.browser,expected=503))=={'reason':'PLATFORM_UNAVAILABLE'}
    print('Business interruption, trace-only access, signed payment recovery and outage verified')


def outage(stack, task, event, cookies):
    from scripts.local.local_stack import processes
    from scripts.integration.wire60 import ready
    from select import select
    stack.ui = stack.base + 19
    app = next(a for a in processes(stack, True) if a.name == "Vite-business")
    trace = next(a for a in processes(stack, True) if a.name == "Vite-trace")
    viewer = subprocess.Popen(trace.command, cwd=trace.cwd, env=trace.env)
    vite = subprocess.Popen(app.command, cwd=app.cwd, env=app.env)
    try:
        ready(viewer, trace.port, trace.health)
        ready(vite, app.port, app.health)
        fixture = dict(port=app.port, task=task, event=event,
                       cookies=[dict(name=c.name,value=c.value,domain=c.domain,path=c.path) for c in cookies])
        browser = subprocess.Popen(["node","external/outage.mjs"],cwd=app.cwd, text=True,
                                   stdin=subprocess.PIPE,stdout=subprocess.PIPE)
        try:
            browser.stdin.write(json.dumps(fixture))
            browser.stdin.close()
            assert select([browser.stdout], [], [], 25)[0] and browser.stdout.readline().strip()=="READY"
            stop(stack.peers["Platform"])
            assert browser.wait(40)==0
            print("Chrome cleared both previously verified pages on a real JVM outage")
        finally:
            stop(browser)
    finally:
        stop(vite)
        stop(viewer)


if __name__=='__main__':
    with running() as stack:
        verify(stack)

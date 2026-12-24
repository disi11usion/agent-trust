"""Interrupt the business process while the independent runner is collecting evidence."""
from base64 import b64decode
from urllib.request import HTTPCookieProcessor
import json
import time
import subprocess
import sys
from scenarios60 import User
from manifest_test import running
from wire60 import exchange, client, stop


def verify(s):
    app=s.apps['Business']
    trace=s.apps['Trace']
    for process in (app,trace):
        assert not any('DB_' in key or 'PASSWORD' in key for key in process.env)
        assert str(s.platform) not in repr(process)
    assert not any(k in trace.env for k in ['INTAKE_URL','RUN_URL','BUSINESS_KEY'])
    assert app.env['QUERY_TOKEN']!=trace.env['QUERY_TOKEN']
    user=User(s)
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
    user.launch(user.again(payment))
    result=user.wait()
    event=[e for e in result['events'] if e['eventType']=='EXEC_RESULT'][-1]
    assert event['action']=='EXEC_PAY'
    report=json.loads(exchange(trace.port,'/trace-api/events/'+event['id']+'/trace-report',browser=user.browser))
    assert report['backwardTrace']['focusEventId']==event['id'] and not report['gaps']
    assert report['authorizationContext']['userAction']['evidence']=='CLIENT_SIGNED'
    if '--browser' in sys.argv:
        outage(s, user.id, event['id'], cookies)
    else:
        stop(s.peers['Platform'])
    for port,url in [(s.api,user.path+'/intent-view'),(trace.port,path)]:
        assert json.loads(exchange(port,url,browser=user.browser,expected=503))=={'reason':'PLATFORM_UNAVAILABLE'}
    print('Business interruption, trace-only access, signed payment recovery and outage verified')


def outage(stack, task, event, cookies):
    from local_stack import processes
    from wire60 import ready
    from select import select
    stack.ui = stack.base + 19
    app = next(a for a in processes(stack, True) if a.name == "Vite")
    vite = subprocess.Popen(app.command, cwd=app.cwd, env=app.env)
    try:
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


if __name__=='__main__':
    with running() as stack:
        verify(stack)

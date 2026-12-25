"""Require an actual expired declaration permit and offline verification of its renewal."""
from base64 import b64decode
import json
import time
from scripts.integration.wire60 import PURCHASE, exchange, client, verified
from scripts.integration.manifest_test import running

with running() as stack:
    browser=client()
    first=json.loads(exchange(stack.api,'/api/tasks',dict(originalRequest=PURCHASE),browser))
    task=first['taskId']
    permit=verified(stack.platform,'mandate',b64decode(first['mandate']))
    url=f'/api/tasks/{task}/declaration-mandate'
    exchange(stack.api,url,{},browser,409)
    time.sleep(max(0,permit['expiresAt']/1000-time.time()+.1))
    renewed=json.loads(exchange(stack.api,url,{},browser))
    assert renewed['taskId']==task and renewed['mandate']!=first['mandate']
    raw=bytes.fromhex(stack.sql("select encode(raw_body,'hex') from client_messages where kind='mandate-renewal'"))
    assert verified(stack.identities/'BusinessApp','mandate-renewal',raw)['taskId']==task
    assert json.loads(exchange(stack.api,f'/api/tasks/{task}/graph',browser=browser))['integrity']['trusted']
    print('Expired permit renewed and original signature independently verified')

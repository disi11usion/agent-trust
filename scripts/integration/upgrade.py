"""V23 to the current schema, old read-only rollback and forward recovery in a disposable test schema."""
from pathlib import Path
from sys import argv
from scripts.integration.manifest_test import running
from scripts.integration.scenarios60 import User
from scripts.integration.wire60 import handoff, exchange
from scripts.settlement.verdict_binding import restart_read_only
import json


def verify(baseline):
    def previous(s,apps):
        command=apps[0].command
        s.candidate=command[2]
        command[2]=str(baseline)
        s.new_api=s.api
        s.api=s.base+17

    with running(configure=previous) as s:
        def switch(jar,readonly=False):
            app=s.apps['Platform']
            app.command[2]=str(jar)
            flags=['--spring.flyway.enabled=false','--spring.datasource.hikari.read-only=true']
            if readonly:
                app.command.extend(flags)
            else:
                app.command=[a for a in app.command if a not in flags]
            s.restart("Platform")

        def receipt(u):
            u.launch(u.confirm())
            u.launch(u.again(u.wait()['proposals'][1]))
            return u.wait()['events'][-2]['id']

        def head(u):
            return u.api()['integrity']['historyHash']

        legacy=User(s)
        legacy_event = receipt(legacy)
        old_head=head(legacy)
        assert s.sql("select max(version::int) from flyway_schema_history where success")=='23'
        switch(s.candidate)
        s.api=s.new_api
        assert s.sql("select max(version::int) from flyway_schema_history where success")=='27'
        trace = f"/trace-api/events/{legacy_event}/trace-report"
        exchange(s.base + 18, trace, browser=legacy.browser, expected=401)
        # Read with the old owner cookie only. No new submission may be required.
        assert head(legacy)==old_head
        handoff(s, legacy.browser)
        report = json.loads(exchange(s.base + 18, trace, browser=legacy.browser))
        assert report["integrity"]["historyHash"] == old_head
        assert report["backwardTrace"]["focusEventId"] == legacy_event
        assert report["authorizationContext"]["userAction"]["evidence"] == "PLATFORM_RECORDED"
        assert legacy.api()['authorizationHistory'][0]['userAction']['evidence']=='PLATFORM_RECORDED'
        modern=User(s)
        event=receipt(modern)
        new_head=head(modern)
        legacy.api('/revoke',dict(version=1))
        mixed=legacy.api()['authorizationHistory'][0]
        assert mixed['revocationAction']['evidence']=='CLIENT_SIGNED'
        assert mixed['userAction']['evidence']=='PLATFORM_RECORDED'
        mixed_head=head(legacy)
        switch(baseline,True)
        s.api=s.base+17
        assert head(modern)==new_head and head(legacy)==mixed_head
        report=json.loads(exchange(s.api,f'/api/events/{event}/trace-report',browser=modern.browser))
        assert report['backwardTrace']['focusEventId']==event and report['integrity']['trusted']
        switch(s.candidate)
        s.api=s.new_api
        restart_read_only(s)
        assert head(modern)==new_head and head(legacy)==mixed_head
        assert modern.api()['authorizationHistory'][0]['userAction']['evidence']=='CLIENT_SIGNED'
        print('V23 -> V27 -> V23 read-only -> V27 public-key verification passed')


if __name__=='__main__':
    verify(Path(argv[1]).resolve(strict=True))

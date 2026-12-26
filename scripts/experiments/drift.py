"""Independent labels for the existing signed print fixture, including parallel first observations."""
import json
from scripts.integration.wire60 import exchange
from scripts.experiments.metrics import aggregate, target


def compare(s,browser,calls,values,merged,renamed,chosen,unused,normal,local,changed,requests):
    a,b,restored,twice = values
    # First event, reporting key owner, output field and stage.
    def result(k):
        return (k,"Probe","value","RESULT")

    def transfer(k,field="value"):
        return (calls[k],"Orchestrator",field,"TRANSFER")

    def fields(k,name="value"):
        return {k+":OUTPUT:"+name}

    impact_a = fields(a)|fields(merged,"totalValue")
    impact_b = fields(b)|fields(merged,"totalValue")|fields(renamed,"renamed")
    for request in requests:
        impact_b |= fields(request,"link")
    labels = [
        ("return",a,{result(a)},impact_a,[]),
        ("registration",b,{transfer(b)},impact_b,requests),
        ("restored",restored,{transfer(restored)},fields(restored),[]),
        ("changedAgain",twice,{transfer(twice)},fields(twice),[]),
        ("parallelComputed",merged,{result(a),transfer(b)},impact_a|impact_b,requests),
        ("copied",renamed,{transfer(b)},impact_b,requests),
        ("proposal",requests[0],{transfer(b)},impact_b,requests),
        ("self",local,{result(local)},fields(local)|fields(local,"duplicate")|fields(local,"local"),[]),
        ("conflictingReports",changed,{transfer(changed,"privateCopy")},fields(changed,"privateCopy"),[]),
        ("selection",chosen,set(),set(),[]), ("side",unused,set(),set(),[]), ("clean",normal,set(),set(),[])]
    output = {}
    for name,event,truth,impacts,execution in labels:
        view=json.loads(exchange(s.base+18,f"/trace-api/events/{event}/trace-report",browser=browser))
        rows={e["id"]:e for e in view["events"]}
        drift=view["driftAnalysis"]
        first={(o["eventId"],o["signer"],o["resultField"],o["stage"]) for o in drift["observations"]
               if o["id"] in drift["firstDrifts"]}
        downstream={x["nodeId"] for x in drift["affectedFields"]}
        expected=impacts|set(execution)
        downstream.update(drift["affectedExecutions"])
        assert first==truth,(name,len(first),len(truth))
        assert downstream==expected,(name,len(downstream),len(expected))
        call=rows[calls[event]]
        params={(call["id"],call["agentId"],None,"TRANSFER")} if call["differences"] else set()
        failed=any(p["id"]==event and p["currentAssessment"]["value"]=="DEVIATION" for p in view["proposals"])
        last={(event,rows[event]["agentId"],None,None)} if failed else set()
        for method,seen,affected in (("Final",last,set()),("Call",params,set()),("Field",first,downstream)):
            entry=output.setdefault(method,dict(correct=[0]*4,miss=0,wrong=0,negativeFP=0,impact=[],exact=[]))
            if truth:
                entry["miss"]+=not seen
                entry["wrong"]+=bool({x[0] for x in seen}-{x[0] for x in truth})
                for i in range(4):
                    entry["correct"][i]+={x[i] for x in truth}=={x[i] for x in seen}
                entry["impact"].append((len(expected&affected),len(affected-expected),len(expected-affected)))
            else:
                entry["negativeFP"]+=bool(seen)
            if seen==truth:
                entry["exact"].append(name)
    for row in output.values():
        row["impact"]=aggregate(row["impact"])
    (target/"drift.json").write_text(json.dumps(output))
    print("Signed drift controls",len(labels),"fixtures")

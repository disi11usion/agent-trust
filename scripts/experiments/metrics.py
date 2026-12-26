"""Aggregate only counts and durations. No event IDs or private fixture data leave the test stack."""
import csv
import json
import math
import re
from collections import defaultdict
from statistics import mean
from scripts.integration.wire60 import backend

target = backend / "target"


def score(tp, fp, fn):
    p = tp/(tp+fp) if tp+fp else float(not fn)
    r = tp/(tp+fn) if tp+fn else 1.
    return p,r,2*p*r/(p+r) if p+r else 0.


def aggregate(rows):
    tp,fp,fn = map(sum,zip(*rows))
    exact = sum(not (b or c) for _,b,c in rows)
    macro = [mean(xs) for xs in zip(*(score(*row) for row in rows))]
    return dict(n=len(rows), micro=score(tp,fp,fn), macro=macro, exact=exact,
                exactRate=exact/len(rows), fp=fp, fn=fn, extra=fp/len(rows))


def graph():
    table = defaultdict(lambda:defaultdict(list))
    with (target/"reconstruction.csv").open() as stream:
        for case,method,*row in list(csv.reader(stream))[1:]:
            for group in ["all",case,"fixture" if case.startswith("history") else "other"]:
                table[group][method].append(tuple(map(int,row)))
    del table["other"]
    return {group:{k:aggregate(v) for k,v in methods.items()} for group,methods in table.items()}


def check_path(view, expected):
    # Expected event IDs come from the fixture's chosen inputs, calls and exact receipt, never graph traversal.
    t = view["backwardTrace"]
    focus = t["focusEventId"]
    actual = set(t["ancestorEventIds"])
    assert actual == expected-{focus}
    assert len(set.union({focus},actual,set(t["supportingEventIds"]),set(t["sideBranchEventIds"])))==len(view["events"])
    # The signed graph is ordered. A single descending pass suffices for the structural controls.
    structural = {"RUN","AUTHORIZATION","INVOCATION","REQUEST_CONTEXT","DELEGATION_PARENT","CREDENTIAL_USED"}
    linked = structural | {"RETRY_OF","QUERY","EXECUTION","EXECUTION_BASIS","CONFIRMS","DATA","DECISION","SELECTED"}
    incoming = defaultdict(list)
    for edge in t["relations"]:
        incoming[edge["target"]].append(edge)

    def ancestors(allowed):
        found = {focus}
        for row in reversed(view["events"]):
            if row["id"] in found:
                found.update(e["source"] for e in incoming[row["id"]] if allowed is None or e["kind"] in allowed)
        return found-{focus}

    ordered = [e["id"] for e in view["events"]]
    methods = dict(Temporal=set(ordered[:ordered.index(focus)]), Parent=ancestors(structural),
                   SpanLinks=ancestors(linked), All=ancestors(None), Semantic=actual)
    return {name: (len(ids & (expected-{focus})), len(ids - (expected-{focus})), len((expected-{focus}) - ids))
            for name,ids in methods.items()}


def timed(read):
    for _ in range(5):
        read()
    with (target/"manifest.log").open() as log:
        log.seek(0,2)
        for _ in range(30):
            read()
        samples=defaultdict(list)
        sql=0
        for line in log:
            sql += "Executing prepared SQL statement" in line
            if "Trace nanos" not in line:
                continue
            row={key:int(value) for key,value in re.findall(r"(\w+)=(\d+)",line.split("Trace nanos")[1])}
            assert sql==6 and row.keys()=={"lookup","bfs","fields","graph","history","load","replay","total"}
            sql=0
            row["graph"]-=row["bfs"]
            row["verify"]=row.pop("history")-row["load"]
            row["load"]+=row.pop("lookup")
            for key,value in row.items():
                samples[key].append(value/1e6)
    assert len(samples["total"])==30
    return {key:[sorted(data)[math.ceil(p*len(data))-1] for p in (.5,.95)] for key,data in samples.items()}


def save(data):
    path=backend.parent/"docs/experiments/results.json"
    path.parent.mkdir(exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=False).replace('}, "', '},\n"')+"\n")
    print("Saved aggregate results", path.name)

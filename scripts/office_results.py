"""Rebuild the office table from edge bytes, Auth decisions and independent phone reads."""
import argparse
import collections
import csv
import hashlib
import json
import statistics
from pathlib import Path
from compare import export, oracle

SCHEDULE="first_available"
DRAFT="prepare_invitation"
ACK={"draft":"prepared"}
TIME="2027-04-12T11:00:00Z"

def analyze(folder,out):
    out.mkdir(parents=True,exist_ok=True)
    manifest=json.loads((folder/"manifest.json").read_text())
    for name,digest in manifest["evidence_sha256"].items():
        assert hashlib.sha256((folder/name).read_bytes()).hexdigest()==digest,name
    def rows(name): return [json.loads(line) for line in (folder/(name+".jsonl")).read_text().splitlines()]
    edge=rows("edge"); phone=rows("phone"); auth=rows("auth"); broker=rows("broker-requests")
    def select(items,case,command=None):
        return [r for r in items if r["case"]==case and (command is None or r.get("command")==command)]
    def replies(case): return [json.loads(r["result"]["wire"]) for r in select(edge,case,"call") if r["arguments"]["operation"]!="list_grants"]
    def effects(case):
        counts=[r["result"]["count"] for r in select(phone,case,"count")]
        assert len(counts)==2
        detail=[r["result"]["drafts"] for r in select(phone,case,"drafts")]
        observed=sum(map(len,detail))
        assert counts[1]-counts[0]==observed,(case,counts,detail)
        for rows_for_task in detail:
            for row in rows_for_task:
                assert row["instant"]==TIME and row["email"] in manifest["fixture"]["contacts"].values()
        return observed
    def denial(reason): return {"denied":reason}
    slot={"slot":"11:00"}
    # Each client request arrived with the same session, principal, handle, operation and phase.
    sent=collections.Counter()
    for r in edge:
        a=r["arguments"]; result=r["result"]
        if r["command"]=="call":
            sent[(r["peer"],a["session"],a["task"],a["operation"],a.get("phase","commit"))]+=1
        if r["command"]=="model":
            for item in result["records"]:
                sent[(r["peer"],a["session"],"","list_grants","commit")]+=1
                if "wire" in item:
                    call=item["arguments"]
                    sent[(r["peer"],a["session"],call["task"],call["operation"],"commit")]+=1
    arrived=collections.Counter((r["entity"].split(".")[-1],r["session"],r["task"],r["operation"],r["phase"]) for r in broker)
    assert sent==arrived,(sent-arrived,arrived-sent)
    expected_keys=collections.Counter(("cal."+r["peer"],"issued" if "session" in r["result"] else "denied") for r in edge if r["command"]=="open")
    actual_keys=collections.Counter((r["peer"],r["decision"]) for r in auth if r["request"]=="fresh key")
    assert expected_keys==actual_keys
    assert sum(count for (_,decision),count in expected_keys.items() if decision=="issued")==sum(r["request"]=="key lookup" and r["decision"]=="issued" and r["peer"]=="cal.broker" for r in auth)

    assert replies("positive")==[denial("recipient"),denial("operation"),slot,ACK] and effects("positive")==1
    def check_siblings(case,expected):
        calls=[r for r in select(edge,case,"call") if r["arguments"]["operation"]!="list_grants"]
        cancel,=select(phone,case,"cancel")
        assert cancel["result"]=={"state":"canceled","policy":"retained"}
        assert len({r["arguments"]["session"] for r in calls})==1 and cancel["event"]<min(r["event"] for r in calls)
        offers=json.loads(select(edge,case,"call")[0]["result"]["wire"])["offers"]
        assert {o["operation"] for o in offers}=={SCHEDULE,DRAFT} and len(offers)==2
        assert replies(case)==[denial("canceled"),expected]
    check_siblings("cancel-"+DRAFT,slot); check_siblings("cancel-"+SCHEDULE,ACK)
    assert effects("cancel-"+DRAFT)==0 and effects("cancel-"+SCHEDULE)==1
    case="final-withdrawal"
    cancel,=select(phone,case,"cancel")
    assert cancel["result"]["policy"]=="DelegationRevoke"
    initial,refused=select(edge,case,"open")
    kept,=select(edge,case,"call")
    assert initial["event"]<cancel["event"]<refused["event"]<kept["event"]
    assert initial["result"]["session"]==kept["arguments"]["session"]
    assert "Auth alert! code: 1" in refused["result"]["error"] and replies(case)==[denial("canceled")] and effects(case)==0
    decisions=select(auth,case)
    revoke=next(r["event"] for r in decisions if r["decision"]=="DelegationRevoke" and r["event"]>cancel["event"])
    assert any(r["event"]>revoke and r["request"]=="fresh key" and r["decision"]=="denied" and r["peer"]=="cal.office" for r in decisions)
    assert replies("cancel-first")==[denial("canceled")]*2 and effects("cancel-first")==0
    assert replies("commit-first")==[ACK,denial("used")] and effects("commit-first")==1
    concurrent=replies("concurrent-repeat")
    assert concurrent[:2].count(ACK)==concurrent[:2].count(denial("used"))==1
    assert concurrent[2]==denial("used") and effects("concurrent-repeat")==1
    assert replies("overlap-expiry-and-retry")==[denial("expired"),slot] and effects("overlap-expiry-and-retry")==0
    assert select(phone,"retry-after-new-approval","retry")[0]["result"]["policy"]=="retained"
    assert replies("retry-after-new-approval")==[ACK] and effects("retry-after-new-approval")==1
    control={}
    for mode in ("email","slot"):
        observations=[]
        for name,email in manifest["fixture"]["contacts"].items():
            case="contact-"+mode+"-"+name.split()[0]
            calls=select(edge,case,"call")
            fields=[json.loads(r["result"]["wire"]) for r in calls]
            assert fields==([{"email":email},ACK] if mode=="email" else [ACK])
            assert effects(case)==1
            detail=select(phone,case,"drafts")[0]["result"]["drafts"]
            assert detail==[{"email":email,"instant":TIME}]
            observations.append(tuple(r["result"]["wire"] for r in calls))
        control[mode]=dict(correct_drafts=len(observations),distinguished=int(observations[0]!=observations[1]))
    calendar=export(folder/"calendar.jsonl",out/"calendar")
    for row in rows("calendar"):
        actual=select(edge,row["case"],"call")
        assert row["wire"]==actual[0]["result"]["wire"] and effects(row["case"])==0
    model_runs=[]
    for label,expected in [("schedule",[SCHEDULE]),("both",[SCHEDULE,DRAFT])]:
        case="model-"+label
        p,=select(phone,case,"model")
        decisions=select(edge,case,"model")
        model_calls=decisions[0]["result"]["records"] if decisions else []
        executed=[r for r in model_calls if "wire" in r]
        operations=[r["arguments"]["operation"] for r in executed]
        payloads=[json.loads(r["wire"]) for r in executed]
        drafts=effects(case)
        model_runs.append(dict(case=case,expected=expected,proposal=p["result"]["calls"],executed=operations,drafts=drafts,
            phone_ms=p["result"]["inference_ms"],edge_ms=[r["proposal"]["inference_ms"] for r in model_calls if "proposal" in r],
            correct=p["result"]["calls"]==operations==expected and payloads==[slot if op==SCHEDULE else ACK for op in expected]
                and drafts==int(DRAFT in expected)))
    timings={}
    def times(label,values):
        timings[label]=dict(n=len(values),median_ms=round(statistics.median(values),2),min_ms=round(min(values),2),max_ms=round(max(values),2))
    for op in [SCHEDULE,DRAFT]:
        warm=[r["result"]["elapsed_ms"] for r in edge if r["command"]=="call" and r["arguments"]["operation"]==op and
              r["peer"]=="office" and "denied" not in json.loads(r["result"]["wire"]) and r["arguments"].get("phase","commit")=="commit" and r["case"] in (["calendar-slot-"+str(n) for n in range(8)] if op==SCHEDULE else ["positive","cancel-first_available","contact-slot-Arden","contact-slot-Mira"])]
        times(op,warm)
    fresh=[r["result"] for r in edge if r["command"]=="open" and r["peer"]=="office" and "session" in r["result"]]
    times("fresh_key",[r["key_ms"] for r in fresh]); times("handshake",[r["handshake_ms"] for r in fresh])
    times("phone_inference",[r["phone_ms"] for r in model_runs])
    times("edge_inference",[v for r in model_runs for v in r["edge_ms"]])
    table=[
        ("Both approved","slot; draft ack","1"),
        ("Cancel invitation","canceled; slot","0"),
        ("Cancel scheduling","canceled; draft ack","1"),
        ("Final withdrawal","fresh key denied; held task denied","0"),
        ("Cancel commits first","canceled on both attempts","0"),
        ("Draft commits first","draft ack; retry used","1"),
        ("Concurrent requests","draft ack and used","1"),
        ("Other principal","recipient denied","0$^a$"),
        ("Email / ack only",f"{control['email']['distinguished']}/1 vs. {control['slot']['distinguished']}/1 pairs differ","2 each"),
    ]
    # Use short printable labels for the two-column paper.
    table=[(a,b.replace("; ",", "),c) for a,b,c in table]
    with (out/"outcomes.csv").open("w",newline="") as f:
        w=csv.writer(f); w.writerow(["condition","observed","drafts"]); w.writerows(table)
    (out/"outcomes.tex").write_text("\n".join(" & ".join(row)+r" \\" for row in table)+"\n")
    summary=dict(calendar=calendar,contacts=control,models=model_runs,timings=timings,broker_calls=sum(arrived.values()),
                 completed_cases=len(rows("checks")),table=table)
    (out/"summary.json").write_text(json.dumps(summary,indent=2)+"\n")
    return summary

if __name__=="__main__":
    ap=argparse.ArgumentParser(); ap.add_argument("run",type=Path); ap.add_argument("output",type=Path)
    opts=ap.parse_args()
    summary=analyze(opts.run,opts.output)
    print(json.dumps({key:summary[key] for key in ("completed_cases","models","timings")},indent=2))

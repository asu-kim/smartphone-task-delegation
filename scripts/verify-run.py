import json
import sys
from pathlib import Path

def verify(folder):
    rows=[json.loads(x) for x in (folder/"observations.jsonl").read_text().splitlines()]
    trace=[json.loads(x) for x in (folder/"auth-trace.jsonl").read_text().splitlines()]
    fresh=[x for x in rows if x["kind"]=="fresh"]
    assert {x["case"] for x in fresh}=={"before grant","fresh after revoke"}
    assert all(x["authReply"].endswith("code: 1") and not x["freshKey"] and x["helperPayload"] is None for x in fresh)
    for phase in ("pre-grant fresh request","post-revoke fresh request"):
        assert any(x["phase"]==phase and x["request"]=="group" and x["outcome"]=="denied" for x in trace), phase
    grant=[x for x in trace if x["phase"]=="grant and fresh redemption"]
    assert any(x.get("action")=="DelegationGrant" for x in grant)
    assert any(x["request"]=="key lookup" for x in grant)
    assert any(x["phase"]=="cancel and revoke" and x.get("action")=="DelegationRevoke" for x in trace)
    assert all(r["pass"] for r in rows if r["kind"]=="access")
    assert len([r for r in rows if r["kind"]=="model" and r["intent"]=="schedule"])==1
    assert len([r for r in rows if r["kind"]=="concurrent"])==1
    assert not any(r["kind"]=="failure" for r in rows)
    print("Verified fresh Auth denials, grant/revoke acknowledgments, peer lookup and device observations.")

if __name__=="__main__":
    verify(Path(sys.argv[1]))

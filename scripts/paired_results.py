"""Recompute the policy comparison from Auth, edge, broker and read-only SQLite observations."""
import argparse
import csv
import hashlib
import json
from collections import Counter
from pathlib import Path

SCHEDULE = "first_available"
DRAFT = "prepare_invitation"
OPS = (SCHEDULE, DRAFT)
SUCCESS = {SCHEDULE: {"slot": "11:00"}, DRAFT: {"draft": "prepared"}}
DENIED = {"denied": "canceled"}
POLICIES = ("selective", "service-wide")
LINKS = ("held", "reconnect")


class Traces:
    def __init__(self, folder):
        self.manifest = json.loads((folder/"manifest.json").read_text())
        self.data = {}
        for name, digest in self.manifest["evidence_sha256"].items():
            raw = (folder/name).read_bytes()
            assert hashlib.sha256(raw).hexdigest() == digest, name
            self.data[Path(name).stem] = [json.loads(line) for line in raw.splitlines()]

    def rows(self, stream, case, command=None):
        return [r for r in self.data[stream] if r["case"] == case and
                (command is None or r.get("command") == command)]


def grant_rows(trace, case, stage):
    return {r["arguments"]["task"]: r["result"] for r in trace.rows("phone", case, "snapshot")
            if r["arguments"]["stage"] == stage}


def live(row):
    return row["state"] == "approved" and row["checked_ms"] < row["expiry"]


def count_and_drafts(trace, case, stage, draft):
    count, = [r for r in trace.rows("phone", case, "count") if r["arguments"].get("stage") == stage]
    detail, = [r for r in trace.rows("phone", case, "drafts") if r["arguments"]["stage"] == stage]
    assert detail["arguments"]["task"] == draft
    return count["result"]["count"], detail["result"]["drafts"]


def connections(trace, case):
    opens = trace.rows("edge", case, "open")
    auth = trace.rows("auth", case)
    fresh = [r for r in auth if r["request"] == "fresh key"]
    lookups = [r for r in auth if r["request"] == "key lookup"]
    assert len(fresh) == len(opens)
    for i, (key, opened) in enumerate(zip(fresh, opens)):
        assert key["peer"] == "cal.office" and opened["peer"] == "office"
        assert opened["event"] < key["event"] and (i+1 == len(opens) or key["event"] < opens[i+1]["event"])
        if "session" in opened["result"]:
            assert key["decision"] == "issued"
        else:
            assert key["decision"] == "denied" and "Auth alert! code: 1" in opened["result"]["error"]
    assert len(lookups) == sum(k["decision"] == "issued" for k in fresh)
    assert all(k["peer"] == "cal.broker" and k["decision"] == "issued" for k in lookups)
    return opens, fresh


def broker_agreement(trace):
    def identity(peer, args):
        return (peer, args["session"], args["task"], args["operation"], args.get("phase", "commit"))
    sent, replies = Counter(), Counter()
    for r in trace.data["edge"]:
        args = r["arguments"]
        if r["command"] == "choose":
            args = dict(session=args["session"], task="", operation="list_grants")
            wire = r["result"]["offers_wire"]
        elif r["command"] == "call":
            wire = r["result"]["wire"]
        else:
            continue
        item = identity("cal."+r["peer"], args)
        sent[item] += 1
        replies[item+(wire,)] += 1
    assert sent == Counter(identity(r["entity"], r) for r in trace.data["broker-requests"]), "broker arrivals"
    assert replies == Counter(identity(r["entity"], r)+(r["wire"],) for r in trace.data["broker-decisions"]), "broker decisions"


def benchmark(trace, case, policy, link, regrant=False):
    base_case = case.removesuffix("-regrant")
    cancel, = trace.rows("phone", base_case, "cancel")
    handles = {r["arguments"]["operation"]: r["result"]["task"] for r in trace.rows("phone", base_case, "approve")}
    assert set(handles) == set(OPS) and len(set(handles.values())) == 2
    canceled, = [op for op in handles if handles[op] == cancel["arguments"]["task"]]
    survivor, = [op for op in handles if op != canceled]
    target, sibling = handles[canceled], handles[survivor]
    assert cancel["arguments"]["sibling"] == sibling and cancel["arguments"]["policy"] == policy
    approvals = grant_rows(trace, base_case, "approved")
    for op, task in handles.items():
        row = approvals[task]
        assert live(row) and row["recipient"] == "cal.office" and row["operation"] == op
        assert row["slots"] == "10:00,11:00,14:00"
    fixture, = trace.rows("phone", base_case, "fixture")
    assert fixture["result"]["bits"] == "101" and fixture["arguments"] == dict(mode="slot", mask=5, ttl=600000)
    before_access = grant_rows(trace, base_case, "before-access")[sibling]
    assert live(before_access) and before_access["expiry"] == approvals[sibling]["expiry"]
    assert grant_rows(trace, base_case, "after-cancel")[target]["state"] == "canceled"
    base_opens = trace.rows("edge", base_case, "open")
    initial = base_opens[0]["result"]["session"]
    offered, = [r for r in trace.rows("edge", base_case, "call") if r["arguments"]["operation"] == "list_grants"]
    assert offered["arguments"]["session"] == initial and offered["event"] < cancel["event"]
    assert json.loads(offered["result"]["wire"])["offers"] == [dict(task=handles[op], operation=op) for op in OPS]
    opens, keys = connections(trace, case)
    attempts = [r for r in trace.rows("edge", case, "call") if r["arguments"]["operation"] != "list_grants"]
    auth = trace.rows("auth", case)
    policies = [r for r in auth if r["request"] == "policy"]
    assert all((r["subject"], r["target"]) == ("Office", "Schedule") for r in policies)
    if regrant:
        action, = trace.rows("phone", case, "regrant")
        assert action["arguments"]["task"] == sibling and action["result"]["policy"] == "DelegationGrant"
        assert [r["decision"] for r in policies if action["event"] < r["event"] < opens[0]["event"]] == ["DelegationGrant"]
        assert live(grant_rows(trace, case, "before-regrant")[sibling])
        assert opens[0]["result"].get("session") != initial and len(opens) == 1
        access = opens[0]
    else:
        assert [r["decision"] for r in policies if r["event"] < cancel["event"]] == ["DelegationGrant"]
        access = opens[1] if len(opens) > 1 else None
        boundary = access or attempts[0]
        actions = [r["decision"] for r in policies if cancel["event"] < r["event"] < boundary["event"]]
        assert actions == (["DelegationRevoke"] if policy == "service-wide" else [])
        assert cancel["result"] == dict(state="canceled", policy="DelegationRevoke" if policy == "service-wide" else "retained")
        checked, = [r for r in trace.rows("phone", case, "snapshot") if r["arguments"]["stage"] == "before-access"]
        assert cancel["event"] < checked["event"] < boundary["event"]
        assert not any(r["decision"] == "DelegationGrant" and r["event"] > cancel["event"] for r in policies)
        if link in ("held", "choice"):
            assert len(opens) == 1 and not trace.rows("edge", case, "close")
        elif link == "reconnect":
            closed, = trace.rows("edge", case, "close")
            assert closed["arguments"]["session"] == initial and closed["result"]["status"] == "closed"
            assert len(opens) == 2 and cancel["event"] < closed["event"] < access["event"]
        elif link == "restart":
            stopped, started = trace.rows("restart", case)
            restored = grant_rows(trace, case, "restored")
            assert stopped["pid_before"].isdigit() and stopped["pid_after_stop"] == ""
            assert started["pid_after_start"].isdigit() and started["pid_after_start"] != stopped["pid_before"]
            listen, = trace.rows("phone", case, "listen")
            assert cancel["event"] < stopped["event"] < listen["event"] < started["event"] < access["event"]
            assert restored[target]["state"] == "canceled" and live(restored[sibling]) and len(opens) == 2
        if link == "choice":
            choice, = trace.rows("edge", case, "choose")
            picked = choice["result"]
            assert choice["arguments"]["session"] == initial and choice["event"] < cancel["event"]
            assert json.loads(picked["offers_wire"]) == json.loads(offered["result"]["wire"])
            assert json.loads(picked["proposal"]["raw"])["tool"] == picked["proposal"]["operation"] == canceled
            assert picked["arguments"] == dict(task=target, operation=canceled)
    session = access["result"].get("session") if access else initial
    if access and session:
        assert session != initial
    if session:
        assert [r["arguments"] for r in attempts] == [
            dict(session=session, task=handles[op], operation=op, phase="commit") for op in (canceled, survivor)]
        checked, = [r for r in trace.rows("phone", case, "snapshot") if r["arguments"]["stage"] == "before-redemption"]
        assert live(checked["result"]) and checked["arguments"]["task"] == sibling
        assert attempts[0]["event"] < checked["event"] < attempts[1]["event"]
    else:
        assert not attempts
    wires = [r["result"]["wire"] for r in attempts]
    payloads = [json.loads(wire) for wire in wires]
    start, empty = count_and_drafts(trace, case, "before-regrant" if regrant else "approved", handles[DRAFT])
    end, rows = count_and_drafts(trace, case, "outcome", handles[DRAFT])
    states = grant_rows(trace, case, "outcome")
    assert not empty and end-start == len(rows) and states[target]["state"] == "canceled"
    return dict(case=case, policy=policy, link=link, canceled=canceled, survivor=survivor,
                grants=handles, initial_session=initial, session=session, cancel_policy=cancel["result"]["policy"],
                fresh=keys[-1]["decision"] if access else None, open_error=access["result"].get("error") if access else None,
                wires=wires, denied=bool(payloads and payloads[0] == DENIED),
                completed=bool(payloads and payloads[1] == SUCCESS[survivor]), sibling_state=states[sibling]["state"],
                draft_delta=end-start, drafts=rows)


def protected(trace, case, link, canceled):
    calls = trace.rows("edge", case, "call")
    offers = [r for r in calls if r["arguments"]["operation"] == "list_grants"]
    initial = {o["operation"]: o["task"] for o in json.loads(offers[0]["result"]["wire"])["offers"]}
    survivor, = [op for op in OPS if op != canceled]
    owner = trace.rows("owner", case)
    assert owner[-1]["canceled"] == initial[canceled] and owner[-1]["event"] < offers[-1]["event"]
    # API 37 AVD: system Contact Picker. Galaxy S23 (API 33): Samsung Contacts, selected by name or address.
    assert any(r["package"] in ("com.android.contactspicker", "com.samsung.android.app.contacts")
               and r["control"] in ("Mira Finch", "mira.finch@example.invalid") for r in owner)
    assert json.loads(offers[-1]["result"]["wire"])["offers"] == [dict(task=initial[survivor], operation=survivor)]
    opens, keys = connections(trace, case)
    assert len(opens) == (2 if link == "reconnect" else 1)
    old = opens[0]["result"]["session"]
    current = opens[-1]["result"].get("session")
    if link == "reconnect":
        closed = trace.rows("edge", case, "close")[0]
        assert closed["arguments"]["session"] == old and offers[-1]["event"] < closed["event"] < opens[1]["event"]
        assert current != old
    actions = [r for r in trace.rows("auth", case) if r["request"] == "policy" and r["event"] < offers[-1]["event"]]
    assert [(r["subject"],r["target"],r["decision"]) for r in actions] == [("Office","Schedule","DelegationGrant")]
    tasks = [r for r in calls if r["arguments"]["operation"] != "list_grants"]
    assert tasks[0]["arguments"] == dict(session=old, task=initial[DRAFT], operation=DRAFT, phase="preview")
    assert tasks[0]["event"] < owner[-1]["event"] and json.loads(tasks[0]["result"]["wire"]) == {"denied":"operation"}
    assert [r["arguments"] for r in tasks[1:]] == [
        dict(session=current, task=initial[op], operation=op, phase="commit")
        for op in ((canceled,survivor,survivor) if current else ())]
    before, after = trace.rows("database", case)
    assert before["task"] == after["task"] == initial[DRAFT] and not before["drafts"]
    wires = [r["result"]["wire"] for r in tasks[1:]]
    payloads = [json.loads(wire) for wire in wires]
    return dict(case=case, policy="selective", link=link, canceled=canceled, survivor=survivor, grants=initial,
                initial_session=old, session=current, fresh=keys[-1]["decision"] if link == "reconnect" else None,
                wires=wires, denied=bool(payloads and payloads[0] == DENIED),
                completed=bool(payloads and payloads[1] == SUCCESS[survivor]),
                retry=payloads[-1] if payloads else None, draft_delta=after["total"]-before["total"], drafts=after["drafts"])


def analyze(folder, out):
    trace, protected_trace = Traces(folder), Traces(folder/"protected")
    out.mkdir(parents=True, exist_ok=True)
    cases, problems = [], []
    def check(label, action, *args):
        try:
            return action(*args)
        except (AssertionError, ValueError, KeyError, IndexError) as e:
            import traceback
            problems.append(f"{label}: {type(e).__name__} at {traceback.extract_tb(e.__traceback__)[-1].line}: {e}")
    check("benchmark transport", broker_agreement, trace)
    fixture = trace.manifest["fixture"]
    for source in (trace, protected_trace):
        problems.extend(r["case"]+": "+r["message"] for r in source.data.get("errors", []))
    for link in LINKS:
        for op in OPS:
            for policy in POLICIES:
                case = f"{policy}-{link}-{op}"
                cases.append(check(case, benchmark, trace, case, policy, link))
                if trace.rows("phone", case+"-regrant"):
                    cases.append(check(case+"-regrant", benchmark, trace, case+"-regrant", policy, "regrant", True))
            case = f"protected-{link}-{op}"
            cases.append(check(case, protected, protected_trace, case, link, op))
    for case, link in [("selective-restart-"+SCHEDULE, "restart"), ("selective-stale-choice", "choice")]:
        cases.append(check(case, benchmark, trace, case, "selective", link))
    cases = [r for r in cases if r is not None]
    unique = [r for r in cases if r["link"] != "regrant"]
    if len(set(t for r in unique for t in r["grants"].values())) != len(unique)*2:
        problems.append("Reused trial grant")
    if len({r["initial_session"] for r in unique}) != len(unique):
        problems.append("Reused initial session")
    for r in cases:
        connected = r["policy"] != "service-wide" or r["link"] != "reconnect"
        expected_key = ("issued" if connected else "denied") if r["link"] in ("reconnect","restart","regrant") else None
        expected_draft = connected and r["survivor"] == DRAFT
        contact = "Mira Finch" if r["case"].startswith("protected-") else "Arden Vale"
        rows = [dict(email=fixture["contacts"][contact], instant=fixture["fixed_invitation_time"])] if expected_draft else []
        if (r["denied"],r["completed"],r["fresh"],r["draft_delta"],r["drafts"]) != (connected,connected,expected_key,int(expected_draft),rows):
            problems.append(r["case"]+": outcome differs from contract")
        if "sibling_state" in r and r["sibling_state"] != ("used" if connected else "approved"):
            problems.append(r["case"]+": unexpected surviving grant state")
        if "retry" in r and r["retry"] != {"denied":"used"}:
            problems.append(r["case"]+": unexpected retry")
    if sum(r["link"] == "regrant" for r in cases) != 2:
        problems.append("Missing explicit regrant observations")
    matrix, tex = [], []
    for link in LINKS:
        for policy in POLICIES:
            cells = [r for r in cases if r["link"] == link and r["policy"] == policy and not r["case"].startswith("protected-")]
            n = len(cells)
            keys = sum(r["fresh"] is not None for r in cells)
            issued = sum(r["fresh"] == "issued" for r in cells)
            reached = sum(r["session"] is not None for r in cells)
            denied = sum(r["denied"] for r in cells)
            completed = sum(r["completed"] for r in cells)
            matrix.append(dict(policy=policy, session=link, trials=n, keys_requested=keys, keys_issued=issued,
                               broker_reached=reached, canceled_denied=denied, sibling_completed=completed,
                               draft_delta=sum(r["draft_delta"] for r in cells)))
            tex.append(" & ".join([policy.capitalize(), "Held" if link=="held" else "New",
                                   f"{issued}/{keys}" if keys else "--", f"{denied}/{reached}" if reached else "--",
                                   f"{completed}/{n}"])+r" \\")
    with (out/"comparison.csv").open("w", newline="") as f:
        writer=csv.DictWriter(f, fieldnames=list(matrix[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(matrix)
    (out/"comparison.tex").write_text("\n".join(tex)+"\n")
    (out/"summary.json").write_text(json.dumps(dict(matrix=matrix,trials=cases,problems=problems),indent=2)+"\n")
    if problems:
        raise SystemExit("\n".join(problems))
    print((out/"comparison.csv").read_text(), end="")
    print(f"Verified {len(cases)} observations including protected, restart, model choice and separate regrants.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("folder", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    analyze(args.folder, args.output)

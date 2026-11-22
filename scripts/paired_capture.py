"""Independent two-grant trials. Record unexpected decisions before checking the contract offline."""
import subprocess

from office_runtime import PREFIX, models

SCHEDULE = "first_available"
DRAFT = "prepare_invitation"


def snapshot(study, task, stage, require_live=False):
    row = study.p("snapshot", task=task, stage=stage)
    if require_live and not (row["state"] == "approved" and row["checked_ms"] < row["expiry"]):
        raise ValueError(f"Sibling ineligible at {stage}: {row}")


def observe(study, handles, stage):
    for task in handles.values():
        snapshot(study, task, stage)
    study.p("drafts", task=handles[DRAFT], stage=stage)
    study.p("count", stage=stage)


def restart_broker(study, device):
    package = PREFIX + "broker"
    old_pid = device.output("shell", "pidof", package)
    device.command("shell", "am", "force-stop", package)
    stopped = device.command("shell", "sh", "-c", f"'pidof {package} || true'", capture_output=True, text=True)
    study.rec.row("restart", action="am force-stop", package=package, pid_before=old_pid,
                  pid_after_stop=stopped.stdout.strip())
    if not old_pid or stopped.stdout.strip():
        raise RuntimeError("Broker process did not stop")
    device.command("shell", "am", "start", "-W", "-n", package + "/.BrokerActivity", stdout=subprocess.DEVNULL)
    study.p("listen")
    study.rec.row("restart", action="am start -W BrokerActivity and assistant bind/ready",
                  pid_after_start=device.output("shell", "pidof", package))


def trial(study, device, policy, link, canceled):
    case = f"{policy}-{link}-{canceled}" if canceled else "selective-stale-choice"
    study.case(case)
    handles = {}
    sessions = []
    try:
        study.fixture()
        for operation in (SCHEDULE, DRAFT):
            handles[operation] = study.approve(operation)
        initial = study.session()
        sessions.append(initial)
        offers = study.offered(initial)
        if {o["operation"]: o["task"] for o in offers} != handles or len(offers) != 2:
            raise ValueError("Established session did not list exactly the two new grants")
        observe(study, handles, "approved")
        if link == "choice":
            selection = study.edge("choose", session=initial)
            saved = selection["arguments"]
            if saved not in offers:
                raise ValueError(f"Model did not select an offered task: {selection}")
            canceled = saved["operation"]
        else:
            saved = dict(task=handles[canceled], operation=canceled)
        survivor = DRAFT if canceled == SCHEDULE else SCHEDULE
        sibling = handles[survivor]
        study.p("cancel", task=saved["task"], sibling=sibling, policy=policy)
        snapshot(study, saved["task"], "after-cancel")
        snapshot(study, sibling, "before-access", require_live=True)
        active = initial
        if link in ("reconnect", "restart"):
            if link == "restart":
                restart_broker(study, device)
                snapshot(study, saved["task"], "restored")
                snapshot(study, sibling, "restored", require_live=True)
            else:
                study.edge("close", session=initial)
            sessions.remove(initial)
            opened = study.edge("open")
            active = opened.get("session")
            if active:
                sessions.append(active)
        if active:
            study.edge("call", session=active, **saved, phase="commit")
            snapshot(study, sibling, "before-redemption", require_live=True)
            study.edge("call", session=active, task=sibling, operation=survivor, phase="commit")
        observe(study, handles, "outcome")

        # Begin a separate, labeled observation only after capturing the denied trial's DB outcome.
        if policy == "service-wide" and not active and "Auth alert! code: 1" in opened.get("error", ""):
            study.case(case + "-regrant")
            observe(study, handles, "before-regrant")
            study.p("regrant", task=sibling)
            restored = study.session()
            sessions.append(restored)
            study.edge("call", session=restored, **saved, phase="commit")
            snapshot(study, sibling, "before-redemption", require_live=True)
            study.edge("call", session=restored, task=sibling, operation=survivor, phase="commit")
            observe(study, handles, "outcome")
    except Exception as error:
        study.rec.row("errors", message=str(error))
        print(f"{study.rec.case}: {error}", flush=True)
    finally:
        study.rec.trace()
        study.rec.case = case + "-cleanup"
        for session in sessions:
            study.edge("close", session=session)
        for task in handles.values():
            if study.p("state", task=task)["state"] == "approved":
                study.p("cancel", task=task)
        study.p("retry")


def run(study, device):
    for link in ("held", "reconnect"):
        for canceled in (SCHEDULE, DRAFT):
            for policy in ("selective", "service-wide"):
                trial(study, device, policy, link, canceled)
    trial(study, device, "selective", "restart", SCHEDULE)
    with models(device):
        trial(study, device, "selective", "choice", None)

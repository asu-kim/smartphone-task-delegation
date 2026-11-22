"""Repeat the selective matrix through owner controls on the protected debug APK."""
import argparse
import datetime
import json
import os
import subprocess
import sys
import tempfile
import time
import uuid
from contextlib import closing
from pathlib import Path

from device import Device, PREFIX, ROOT, SDK
from manifest import sha, source_commit, source_digest
from office_capture import DRAFT, SCHEDULE, Recording, Study
from office_runtime import Edge, forwarding

CHECK = ROOT / "evidence/office-protected"
sys.path.insert(0, str(CHECK))
from check import tap


def install_reader(device, package):
    java = Path(os.environ.get("STUDIO_JDK", "/Applications/Android Studio.app/Contents/jbr/Contents/Home"))
    platform = SDK / "platforms/android-37.0/android.jar"
    with tempfile.TemporaryDirectory() as directory:
        tmp = Path(directory)
        subprocess.run([java/"bin/javac", "--release", "8", "-Xlint:-options", "-classpath", platform,
                        "-d", tmp, CHECK/"DraftRead.java"], check=True)
        subprocess.run([SDK/"build-tools/36.0.0/d8", "--lib", platform, "--output", tmp/"read.jar",
                        tmp/"DraftRead.class"], env={**os.environ, "JAVA_HOME": str(java)}, check=True)
        name = "read-" + uuid.uuid4().hex + ".jar"
        device.write(package, name, (tmp/"read.jar").read_bytes())
    device.command("shell", "run-as", package, "chmod", "400", "files/"+name)
    return name


def run_cell(study, device, reader, link, canceled):
    broker, assistant = PREFIX+"broker", PREFIX+"assistant"
    study.rec.trace()
    study.rec.case = f"protected-{link}-{canceled}"
    print(study.rec.case, flush=True)
    # NEW_TASK | CLEAR_TASK opens the fixture controls even if the assistant topped the previous task.
    # This resets the activity stack and preserves the broker's application data.
    device.command("shell", "am", "start", "-W", "-f", "0x10008000", "-n", broker+"/.BrokerActivity",
                   stdout=subprocess.DEVNULL)
    for package, label in [(broker, "Prepare office calendar"), (broker, "Open scheduling assistant"),
                           (assistant, "Review office scheduling"), (broker, "Approve one use"),
                           (assistant, "Review office invitation"), (broker, "Choose contact email"),
                           ("com.android.contactspicker", "Mira Finch"), ("com.android.contactspicker", "Done"),
                           (broker, "Approve one use")]:
        tap(device, package, label)
        study.rec.row("owner", package=package, control=label)
    session = study.session()
    offers = study.offered(session)
    handles = {o["operation"]: o["task"] for o in offers}
    if len(offers) != 2 or set(handles) != {SCHEDULE, DRAFT}:
        raise ValueError("Expected two fresh protected approvals")
    sibling = DRAFT if canceled == SCHEDULE else SCHEDULE
    draft = str(uuid.UUID(handles[DRAFT]))

    def inspect(stage):
        cmd = f"run-as {broker} sh -c 'CLASSPATH=$PWD/files/{reader} app_process / DraftRead {draft}'"
        study.rec.row("database", task=draft, stage=stage, **json.loads(device.output("shell", cmd)))

    inspect("before")
    study.edge("call", session=session, task=draft, operation=DRAFT, phase="preview")
    label = "Cancel "+canceled+" "+handles[canceled][:8]
    tap(device, assistant, label)
    study.rec.row("owner", package=assistant, control=label, canceled=handles[canceled])
    until = time.monotonic()+10
    while study.offered(session) != [{"task": handles[sibling], "operation": sibling}]:
        if time.monotonic() > until:
            raise ValueError("Owner cancellation did not leave the requested sibling available")
        time.sleep(.1)
    study.rec.trace()
    if link == "reconnect":
        study.edge("close", session=session)
        opened = study.edge("open")
        session = opened.get("session")
    if session:
        for op in (canceled, sibling, sibling):
            study.edge("call", session=session, task=handles[op], operation=op, phase="commit")
        study.edge("close", session=session)
    inspect("after")
    study.rec.trace()


def main(out):
    if os.environ.get("OFFICE_STUDY") != "1":
        raise SystemExit("Select OFFICE_STUDY=1 for the isolated Auth")
    out.mkdir(parents=True, exist_ok=False)
    device = Device()
    broker = PREFIX+"broker"
    assert "FixtureService" not in device.output("shell", "dumpsys", "package", broker)
    apk = device.output("shell", "pm", "path", broker).split("package:",1)[1]
    installed = device.output("shell", "sha256sum", apk).split()[0]
    assert installed == sha(ROOT/"broker/build/outputs/apk/debug/broker-debug.apk")
    digest = source_digest()
    rec = Recording(out)
    reader = install_reader(device, broker)
    started = datetime.datetime.now(datetime.timezone.utc).isoformat()
    try:
        with forwarding(device, 24980) as port, closing(Edge("office", port)) as peer:
            study = Study(rec, None, peer, None)
            for link in ("held", "reconnect"):
                for canceled in (SCHEDULE, DRAFT):
                    try:
                        run_cell(study, device, reader, link, canceled)
                    except Exception as error:
                        rec.row("errors", message=str(error))
                        print(f"{rec.case}: {error}", flush=True)
    finally:
        rec.trace()
        rec.auth.close()
        device.command("shell", "run-as", broker, "rm", "files/"+reader)
        manifest = dict(**source_commit(digest), source_sha256=digest, variant="protected debug",
                        started_utc=started, finished_utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),
                        device=dict(avd=device.avd, api=device.prop("ro.build.version.sdk"), abi=device.prop("ro.product.cpu.abi")),
                        broker_apk_sha256=installed, reader_sha256=sha(CHECK/"DraftRead.java"),
                        evidence_sha256={p.name: sha(p) for p in sorted(out.glob("*.jsonl"))})
        (out/"manifest.json").write_text(json.dumps(manifest, indent=2)+"\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("output", type=Path)
    main(parser.parse_args().output)

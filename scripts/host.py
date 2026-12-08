"""Provision and start the experiment's loopback-only SST Auth."""
import fcntl
import json
import os
import re
import secrets
import signal
import socket
import subprocess as sp
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OFFICE = os.environ.get("OFFICE_STUDY") == "1"
LOCAL = ROOT / ".local" / ("office" if OFFICE else "")
UP = LOCAL / "iotauth"
REV = "9831f2c044f5b63a93c20fab59f1e7fa4ed48c13"
PORT = 25970 if OFFICE else 24970
ROLES = {"assistant": "Assistant", "helper": "Helper", "broker": "Schedule"}
REMOTE = {"office": "Office", "visitor": "Office"} if OFFICE else {}
PREFIXES = dict(ROLES, **{role: role.capitalize() for role in REMOTE})
os.umask(0o077)
LOCAL.mkdir(mode=0o700, parents=True, exist_ok=True)
LOCAL.chmod(0o700)


def run(*args, cwd=ROOT, **kwargs):
    return sp.run(args, cwd=cwd, check=True, **kwargs)


def graph():
    sample = json.loads((UP / "examples/configs/privilege.graph").read_text())
    auth = dict(sample["authList"][0], tcpPort=PORT, authPort=PORT+1, udpPort=PORT+2,
                callbackPort=PORT+3, contextualCallbackEnabled=False)
    entities = []
    for role, group in {**ROLES, **REMOTE}.items():
        entity = dict(sample["entityList"][0], name="cal."+role, credentialPrefix=PREFIXES[role],
                      group=group, netName="cal", backupToAuthIds=[], maxSessionKeysPerRequest=1)
        entities.append(entity)
    privileges = [dict(privilegeType="Delegation"+action, privilegedGroup="Assistant",
                       subjectGroup=subject, objectGroup="Schedule", validity="1*day")
                  for action in ("Grant", "Revoke") for subject in (["Helper", "Office"] if OFFICE else ["Helper"])]
    policy = dict(RequestingGroup="Assistant", TargetType="Group", Target="Schedule",
                  MaxNumSessionKeyOwners=2, SessionCryptoSpec="AES-128-CBC:SHA256",
                  AbsoluteValidity="1*hour", RelativeValidity="1*hour", Expiration="Infinity",
                  IsDelegated=0)
    return dict(authList=[auth], authTrusts=[], assignments={e["name"]:101 for e in entities},
                entityList=entities, privilegeList=privileges, filesharingLists=[], commPolicies=[policy])


def input_tree():
    if not UP.exists():
        run("git", "clone", "--quiet", "--depth", "1", "--branch", "v2.1.0",
            str(ROOT/".local/iotauth") if OFFICE and (ROOT/".local/iotauth/.git").exists() else "https://github.com/iotauth/iotauth.git", str(UP))
    assert sp.check_output(["git", "rev-parse", "HEAD"], cwd=UP, text=True).strip() == REV
    # Apply only the tracked, reviewable portability changes to this private build.
    patch = ROOT / "sst/loopback.patch"
    if sp.run(["git", "apply", "--check", str(patch)], cwd=UP, capture_output=True).returncode == 0:
        run("git", "apply", str(patch), cwd=UP)
    else:
        run("git", "apply", "--reverse", "--check", str(patch), cwd=UP)
    if OFFICE:
        audit = ROOT/"sst/office-audit.patch"
        if sp.run(["git","apply","--check",str(audit)],cwd=UP,capture_output=True).returncode == 0:
            run("git","apply",str(audit),cwd=UP)
        else:
            run("git","apply","--reverse","--check",str(audit),cwd=UP)
    if not (ROOT/"sst/node_modules/.bin/esbuild").exists():
        run("npm", "ci", "--no-audit", "--no-fund", cwd=ROOT/"sst")
    os.environ["NODE_PATH"] = str(ROOT/"sst/node_modules")
    java = os.environ.get("AUTH_JAVA_HOME")
    if not java:
        jdk = Path("/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home")
        java = str(jdk) if jdk.exists() else os.environ.get("JAVA_HOME")
    if java:
        os.environ["JAVA_HOME"] = java
        os.environ["PATH"] = java+"/bin:"+os.environ["PATH"]


def provision():
    document = LOCAL / "calendar.graph"
    document.write_text(json.dumps(graph(), indent=2))
    if not (LOCAL/"provisioned").exists():
        # Generation writes only to the dedicated checkout. Capture upstream verbose output locally.
        password = secrets.token_hex(20)
        (LOCAL/"auth.pass").write_text(password)
        with (LOCAL/"provision.log").open("w") as log:
            kw = dict(stdout=log, stderr=sp.STDOUT)
            run("mvn", "-q", "-DskipTests", "package", cwd=UP/"auth", **kw)
            for script, args in [("credentialGenerator", [password]), ("authConfigGenerator", [])]:
                run("node", script+".js", str(document), *args, cwd=UP/"examples", **kw)
            run("java", "-jar", "example-auth-db-generator/target/init-example-auth-db-jar-with-dependencies.jar",
                "-i", "101", "-d", "1", cwd=UP/"auth", **kw)
        (LOCAL/"provisioned").touch()
        if OFFICE:
            (LOCAL/"audited").touch()
    if OFFICE and not (LOCAL/"audited").exists():
        # Upgrade this isolated research Auth while retaining its credentials and database.
        with (LOCAL/"provision.log").open("a") as log:
            run("mvn","-q","-DskipTests","package",cwd=UP/"auth",stdout=log,stderr=sp.STDOUT)
        stop()
        (LOCAL/"audited").touch()


def bundle_client():
    (LOCAL/"assets").mkdir(exist_ok=True)
    run(str(ROOT/"sst/node_modules/.bin/esbuild"), "sst/transport.cjs", "--bundle",
        "--platform=node", "--format=cjs", "--outfile=.local/assets/transport.cjs", "--log-level=warning")


def started():
    pid_file = LOCAL/"auth.pid"
    if not pid_file.exists():
        return False
    pid = pid_file.read_text().strip()
    if not pid.isdecimal() or int(pid) <= 1:
        return False
    args = sp.run(["ps", "-p", pid, "-o", "command="], capture_output=True, text=True).stdout
    jar = UP/"auth/auth-server/target/auth-server-jar-with-dependencies.jar"
    return args.rstrip().endswith(f" -jar {jar} -p ../properties/exampleAuth101.properties")


def stop():
    pid_file = LOCAL/"auth.pid"
    if started():
        pid = int(pid_file.read_text())
        try:
            os.kill(pid, signal.SIGTERM)
        except ProcessLookupError:
            pass
        for _ in range(100):
            if not started():
                break
            time.sleep(.1)
        else:
            raise RuntimeError(f"Auth PID {pid} did not exit after SIGTERM.")
    pid_file.unlink(missing_ok=True)


def start():
    if not started():
        with socket.socket() as sock:
            if sock.connect_ex(("127.0.0.1", PORT)) == 0:
                raise RuntimeError("Research Auth port is occupied by another process.")
        # Supplying the password on stdin keeps it out of process listings.
        with (LOCAL/"auth.log").open("ab") as log:
            proc = sp.Popen(["java", "-Djava.awt.headless=true", "-jar", str(UP/"auth/auth-server/target/auth-server-jar-with-dependencies.jar"),
                             "-p", "../properties/exampleAuth101.properties"], cwd=UP/"auth/auth-server",
                            stdin=sp.PIPE, stdout=log, stderr=log, start_new_session=True)
            (LOCAL/"auth.pid").write_text(str(proc.pid))
            proc.stdin.write(b"y\n"+(LOCAL/"auth.pass").read_bytes()+b"\n")
            proc.stdin.close()
    for _ in range(100):
        try:
            with socket.create_connection(("127.0.0.1", PORT), .2) as sock:
                if sock.recv(1) == bytes([0]):
                    return
        except OSError:
            pass
        time.sleep(.1)
    raise RuntimeError("Auth failed its SST hello. Inspect .local/auth.log.")


def prepare():
    input_tree()
    provision()
    start()
    evidence=LOCAL/"upstream-example.json"
    if not evidence.exists():
        from host_example import example
        evidence.write_text(json.dumps(example(),indent=2)+"\n")


def run_study(command):
    # Keep the caller's Gradle environment separate from the Auth JDK.
    study_env = os.environ.copy()
    child = None

    def interrupt(signum, frame):
        if child is not None:
            try:
                os.killpg(child.pid, signum)
            except ProcessLookupError:
                pass
        raise SystemExit(128 + signum)

    try:
        for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
            signal.signal(sig, interrupt)
        prepare()
        child = sp.Popen(command, env=study_env, start_new_session=True)
        code = child.wait()
        return code if code >= 0 else 128 - code
    finally:
        for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
            signal.signal(sig, signal.SIG_IGN)
        if child is not None:
            child.wait()
        stop()


if __name__ == "__main__":
    with (LOCAL/"host.lock").open("a") as lock:
        # Serialize users of this Auth through capture and shutdown.
        fcntl.flock(lock, fcntl.LOCK_EX)
        if sys.argv[1:2] == ["--run"]:
            sys.exit(run_study(sys.argv[2:]))
        prepare()

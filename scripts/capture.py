import json
import sys
import subprocess as sp
from pathlib import Path
from device import Device, ROOT, LOCAL, PREFIX, ADB

def capture(folder):
    d=Device()
    folder.mkdir(parents=True,exist_ok=True)
    (folder/"identities.json").write_text(json.dumps(d.identities(),indent=2)+"\n")
    apk=next((ROOT/"assistant/build/outputs/apk/androidTest/benchmark").glob("*.apk"))
    d.command("install","-r","-t",str(apk))
    trace=[]
    phase="setup"
    final_lines=[]
    with (LOCAL/"auth.log").open("rb") as source:
        source.seek(0,2)
        with sp.Popen([ADB,"-s",d.serial,"shell","am","instrument","-w","-r",
                       PREFIX+"assistant.test/org.example.calendar.study.StudyRunner"],
                      stdout=sp.PIPE,stderr=sp.STDOUT,text=True,bufsize=1) as proc:
            for line in proc.stdout:
                if line.startswith("INSTRUMENTATION_STATUS: phase="):
                    trace.extend(dict(phase=phase,**row) for row in redact(source.read().decode(errors="replace")))
                    phase=line.strip().split("=",1)[1]
                    print(phase,flush=True)
                elif not line.startswith("INSTRUMENTATION_STATUS"):
                    final_lines.append(line)
            proc.wait()
            trace.extend(dict(phase=phase,**row) for row in redact(source.read().decode(errors="replace")))
    r="".join(final_lines).strip()
    print(r,flush=True)
    (folder/"instrumentation.txt").write_text(r+"\n")
    data=d.output("exec-out","run-as",PREFIX+"assistant","cat","files/observations.jsonl")
    (folder/"observations.jsonl").write_text(data+"\n")
    (folder/"auth-trace.jsonl").write_text("".join(json.dumps(row)+"\n" for row in trace))
    return r

def redact(log):
    # Keep the order of authenticated requests and policy decisions, discarding keys, nonces and addresses.
    import re
    threads={}
    rows=[]
    for line in log.splitlines():
        match=re.match(r"\[([^]]+)\].*? - (.*)",line)
        if not match: continue
        thread,msg=match.groups()
        if "Received JSON: " in msg and "SessionKeyReqMessage" in line:
            purpose=json.loads(msg.split("Received JSON: ",1)[1])
            if "group" not in purpose and "keyId" not in purpose: continue
            row={"request":"group" if "group" in purpose else "key lookup","outcome":"received"}
            if "group" in purpose: row["target"]=purpose["group"]
            threads[thread]=row
            rows.append(row)
        elif "communicationPolicyStr:" in msg:
            action=json.loads(msg.split("communicationPolicyStr:",1)[1].strip())
            if action and action.get("action") in ("DelegationGrant","DelegationRevoke"):
                rows.append({"request":"privilege","action":action["action"],"subject":"Helper","target":"Schedule","outcome":"acknowledged"})
        elif thread in threads and ("Unrecognized Purpose" in msg or "Invalid session key target" in msg or "INVALID_SESSION_KEY_REQ" in msg):
            threads[thread]["outcome"]="denied"
    return rows

if __name__=="__main__":
    run_dir=Path(sys.argv[1]) if len(sys.argv)>1 else LOCAL/"trial"
    result=capture(run_dir)
    if "Calendar trials finished with 0 failure(s)." not in result:
        sys.exit(1)

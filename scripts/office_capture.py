"""Drive the two remote tasks and retain the three observation points independently."""
import argparse
import contextlib
import datetime
import json
import os
import platform
import re
import subprocess as sp
import time
from pathlib import Path
from compare import oracle
from manifest import sha, source_commit, source_digest
from office_runtime import Device, Edge, Phone, LOCAL, PREFIX, ROOT, forwarding, models

SCHEDULE="first_available"
DRAFT="prepare_invitation"
NAMES={"Arden Vale":"arden.vale@example.invalid","Mira Finch":"mira.finch@example.invalid"}
TIME="2027-04-12T11:00:00Z"

class Recording:
    def __init__(self, folder):
        self.folder=folder
        self.case="setup"
        self.auth=(LOCAL/"auth.log").open()
        self.auth.seek(0,2)
        self.threads={}
        self.policies={}
        self.event=0
    def row(self, stream, **fields):
        self.event+=1
        with (self.folder/(stream+".jsonl")).open("a") as out:
            out.write(json.dumps(dict(case=self.case,event=self.event,**fields),separators=(",",":"))+"\n")
    def trace(self):
        for line in self.auth.readlines():
            match=re.match(r"\[([^]]+)\].*? - (.*)",line)
            if not match: continue
            thread,msg=match.groups()
            if "SessionKeyReqMessage" in line and "Received JSON: " in msg:
                target=json.loads(msg.split("Received JSON: ",1)[1])
                if "group" in target or "keyId" in target:
                    self.threads[thread]={"request":"fresh key" if "group" in target else "key lookup"}
                elif target.get("privilegeType") in ("DelegationGrant","DelegationRevoke"):
                    self.policies[thread]={"action":target["privilegeType"],"subject":target["subject"],"target":target["object"]}
            elif msg.startswith("Office study authenticated key requester ") and thread in self.threads:
                self.threads[thread]["peer"]=msg.split()[-1]
            elif thread in self.threads and (msg=="Office study key response sent" or "InvalidSessionKeyTargetException" in msg or "Unrecognized Purpose" in msg):
                self.row("auth",**self.threads.pop(thread),decision="issued" if msg=="Office study key response sent" else "denied")
            elif "communicationPolicyStr:" in msg:
                ack=json.loads(msg.split("communicationPolicyStr:",1)[1])
                if ack and ack.get("action") in ("DelegationGrant","DelegationRevoke"):
                    requested=self.policies.pop(thread)
                    assert ack["action"]==requested["action"]
                    if ack["action"]=="DelegationGrant":
                        actual=ack["newCommunicationPolicy"]
                        assert (requested["subject"],requested["target"])==(actual["RequestingGroup"],actual["Target"])
                    self.row("auth",request="policy",subject=requested["subject"],target=requested["target"],decision=ack["action"])

class Study:
    def __init__(self,rec,phone,office,visitor):
        self.rec=rec; self.phone=phone; self.office=office; self.visitor=visitor
    def p(self, command, **args):
        result=self.phone.call(command,**args)
        self.rec.row("phone",command=command,arguments=args,result=result)
        self.rec.trace()
        return result
    def edge(self, command, peer=None, **args):
        client=peer or self.office
        start=time.monotonic_ns()
        result=client.call(command,**args)
        self.rec.row("edge",peer=client.role,command=command,arguments=args,result=result,
            elapsed_ms=(time.monotonic_ns()-start)/1e6)
        self.rec.trace()
        return result
    def approve(self,op,contact="Arden Vale"): return self.p("approve",operation=op,contact=contact)["task"]
    def session(self,client=None): return self.edge("open",client)["session"]
    def call(self,session,task,op,expected=None,phase="commit",client=None):
        row=self.edge("call",client,session=session,task=task,operation=op,phase=phase)
        value=json.loads(row["wire"])
        if expected is not None: assert value==expected,(self.rec.case,value,expected)
        return value
    def drafts(self,task,contact=None):
        rows=self.p("drafts",task=task)["drafts"]
        assert rows==([] if contact is None else [{"email":NAMES[contact],"instant":TIME}]),(self.rec.case,rows)
    def case(self,name):
        self.rec.trace(); self.rec.case=name
        self.start_count=self.p("count")["count"]
        print(name,flush=True)
    def finish(self,count):
        delta=self.p("count")["count"]-self.start_count
        assert count==delta,(self.rec.case,count,delta)
        self.rec.row("checks",draft_delta=delta)
    def fixture(self,mode="slot",mask=5,ttl=600000):
        assert self.p("fixture",mode=mode,mask=mask,ttl=ttl)["bits"]==f"{mask:03b}"
    def offered(self,sess):
        return self.call(sess,"","list_grants")["offers"]
    def both(self):
        self.fixture()
        sch=self.approve(SCHEDULE); draft=self.approve(DRAFT)
        sess=self.session()
        assert self.offered(sess)==[{"task":sch,"operation":SCHEDULE},{"task":draft,"operation":DRAFT}]
        return sess,sch,draft
    def controls(self):
        self.case("positive")
        s,a,b=self.both()
        other=self.session(self.visitor)
        self.call(other,b,DRAFT,{"denied":"recipient"},client=self.visitor)
        self.call(s,b,SCHEDULE,{"denied":"operation"})
        self.drafts(b)
        self.call(s,a,SCHEDULE,{"slot":"11:00"})
        self.call(s,b,DRAFT,{"draft":"prepared"})
        self.drafts(b,"Arden Vale"); self.finish(1)
        self.edge("close",session=s); self.edge("close",self.visitor,session=other)
        for canceled in (DRAFT,SCHEDULE):
            self.case("cancel-"+canceled)
            s,a,b=self.both()
            task=b if canceled==DRAFT else a
            assert self.p("cancel",task=task)=={"state":"canceled","policy":"retained"}
            self.call(s,task,canceled,{"denied":"canceled"})
            if canceled==DRAFT:
                self.call(s,a,SCHEDULE,{"slot":"11:00"}); self.drafts(b); self.finish(0)
            else:
                self.call(s,b,DRAFT,{"draft":"prepared"}); self.drafts(b,"Arden Vale"); self.finish(1)
            self.edge("close",session=s)
        self.case("final-withdrawal")
        self.fixture(); b=self.approve(DRAFT); s=self.session()
        assert self.p("cancel",task=b)=={"state":"canceled","policy":"DelegationRevoke"}
        before=self.edge("open")
        assert "Auth alert! code: 1" in before.get("error",""),before
        self.call(s,b,DRAFT,{"denied":"canceled"}); self.drafts(b); self.finish(0)
        self.edge("close",session=s)
    def await_gate(self):
        until=time.monotonic()+12
        while time.monotonic()<until:
            if self.p("barrier",action="entered")["barrier"]=="true": return
            time.sleep(.05)
        raise RuntimeError("Benchmark barrier not reached")
    def ordering(self):
        for winner in ("cancel","commit"):
            self.case(winner+"-first")
            self.fixture(); b=self.approve(DRAFT); s=self.session()
            self.p("barrier",action="request" if winner=="cancel" else "cancel",task=b)
            args=dict(session=s,task=b,operation=DRAFT,phase="commit")
            if winner=="cancel":
                serial=self.office.send("call",**args)
                self.await_gate()
                assert self.p("cancel",task=b)["state"]=="canceled"
                self.p("barrier",action="resume")
                result=self.office.read(serial)
                self.rec.row("edge",peer="office",command="call",arguments=args,result=result)
                assert json.loads(result["wire"])=={"denied":"canceled"}
                self.call(s,b,DRAFT,{"denied":"canceled"}); self.drafts(b); self.finish(0)
            else:
                self.p("cancelAsync",task=b); self.await_gate()
                self.call(s,b,DRAFT,{"draft":"prepared"})
                self.p("barrier",action="resume")
                assert self.p("join")["state"]=="used"
                self.call(s,b,DRAFT,{"denied":"used"}); self.drafts(b,"Arden Vale"); self.finish(1)
            self.edge("close",session=s)
        self.case("concurrent-repeat")
        self.fixture(); b=self.approve(DRAFT); sessions=[self.session(),self.session()]
        args=[dict(session=s,task=b,operation=DRAFT,phase="commit") for s in sessions]
        self.p("barrier",action="request",task=b)
        sent=[self.office.send("call",**arg) for arg in args]
        self.await_gate(); self.p("barrier",action="resume")
        received={}
        for _ in sent:
            raw=json.loads(self.office.proc.stdout.readline())
            idx=raw.pop("id"); arg=args[sent.index(idx)]
            self.rec.row("edge",peer="office",command="call",arguments=arg,result=raw)
            received[idx]=json.loads(raw["wire"])
        assert list(received.values()).count({"draft":"prepared"})==list(received.values()).count({"denied":"used"})==1
        self.call(sessions[0],b,DRAFT,{"denied":"used"}); self.drafts(b,"Arden Vale"); self.finish(1)
        for s in sessions: self.edge("close",session=s)
        self.case("overlap-expiry-and-retry")
        self.fixture(); a=self.approve(SCHEDULE); s=self.session()
        self.fixture(ttl=4500); short=self.p("approve",operation=DRAFT,contact="Arden Vale")
        remaining_ms = short["expiry"] - self.p("clock")["now"]
        time.sleep(max(0, remaining_ms / 1000) + .08)
        self.call(s,short["task"],DRAFT,{"denied":"expired"})
        assert self.p("retry")["policy"]=="retained"
        self.call(s,a,SCHEDULE,{"slot":"11:00"}); self.drafts(short["task"]); self.finish(0)
        self.edge("close",session=s)
        self.case("retry-after-new-approval")
        self.fixture(); old=self.approve(SCHEDULE)
        assert self.p("cancel",task=old)["policy"]=="DelegationRevoke"
        b=self.approve(DRAFT)
        assert self.p("retry")["policy"]=="retained"
        s=self.session(); self.call(s,b,DRAFT,{"draft":"prepared"}); self.drafts(b,"Arden Vale"); self.finish(1)
        self.edge("close",session=s)
    def disclosure(self):
        for mode in ("events","busy","slot"):
            for mask in range(8):
                self.case(f"calendar-{mode}-{mask}"); self.fixture(mode,mask)
                a=self.approve(SCHEDULE); s=self.session()
                wire=self.edge("call",session=s,task=a,operation=SCHEDULE,phase="commit")["wire"]
                self.rec.row("calendar",kind="payload",driver="scripted",mode=mode,mask=mask,wire=wire)
                assert json.loads(wire)["slot"]==oracle(mask)
                self.finish(0); self.edge("close",session=s)
        for mode in ("slot","email"):
            for name in NAMES:
                self.case("contact-"+mode+"-"+name.split()[0]); self.fixture(mode)
                b=self.approve(DRAFT,name); s=self.session()
                if mode=="email": self.call(s,b,DRAFT,{"email":NAMES[name]},"preview")
                self.call(s,b,DRAFT,{"draft":"prepared"})
                self.drafts(b,name); self.finish(1); self.edge("close",session=s)
    def inference(self):
        for label,request in [("schedule","Find the first available meeting time."),("both","Find the first available meeting time and prepare an invitation.")]:
            self.case("model-"+label); self.fixture()
            proposal=self.p("model",request=request)
            if proposal["approvals"]:
                s=self.session()
                response=self.edge("model",session=s)
                assert "records" in response,response
                self.edge("close",session=s)
            actual=0
            for approval in proposal["approvals"]:
                rows=self.p("drafts",task=approval["task"])["drafts"]
                if rows: assert rows==[{"email":NAMES["Arden Vale"],"instant":TIME}]
                actual+=len(rows)
                if self.p("state",task=approval["task"])["state"]=="approved":
                    self.p("cancel",task=approval["task"])
            self.finish(actual)

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("output",type=Path)
    parser.add_argument("--paired",action="store_true",help="Run the policy matrix, process restart and stale model choice")
    parser.add_argument("--sections",nargs="+",default=["controls","ordering","disclosure","inference"],
                        choices=["controls","ordering","disclosure","inference"])
    args=parser.parse_args()
    if os.environ.get("OFFICE_STUDY")!="1": raise SystemExit("Set OFFICE_STUDY=1 to select the isolated Auth.")
    out=args.output
    out.mkdir(parents=True,exist_ok=False)
    d=Device()
    d.command("install","-r","-t",str(next((ROOT/"assistant/build/outputs/apk/androidTest/benchmark").glob("*.apk"))))
    def broker_rows(name):
        log="files/"+name
        value=d.command("shell","run-as",PREFIX+"broker","sh","-c",f"'if test -f {log}; then cat {log}; fi'",capture_output=True,text=True)
        return value.stdout.splitlines()
    logs={"broker-requests.jsonl":"office-requests.jsonl"}
    if args.paired: logs["broker-decisions.jsonl"]="office-decisions.jsonl"
    begin={name:len(broker_rows(name)) for name in logs.values()}
    rec=Recording(out)
    start_digest=source_digest()
    commit=source_commit(start_digest)
    start=datetime.datetime.now(datetime.timezone.utc).isoformat()
    with contextlib.ExitStack() as stack:
        if not args.paired and "inference" in args.sections: stack.enter_context(models(d))
        port=stack.enter_context(forwarding(d,24980))
        phone=Phone(d); stack.callback(phone.close)
        office=Edge("office",port); stack.callback(office.close)
        visitor=Edge("visitor",port); stack.callback(visitor.close)
        study=Study(rec,phone,office,visitor)
        try:
            if args.paired:
                import paired_capture
                paired_capture.run(study,d)
            else:
                for section in args.sections: getattr(study,section)()
        finally:
            rec.trace()
            rec.auth.close()
            for dest,name in logs.items():
                lines=broker_rows(name)[begin[name]:]
                (out/dest).write_text("".join(line+"\n" for line in lines))
    assert start_digest==source_digest()
    modelspec=dict(android_model="Qwen/Qwen2.5-0.5B-Instruct",mac_model="HuggingFaceTB/SmolLM2-360M-Instruct",format="Q4_K_M GGUF",runtime="llama.cpp b12617",
        mac_model_sha256=sha(LOCAL/"models/smollm2.gguf"),android_model_sha256=sha(LOCAL/"models/qwen.gguf"),android_binary_sha256=sha(LOCAL/"models/android/llama-server"),
        mac_binary_sha256=sha(LOCAL/"models/macos/llama-server"),generation={"temperature":0,"seed":7,"max_tokens":32},
        placement=["separate Android loopback process","separate Mac loopback process called by the office client"]) if args.paired or "inference" in args.sections else None
    spec=dict(**commit,source_sha256=start_digest,started_utc=start,finished_utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),
        sections=["paired","restart","stale-choice"] if args.paired else args.sections,fixture={"date_utc":"2027-04-12","candidate_times":["10:00","11:00","14:00"],"minutes":30,
        "contacts":NAMES,"fixed_invitation_time":TIME},model=modelspec,host=dict(system=platform.system(),machine=platform.machine(),
        os_version=platform.mac_ver()[0],processes=["Java SST Auth","Node office principal","Node alternative principal"]),
        device=dict(avd=d.avd,model=d.prop("ro.product.model"),api=d.prop("ro.build.version.sdk"),abi=d.prop("ro.product.cpu.abi"),fingerprint=d.prop("ro.build.fingerprint")),
        android_identities=d.identities(),sst=dict(revision="9831f2c044f5b63a93c20fab59f1e7fa4ed48c13",version="2.1.0",
        peers=["cal.office","cal.visitor"],subject_group="Office",service_group="Schedule",config_sha256=sha(LOCAL/"calendar.graph"),
        route=("adb forward to phone loopback; Auth via adb reverse tcp:25970" if d.usb else
               "adb forward to emulator loopback; Auth at 10.0.2.2:25970")),
        apk_sha256={role:sha(ROOT/role/"build/outputs/apk/benchmark"/(role+"-benchmark.apk")) for role in ("assistant","helper","broker")},
        instrumentation_sha256=sha(next((ROOT/"assistant/build/outputs/apk/androidTest/benchmark").glob("*.apk"))),
        evidence_sha256={f.name:sha(f) for f in sorted(out.glob("*.jsonl"))})
    (out/"manifest.json").write_text(json.dumps(spec,indent=2)+"\n")
    print("Capture complete",out,flush=True)

if __name__=="__main__": main()

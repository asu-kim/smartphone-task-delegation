"""Exercise the protected APK after run-office-study.sh. Use a new path for each trace."""
import hashlib
import json
import os
import re
import subprocess as sp
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from contextlib import closing

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/"scripts"))
from device import Device, PREFIX, SDK
from office_runtime import Edge, forwarding

def tap(d,package,label):
    deadline=time.monotonic()+30
    while time.monotonic()<deadline:
        xml=d.output("exec-out","uiautomator","dump","/dev/tty")
        if "<?xml" not in xml: continue
        root=ET.fromstring(xml[xml.index("<?xml"):xml.rindex("</hierarchy>")+12])
        nodes=list(root.iter("node"))
        for node in nodes:
            if node.get("package")==package and label in (node.get("text"),node.get("content-desc")):
                left,top,right,bottom=map(int,re.findall(r"\d+",node.get("bounds")))
                if right>left and bottom>top:
                    d.command("shell","input","tap",str((left+right)//2),str((top+bottom)//2)); return
        if package.endswith(".assistant") and any(n.get("package")==package for n in nodes):
            screen=re.findall(r"\d+",d.output("shell","wm","size").splitlines()[-1])
            w,h=map(int,screen[-2:])
            d.command("shell","input","swipe",str(w//2),str(h*3//4),str(w//2),str(h//3),"300")
    raise RuntimeError("Control unavailable: "+label)

def main(out):
    if os.environ.get("OFFICE_STUDY")!="1" or out.exists(): raise SystemExit("Select OFFICE_STUDY=1 and a new output file")
    d=Device()
    broker=PREFIX+"broker"; assistant=PREFIX+"assistant"
    assert "FixtureService" not in d.output("shell","dumpsys","package",broker)
    java=Path(os.environ.get("STUDIO_JDK","/Applications/Android Studio.app/Contents/jbr/Contents/Home"))
    android=SDK/"platforms/android-37.0/android.jar"
    with tempfile.TemporaryDirectory() as tmp:
        sp.run([str(java/"bin/javac"),"--release","8","-Xlint:-options","-classpath",str(android),"-d",tmp,
            str(Path(__file__).with_name("DraftRead.java"))],check=True)
        sp.run([str(SDK/"build-tools/36.0.0/d8"),"--lib",str(android),"--output",tmp+"/read.jar",tmp+"/DraftRead.class"],
            env={**os.environ,"JAVA_HOME":str(java)},check=True)
        # A fresh app-private name also permits rerunning a previous read-only verifier.
        name="read-"+str(time.time_ns())+".jar"
        d.write(broker,name,Path(tmp+"/read.jar").read_bytes())
    d.command("shell","run-as",broker,"chmod","400","files/"+name)
    def inspect(task):
        assert re.fullmatch(r"[0-9a-f-]{36}",task)
        cmd=f"run-as {broker} sh -c 'CLASSPATH=$PWD/files/{name} app_process / DraftRead {task}'"
        return json.loads(d.output("shell",cmd))
    try:
        d.command("shell","am","start","-n",broker+"/.BrokerActivity",stdout=sp.DEVNULL)
        tap(d,broker,"Prepare office calendar"); tap(d,broker,"Open scheduling assistant")
        tap(d,assistant,"Review office scheduling"); tap(d,broker,"Approve one use")
        tap(d,assistant,"Review office invitation"); tap(d,broker,"Choose contact email")
        tap(d,"com.android.contactspicker","Mira Finch"); tap(d,"com.android.contactspicker","Done")
        tap(d,broker,"Approve one use")
        with forwarding(d,24980) as port, closing(Edge("office",port)) as peer:
            session=peer.call("open")["session"]
            def receive(task,operation,phase="commit"):
                return peer.call("call",session=session,task=task,operation=operation,phase=phase)["wire"]
            def await_offers(count):
                deadline=time.monotonic()+8
                while time.monotonic()<deadline:
                    current=json.loads(receive("","list_grants"))["offers"]
                    if len(current)==count: return current
                    time.sleep(.06)
                raise RuntimeError("Approval did not reach the expected state")
            offers=await_offers(2)
            handles={offer["operation"]:offer["task"] for offer in offers}
            a,b=handles["first_available"],handles["prepare_invitation"]
            before=inspect(b)
            preview=receive(b,"prepare_invitation","preview")
            tap(d,assistant,"Cancel first_available "+a[:8])
            assert await_offers(1)==[{"task":b,"operation":"prepare_invitation"}]
            denied=receive(a,"first_available")
            ack=receive(b,"prepare_invitation")
            repeat=receive(b,"prepare_invitation")
            after=inspect(b)
            assert [json.loads(value) for value in (preview,denied,ack,repeat)]==[
                {"denied":"operation"},{"denied":"canceled"},{"draft":"prepared"},{"denied":"used"}]
            assert not before["drafts"] and after["total"]==before["total"]+1
            assert after["drafts"]==[{"email":"mira.finch@example.invalid","instant":"2027-04-12T11:00:00Z"}]
            apk=d.output("shell","pm","path",broker).split("package:",1)[1]
            installed=d.output("shell","sha256sum",apk).split()[0]
            assert installed==hashlib.sha256((ROOT/"broker/build/outputs/apk/debug/broker-debug.apk").read_bytes()).hexdigest()
            row=dict(variant="protected debug",avd=d.avd,picker="com.android.contactspicker",broker_apk_sha256=installed,
                session=session,offers=offers,edge=dict(preview=preview,canceled=denied,ack=ack,repeat=repeat),phone_before=before,phone_after=after)
            out.write_text(json.dumps(row,indent=2)+"\n")
            print("Protected UI, peer replies and stored draft verified.")
    finally:
        d.command("shell","run-as",broker,"rm","files/"+name)

if __name__=="__main__": main(Path(sys.argv[1]))

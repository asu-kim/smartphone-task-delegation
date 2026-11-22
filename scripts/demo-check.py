"""Drive the actual launcher, approval and helper screens on the research emulator."""
import json
import re
import time
import xml.etree.ElementTree as ET
from device import Device, PREFIX

def tree(d):
    result=d.output("exec-out","uiautomator","dump","/dev/tty")
    return ET.fromstring(result[result.index("<?xml"):result.rindex("</hierarchy>")+12])

def find(d,label,click=False,timeout=25):
    until=time.monotonic()+timeout
    texts=[]
    while time.monotonic()<until:
        try:
            items=list(tree(d).iter("node"))
            texts=[n.get("text","") for n in items if n.get("text")]
            for node in items:
                if node.get("text")==label:
                    if click:
                        a,b,c,e=map(int,re.findall(r"\d+",node.get("bounds")))
                        d.command("shell","input","tap",str((a+c)//2),str((b+e)//2))
                    return node.get("package")
        except (ValueError,ET.ParseError):
            pass
        time.sleep(.15)
    raise RuntimeError(f"Waiting for {label!r}. Screen text: {texts}")

def run(d):
    d.command("shell","am","start","-n",PREFIX+"broker/.BrokerActivity")
    observations=[]
    for label,click in [("Prepare demo calendar",True),("Verified · 10:00 busy · 11:00 free · 14:00 busy",False),
                  ("Open scheduling assistant",True),("Review meeting times",True),("Approve one use",True),
                  ("Owner approved three meeting times. Ready to delegate.",False),("Delegate to helper",True),
                  ("Receive selected slot",True),("Slot received · 11:00 UTC",False)]:
        pkg=find(d,label,click)
        observations.append(dict(package=pkg,action="tap" if click else "observe",text=label))
    return {"avd":d.avd,"abi":d.prop("ro.product.cpu.abi"),"identities":d.identities(),"screens":observations}

if __name__=="__main__":
    from pathlib import Path
    result=run(Device())
    Path(".local/demo-check.json").write_text(json.dumps(result,indent=2)+"\n")
    print(result["screens"][-1]["text"])

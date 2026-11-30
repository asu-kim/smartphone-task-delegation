"""Select the named ARM64 research AVD and provision each package by its own UID."""
import argparse
import json
import os
import re
import subprocess as sp
import sys
from pathlib import Path
from host import LOCAL, ROOT, ROLES, UP, PREFIXES, REMOTE, PORT

PREFIX = "org.example.calendar."
SDK = Path(os.environ.get("ANDROID_HOME", Path.home()/"Library/Android/sdk"))
ADB = str(SDK/"platform-tools/adb")

class Device:
    def __init__(self):
        self.usb = bool(os.environ.get("RESEARCH_USB_SERIAL"))
        if self.usb:
            self.serial = os.environ["RESEARCH_USB_SERIAL"]
            if not self.output("get-devpath").startswith("usb:"):
                raise RuntimeError("RESEARCH_USB_SERIAL must identify an authorized USB phone.")
            if self.prop("ro.product.cpu.abi") != "arm64-v8a" or int(self.prop("ro.build.version.sdk")) < 33:
                raise RuntimeError("USB study devices require ARM64 and Android API 33 or later.")
            self.avd = None
            return
        expected = os.environ.get("RESEARCH_AVD","Pixel_10_Pro_XL")
        lines = sp.check_output([ADB,"devices"],text=True).splitlines()
        matches=[]
        for line in lines:
            parts=line.split()
            if len(parts)!=2 or parts[1]!="device" or not parts[0].startswith("emulator-"):
                continue
            name=sp.check_output([ADB,"-s",parts[0],"emu","avd","name"],text=True).splitlines()[0].strip()
            if name==expected:
                matches.append(parts[0])
        if len(matches)!=1:
            raise RuntimeError(f"Start the single {expected} AVD in Android Studio Device Manager.")
        self.serial=matches[0]
        self.avd=expected
        if self.prop("ro.product.cpu.abi")!="arm64-v8a" or self.prop("ro.build.version.sdk")!="37":
            raise RuntimeError("The study targets an API 37 ARM64 AVD.")
    def command(self,*args,**kw):
        return sp.run([ADB,"-s",self.serial,*args],check=True,**kw)
    def output(self,*args):
        return self.command(*args,capture_output=True,text=True).stdout.strip()
    def prop(self,key):
        return self.output("shell","getprop",key)
    def write(self,pkg,name,data):
        assert re.fullmatch(r"[a-zA-Z0-9_][a-zA-Z0-9_.-]*",name)
        self.command("shell","-T",f"run-as {pkg} sh -c 'mkdir -p files && cat > files/{name}'",input=data)
    def install(self,variant):
        if self.usb:
            self.command("reverse",f"tcp:{PORT}",f"tcp:{PORT}")
        keys=UP/"entity/credentials/keys/cal"
        verifier={}
        for role,group in PREFIXES.items():
            verifier["cal."+role]=sp.check_output(["node","-e",
                "const fs=require('fs'); process.stdout.write(require('./sst/identity.cjs').publicKey(fs.readFileSync(0)))"],
                cwd=ROOT,input=(keys/(group+"MacKey.key")).read_bytes()).decode()
        for role in REMOTE:
            directory = LOCAL / role
            directory.mkdir(mode=0o700, exist_ok=True)
            (directory/"identity.json").write_text(json.dumps({"entity":"cal."+role,"authPort":PORT}))
            for name,suffix in [("cipher","CipherKey"),("mac","MacKey")]:
                (directory/(name+".key")).write_bytes((keys/(PREFIXES[role]+suffix+".key")).read_bytes())
        for role,group in ROLES.items():
            pkg=PREFIX+role
            apk=ROOT/role/"build/outputs/apk"/variant/(role+"-"+variant+".apk")
            self.command("install","-r","-t",str(apk))
            identity={"entity":"cal."+role,"authPort":PORT}
            if self.usb:
                identity["authHost"]="127.0.0.1"
            if role=="broker":
                identity["verifiers"]=verifier
                identity["remoteEntities"]=["cal."+peer for peer in REMOTE]
            self.write(pkg,"identity.json",json.dumps(identity).encode())
            for name,src in [("cipher","CipherKey"),("mac","MacKey")]:
                self.write(pkg,name+".key",(keys/(group+src+".key")).read_bytes())
            model_dir=ROOT/".local/model"
            if role=="assistant" and (model_dir/"model_qint8_arm64.onnx").exists():
                for name in ("model_qint8_arm64.onnx","vocab.txt"):
                    self.write(pkg,name,(model_dir/name).read_bytes())
        for perm in ("READ_CALENDAR","WRITE_CALENDAR"):
            self.command("shell","pm","grant",PREFIX+"broker","android.permission."+perm)
    def identities(self):
        items=[]
        for role in ROLES:
            pkg=PREFIX+role
            lines=self.output("shell","pm","list","packages","-U",pkg).splitlines()
            line=next(s for s in lines if s.startswith("package:"+pkg+" "))
            uid=int(line.split("uid:")[1])
            dump=self.output("shell","dumpsys","package",pkg)
            principal=json.loads(self.output("shell","run-as",pkg,"cat","files/identity.json"))["entity"]
            items.append(dict(package=pkg,uid=uid,principal=principal,
                read_calendar=bool(re.search(r"android.permission.READ_CALENDAR: granted=true",dump)),
                write_calendar=bool(re.search(r"android.permission.WRITE_CALENDAR: granted=true",dump))))
        assert len({r["uid"] for r in items})==len({r["principal"] for r in items})==3
        assert all(r["read_calendar"]==r["write_calendar"]==(r["package"]==PREFIX+"broker") for r in items)
        return items

if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("variant",choices=("debug","benchmark"))
    args=parser.parse_args()
    device=Device()
    device.install(args.variant)
    print(json.dumps(device.identities(),indent=2))

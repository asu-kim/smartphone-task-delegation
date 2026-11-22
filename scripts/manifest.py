"""Describe the code and installed device that actually produced one capture."""
import datetime
import hashlib
import json
import os
import platform
import subprocess as sp
import xml.etree.ElementTree as ET
from pathlib import Path
from device import Device, ROOT, LOCAL, UP, SDK, ROLES

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def source_digest():
    paths=[ROOT/name for name in ("build.gradle","settings.gradle","gradle.properties","gradlew","gradlew.bat")]
    paths.extend((ROOT/"gradle").rglob("*"))
    for module in ("common","assistant","broker","helper"):
        paths.append(ROOT/module/"build.gradle")
        paths.extend((ROOT/module/"src").rglob("*"))
    for name,exts in [("sst",(".cjs",".patch",".json")),("scripts",(".env",".py",".sh"))]:
        paths.extend(f for f in (ROOT/name).iterdir() if f.suffix in exts)
    digest=hashlib.sha256()
    for f in sorted(p for p in paths if p.is_file()):
        digest.update(f.relative_to(ROOT).as_posix().encode()+b"\0"+bytes.fromhex(sha(f)))
    return digest.hexdigest()

def source_commit(digest):
    check=sp.run(["git","rev-parse","--show-toplevel"],cwd=ROOT,capture_output=True,text=True)
    if check.returncode==0 and Path(check.stdout.strip()).resolve()==ROOT:
        dirty=sp.check_output(["git","status","--porcelain","--","scripts","sst",":(exclude)sst/node_modules",
            "gradle","gradlew","gradlew.bat","build.gradle","gradle.properties","settings.gradle","common","assistant","broker","helper"],cwd=ROOT,text=True)
        return {"git_head":sp.check_output(["git","rev-parse","HEAD"],cwd=ROOT,text=True).strip(),"measurement_source_dirty":bool(dirty)}
    baseline=ROOT/"evidence/pixel-api37/manifest.json"
    old=json.loads(baseline.read_text()) if baseline.exists() else {}
    return {"git_head":old.get("git_head") if old.get("source_sha256")==digest else None,"measurement_source_dirty":None}

def manifest(out):
    d=Device()
    source=source_digest()
    jdk=Path(os.environ.get("STUDIO_JDK","/Applications/Android Studio.app/Contents/jbr/Contents/Home"))
    gradle_java=sp.run([str(jdk/"bin/java"),"-version"],capture_output=True,text=True).stderr.splitlines()[0]
    suites=[]
    for f in ROOT.glob("*/build/test-results/testDebugUnitTest/TEST-*.xml"):
        suite=ET.parse(f).getroot()
        suites.append({k:suite.attrib[k] for k in ("name","tests","failures","errors","skipped")})
    assert suites and all(s["failures"]==s["errors"]=="0" for s in suites)
    pins=dict(line.split("=",1) for line in (ROOT/"scripts/versions.env").read_text().splitlines() if line)
    apk={role:sha(ROOT/role/"build/outputs/apk/benchmark"/(role+"-benchmark.apk")) for role in ROLES}
    observation_file=out/"observations.jsonl"
    result=dict(source_sha256=source,**source_commit(source),finished_utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),
        reproduction="./scripts/run-emulator-study.sh",recorded_bytes_sha256=sha(observation_file),
        host={"os":platform.system(),"machine":platform.machine(),"macos":platform.mac_ver()[0],"services":["SST Auth 101"]},
        emulator={"avd":d.avd,"api":d.prop("ro.build.version.sdk"),"abi":d.prop("ro.product.cpu.abi"),
                  "fingerprint":d.prop("ro.build.fingerprint"),"system_image_emulator":(SDK/"emulator/source.properties").read_text().split("Pkg.Revision=")[1].splitlines()[0],
                  "placement":["assistant + model","helper","broker + Calendar Provider"]},
        build={"gradle":"9.4.1","android_gradle_plugin":"9.2.0","compile_sdk":37,"target_sdk":35,"build_tools":"36.0.0","gradle_jdk":gradle_java,
               "javet_node_android":"6.0.2","onnxruntime_android":"1.23.2"},
        sst={"auth_revision":pins["IOTAUTH_REV"],"node_client_revision":pins["IOTAUTH_REV"],"c_reference_revision":pins["C_REFERENCE_REV"],
             "patch_sha256":sha(ROOT/"sst/loopback.patch"),"graph_sha256":sha(LOCAL/"calendar.graph"),
             "entity_transport":"TCP","session_spec":"AES-128-CBC:SHA256","auth_address_on_emulator":"10.0.2.2:24970",
             "peer_endpoint":"127.0.0.1:24980","session_absolute_seconds":600,"session_relative_seconds":120},
        model={"repository":"sentence-transformers/all-MiniLM-L6-v2","revision":"1110a243fdf4706b3f48f1d95db1a4f5529b4d41",
               "sha256":sha(LOCAL/"model/model_qint8_arm64.onnx"),"role":"intent routing"},
        fixture={"date":"2027-03-15","zone":"UTC","minutes":30,"ordered_starts":["10:00","11:00","14:00"],"bits":"1=busy, most significant bit first"},
        benchmark_apk_sha256=apk,jvm_tests=suites)
    (out/"manifest.json").write_text(json.dumps(result,indent=2)+"\n")

"""Run the release's privilege example and export only authenticated action outcomes."""
import json
import os
import subprocess as sp
from host import ROOT, UP, LOCAL, PORT, REV, input_tree, provision, start

def example():
    cwd = UP/"entity/node/example_entities"
    cfg = LOCAL/"host-example.config"
    keys = UP/"entity/credentials/keys/cal"
    cfg.write_text(json.dumps({"entityInfo":{"name":"cal.assistant","group":"Assistant","distProtocol":"TCP",
        "usePermanentDistKey":True,"connectionTimeout":6000,"permanentDistKey":{
            "validity":"1*day","cipherKey":str(keys/"AssistantCipherKey.key"),"macKey":str(keys/"AssistantMacKey.key")}},
        "authInfo":{"id":101,"host":"127.0.0.1","port":PORT},"cryptoInfo":{
            "distributionCryptoSpec":{"cipher":"AES-128-CBC","mac":"SHA256"}}}))
    request = LOCAL/"host-example.json"
    request.write_text(json.dumps({"tests":[{"nodeConfig":str(cfg),"subject":"Helper","object":"Schedule",
        "validity":"2*min","absValidity":"2*min","relValidity":"2*min"}]}))
    actions = []
    for action in ("DelegationGrant","DelegationRevoke"):
        p = sp.run(["node","autoPrivilege.js",action,str(request)],cwd=cwd,env=os.environ,
                   capture_output=True,text=True,timeout=25)
        ok = p.returncode == 0 and "Success       : 1" in p.stdout and f"action: '{action}'" in p.stdout
        actions.append({"actor":"cal.assistant","action":action,"subject":"Helper","object":"Schedule","acknowledged":ok})
        if not ok:
            (LOCAL/"host-example-failure.log").write_text(p.stdout+p.stderr)
            raise RuntimeError("Upstream privilege example failed. Inspect .local/host-example-failure.log")
    return {"revision":REV,"placement":"Mac","upstream_entry":"entity/node/example_entities/autoPrivilege.js","observations":actions}

if __name__ == "__main__":
    input_tree()
    print(json.dumps(example(),indent=2))

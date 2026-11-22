"""Study-only drivers. The phone's control mailbox is private to the installed assistant."""
import contextlib
import json
import queue
import secrets
import subprocess as sp
import threading
import time
import urllib.request
from device import ADB, Device, LOCAL, PREFIX, ROOT

class Phone:
    def __init__(self, d):
        self.d = d
        self.channel = secrets.token_hex(16)
        self.counter = 0
        self.lines = queue.Queue()
        self.pkg = PREFIX+"assistant"
        self.proc = sp.Popen([ADB,"-s",d.serial,"shell","am","instrument","-w","-r","-e","office",
            self.channel,self.pkg+".test/org.example.calendar.study.StudyRunner"],stdout=sp.PIPE,
            stderr=sp.STDOUT,text=True,bufsize=1)
        threading.Thread(target=self.read,daemon=True).start()
        if self.next(45).get("ready") is not True:
            raise RuntimeError("Phone instrumentation did not start")
    def read(self):
        for line in self.proc.stdout:
            if line.startswith("INSTRUMENTATION_STATUS: office="):
                self.lines.put(json.loads(line.split("office=",1)[1]))
        self.lines.put({"error":"Instrumentation ended: "+str(self.proc.wait())})
    def next(self, timeout):
        row=self.lines.get(timeout=timeout)
        if "error" in row: raise RuntimeError(row["error"])
        return row
    def call(self, cmd, **args):
        self.counter+=1
        name="office-"+self.channel
        path="files/"+name
        data=json.dumps(dict(cmd=cmd,id=self.counter,**args)).encode()
        self.d.command("shell","-T",f"run-as {self.pkg} sh -c 'cat > {path}.new && mv {path}.new {path}'",input=data)
        if cmd=="stop": return {}
        row=self.next(140)
        assert row.pop("id")==self.counter
        return row
    def close(self):
        if self.proc.poll() is None:
            self.call("stop")
            self.proc.wait(timeout=8)

class Edge:
    def __init__(self, role, port):
        self.role=role
        self.counter=0
        self.proc=sp.Popen(["node","sst/office.cjs",str(LOCAL/role),str(port)],cwd=ROOT,
            stdin=sp.PIPE,stdout=sp.PIPE,stderr=sp.DEVNULL,text=True,bufsize=1)
    def send(self, cmd, **args):
        self.counter+=1
        self.proc.stdin.write(json.dumps(dict(cmd=cmd,id=self.counter,**args))+"\n")
        self.proc.stdin.flush()
        return self.counter
    def read(self, serial):
        import select
        if not select.select([self.proc.stdout],[],[],95)[0]: raise TimeoutError("Edge response timed out")
        row=json.loads(self.proc.stdout.readline()); assert row.pop("id")==serial
        return row
    def call(self, cmd, **args):
        return self.read(self.send(cmd,**args))
    def close(self):
        self.proc.terminate(); self.proc.wait(timeout=5)

@contextlib.contextmanager
def forwarding(d, endpoint):
    port=d.output("forward","tcp:0","tcp:"+str(endpoint))
    try: yield int(port)
    finally: d.command("forward","--remove","tcp:"+port)

def ready(port):
    with urllib.request.urlopen(f"http://127.0.0.1:{port}/health",timeout=1) as response:
        return json.load(response).get("status")=="ok"

@contextlib.contextmanager
def models(d):
    directory=LOCAL/"models"
    target="/data/local/tmp/calendar-office-model-b12617"
    d.command("shell","mkdir","-p",target)
    files=[directory/"android/llama-server",*sorted((directory/"android").glob("*.so")),directory/"smollm2.gguf"]
    for path in files: d.command("push","--sync",str(path),target+"/",stdout=sp.DEVNULL,stderr=sp.DEVNULL)
    flags="-c 1024 -np 1 -t 2 -ngl 0 --offline --log-disable --host 127.0.0.1"
    with (LOCAL/"model-start.log").open("w") as log:
        mac=sp.Popen([str(directory/"macos/llama-server"),"-m",str(directory/"smollm2.gguf"),
            *flags.split(),"--port","28182"],cwd=directory/"macos",stdout=log,stderr=log)
        # The two inference servers have distinct fixed loopback endpoints.
        android=sp.Popen([ADB,"-s",d.serial,"shell",f"cd {target} && chmod 700 llama-server && export LD_LIBRARY_PATH={target} && exec ./llama-server -m smollm2.gguf {flags} --port 28181"],
            stdout=log,stderr=log)
        try:
            with forwarding(d,28181) as checkport:
                for _ in range(120):
                    if mac.poll() is not None or android.poll() is not None:
                        raise RuntimeError("Model startup failed. Inspect .local/office/model-start.log")
                    try:
                        if ready(28182) and ready(checkport): break
                    except OSError: pass
                    time.sleep(.4)
                else: raise RuntimeError("Model health check timed out")
                yield
        finally:
            # The executable path uniquely identifies the research model server.
            d.command("shell",f"for p in $(pidof llama-server); do if [ \"$(readlink /proc/$p/exe)\" = {target}/llama-server ]; then kill $p; fi; done")
            for proc in (android,mac):
                if proc.poll() is None: proc.terminate()
                proc.wait(timeout=8)

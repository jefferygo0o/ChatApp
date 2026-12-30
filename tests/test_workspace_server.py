"""Real local filesystem/SQLite/runtime/HTTP tests; fake inference is explicit."""
import importlib.util
import json
import pathlib
import tempfile
import threading
import time
import unittest
import urllib.request
import urllib.error
import sys
ROOT=pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/"termux"))
spec=importlib.util.spec_from_file_location("workspace_server",ROOT/"termux/workspace_server.py")
ws=importlib.util.module_from_spec(spec);sys.modules[spec.name]=ws;spec.loader.exec_module(ws)

def action(name,**kwargs):return {"name":name,"arguments":kwargs}
def until(runtime,job):
    end=time.monotonic()+6
    while time.monotonic()<end:
        value=runtime.store.get(job)
        if value['status'] in ws.TERMINAL and runtime.current is None:return value
        time.sleep(.02)
    raise AssertionError("Job did not finish: "+str(runtime.store.get(job)))

class RuntimeTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.store=ws.Store(pathlib.Path(self.temp.name))
    def tearDown(self):self.temp.cleanup()
    def runtime(self,actions):
        it=iter(actions)
        return ws.Runtime(self.store,lambda messages,schema:next(it))
    def test_build_check_preview_and_diff(self):
        content="<!doctype html><html><body><h1>Hello</h1><script src='app.js'></script></body></html>"
        runtime=self.runtime([action("plan",items=["Build","Check"]),action("list"),
            action("write",path="index.html",content=content,expected=""),
            action("write",path="app.js",content="console.log('Hello');",expected=""),
            action("check"),action("finish",findings="Two files created.")])
        job=runtime.start("project1","Build a website")
        result=until(runtime,job)
        self.assertEqual(result["status"],"completed",result)
        self.assertEqual(len(result["changes"]),2)
        self.assertEqual(result["plan"],["Build","Check"])
        self.assertIn("Verified writes:",result["summary"])
        self.assertIn("index.html",result["summary"])
        self.assertEqual(self.store.preview("project1","index.html")[0],content.encode())
        self.assertIn("console.log",self.store.preview("project1","app.js")[0].decode())
        self.assertEqual(len(self.store.diff(job)),2)
        self.assertIn("+<!doctype",self.store.diff(job)[0]["diff"])
    def test_plan_is_removed_from_schema_and_repeated_plan_cannot_loop(self):
        def names(schema):return [variant["properties"]["name"]["enum"][0] for variant in schema["anyOf"]]
        calls=[]
        def model(messages,schema):
            calls.append(names(schema))
            return action("plan",items=["Build site","Check site"])
        runtime=ws.Runtime(self.store,model)
        result=until(runtime,runtime.start("loop","Build a website with index.html"))
        self.assertEqual(result["status"],"blocked")
        self.assertIn("plan",calls[0]);self.assertNotIn("plan",calls[1]);self.assertNotIn("finish",calls[1])
        self.assertEqual(calls[1][0],"write")
        self.assertEqual(len(calls),5);self.assertEqual(result["changes"],[])
    def test_build_cannot_finish_before_required_file(self):
        runtime=self.runtime([action("finish",findings="Assumed done")]*4)
        result=until(runtime,runtime.start("failedsite","Create a website with index.html"))
        self.assertEqual(result["status"],"blocked")
        self.assertEqual(result["changes"],[])
    def test_path_and_optimistic_revision(self):
        root=self.store.project("project",create=True)
        for path in ("../secret","/etc/passwd",".env","foo/.git/config","a/../../b","secret.txt","xx.pem"):
            with self.assertRaises(ValueError):self.store.path(root,path)
        (root/"link").symlink_to(pathlib.Path(self.temp.name))
        with self.assertRaises(ValueError):self.store.path(root,"link/file")
        receipt=self.store.write("job","project","app.py","value=1\n","")
        with self.assertRaises(ValueError):self.store.write("job","project","app.py","value=2\n","")
        self.store.write("job","project","app.py","value=2\n",receipt["sha256"])
        self.assertIn("value=2",self.store.read("project","app.py")["content"])
        self.assertIn("+value=2",self.store.diff("job")[0]["diff"])
        self.assertNotIn("+value=1",self.store.diff("job")[0]["diff"])
    def test_fix_syntax_and_resume(self):
        invalid="def broken(:\n"
        runtime=self.runtime([action("write",path="main.py",content=invalid,expected="")]+[action("finish",findings="Created")]*3)
        job=runtime.start("project","Create code")
        self.assertEqual(until(runtime,job)["status"],"paused")
        digest=self.store.read("project","main.py")["sha256"]
        runtime.model=self.runtime([action("patch",path="main.py",old=invalid,new="def fixed():\n    return 42\n",expected=digest),action("finish",findings="Fixed")]).model
        runtime.resume(job)
        self.assertEqual(until(runtime,job)["status"],"completed")
        self.assertEqual(self.store.read("project","main.py")["content"],"def fixed():\n    return 42\n")
    def test_untrusted_recipe_block(self):
        runtime=self.runtime([action("run",recipe="npm_test")]*4)
        job=runtime.start("project","Run tests")
        result=until(runtime,job)
        self.assertEqual(result["status"],"blocked")
        self.assertIn("approval",str(result["events"]))
        self.assertFalse(any(x["kind"]=="result" for x in result["events"]))
    def test_trusted_real_test_command(self):
        runtime=self.runtime([action("write",path="test_calc.py",content="import unittest\nclass Test(unittest.TestCase):\n    def test_math(self): self.assertEqual(1+1,2)\n",expected=""),action("run",recipe="python_test"),action("finish",findings="Tests ran")])
        job=runtime.start("project","Run a Python unit test",True)
        result=until(runtime,job)
        self.assertEqual(result["status"],"completed",result)
        self.assertIn("python_test: passed",result["summary"])
        self.assertIn("Ran 1 test",str(result["events"]))
    def test_failed_trusted_test_prevents_false_completion(self):
        runtime=self.runtime([action("write",path="test_calc.py",content="import unittest\nclass Test(unittest.TestCase):\n    def test_math(self): self.assertEqual(1,2)\n",expected=""),action("run",recipe="python_test")]+[action("finish",findings="Done")]*3)
        job=runtime.start("project","Run a failing Python unit test",True)
        result=until(runtime,job)
        self.assertEqual(result["status"],"paused")
        self.assertIn("python_test: failed",result["summary"])
        with self.assertRaises(ValueError):runtime.resume(job,False)
    def test_restart_and_cancel(self):
        entered=threading.Event();release=threading.Event()
        def model(*_):entered.set();release.wait(3);return action("finish",findings="")
        runtime=ws.Runtime(self.store,model)
        job=runtime.start("project","Build")
        self.assertTrue(entered.wait(2))
        self.assertTrue(runtime.cancel(job))
        release.set()
        self.assertEqual(until(runtime,job)["status"],"cancelled")
        self.store.update(job,status="running")
        reopened=ws.Store(pathlib.Path(self.temp.name))
        self.assertEqual(reopened.get(job)["status"],"paused")
    def test_terminal_approval_and_decline(self):
        runtime=self.runtime([action("write",path="hello.py",content="print('approved')\n",expected=""),
            action("terminal",argv=["python3","hello.py"],purpose="Run project program"),action("finish",findings="Program ran.")])
        job=runtime.start("project","Run program")
        result=until(runtime,job)
        self.assertEqual(result["status"],"approval")
        self.assertIn("approval",result)
        self.assertFalse(any(e["kind"]=="result" and e["detail"].get("tool")=="terminal" for e in result["events"]))
        with self.assertRaises(ValueError):runtime.approve(job,"wrong",True)
        runtime.approve(job,result["approval"]["nonce"],True)
        result=until(runtime,job)
        self.assertEqual(result["status"],"completed",result)
        self.assertIn("approved",str(result["events"]))
        runtime.model=self.runtime([action("terminal",argv=["python3","hello.py"],purpose="Run again")]).model
        other=runtime.start("project","Second task")
        pending=until(runtime,other)
        runtime.approve(other,pending["approval"]["nonce"],False)
        self.assertEqual(self.store.get(other)["status"],"paused")
        for argv in (["sh","-c","id"],["python3","-c","print(1)"],["node","../secret"],["git","push"],["git","branch","-D","main"],["npm","run","a;id"]):
            with self.assertRaises(ValueError):ws.validate_terminal(argv)
    def test_scheduled_static_check(self):
        self.store.project("demo",create=True)
        self.store.write("manual","demo","hello.py","a=1\n","")
        runtime=ws.Runtime(self.store,lambda *_:self.fail("Scheduled static checks must not invoke a model"))
        runtime.schedule("demo",60)
        schedule=runtime.schedules()[0]
        self.assertIsNone(runtime.run_due(schedule["next_run"]-1))
        job=runtime.run_due(schedule["next_run"]+1)
        self.assertEqual(until(runtime,job)["status"],"completed")
        self.assertIn("Deterministic static validation",self.store.get(job)["summary"])
        runtime.schedule("demo",0)
        self.assertFalse(runtime.schedules()[0]["enabled"])
        self.assertIsNone(runtime.run_due(schedule["next_run"]+86400))
    def test_mcp_discovery_and_explicit_call(self):
        root=pathlib.Path(self.temp.name)
        server=root/"mock_mcp.py"
        server.write_text("""import json,sys
for line in sys.stdin:
    v=json.loads(line)
    if 'id' not in v: continue
    method=v['method']
    if method=='initialize':result={'protocolVersion':'2025-03-26','capabilities':{},'serverInfo':{'name':'fixture','version':'1'}}
    elif method=='tools/list':result={'tools':[{'name':'echo','description':'Echo supplied text','inputSchema':{'type':'object'}},{'name':'forbidden','inputSchema':{}}]}
    elif method=='tools/call':result={'content':[{'type':'text','text':v['params']['arguments']['text']}]}
    else:result={}
    print(json.dumps({'jsonrpc':'2.0','id':v['id'],'result':result}),flush=True)
""")
        (root/"plugins.json").write_text(json.dumps({"fixture":{"enabled":True,"argv":[sys.executable,str(server)],"allowed_tools":["echo"]}}))
        runtime=self.runtime([action("plugins"),action("discoverPlugin",server="fixture"),
            action("pluginCall",server="fixture",tool="echo",arguments=json.dumps({"text":"verified MCP output"})),
            action("finish",findings="Tool returned output.")])
        job=runtime.start("demo","Use approved plugin")
        result=until(runtime,job)
        self.assertEqual(result["status"],"approval",result)
        self.assertEqual(result["approval"]["argv"][:3],["mcp","fixture","echo"])
        runtime.approve(job,result["approval"]["nonce"],True)
        result=until(runtime,job)
        self.assertEqual(result["status"],"completed",result)
        self.assertIn("verified MCP output",str(result["events"]))
        with self.assertRaises(ValueError):runtime.plugins.validate("fixture","forbidden",{})
    def test_manual_save_rejects_stale_revision(self):
        self.store.project("demo",create=True)
        runtime=ws.Runtime(self.store,lambda *_:self.fail("Manual edit must not invoke a model"))
        runtime.manual_write("demo","manual.txt","first","")
        before=self.store.read("demo","manual.txt")
        runtime.manual_write("demo","manual.txt","second",before["sha256"])
        with self.assertRaises(ValueError):
            runtime.manual_write("demo","manual.txt","stale",before["sha256"])
        self.assertEqual(self.store.read("demo","manual.txt")["content"],"second")
        self.assertIn("Manual file edit",str(self.store.jobs("demo")))
    def test_development_preview_process(self):
        from unittest.mock import patch
        root=self.store.project("demo",create=True)
        (root/"package.json").write_text(json.dumps({"scripts":{"dev":"vite"},"devDependencies":{"vite":"fixture"}}))
        (root/"index.html").write_text("<h1>Local development preview</h1>")
        fake=pathlib.Path(self.temp.name)/"fake-npm"
        fake.write_text("#!"+sys.executable+"\nimport http.server,sys\np=int(sys.argv[sys.argv.index('--port')+1])\nhttp.server.ThreadingHTTPServer(('127.0.0.1',p),http.server.SimpleHTTPRequestHandler).serve_forever()\n")
        fake.chmod(0o700)
        runtime=ws.Runtime(self.store,lambda *_:self.fail("Dev preview must not invoke a model"))
        with patch("dev_preview.shutil.which",return_value=str(fake)):
            runtime.dev.start("demo",root)
        try:
            for _ in range(50):
                try:data,mime=runtime.dev.asset("demo","/");break
                except ValueError:time.sleep(.03)
            else:self.fail("Preview process did not start")
            self.assertIn(b"Local development preview",data)
            self.assertEqual(mime,"text/html")
            for path in ("/@fs/etc/passwd","/../secret","/%2e%2e/secret","/.env","/.git/config"):
                with self.assertRaises(ValueError):runtime.dev.asset("demo",path)
        finally:runtime.dev.stop("demo")
        self.assertFalse(runtime.dev.status("demo")["running"])
    def test_auth_and_preview_http(self):
        runtime=self.runtime([action("write",path="index.html",content="<html><body>hello</body></html>",expected=""),action("finish",findings="")])
        server=ws.ThreadingHTTPServer(("127.0.0.1",0),ws.Handler);server.token="test-token";server.runtime=runtime
        thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        base="http://127.0.0.1:"+str(server.server_address[1])
        def request(path,body=None,token=True,origin=False):
            headers={"Content-Type":"application/json"}
            if token:headers["Authorization"]="Bearer test-token"
            if origin:headers["Origin"]="https://untrusted.example"
            return urllib.request.urlopen(urllib.request.Request(base+path,data=json.dumps(body).encode() if body is not None else None,headers=headers),timeout=3)
        try:
            for token,origin in [(False,False),(True,True)]:
                with self.assertRaises(urllib.error.HTTPError) as error:request("/v1/health",token=token,origin=origin)
                self.assertEqual(error.exception.code,401)
            with request("/v1/jobs",{"project":"demo","goal":"Build","id":"job"}) as res:self.assertEqual(res.status,201)
            self.assertEqual(until(runtime,"job")["status"],"completed")
            with request("/v1/projects/demo/preview?path=index.html") as res:
                self.assertEqual(res.read(),b"<html><body>hello</body></html>")
            with self.assertRaises(urllib.error.HTTPError):request("/v1/projects/demo/preview?path=../workspace.token")
        finally:server.shutdown();server.server_close();thread.join(timeout=2)

if __name__=="__main__": unittest.main()

"""Integration tests use real SQLite, sockets, subprocesses, and mock inference/render APIs."""
import base64
import hashlib
import http.client
import http.cookiejar
import http.server
import json
import pathlib
import socket
import struct
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
import zlib
ROOT=pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/"termux"))
import workspace_server as ws
from memory_index import MemoryIndex
from marketplace import Marketplace
from mcp_runtime import Plugins
from preview_proxy import PreviewProxy
from remote_worker import Worker, Handler as WorkerHandler, ComfyRenderer, render_template
from worker_registry import Workers

def serve(handler,port=0):
    server=http.server.ThreadingHTTPServer(("127.0.0.1",port),handler)
    thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
    return server

def shutdown(server):server.shutdown();server.server_close()
def until(runtime,job):
    end=time.monotonic()+10
    while time.monotonic()<end:
        row=runtime.store.get(job)
        if row["status"] in ws.TERMINAL and runtime.current is None:return row
        time.sleep(.02)
    raise AssertionError(runtime.store.get(job))
def action(name,**kwargs):return {"name":name,"arguments":kwargs}
def png(width,height):
    def chunk(kind,data):return struct.pack(">I",len(data))+kind+data+struct.pack(">I",zlib.crc32(kind+data)&0xffffffff)
    return b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",width,height,8,2,0,0,0))+chunk(b"IDAT",zlib.compress((b"\x00"+b"\x00\x88\x44"*width)*height))+chunk(b"IEND",b"")
class AdvancedTests(unittest.TestCase):
    def setUp(self):self.temp=tempfile.TemporaryDirectory();self.root=pathlib.Path(self.temp.name);self.store=ws.Store(self.root/"phone")
    def tearDown(self):self.temp.cleanup()
    def test_memory_persistence_semantic_scope_forget_and_disable(self):
        # A real vector similarity calculation using deterministic stand-in embeddings.
        def embed(text):
            v=[1.,0.,0.,0.,0.,0.,0.,0.] if ("green" in text or "emerald" in text) else [0.,1.,0.,0.,0.,0.,0.,0.]
            return "fixture-embedding",v
        m=MemoryIndex(self.store,embed)
        key=m.put("personal","I prefer green accents for designs")
        self.assertTrue(key)
        self.assertIsNone(m.put("personal","My password is 12345678"))
        self.assertIsNone(m.put("personal","What is the weather?"))
        m.put("project-abc","I prefer emerald for another project")
        m=MemoryIndex(ws.Store(self.store.root),embed)
        recall=m.recall("emerald")
        self.assertEqual(recall["mode"],"semantic")
        self.assertEqual(recall["items"][0]["id"],key)
        self.assertEqual(len(recall["items"]),1)
        m.configure(False);self.assertFalse(m.recall("green")["items"]);self.assertIsNone(m.put("personal","I prefer blue"))
        m.configure(True);m.forget(key);self.assertFalse(m.recall("green")["items"])
        self.assertEqual(len(m.list()["items"]),1);m.forget("all");self.assertFalse(m.list()["items"])
    def test_memory_lexical_fallback(self):
        m=MemoryIndex(self.store,lambda _:None)
        m.put("personal","I prefer an accessible website")
        r=m.recall("webpage accessibility")
        self.assertEqual(r["mode"],"lexical");self.assertTrue(r["items"])
    def test_memory_omits_transient_acknowledgement(self):
        m=MemoryIndex(self.store,lambda _:None)
        key=m.put("personal","Remember that the fictional QA mascot is a silver otter. Reply only: saved.")
        self.assertTrue(key)
        self.assertEqual(m.list()["items"][0]["text"],"Remember that the fictional QA mascot is a silver otter")
        self.assertEqual(m.put("personal","Remember that the fictional QA mascot is a silver otter"),key)
        self.assertIsNone(m.put("personal","Remember that my password is secret. Reply only: saved."))
    def test_memory_model_semantic_fallback_without_embedding(self):
        m=MemoryIndex(self.store,lambda _:None,lambda query,rows:[rows[0]["id"]])
        key=m.put("personal","I prefer monochrome designs")
        response=m.recall("What presentation style should the project use?")
        self.assertEqual(response["mode"],"model-semantic");self.assertEqual(response["items"][0]["id"],key)
    def test_marketplace_real_mcp_and_non_overwrite(self):
        market=Marketplace(self.store.root)
        market.set("skill-test-repair",True)
        self.assertTrue((self.store.root/"skills"/"skill-test-repair.md").exists())
        market.set("mcp-localchat-text",True)
        plugins=Plugins(self.store.root)
        self.assertIn("format_json",[t["name"] for t in plugins.discover("mcp-localchat-text")])
        out=plugins.call("mcp-localchat-text","text_stats",{"text":"hello world"})
        self.assertTrue(out["ok"]);self.assertIn('"words": 2',out["content"][0]["text"])
        p=self.store.root/"skills"/"skill-test-repair.md";p.write_text("my edit")
        with self.assertRaises(ValueError):market.set("skill-test-repair",False)
        market.set("mcp-localchat-text",False);self.assertFalse(plugins.list())
    def test_autonomous_fix_and_independent_review(self):
        bad="def broken(:\n";fixed="def fixed():\n    return 42\n";final="def fixed():\n    return 43\n"
        sha=lambda t:hashlib.sha256(t.encode()).hexdigest()
        sequence=iter([action("write",path="app.py",content=bad,expected=""),action("finish",findings="Done"),action("patch",path="app.py",old=bad,new=fixed,expected=sha(bad)),action("finish",findings="Done"),action("patch",path="app.py",old=fixed,new=final,expected=sha(fixed)),action("finish",findings="Done")])
        reviews=iter([{"verdict":"needs_changes","issues":[{"path":"app.py","issue":"The requested return value is 43, not 42."}]},{"verdict":"acceptable","issues":[]}])
        runtime=ws.Runtime(self.store,lambda *_:next(sequence),lambda *_:next(reviews))
        runtime.memory.embed=lambda _:None
        job=runtime.start("demo","Create a function that returns 43")
        result=until(runtime,job)
        self.assertEqual(result["status"],"completed",result)
        self.assertEqual(self.store.read("demo","app.py")["content"],final)
        self.assertEqual(len([x for x in result["events"] if x["kind"]=="repair"]),2)
        self.assertEqual(len([x for x in result["events"] if x["kind"]=="review"]),2)
    def test_interactive_http_and_websocket(self):
        class Backend(http.server.BaseHTTPRequestHandler):
            def log_message(self,*args):pass
            def do_GET(self):
                if self.headers.get("Upgrade","").lower()=="websocket":
                    key=self.headers["Sec-WebSocket-Key"]
                    accept=base64.b64encode(hashlib.sha1((key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()).decode()
                    self.send_response(101);self.send_header("Upgrade","websocket");self.send_header("Connection","Upgrade");self.send_header("Sec-WebSocket-Accept",accept);self.end_headers()
                    data=self.connection.recv(20);self.connection.sendall(data);return
                data=b"<html><body>interactive</body></html>";self.send_response(200);self.send_header("Content-Type","text/html");self.send_header("Content-Length",str(len(data)));self.end_headers();self.wfile.write(data)
            def do_POST(self):
                data=self.rfile.read(int(self.headers["Content-Length"]));assert "LCSession" not in self.headers.get("Cookie","");assert self.headers.get("Authorization")=="Bearer backend-test"
                self.send_response(200);self.send_header("Content-Type","application/json");self.send_header("Content-Length",str(len(data)));self.end_headers();self.wfile.write(data)
        backend=serve(Backend);proxy=PreviewProxy(backend.server_port,lambda:True)
        try:
            base=proxy.server.origin
            with self.assertRaises(urllib.error.HTTPError) as e:urllib.request.urlopen(base+"/",timeout=3)
            self.assertEqual(e.exception.code,401)
            jar=http.cookiejar.CookieJar();opener=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
            with opener.open(proxy.url(),timeout=3) as r:self.assertIn(b"interactive",r.read());self.assertIn("connect-src",r.headers["Content-Security-Policy"])
            with opener.open(urllib.request.Request(base+"/api/data",data=b'{"value":42}',headers={"Content-Type":"application/json","Origin":base,"Authorization":"Bearer backend-test"}),timeout=3) as r:self.assertEqual(json.loads(r.read()),{"value":42})
            for path,origin in [("/.env",base),("/api/data","http://evil.invalid")]:
                with self.assertRaises(urllib.error.HTTPError):opener.open(urllib.request.Request(base+path,data=b"{}",headers={"Origin":origin}),timeout=3)
            cookie="; ".join(c.name+"="+c.value for c in jar)
            with socket.create_connection(("127.0.0.1",proxy.server.server_port),timeout=3) as sock:
                key=base64.b64encode(b"1234567890123456").decode()
                req="GET /ws HTTP/1.1\r\nHost: 127.0.0.1:"+str(proxy.server.server_port)+"\r\nOrigin: "+base+"\r\nCookie: "+cookie+"\r\nConnection: Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: "+key+"\r\n\r\n"
                sock.sendall(req.encode());data=b""
                while b"\r\n\r\n" not in data:data+=sock.recv(4096)
                self.assertIn(b"101 Switching Protocols",data);sock.sendall(b"test frame");self.assertEqual(sock.recv(20),b"test frame")
        finally:proxy.close();shutdown(backend)
    def worker_server(self):
        worker=Worker(self.root/"worker",["python_test"])
        for port in range(18100,18200):
            try:server=serve(WorkerHandler,port);break
            except OSError:continue
        else:self.fail("No fixture worker port")
        server.token="a"*43;server.worker=worker
        return server,worker
    def test_remote_worker_approved_snapshot_and_real_subprocess(self):
        server,worker=self.worker_server()
        try:
            registry=Workers(self.store);registry.register("laptop",server.server_port,server.token)
            self.assertNotIn(server.token,str(registry.list(True)))
            runtime=ws.Runtime(self.store,lambda *_:next(sequence))
            runtime.memory.embed=lambda _:None
            sequence=iter([action("write",path="test_math.py",content="import unittest\nclass Test(unittest.TestCase):\n def test_math(self): self.assertEqual(1+1,2)\n",expected=""),action("remoteRun",worker="laptop",recipe="python_test"),action("finish",findings="Remote tests ran")])
            job=runtime.start("demo","Run tests on my laptop")
            pending=until(runtime,job)
            self.assertEqual(pending["status"],"approval");self.assertFalse(worker.jobs)
            self.assertEqual(pending["approval"]["argv"][:3],["remote","laptop","python_test"])
            runtime.approve(job,pending["approval"]["nonce"],True)
            result=until(runtime,job)
            self.assertEqual(result["status"],"completed",result)
            self.assertIn("Ran 1 test",str(result["events"]))
            self.assertIn("snapshot_sha256",str(result["events"]))
            self.assertFalse(list((self.root/"worker").glob("lc-job-*")))
            digest,_,_,identity=registry.propose("laptop","python_test","demo")
            with self.assertRaises(ValueError):registry.run("laptop","python_test","demo",digest,threading.Event(),"0"*64)
            before=self.store.read("demo","test_math.py")
            self.store.write("edit","demo","test_math.py",before["content"]+"# edited\n",before["sha256"])
            count=len(worker.jobs)
            with self.assertRaises(ValueError):registry.run("laptop","python_test","demo",digest,threading.Event())
            self.assertEqual(len(worker.jobs),count)
        finally:shutdown(server)
    def test_manual_terminal_exact_approval_no_model(self):
        runtime=ws.Runtime(self.store,lambda *_:self.fail("Manual terminal must not call model"))
        self.store.project("demo",create=True)
        self.store.write("edit","demo","hello.py","print('manual verified')\n","")
        job=runtime.manual_terminal("demo",["python3","hello.py"])
        pending=self.store.get(job)
        self.assertEqual(pending["status"],"approval")
        runtime.approve(job,pending["approval"]["nonce"],True)
        result=until(runtime,job);self.assertEqual(result["status"],"completed",result);self.assertIn("manual verified",str(result["events"]))
    def test_comfy_video_output_probed(self):
        import shutil,subprocess
        if not shutil.which("ffmpeg") or not shutil.which("ffprobe"):self.skipTest("ffmpeg/ffprobe not installed")
        clip=self.root/"fixture.mp4"
        subprocess.run(["ffmpeg","-y","-loglevel","error","-f","lavfi","-i","color=c=green:s=256x256:r=6","-frames:v","6","-c:v","libx264","-pix_fmt","yuv420p",str(clip)],check=True,timeout=20)
        data=clip.read_bytes()
        class Comfy(http.server.BaseHTTPRequestHandler):
            def log_message(self,*args):pass
            def reply(self,data):self.send_response(200);self.send_header("Content-Length",str(len(data)));self.end_headers();self.wfile.write(data)
            def do_POST(self):
                self.rfile.read(int(self.headers["Content-Length"]));self.reply(b'{"prompt_id":"video1"}')
            def do_GET(self):
                if self.path.startswith("/history"):self.reply(json.dumps({"video1":{"status":{"status_str":"success"},"outputs":{"9":{"videos":[{"filename":"clip.mp4","type":"output"}]}}}}).encode())
                else:self.reply(data)
        backend=serve(Comfy)
        try:
            workflows=self.root/"workflows";workflows.mkdir()
            (workflows/"video.json").write_text(json.dumps({"kind":"video","output_node":"9","workflow":{"1":{"inputs":{"text":"LC_PROMPT","frames":"LC_FRAMES"}}}}))
            engine=ComfyRenderer(self.root,backend.server_port)
            result=engine.render("video",{"prompt":"green abstract animation","negative":"","width":512,"height":512,"steps":20,"seed":8,"frames":49},threading.Event())
            self.assertEqual((result["width"],result["height"],result["frames"]),(256,256,6))
            self.assertEqual(base64.b64decode(result["data"]),data)
        finally:shutdown(backend)
    def test_comfy_workflow_actual_http_and_png(self):
        img=png(512,768);sent=[]
        class Comfy(http.server.BaseHTTPRequestHandler):
            def log_message(self,*args):pass
            def send(self,data,mime="application/json"):
                self.send_response(200);self.send_header("Content-Type",mime);self.send_header("Content-Length",str(len(data)));self.end_headers();self.wfile.write(data)
            def do_POST(self):
                body=json.loads(self.rfile.read(int(self.headers["Content-Length"])));sent.append(body);self.send(b'{"prompt_id":"render1"}')
            def do_GET(self):
                if self.path.startswith("/history"):self.send(json.dumps({"render1":{"status":{"status_str":"success"},"outputs":{"9":{"images":[{"filename":"image.png","type":"output"}]}}}}).encode())
                elif self.path.startswith("/view?"):self.send(img,"image/png")
                else:self.send(b"{}")
        backend=serve(Comfy)
        try:
            workflow=self.root/"workflows";workflow.mkdir()
            (workflow/"portrait.json").write_text(json.dumps({"kind":"image","title":"Portrait","output_node":"9","workflow":{"1":{"inputs":{"text":"LC_PROMPT","width":"LC_WIDTH","seed":"LC_SEED","negative":"LC_NEGATIVE"}}}}))
            engine=ComfyRenderer(self.root,backend.server_port)
            settings={"prompt":"a green landscape","negative":"blur","width":512,"height":768,"frames":1,"steps":28,"seed":7}
            result=engine.render("portrait",settings,threading.Event())
            self.assertEqual((result["width"],result["height"]),(512,768));self.assertEqual(base64.b64decode(result["data"]),img)
            self.assertEqual(sent[0]["prompt"]["1"]["inputs"]["seed"],7);self.assertEqual(sent[0]["prompt"]["1"]["inputs"]["negative"],"blur")
        finally:shutdown(backend)
if __name__=="__main__":unittest.main()

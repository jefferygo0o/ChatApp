#!/usr/bin/env python3
"""Opt-in remote build/test and ComfyUI worker. Bind to loopback; use SSH forwarding.

Run under a dedicated low-privilege user or container. The worker executes
trusted project scripts; it is not a container or an OS sandbox itself.
"""
import argparse
import base64
import hashlib
import hmac
import http.server
import json
import os
from pathlib import Path, PurePosixPath
import re
import secrets
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time
import urllib.parse
import urllib.request

MAX_BODY=8*1024*1024
MAX_MEDIA=8*1024*1024
MAX_FILE=128*1024
MAX_PROJECT=3*1024*1024
COMMANDS={"python_test":[[sys.executable,"-m","unittest","discover","-v"]],"npm_build":[["npm","run","build"]],"npm_test":[["npm","test"]],"npm_ci_build":[["npm","ci","--ignore-scripts","--no-audit","--no-fund"],["npm","run","build"]],"npm_ci_test":[["npm","ci","--ignore-scripts","--no-audit","--no-fund"],["npm","test"]]}
SAFE_ID=re.compile(r"[A-Za-z0-9_-]{1,80}")
SECRET=re.compile(r"(?i)(github_pat_|gh[pousr]_[A-Za-z0-9]{12,}|-----BEGIN [A-Z ]*PRIVATE KEY-----|(?:api[_-]?key|password|access[_-]?token)\s*[:=]\s*['\"][^'\"]{8,})")
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args,**kwargs):return None
OPENER=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect())
def checked_path(path):
    if not isinstance(path,str) or len(path)>240:raise ValueError("Unsupported path")
    parts=path.split("/")
    if len(parts)>12 or any(not re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9_. @+-]{0,79}",p) or p.lower().startswith(("secret","credential","id_rsa","id_ed25519")) or p.lower().endswith((".pem",".key",".p12",".pfx",".jks")) or p in {"node_modules","venv","__pycache__","vendor"} for p in parts):raise ValueError("Protected path")
    return parts
def unpack(root,files):
    if not isinstance(files,list) or len(files)>240:raise ValueError("Snapshot file limit")
    seen=set();total=0;manifest=[]
    for item in files:
        if not isinstance(item,dict) or set(item)!={"path","data","sha256"}:raise ValueError("Invalid snapshot entry")
        parts=checked_path(item["path"]);key="/".join(parts).casefold()
        if key in seen:raise ValueError("Duplicate path")
        seen.add(key)
        data=base64.b64decode(item["data"],validate=True);total+=len(data)
        if len(data)>MAX_FILE or total>MAX_PROJECT or hashlib.sha256(data).hexdigest()!=item["sha256"]:raise ValueError("Snapshot integrity or size error")
        text=data.decode("utf-8")
        if "\x00" in text or SECRET.search(text):raise ValueError("Protected content")
        p=root.joinpath(*parts);p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(data)
        manifest.append(item["path"])
    return manifest
def token_file(path):
    if path.is_symlink():raise ValueError("Worker token must not be a symlink")
    if not path.exists():
        fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
        with os.fdopen(fd,"w") as f:f.write(secrets.token_urlsafe(32)+"\n")
    token=path.read_text().strip()
    if not re.fullmatch(r"[A-Za-z0-9_-]{43}",token):raise ValueError("Invalid worker token")
    return token
def validate_media(params):
    if not isinstance(params,dict) or set(params)!={"prompt","negative","seed","width","height","steps","frames"}:raise ValueError("Invalid media settings")
    for key in ("prompt","negative"):
        if not isinstance(params[key],str) or len(params[key])>1200 or SECRET.search(params[key]):raise ValueError("Protected or oversized prompt")
    if not params["prompt"].strip():raise ValueError("Prompt required")
    for key,low,high in (("seed",0,2**31-1),("width",256,1536),("height",256,1536),("steps",1,60),("frames",1,121)):
        if type(params[key]) is not int or not low<=params[key]<=high:raise ValueError("Invalid "+key)
    if params["width"]%8 or params["height"]%8:raise ValueError("Dimensions must be divisible by eight")
    return params
def render_template(value,params):
    if isinstance(value,dict):return {k:render_template(v,params) for k,v in value.items()}
    if isinstance(value,list):return [render_template(v,params) for v in value]
    if isinstance(value,str) and value.startswith("LC_") and value[3:].lower() in params:return params[value[3:].lower()]
    return value
class ComfyRenderer:
    """Admin-supplied ComfyUI API workflow JSON templates, no model downloads."""
    def __init__(self,root,port=8188):self.root=root;self.base="http://127.0.0.1:"+str(port)
    def profiles(self):
        out=[]
        for p in sorted((self.root/"workflows").glob("*.json")):
            if p.is_symlink() or p.stat().st_size>512*1024 or not SAFE_ID.fullmatch(p.stem):continue
            try:
                data=json.loads(p.read_text())
                if data.get("kind") not in ("image","video") or not isinstance(data.get("workflow"),dict) or not isinstance(data.get("output_node"),str):continue
                out.append({"id":p.stem,"kind":data["kind"],"title":str(data.get("title",p.stem))[:80]})
            except Exception:continue
        return out
    def request(self,path,data=None,limit=1024*1024,timeout=8):
        req=urllib.request.Request(self.base+path,data=json.dumps(data).encode() if data is not None else None,headers={"Content-Type":"application/json"})
        with OPENER.open(req,timeout=timeout) as response:
            raw=response.read(limit+1)
            if len(raw)>limit:raise ValueError("ComfyUI response too large")
            return raw
    def render(self,profile,params,cancelled):
        if profile not in {p["id"] for p in self.profiles()}:raise ValueError("Unknown media workflow")
        params=validate_media(params);template=json.loads((self.root/"workflows"/(profile+".json")).read_text())
        workflow=render_template(template["workflow"],params)
        prompt_id=json.loads(self.request("/prompt",{"prompt":workflow}))["prompt_id"]
        if not isinstance(prompt_id,str) or not re.fullmatch(r"[a-zA-Z0-9_-]{1,100}",prompt_id):raise ValueError("Invalid generation ID")
        deadline=time.monotonic()+900
        while time.monotonic()<deadline:
            if cancelled.is_set():
                # Do not interrupt other users' ComfyUI jobs; remove this pending ID.
                try:self.request("/queue",{"delete":[prompt_id]})
                except Exception:pass
                raise RuntimeError("Cancelled locally; a running ComfyUI job may finish remotely")
            history=json.loads(self.request("/history/"+prompt_id))
            if prompt_id in history:
                record=history[prompt_id]
                if record.get("status",{}).get("status_str")=="error":raise RuntimeError("The ComfyUI workflow failed")
                out=record.get("outputs",{}).get(template["output_node"],{})
                files=out.get("images",[]) if template["kind"]=="image" else out.get("gifs",[])+out.get("videos",[])
                if not files:raise RuntimeError("Workflow did not produce configured output")
                f=files[0]
                filename=f.get("filename","")
                ext=".png" if template["kind"]=="image" else ".mp4"
                if not filename.lower().endswith(ext) or Path(filename).name!=filename:raise ValueError("Workflow output must be "+ext)
                q=urllib.parse.urlencode({"filename":filename,"subfolder":f.get("subfolder",""),"type":"output"})
                if f.get("type","output")!="output" or ".." in f.get("subfolder","").split("/"):raise ValueError("Invalid workflow output")
                blob=self.request("/view?"+q,limit=MAX_MEDIA,timeout=25)
                if ext==".png":
                    import struct
                    if len(blob)<33 or blob[:8]!=b"\x89PNG\r\n\x1a\n" or blob[12:16]!=b"IHDR" or len(blob)>3*1024*1024:raise ValueError("Invalid or oversized PNG")
                    width,height=struct.unpack(">II",blob[16:24])
                else:
                    if len(blob)<20 or blob[4:8]!=b"ftyp":raise ValueError("Invalid MP4")
                    # Probe the actual video, not requested dimensions.
                    with tempfile.TemporaryDirectory() as folder:
                        p=Path(folder)/"render.mp4";p.write_bytes(blob)
                        result=subprocess.run(["ffprobe","-v","error","-select_streams","v:0","-show_entries","stream=width,height,nb_frames","-of","json",str(p)],capture_output=True,check=True,timeout=15)
                        stream=json.loads(result.stdout)["streams"][0];width,height=stream["width"],stream["height"]
                        frames=int(stream.get("nb_frames","0")) if str(stream.get("nb_frames","0")).isdigit() else 0
                return {"ok":True,"kind":template["kind"],"width":width,"height":height,"frames":frames if ext==".mp4" else 0,"sha256":hashlib.sha256(blob).hexdigest(),"data":base64.b64encode(blob).decode()}
            cancelled.wait(1)
        raise RuntimeError("Workflow timed out; inspect the remote queue")
class Worker:
    def __init__(self,root,recipes,renderer=None):
        self.root=root;root.mkdir(parents=True,exist_ok=True,mode=0o700);self.recipes=set(recipes)&set(COMMANDS);self.renderer=renderer or ComfyRenderer(root);self.lock=threading.Lock();self.jobs={}
    def status(self):
        with self.lock:return {"ready":True,"recipes":sorted(self.recipes),"profiles":self.renderer.profiles(),"busy":any(v["status"] in ("queued","running") for v in self.jobs.values())}
    def submit(self,body):
        job=body.get("id")
        if not isinstance(job,str) or not SAFE_ID.fullmatch(job):raise ValueError("Invalid job ID")
        kind=body.get("kind")
        if kind=="build":
            if set(body)!={"id","kind","recipe","files"} or body["recipe"] not in self.recipes:raise ValueError("Recipe not enabled on worker")
        elif kind=="media":
            if set(body)!={"id","kind","profile","settings"}:raise ValueError("Invalid media job")
            validate_media(body["settings"])
            if body["profile"] not in {p["id"] for p in self.renderer.profiles()}:raise ValueError("Unknown workflow")
        else:raise ValueError("Unknown job type")
        with self.lock:
            if job in self.jobs:raise ValueError("Job already exists")
            if any(v["status"] in ("queued","running") for v in self.jobs.values()):raise ValueError("Worker busy")
            # Keep only bounded receipts/results in memory.
            for key in list(self.jobs)[:-7]:self.jobs.pop(key,None)
            self.jobs[job]={"status":"queued","cancel":threading.Event(),"result":None}
        threading.Thread(target=self.run,args=(job,body),daemon=True).start()
        return {"id":job,"status":"queued"}
    def get(self,job):
        with self.lock:
            if job not in self.jobs:raise ValueError("Unknown worker job")
            d=self.jobs[job];return {"id":job,"status":d["status"],"result":d["result"]}
    def cancel(self,job):
        with self.lock:
            if job not in self.jobs:return False
            self.jobs[job]["cancel"].set();return True
    def run(self,job,body):
        with self.lock:d=self.jobs[job];d["status"]="running"
        start=time.monotonic()
        try:
            if body["kind"]=="media":result=self.renderer.render(body["profile"],body["settings"],d["cancel"])
            else:result=self.build(body,d["cancel"])
            if body["kind"]=="media":result["seconds"]=round(time.monotonic()-start,1)
            status="cancelled" if d["cancel"].is_set() else ("completed" if result.get("ok") else "failed")
        except Exception as exc:status="cancelled" if d["cancel"].is_set() else "failed";result={"ok":False,"output":SECRET.sub("[redacted]",str(exc))[:1000]}
        with self.lock:d["status"]=status;d["result"]=result
    def build(self,body,cancel):
        with tempfile.TemporaryDirectory(prefix="lc-job-",dir=self.root) as temp:
            root=Path(temp);manifest=unpack(root,body["files"])
            commands=COMMANDS[body["recipe"]]
            env={k:os.environ[k] for k in ("PATH","SYSTEMROOT","WINDIR","PATHEXT","COMSPEC","LD_LIBRARY_PATH") if k in os.environ}
            env.update({"HOME":temp,"TMPDIR":temp,"TEMP":temp,"TMP":temp,"CI":"true"})
            outputs=[];deadline=time.monotonic()+300
            for command in commands:
                exe=shutil.which(command[0])
                if not exe:raise ValueError("Worker executable unavailable")
                with tempfile.TemporaryFile() as log:
                    proc=subprocess.Popen([exe,*command[1:]],cwd=root,env=env,stdout=log,stderr=subprocess.STDOUT,stdin=subprocess.DEVNULL,start_new_session=os.name!="nt")
                    while proc.poll() is None:
                        if cancel.is_set() or time.monotonic()>deadline or log.tell()>1024*1024:
                            if os.name!="nt":os.killpg(proc.pid,signal.SIGTERM)
                            else:proc.terminate()
                            try:proc.wait(timeout=3)
                            except subprocess.TimeoutExpired:
                                if os.name!="nt":os.killpg(proc.pid,signal.SIGKILL)
                                else:proc.kill()
                                proc.wait()
                            raise RuntimeError("Worker job cancelled or exceeded its budget")
                        time.sleep(.1)
                    log.seek(0);outputs.append(SECRET.sub("[redacted]",log.read(8192).decode("utf-8","replace")))
                if proc.returncode!=0:break
            output="\n".join(outputs)[-8192:]
            return {"ok":proc.returncode==0,"exit":proc.returncode,"output":output,"files":len(manifest),"recipe":body["recipe"]}
class Handler(http.server.BaseHTTPRequestHandler):
    timeout=20
    def log_message(self,*args):pass
    def send_json(self,status,body):
        data=json.dumps(body).encode();self.send_response(status);self.send_header("Content-Type","application/json");self.send_header("Content-Length",str(len(data)));self.send_header("Cache-Control","no-store");self.end_headers()
        try:self.wfile.write(data)
        except OSError:pass
    def handle_request(self,post=False):
        if self.headers.get("Origin") or not hmac.compare_digest(self.headers.get("Authorization",""),"Bearer "+self.server.token):
            self.send_json(401,{"error":"Worker token required"});return
        try:
            parts=urllib.parse.urlsplit(self.path).path.strip("/").split("/");w=self.server.worker
            if not post and parts==["v1","health"]:return self.send_json(200,w.status())
            if post and parts==["v1","jobs"]:
                n=int(self.headers.get("Content-Length","0"))
                if not 0<n<=MAX_BODY or self.headers.get("Content-Type","").split(";")[0]!="application/json":raise ValueError("Invalid job request")
                return self.send_json(201,w.submit(json.loads(self.rfile.read(n))))
            if not post and len(parts)==3 and parts[:2]==["v1","jobs"]:return self.send_json(200,w.get(parts[2]))
            if post and len(parts)==4 and parts[:2]==["v1","jobs"] and parts[3]=="cancel":return self.send_json(200,{"cancelled":w.cancel(parts[2])})
            self.send_json(404,{"error":"Unknown endpoint"})
        except (ValueError,KeyError,TypeError,UnicodeError) as e:self.send_json(400,{"error":str(e)[:300]})
        except Exception:self.send_json(500,{"error":"Worker request failed"})
    def do_GET(self):self.handle_request()
    def do_POST(self):self.handle_request(True)
def main():
    p=argparse.ArgumentParser();p.add_argument("--root",type=Path,default=Path.home()/"lc-worker");p.add_argument("--port",type=int,default=18100);p.add_argument("--recipes",nargs="*",choices=list(COMMANDS),default=[]);p.add_argument("--comfy-port",type=int,default=8188);args=p.parse_args()
    args.root.mkdir(parents=True,exist_ok=True,mode=0o700);s=http.server.ThreadingHTTPServer(("127.0.0.1",args.port),Handler);s.token=token_file(args.root/"worker.token");s.worker=Worker(args.root,args.recipes,ComfyRenderer(args.root,args.comfy_port))
    print("Local Chat worker listening on loopback. Token file:",args.root/"worker.token",flush=True);s.serve_forever()
if __name__=="__main__":main()

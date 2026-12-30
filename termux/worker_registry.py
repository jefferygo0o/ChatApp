"""Only user-registered, authenticated loopback tunnels. Never scan the LAN."""
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import threading
import time
import urllib.request
import uuid
from marketplace import atomic
from remote_worker import OPENER, MAX_PROJECT, MAX_FILE, SAFE_ID, SECRET, validate_media
class Workers:
    def __init__(self,store):
        self.store=store;self.file=store.root/"workers.json";self.lock=threading.RLock()
    def config(self):
        if self.file.is_symlink():raise ValueError("Worker registry cannot be a link")
        if not self.file.exists():return {}
        config=json.loads(self.file.read_text())
        if not isinstance(config,dict):raise ValueError("Invalid worker registry")
        return config
    def register(self,name,port,token):
        if not isinstance(name,str) or not SAFE_ID.fullmatch(name) or type(port) is not int or not 18100<=port<=18199 or not isinstance(token,str) or not re.fullmatch(r"[A-Za-z0-9_-]{43}",token):
            raise ValueError("Use a worker name, SSH tunnel port 18100–18199 and its token")
        info={"port":port,"token":token}
        health=self.request(info,"/v1/health")
        if not health.get("ready"):raise ValueError("Worker is not ready")
        with self.lock:
            config=self.config()
            if name not in config and len(config)>=8:raise ValueError("Maximum eight workers")
            config[name]=info;atomic(self.file,json.dumps(config))
        return {"name":name,"port":port,"health":health}
    def remove(self,name):
        with self.lock:
            config=self.config();config.pop(name,None);atomic(self.file,json.dumps(config))
    def get(self,name):
        item=self.config().get(name)
        if not item or type(item.get("port")) is not int or not 18100<=item["port"]<=18199 or not re.fullmatch(r"[A-Za-z0-9_-]{43}",item.get("token","")):raise ValueError("Worker is not registered")
        return item
    def request(self,item,path,body=None,limit=1024*1024,timeout=5):
        req=urllib.request.Request("http://127.0.0.1:"+str(item["port"])+path,data=json.dumps(body).encode() if body is not None else None,headers={"Authorization":"Bearer "+item["token"],"Content-Type":"application/json"})
        try:
            with OPENER.open(req,timeout=timeout) as response:
                data=response.read(limit+1)
                if len(data)>limit:raise ValueError("Worker response exceeds limit")
                return json.loads(data)
        except urllib.error.HTTPError as e:
            raise ValueError("Worker rejected request (HTTP "+str(e.code)+")") from e
        except urllib.error.URLError as e:raise ValueError("Worker tunnel is offline") from e
    def list(self,probe=False):
        result=[]
        for name in self.config():
            try:
                info=self.get(name);item={"name":name,"port":info["port"]}
                if probe:
                    try:item.update(self.request(info,"/v1/health",timeout=2));item["online"]=True
                    except Exception:item["online"]=False
                result.append(item)
            except ValueError:continue
        return {"workers":result}
    def snapshot(self,project):
        root=self.store.project(project);files=[];total=0
        entries=self.store.files(project,241)
        if len(entries)>240:raise ValueError("Project exceeds worker snapshot file limit")
        for entry in sorted(entries,key=lambda x:x["path"]):
            path=entry["path"];p=self.store.path(root,path)
            if entry["bytes"]>MAX_FILE:raise ValueError("Snapshot file too large: "+path)
            raw=p.read_bytes();total+=len(raw)
            if len(raw)>MAX_FILE or total>MAX_PROJECT:raise ValueError("Snapshot exceeds worker size limit")
            try:text=raw.decode("utf-8")
            except UnicodeError:raise ValueError("Only UTF-8 project files are transferred: "+path)
            if "\x00" in text or SECRET.search(text):raise ValueError("Snapshot contains protected content: "+path)
            files.append({"path":path,"data":base64.b64encode(raw).decode(),"sha256":hashlib.sha256(raw).hexdigest()})
        if not files:raise ValueError("No project files to delegate")
        digest=hashlib.sha256(json.dumps([(x["path"],x["sha256"]) for x in files],separators=(",",":")).encode()).hexdigest()
        return files,digest,total
    @staticmethod
    def fingerprint(info):return hashlib.sha256(json.dumps(info,sort_keys=True,separators=(",",":")).encode()).hexdigest()
    def propose(self,name,recipe,project):
        info=self.get(name);health=self.request(info,"/v1/health")
        if recipe not in health.get("recipes",[]):raise ValueError("Recipe not enabled on selected worker")
        files,digest,size=self.snapshot(project)
        return digest,len(files),size,self.fingerprint(info)
    def run(self,name,recipe,project,digest,stop,worker_fingerprint=None):
        info=self.get(name)
        if worker_fingerprint is not None and not __import__("hmac").compare_digest(self.fingerprint(info),worker_fingerprint):raise ValueError("Worker connection changed after approval. Request a fresh approval.")
        files,actual,size=self.snapshot(project)
        if digest!=actual:raise ValueError("Project changed after remote approval. Request a fresh approval.")
        if stop.is_set():raise InterruptedError()
        job=uuid.uuid4().hex
        self.request(info,"/v1/jobs",{"id":job,"kind":"build","recipe":recipe,"files":files},timeout=15)
        end=time.monotonic()+330
        try:
            while time.monotonic()<end:
                if stop.is_set():raise InterruptedError()
                state=self.request(info,"/v1/jobs/"+job)
                if state["status"] not in ("queued","running"):
                    result=state.get("result") or {"ok":False,"output":"No worker result"}
                    return {**result,"worker":name,"snapshot_sha256":digest,"remote_job":job,"snapshot_bytes":size}
                stop.wait(.5)
            raise ValueError("Remote job timed out")
        except Exception:
            try:self.request(info,"/v1/jobs/"+job+"/cancel",{})
            except Exception:pass
            raise
    def media_start(self,name,job,profile,settings):
        if not SAFE_ID.fullmatch(job) or not SAFE_ID.fullmatch(profile):raise ValueError("Invalid media job")
        validate_media(settings)
        return self.request(self.get(name),"/v1/jobs",{"id":job,"kind":"media","profile":profile,"settings":settings},timeout=15)
    def media_poll(self,name,job):
        if not SAFE_ID.fullmatch(job):raise ValueError("Invalid media job")
        return self.request(self.get(name),"/v1/jobs/"+job,limit=12*1024*1024,timeout=15)
    def media_cancel(self,name,job):
        if not SAFE_ID.fullmatch(job):raise ValueError("Invalid media job")
        return self.request(self.get(name),"/v1/jobs/"+job+"/cancel",{})

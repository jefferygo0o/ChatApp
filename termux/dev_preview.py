"""Bounded, explicitly approved Vite/Next development preview process."""
import atexit
import json
import os
from pathlib import Path
import shutil
import signal
import socket
import subprocess
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import re
from preview_proxy import PreviewProxy

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args,**kwargs):return None
OPENER=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect())

class DevPreview:
    def __init__(self):
        self.lock=threading.Lock();self.process=None;self.project=None;self.port=None
        self.log=None;self.started=0;self.proxy=None
        atexit.register(self.close)
    def status(self,project):
        with self.lock:
            running=bool(self.process and self.process.poll() is None and self.project==project)
            log=""
            if self.log and self.project==project:
                try:
                    size=os.fstat(self.log.fileno()).st_size
                    log=os.pread(self.log.fileno(),min(size,4000),max(0,size-4000)).decode("utf-8","replace")
                    log=re.sub(r"(?i)(password|token|api.?key|secret)\s*[:=]\s*[^\s]+",r"\1=[redacted]",log)
                except OSError:pass
            return {"running":running,"project":project,"kind":"local-dev","read_only_http":False,"log":log}
    def start(self,project,root):
        with self.lock:
            if self.process and self.process.poll() is None:raise ValueError("Stop the existing development preview first")
            with socket.socket() as sock:
                sock.bind(("127.0.0.1",0));port=sock.getsockname()[1]
            manifest=root/"localchat-preview.json"
            if manifest.is_file() and not manifest.is_symlink() and manifest.stat().st_size<=4096:
                cfg=json.loads(manifest.read_text())
                if cfg.get("kind") in ("uvicorn","flask"):
                    module=cfg.get("app","app:app")
                    if not isinstance(module,str) or not re.fullmatch(r"[a-zA-Z_][a-zA-Z0-9_.]*(?::[a-zA-Z_][a-zA-Z0-9_]*)?",module):raise ValueError("Invalid Python application module")
                    python=shutil.which("python3")
                    if not python:raise ValueError("Install Python in Termux")
                    command=[python,"-m","uvicorn",module,"--host","127.0.0.1","--port",str(port)] if cfg["kind"]=="uvicorn" else [python,"-m","flask","--app",module,"run","--host","127.0.0.1","--port",str(port)]
                elif cfg.get("kind")=="node":
                    npm=shutil.which("npm")
                    if not npm:raise ValueError("Install Node.js/npm")
                    command=[npm,"run","dev"]
                else:raise ValueError("Unsupported preview manifest kind")
            else:
                package=root/"package.json"
                if package.is_symlink() or not package.is_file() or package.stat().st_size>128*1024:raise ValueError("Project package.json or localchat-preview.json not found")
                info=json.loads(package.read_text());deps={**info.get("dependencies",{}),**info.get("devDependencies",{})}
                if not isinstance(info.get("scripts",{}).get("dev"),str):raise ValueError("Project has no dev script")
                if "vite" in deps:flags=["--host","127.0.0.1","--strictPort"]
                elif "next" in deps:flags=["--hostname","127.0.0.1"]
                else:raise ValueError("For other Node backends add localchat-preview.json")
                npm=shutil.which("npm")
                if not npm:raise ValueError("Install Node.js/npm in Termux first")
                command=[npm,"run","dev","--",*flags,"--port",str(port)]
            # The user explicitly approved execution of this package's dev script.
            env={k:os.environ[k] for k in ("PATH","PREFIX","LD_LIBRARY_PATH","ANDROID_ROOT","ANDROID_DATA") if k in os.environ}
            env.update({"HOME":str(root),"TMPDIR":str(root),"CI":"true","NEXT_TELEMETRY_DISABLED":"1","HOST":"127.0.0.1","PORT":str(port)})
            if self.log:self.log.close()
            self.log=tempfile.TemporaryFile()
            self.process=subprocess.Popen(command,cwd=root,env=env,
                stdin=subprocess.DEVNULL,stdout=self.log,stderr=subprocess.STDOUT,start_new_session=True)
            self.project=project;self.port=port;self.started=time.monotonic()
            threading.Thread(target=self.watch,args=(self.process,),daemon=True).start()
            return {"running":True,"project":project,"kind":"local-dev","read_only_http":False}
    def watch(self,process):
        while process.poll() is None:
            time.sleep(2)
            with self.lock:
                if self.process is not process:return
                if time.monotonic()-self.started>1800 or (self.log and self.log.tell()>1024*1024):
                    self._stop_locked();return
    def _stop_locked(self):
        if self.proxy:self.proxy.close();self.proxy=None
        process=self.process
        if process and process.poll() is None:
            try:os.killpg(process.pid,signal.SIGTERM)
            except OSError:pass
            try:process.wait(timeout=2)
            except subprocess.TimeoutExpired:
                try:os.killpg(process.pid,signal.SIGKILL)
                except OSError:pass
                process.wait()
        if self.log:self.log.close()
        self.log=None;self.process=None;self.project=None;self.port=None
    def stop(self,project):
        with self.lock:
            if self.project!=project:return False
            self._stop_locked();return True
    def close(self):
        with self.lock:self._stop_locked()
    def session(self,project):
        with self.lock:
            if self.project!=project or not self.process or self.process.poll() is not None:raise ValueError("Development preview is not running")
            process=self.process
            if self.proxy:self.proxy.close()
            self.proxy=PreviewProxy(self.port,lambda:self.process is process and process.poll() is None)
            return {"url":self.proxy.url(),"interactive":True}
    def asset(self,project,path):
        with self.lock:
            if self.project!=project or not self.process or self.process.poll() is not None:
                raise ValueError("Development preview is not running")
            port=self.port
        if not isinstance(path,str) or len(path)>1000 or "\\" in path or "\x00" in path or path.startswith("//"):
            raise ValueError("Invalid preview route")
        # Only the known, user-approved loopback server. Never follow redirects.
        parsed=urllib.parse.urlsplit("/"+path.lstrip("/"))
        decoded=urllib.parse.unquote(parsed.path)
        parts=decoded.split("/")
        if (parsed.fragment or parsed.netloc or "\\" in decoded or "\x00" in decoded or "%" in decoded or
            any(part in {".","..","@fs",".git"} or part.startswith(".env") or part.lower().endswith((".pem",".key")) for part in parts)):
            raise ValueError("Protected preview route")
        url="http://127.0.0.1:"+str(port)+urllib.parse.quote(parsed.path,safe="/:@!$&'()*+,;=-._~%")
        if parsed.query:url+="?"+urllib.parse.quote(parsed.query,safe=":@!$&'()*+,;=-._~%/?")
        try:
            request=urllib.request.Request(url,headers={"Accept-Encoding":"identity"})
            with OPENER.open(request,timeout=5) as response:
                mime=response.headers.get_content_type()
                if mime not in {"text/html","text/css","text/javascript","application/javascript","application/json","image/png","image/jpeg","image/webp","image/svg+xml","image/gif","image/x-icon","font/woff","font/woff2","application/font-woff","application/octet-stream","text/plain"}:
                    raise ValueError("Unsupported preview response type")
                data=response.read(4*1024*1024+1)
                if len(data)>4*1024*1024:raise ValueError("Development preview response too large")
                return data,mime
        except (urllib.error.URLError,TimeoutError) as exc:
            raise ValueError("Development server is starting or unavailable. Check the project dependencies.") from exc

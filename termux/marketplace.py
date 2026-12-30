"""Offline, bundled, inspectable marketplace. No arbitrary package downloads."""
import json
import os
from pathlib import Path
import sys
import tempfile
import threading
CATALOG={
 "skill-web-quality":{"kind":"skill","title":"Web quality reviewer","description":"Check responsive design, accessibility, HTML semantics, forms, and regressions.","content":"# Web quality review\nInspect actual files and intended screens. Check accessible names, keyboard focus, responsive widths, semantic headings and errors. Run project tests if approved. Record evidence and unresolved gaps; do not invent Lighthouse scores."},
 "skill-test-repair":{"kind":"skill","title":"Test and repair","description":"Reproduce failures, make focused fixes, repeat the same tests.","content":"# Test and repair\nRead test configuration and failure logs. Make one focused repair at a time. Re-run the same failing check before claiming success. Do not delete or weaken tests to force a pass. Record reproducible commands and remaining blockers."},
 "skill-api-builder":{"kind":"skill","title":"API and database builder","description":"Plan data models, validation, migrations, auth and request tests.","content":"# API builder\nDefine contracts, authorization boundaries, validation, and persistence. Use migrations and fixtures. Verify success, invalid input, unauthorized access, and error paths. Do not expose keys or deploy without explicit permission."},
 "mcp-localchat-text":{"kind":"mcp","title":"Offline text and JSON tools","description":"Validate/format JSON, count text, and hash supplied text. No file or network access.","tools":["format_json","text_sha256","text_stats"]}
}
def atomic(path,data):
    path.parent.mkdir(parents=True,exist_ok=True,mode=0o700)
    if path.is_symlink():raise ValueError("Refusing a linked marketplace file")
    fd,tmp=tempfile.mkstemp(dir=path.parent,prefix=".lc-market-")
    try:
        with os.fdopen(fd,"w") as f:f.write(data)
        os.replace(tmp,path)
    finally:
        if os.path.exists(tmp):os.unlink(tmp)
class Marketplace:
    def __init__(self,root):self.root=root;self.lock=threading.RLock()
    def _config(self):
        p=self.root/"plugins.json"
        if p.is_symlink():raise ValueError("Linked plugin configuration")
        return json.loads(p.read_text()) if p.is_file() else {}
    def _plugin(self,item):
        return {"enabled":True,"argv":[sys.executable,str(Path(__file__).with_name("builtin_mcp.py").resolve())],"allowed_tools":item["tools"]}
    def list(self):
        with self.lock:
            config=self._config()
            items=[]
            for key,item in CATALOG.items():
                p=self.root/"skills"/(key+".md")
                installed=(config.get(key)==self._plugin(item)) if item["kind"]=="mcp" else (p.is_file() and not p.is_symlink() and p.read_text()==item["content"])
                items.append({"id":key,**item,"installed":installed,"publisher":"Local Chat","version":"1.0"})
            return {"items":items}
    def set(self,key,install):
        if key not in CATALOG or type(install) is not bool:raise ValueError("Unknown catalog item")
        item=CATALOG[key]
        with self.lock:
            if item["kind"]=="skill":
                p=self.root/"skills"/(key+".md")
                if p.is_symlink() or (p.exists() and p.read_text()!=item["content"]):raise ValueError("User-modified skill; manage it manually")
                if install:atomic(p,item["content"])
                elif p.exists():p.unlink()
            else:
                p=self.root/"plugins.json";config=self._config();entry=self._plugin(item)
                if key in config and config[key]!=entry:raise ValueError("User-modified connector; manage it manually")
                if install:config[key]=entry
                else:config.pop(key,None)
                atomic(p,json.dumps(config,indent=2))
        return self.list()

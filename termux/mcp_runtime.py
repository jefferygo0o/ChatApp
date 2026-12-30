"""User-configured local MCP stdio connectors, with bounded discovery and calls.

Only the user can edit the private runtime plugins.json. MCP servers execute
with Termux permissions, not an OS sandbox. Never auto-install unknown plugins.
"""
import json
import os
from pathlib import Path
import re
import selectors
import shutil
import signal
import subprocess
import time

NAME=re.compile(r"[A-Za-z0-9_-]{1,80}")
MAX_MESSAGE=256*1024

class Session:
    def __init__(self,argv,root):
        exe=shutil.which(argv[0])
        if not exe:raise ValueError("Configured MCP executable is missing")
        self.p=subprocess.Popen([exe,*argv[1:]],cwd=root,stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,start_new_session=True,bufsize=0)
        self.seq=0;self.buffer=b""
        self.selector=selectors.DefaultSelector();self.selector.register(self.p.stdout,selectors.EVENT_READ)
    def send(self,body):
        data=json.dumps(body,separators=(",",":")).encode()+b"\n"
        if len(data)>MAX_MESSAGE:raise ValueError("MCP request too large")
        self.p.stdin.write(data);self.p.stdin.flush()
    def receive(self,deadline):
        while time.monotonic()<deadline:
            if b"\n" in self.buffer:
                line,self.buffer=self.buffer.split(b"\n",1)
                if not line.strip():continue
                return json.loads(line)
            ready=self.selector.select(timeout=max(0,deadline-time.monotonic()))
            if not ready:break
            data=os.read(self.p.stdout.fileno(),16384)
            if not data:raise ValueError("MCP server closed its output")
            self.buffer+=data
            if len(self.buffer)>MAX_MESSAGE:raise ValueError("MCP response too large")
        raise TimeoutError("MCP server response timed out")
    def rpc(self,method,params=None):
        self.seq+=1;rid=self.seq
        self.send({"jsonrpc":"2.0","id":rid,"method":method,"params":params or {}})
        deadline=time.monotonic()+12
        for _ in range(30):
            value=self.receive(deadline)
            if isinstance(value,dict) and value.get("id")==rid:
                if "error" in value:raise ValueError("MCP server returned an error")
                return value.get("result",{})
            # Do not grant server-initiated sampling, roots or filesystem access.
            if isinstance(value,dict) and "method" in value and "id" in value:
                self.send({"jsonrpc":"2.0","id":value["id"],"error":{"code":-32601,"message":"Client method unsupported"}})
        raise ValueError("MCP response was not valid")
    def initialize(self):
        result=self.rpc("initialize",{"protocolVersion":"2025-03-26","capabilities":{},
            "clientInfo":{"name":"Local Chat","version":"17"}})
        if not isinstance(result,dict) or "protocolVersion" not in result:
            raise ValueError("MCP initialization failed")
        self.send({"jsonrpc":"2.0","method":"notifications/initialized"})
    def close(self):
        self.selector.close()
        try: self.p.stdin.close()
        except OSError:pass
        if self.p.poll() is None:
            try:os.killpg(self.p.pid,signal.SIGTERM)
            except OSError:pass
            try:self.p.wait(timeout=2)
            except subprocess.TimeoutExpired:
                try:os.killpg(self.p.pid,signal.SIGKILL)
                except OSError:pass
                self.p.wait()
        try:self.p.stdout.close()
        except OSError:pass

class Plugins:
    def __init__(self,root):self.root=Path(root)
    def config(self):
        p=self.root/"plugins.json"
        if not p.exists():return {}
        if p.is_symlink() or p.stat().st_size>32*1024:raise ValueError("Invalid plugin configuration")
        data=json.loads(p.read_text())
        if not isinstance(data,dict) or len(data)>10:raise ValueError("Expected up to ten user-configured MCP servers")
        valid={}
        for name,value in data.items():
            if not NAME.fullmatch(name) or not isinstance(value,dict) or value.get("enabled") is not True:continue
            argv=value.get("argv");tools=value.get("allowed_tools")
            if not isinstance(argv,list) or not 1<=len(argv)<=24 or not all(isinstance(x,str) and 0<len(x)<=1000 and "\x00" not in x for x in argv):raise ValueError("Invalid MCP server argv")
            if not isinstance(tools,list) or not 1<=len(tools)<=30 or not all(isinstance(x,str) and NAME.fullmatch(x) for x in tools):raise ValueError("Invalid MCP tool allowlist")
            valid[name]={"argv":argv,"tools":tools}
        return valid
    def list(self):
        # No model-selected command is ever started; names and tools come from user config.
        return [{"server":name,"allowed_tools":value["tools"]} for name,value in self.config().items()]
    def validate(self,server,tool,args):
        config=self.config()
        if server not in config or tool not in config[server]["tools"]:raise ValueError("MCP tool not enabled by the user")
        if not isinstance(args,dict) or len(json.dumps(args))>10000:raise ValueError("MCP arguments exceed limit")
        return config[server]
    def discover(self,server):
        config=self.config()
        if server not in config:raise ValueError("MCP server not enabled")
        item=config[server];session=Session(item["argv"],self.root)
        try:
            session.initialize()
            result=session.rpc("tools/list")
            return [{"name":t.get("name"),"description":str(t.get("description",""))[:500],"inputSchema":t.get("inputSchema",{})}
                    for t in result.get("tools",[])[:100] if isinstance(t,dict) and t.get("name") in item["tools"]]
        finally:session.close()
    def call(self,server,tool,args):
        item=self.validate(server,tool,args);session=Session(item["argv"],self.root)
        try:
            session.initialize()
            result=session.rpc("tools/list")
            if not any(isinstance(t,dict) and t.get("name")==tool for t in result.get("tools",[])):raise ValueError("MCP tool missing on server")
            response=session.rpc("tools/call",{"name":tool,"arguments":args})
            return {"ok":not response.get("isError",False),"content":response.get("content",[]),"structuredContent":response.get("structuredContent",{})}
        finally:session.close()

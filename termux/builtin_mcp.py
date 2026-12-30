"""Bundled, offline JSON/text MCP tools. No network, files or shell."""
import hashlib
import json
import sys
TOOLS=[
 {"name":"format_json","description":"Validate and format JSON text.","inputSchema":{"type":"object","properties":{"text":{"type":"string"}},"required":["text"],"additionalProperties":False}},
 {"name":"text_sha256","description":"Compute the SHA-256 hash of supplied text.","inputSchema":{"type":"object","properties":{"text":{"type":"string"}},"required":["text"],"additionalProperties":False}},
 {"name":"text_stats","description":"Count words, characters and lines of supplied text.","inputSchema":{"type":"object","properties":{"text":{"type":"string"}},"required":["text"],"additionalProperties":False}}]
def call(name,args):
    if not isinstance(args,dict) or set(args)!={"text"} or not isinstance(args["text"],str) or len(args["text"])>8000:raise ValueError("Invalid text")
    text=args["text"]
    if name=="format_json":return json.dumps(json.loads(text),indent=2,ensure_ascii=False)
    if name=="text_sha256":return hashlib.sha256(text.encode()).hexdigest()
    if name=="text_stats":return json.dumps({"words":len(text.split()),"characters":len(text),"lines":len(text.splitlines())})
    raise ValueError("Unknown tool")
def main():
    for line in sys.stdin:
        try:
            if len(line)>256*1024:continue
            q=json.loads(line)
            if "id" not in q:continue
            method=q["method"]
            if method=="initialize":r={"protocolVersion":"2025-03-26","capabilities":{"tools":{}},"serverInfo":{"name":"localchat-text","version":"1.0"}}
            elif method=="tools/list":r={"tools":TOOLS}
            elif method=="tools/call":
                try:r={"content":[{"type":"text","text":call(q["params"]["name"],q["params"]["arguments"])}]}
                except Exception as e:r={"isError":True,"content":[{"type":"text","text":str(e)[:300]}]}
            else:r={}
            print(json.dumps({"jsonrpc":"2.0","id":q["id"],"result":r}),flush=True)
        except Exception:continue
if __name__=="__main__":main()

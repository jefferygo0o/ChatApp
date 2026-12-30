"""Ephemeral isolated browser origin for approved development servers.
Supports HTTP methods, cookies and WebSocket upgrades on the same origin.
No forwarding to caller-selected hosts, no runtime credentials.
"""
import hashlib
import hmac
import http.client
import http.cookies
import http.server
import re
import secrets
import select
import socket
import threading
import time
import urllib.parse
MAX_REQUEST=2*1024*1024
MAX_RESPONSE=16*1024*1024
HOP={"connection","upgrade","proxy-authenticate","proxy-authorization","keep-alive","te","trailer","transfer-encoding","host","content-length","cookie","origin","referer"}
PROTECTED=re.compile(r"(?i)^(?:\.|\.\.|@fs|\.git|\.env.*|id_(?:rsa|ed25519)|.*\.(?:pem|key|p12|pfx))$")
def route(value):
    if not isinstance(value,str) or len(value)>3000 or not value.startswith("/") or value.startswith("//"):raise ValueError("Invalid route")
    p=urllib.parse.urlsplit(value);decoded=urllib.parse.unquote(p.path)
    if p.netloc or p.fragment or "%" in decoded or "\\" in decoded or any(ord(c)<32 for c in decoded) or any(PROTECTED.match(v) for v in decoded.split("/")):raise ValueError("Protected route")
    return p.path+("?" + p.query if p.query else "")
class ProxyHandler(http.server.BaseHTTPRequestHandler):
    timeout=25
    protocol_version="HTTP/1.1"
    def log_message(self,*_):pass
    def csp(self):
        return "default-src 'self' data: blob:; script-src 'self' 'unsafe-inline' 'unsafe-eval' blob:; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' data: blob:; connect-src 'self' ws://127.0.0.1:"+str(self.server.server_port)+"; form-action 'self'; frame-src 'self'; frame-ancestors 'none'; object-src 'none'; base-uri 'self'; worker-src 'none'"
    def error(self,code,message):
        data=message.encode();self.send_response(code);self.send_header("Content-Type","text/plain; charset=utf-8");self.send_header("Content-Length",str(len(data)));self.send_header("Cache-Control","no-store");self.send_header("Connection","close");self.end_headers();self.close_connection=True
        if self.command!="HEAD":
            try:self.wfile.write(data)
            except OSError:pass
    def cookie(self):
        try:
            c=http.cookies.SimpleCookie();c.load(self.headers.get("Cookie",""));return c
        except Exception:return http.cookies.SimpleCookie()
    def forward_headers(self):
        headers={k:v for k,v in self.headers.items() if k.lower() not in HOP and k.lower() not in {"accept-encoding","sec-fetch-site"}}
        headers["Host"]="127.0.0.1:"+str(self.server.upstream)
        headers["Accept-Encoding"]="identity"
        origin=self.headers.get("Origin")
        if origin:headers["Origin"]="http://127.0.0.1:"+str(self.server.upstream)
        cookie=self.cookie()
        for key in list(cookie):
            if key.startswith("LCSession_"):cookie.pop(key,None)
        if cookie:headers["Cookie"]="; ".join(k+"="+v.coded_value for k,v in cookie.items())
        return headers
    def handle_request(self):
        server=self.server
        if self.headers.get("Host")!="127.0.0.1:"+str(server.server_port) or (self.headers.get("Origin") and self.headers["Origin"]!=server.origin):
            return self.error(403,"Preview origin rejected")
        try:path=route(self.path)
        except ValueError:return self.error(403,"Protected preview path")
        # One time native launch secret exchanges for a private HttpOnly session cookie.
        if self.command=="GET" and path=="/__lc_open/"+server.token:
            with server.token_lock:
                if server.redeemed:return self.error(403,"Preview launch URL already used")
                server.redeemed=True
            self.send_response(303);self.send_header("Location","/");self.send_header("Set-Cookie",server.cookie_name+"="+server.token+"; HttpOnly; SameSite=Strict; Path=/");self.send_header("Referrer-Policy","no-referrer");self.send_header("Cache-Control","no-store");self.send_header("Content-Length","0");self.end_headers();return
        cookie=self.cookie();session=cookie.get(server.cookie_name)
        if not session or not hmac.compare_digest(session.value,server.token):return self.error(401,"Open preview from Local Chat")
        if not server.alive():return self.error(503,"Development server stopped")
        if self.headers.get("Upgrade","").lower()=="websocket":
            if self.command!="GET" or self.headers.get("Origin")!=server.origin:return self.error(403,"WebSocket origin rejected")
            return self.websocket(path)
        if self.command not in {"GET","HEAD","POST","PUT","PATCH","DELETE","OPTIONS"} or self.headers.get("Transfer-Encoding"):return self.error(405,"Unsupported preview request")
        try:
            n=int(self.headers.get("Content-Length","0"))
            if not 0<=n<=MAX_REQUEST:return self.error(413,"Request too large")
            body=self.rfile.read(n) if n else None
            connection=http.client.HTTPConnection("127.0.0.1",server.upstream,timeout=20)
            try:
                connection.request(self.command,path,body=body,headers=self.forward_headers())
                response=connection.getresponse();headers=response.getheaders();data=response.read(MAX_RESPONSE+1)
                if len(data)>MAX_RESPONSE:return self.error(413,"Preview response too large")
                self.send_response(response.status)
                for k,v in headers:
                    low=k.lower()
                    if low in HOP or low in {"content-security-policy","content-security-policy-report-only","cache-control","referrer-policy","x-frame-options","access-control-allow-origin","refresh","clear-site-data"}:continue
                    if low=="location":
                        dest=urllib.parse.urlsplit(urllib.parse.urljoin("http://127.0.0.1:"+str(server.upstream)+path,v))
                        if dest.netloc not in {"127.0.0.1:"+str(server.upstream),"127.0.0.1:"+str(server.server_port)}:continue
                        if dest.scheme!="http":continue
                        v=(dest.path or "/")+("?" + dest.query if dest.query else "")
                        try:v=route(v)
                        except ValueError:continue
                    if low=="set-cookie":
                        # Cookies are only for this preview; never override its auth cookie.
                        if v.lower().startswith("lcsession_") or re.search(r"(?i);\s*domain=",v):continue
                    self.send_header(k,v)
                self.send_header("Content-Security-Policy",self.csp());self.send_header("Referrer-Policy","no-referrer");self.send_header("Cache-Control","no-store")
                self.send_header("Content-Length",str(len(data)));self.end_headers()
                if self.command!="HEAD":self.wfile.write(data)
            finally:connection.close()
        except (OSError,ValueError,http.client.HTTPException):self.error(502,"Development server unavailable")
    def websocket(self,path):
        server=self.server
        try:
            upstream=socket.create_connection(("127.0.0.1",server.upstream),timeout=10)
            try:
                headers=self.forward_headers();headers["Connection"]="Upgrade";headers["Upgrade"]="websocket"
                request="GET "+path+" HTTP/1.1\r\n"+"".join(k+": "+v+"\r\n" for k,v in headers.items())+"\r\n"
                upstream.sendall(request.encode("latin1"));raw=b""
                while b"\r\n\r\n" not in raw:
                    chunk=upstream.recv(4096)
                    if not chunk or len(raw)>32768:raise ValueError("Invalid WebSocket response")
                    raw+=chunk
                header,rest=raw.split(b"\r\n\r\n",1);lines=header.decode("latin1").split("\r\n")
                if not re.match(r"HTTP/1\.[01] 101\b",lines[0]):return self.error(502,"WebSocket upgrade rejected")
                permitted=[]
                for line in lines[1:]:
                    if line.split(":",1)[0].lower() in {"upgrade","connection","sec-websocket-accept","sec-websocket-protocol","sec-websocket-extensions"}:permitted.append(line)
                self.connection.sendall(("HTTP/1.1 101 Switching Protocols\r\n"+"\r\n".join(permitted)+"\r\n\r\n").encode("latin1")+rest)
                self.close_connection=True
                self.connection.settimeout(10);upstream.settimeout(10)
                end=time.monotonic()+1800;total=0
                while server.alive() and time.monotonic()<end and total<128*1024*1024:
                    ready,_,_=select.select([self.connection,upstream],[],[],1)
                    for source in ready:
                        data=source.recv(65536)
                        if not data:return
                        total+=len(data);(upstream if source is self.connection else self.connection).sendall(data)
            finally:upstream.close()
        except (OSError,ValueError):self.close_connection=True
    do_GET=handle_request
    do_HEAD=handle_request
    do_POST=handle_request
    do_PUT=handle_request
    do_PATCH=handle_request
    do_DELETE=handle_request
    do_OPTIONS=handle_request
class PreviewProxy:
    def __init__(self,upstream,alive):
        self.server=http.server.ThreadingHTTPServer(("127.0.0.1",0),ProxyHandler)
        self.server.daemon_threads=True;self.server.upstream=upstream;self.server.alive=alive
        self.server.token=secrets.token_urlsafe(32);self.server.cookie_name="LCSession_"+secrets.token_hex(6)
        self.server.redeemed=False;self.server.token_lock=threading.Lock();self.server.origin="http://127.0.0.1:"+str(self.server.server_port)
        self.thread=threading.Thread(target=self.server.serve_forever,daemon=True);self.thread.start()
    def url(self):return self.server.origin+"/__lc_open/"+self.server.token
    def close(self):
        self.server.shutdown();self.server.server_close()

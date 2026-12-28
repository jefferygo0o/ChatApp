package uk.co.localchat.mobile;

import okhttp3.*;
import org.json.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** The Android worker and terminal entry point run the same two commands. No shell. */
public final class TextBrowser {
    private final OkHttpClient http=new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
        .followRedirects(false).followSslRedirects(false).cookieJar(CookieJar.NO_COOKIES)
        .callTimeout(12,TimeUnit.SECONDS).dns(host->{
            List<InetAddress> addresses=Dns.SYSTEM.lookup(host);
            for(InetAddress address:addresses)if(!PublicWebPolicy.publicAddress(address))throw new UnknownHostException("Private address");
            return addresses;
        }).build();
    private volatile Call call;
    private volatile boolean stopped;
    void stop(){stopped=true;Call c=call;if(c!=null)c.cancel();}
    static String cut(String s,int n){return s.substring(0,Math.min(s.length(),n));}
    static String clean(String url){return url.split("[?#]",2)[0];}
    static String host(String url){return URI.create(url).getHost().toLowerCase(Locale.ROOT).replaceFirst("^www\\.","");}
    static JSONObject parse(Document d,boolean search)throws Exception{
        String url=d.location();
        JSONObject result=new JSONObject().put("url",clean(url)).put("title",cut(d.title(),120));
        if(search){
            JSONArray links=new JSONArray();Set<String> distinct=new HashSet<>();
            for(Element a:d.select("a.result__a, a.result-link")){
                try{
                    String u=a.absUrl("href");
                    if(host(u).endsWith("duckduckgo.com")){
                        String target=HttpUrl.get(u).queryParameter("uddg");
                        if(target==null)continue;u=target;
                    }
                    if(!PublicWebPolicy.shape(u)||u.length()>900||host(u).endsWith("duckduckgo.com")||!distinct.add(host(u)))continue;
                    links.put(new JSONObject().put("url",u).put("label",cut(a.text(),120)));
                    if(links.length()==8)break;
                }catch(Exception ignored){}
            }
            return result.put("links",links);
        }
        if(d.selectFirst("input[type=password],input[autocomplete=one-time-code]")!=null||
            d.title().toLowerCase(Locale.ROOT).matches(".*(sign in|log in|login|verify you are human).*"))
            return result.put("login",true);
        d.select("script,style,nav,header,footer,form,aside,noscript,svg,template,[hidden]").remove();
        Element body=d.selectFirst("article,main,[role=main]");if(body==null)body=d.body();
        String text=cut(body.text(),3200);
        return result.put("text",text).put("render",text.length()<80);
    }
    JSONObject run(String command,String input)throws Exception{
        boolean search="search".equals(command);
        if(!search&&!"read".equals(command))throw new IllegalArgumentException("Expected search or read");
        String u=search?"https://html.duckduckgo.com/html/?q="+URLEncoder.encode(cut(input,200),"UTF-8"):input;
        for(int i=0;i<5;i++){
            if(stopped||!PublicWebPolicy.shape(u))throw new IOException("Destination blocked");
            Request req=new Request.Builder().url(u).header("User-Agent","Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36").header("Accept","text/html, application/xhtml+xml, text/plain").build();
            call=http.newCall(req);if(stopped)throw new InterruptedIOException();
            try(Response res=call.execute()){
                if(res.isRedirect()){
                    String loc=res.header("Location");if(loc==null)break;
                    u=URI.create(u).resolve(loc).toASCIIString();continue;
                }
                if(!search&&res.code()==401)return new JSONObject().put("login",true).put("url",clean(u));
                if(!res.isSuccessful()||res.body()==null)throw new IOException("Unavailable");
                String type=res.header("Content-Type","").toLowerCase(Locale.ROOT);
                if(!type.contains("text/html")&&!type.contains("text/plain")&&!type.contains("application/xhtml"))throw new IOException("Unsupported format");
                InputStream stream=res.body().byteStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                byte[] buf=new byte[8192];int n;
                while(bytes.size()<1048576&&(n=stream.read(buf))>0)bytes.write(buf,0,n);
                return parse(Jsoup.parse(new ByteArrayInputStream(bytes.toByteArray()),null,u),search);
            }
        }
        throw new IOException("Redirect limit");
    }
    String favicon(String url){
        if(stopped||!PublicWebPolicy.shape(url))return "";
        try {
            String origin="https://"+URI.create(url).getHost()+"/favicon.ico";
            OkHttpClient icons=http.newBuilder().callTimeout(1500,TimeUnit.MILLISECONDS).build();
            try(Response r=icons.newCall(new Request.Builder().url(origin).build()).execute()){
                if(!r.isSuccessful()||r.body()==null||!r.header("Content-Type","").startsWith("image/"))return "";
                byte[] bytes=r.peekBody(32769).bytes();
                if(bytes.length<8||bytes.length>32768)return "";
                String mime=bytes[0]==(byte)137&&bytes[1]==80?"png":bytes[0]==0&&bytes[1]==0&&bytes[2]==1?"x-icon":"";
                return mime.isEmpty()?"":"data:image/"+mime+";base64,"+Base64.getEncoder().encodeToString(bytes);
            }
        }catch(Exception ignored){return "";}
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=2)throw new IllegalArgumentException("TextBrowser search QUERY | read URL");
        System.out.println(new TextBrowser().run(args[0],args[1]));
    }
}

package uk.co.localchat.mobile;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** The native app alone holds the bearer token; model and preview never receive it. */
final class LocalWorkspaceClient {
    private static final String BASE="http://127.0.0.1:18090";
    private final String token;
    LocalWorkspaceClient(String token){
        if(token==null||!token.matches("[A-Za-z0-9_-]{43}"))throw new IllegalArgumentException("Connect local workspace first.");
        this.token=token;
    }
    static String id(String value){
        if(value==null||!value.matches("[A-Za-z0-9_-]{1,80}"))throw new IllegalArgumentException("Invalid workspace identifier");
        return value;
    }
    static String query(String value)throws Exception{return URLEncoder.encode(value,"UTF-8");}
    private HttpURLConnection connect(String path)throws Exception{
        if(!path.startsWith("/v1/")||path.contains("\r")||path.contains("\n"))throw new IllegalArgumentException("Invalid runtime path");
        HttpURLConnection c=(HttpURLConnection)new URL(BASE+path).openConnection(Proxy.NO_PROXY);
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(3500);c.setReadTimeout(12000);
        c.setRequestProperty("Authorization","Bearer "+token);return c;
    }
    static byte[] bytes(InputStream in,int limit)throws Exception{
        try(InputStream stream=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buffer=new byte[8192];int n;
            while((n=stream.read(buffer))!=-1){if(out.size()+n>limit)throw new IOException("Local runtime response too large");out.write(buffer,0,n);}
            return out.toByteArray();
        }
    }
    JSONObject call(String path,JSONObject body)throws Exception{return call(path,body,1024*1024,12000);}
    JSONObject call(String path,JSONObject body,int limit,int timeout)throws Exception{
        HttpURLConnection c=connect(path);c.setReadTimeout(timeout);
        try{
            if(body!=null){
                byte[] data=body.toString().getBytes(StandardCharsets.UTF_8);
                c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");
                c.setFixedLengthStreamingMode(data.length);try(OutputStream out=c.getOutputStream()){out.write(data);}
            }
            int status=c.getResponseCode();InputStream stream=status<300?c.getInputStream():c.getErrorStream();
            if(stream==null)throw new IOException("Local runtime HTTP "+status);
            JSONObject result=new JSONObject(new String(bytes(stream,limit),StandardCharsets.UTF_8));
            if(status<200||status>=300)throw new IOException(result.optString("error","Local runtime HTTP "+status));
            return result;
        }finally{c.disconnect();}
    }
    JSONObject health()throws Exception{return call("/v1/health",null);}
    JSONObject start(String project,String job,String goal,boolean trusted)throws Exception{
        return call("/v1/jobs",new JSONObject().put("project",id(project)).put("id",id(job)).put("goal",goal).put("trusted",trusted));
    }
    JSONObject job(String job,long after)throws Exception{return call("/v1/jobs/"+id(job)+"?after="+Math.max(0,after),null);}
    JSONObject cancel(String job)throws Exception{return call("/v1/jobs/"+id(job)+"/cancel",new JSONObject());}
    JSONObject register(String project,String title)throws Exception{return call("/v1/projects/register",new JSONObject().put("id",id(project)).put("title",title));}
    JSONObject write(String project,String path,String content,String expected)throws Exception{return call("/v1/projects/"+id(project)+"/write",new JSONObject().put("path",path).put("content",content).put("expected",expected));}
    JSONObject dev(String project,boolean start)throws Exception{return call("/v1/projects/"+id(project)+(start?"/dev-start":"/dev-stop"),new JSONObject());}
    JSONObject check(String project)throws Exception{return call("/v1/projects/"+id(project)+"/check",new JSONObject());}
    JSONObject schedule(String project,int minutes)throws Exception{return call("/v1/schedules",new JSONObject().put("project",id(project)).put("minutes",minutes));}
    JSONObject approve(String job,String nonce,boolean allow)throws Exception{return call("/v1/jobs/"+id(job)+"/approve",new JSONObject().put("nonce",id(nonce)).put("allow",allow));}
    JSONObject resume(String job,boolean trusted)throws Exception{return call("/v1/jobs/"+id(job)+"/resume",new JSONObject().put("trusted",trusted));}
    JSONObject data(String kind,String project,String job,String path)throws Exception{
        return switch(kind){
            case "memory"->call("/v1/memory",null);
            case "marketplace"->call("/v1/marketplace",null);
            case "workers"->call("/v1/workers",null,1024*1024,24000);
            case "projects"->call("/v1/projects",null);
            case "schedules"->call("/v1/schedules",null);
            case "jobs"->call("/v1/jobs"+(project.isEmpty()?"":"?project="+id(project)),null);
            case "job"->call("/v1/jobs/"+id(job),null);
            case "files"->call("/v1/projects/"+id(project)+"/files",null);
            case "read"->call("/v1/projects/"+id(project)+"/read?count=400&path="+query(path),null);
            case "dev"->call("/v1/projects/"+id(project)+"/dev",null);
            case "diff"->call("/v1/jobs/"+id(job)+"/diff",null);
            default->throw new IllegalArgumentException("Unknown workspace view");
        };
    }
    JSONObject recall(String query)throws Exception{return call("/v1/memory/recall",new JSONObject().put("query",query),1024*1024,22000);}
    void remember(String text)throws Exception{call("/v1/memory/remember",new JSONObject().put("text",text),1024*1024,22000);}
    String devSession(String project)throws Exception{return call("/v1/projects/"+id(project)+"/dev-session",new JSONObject()).getString("url");}
    JSONObject workerMedia(String worker,String operation,String job,String profile,JSONObject settings)throws Exception{
        JSONObject b=new JSONObject().put("id",id(job));
        if("start".equals(operation))b.put("profile",id(profile)).put("settings",settings);
        if(!java.util.Arrays.asList("start","poll","cancel").contains(operation))throw new IllegalArgumentException("Invalid operation");
        return call("/v1/workers/"+id(worker)+"/media/"+operation,b,12*1024*1024,24000);
    }
    record Asset(String mime,byte[] content){}
    Asset preview(String project,String path)throws Exception{return preview(project,path,false);}
    Asset preview(String project,String path,boolean live)throws Exception{
        if(path==null||path.length()>1000)throw new IOException("Invalid preview path");
        HttpURLConnection c=connect("/v1/projects/"+id(project)+(live?"/devasset?path=":"/preview?path=")+query(path));
        try{
            if(c.getResponseCode()!=200)throw new IOException("Preview asset unavailable");
            String mime=c.getContentType();
            if(mime==null)throw new IOException("Preview asset has no content type");
            return new Asset(mime.split(";")[0],bytes(c.getInputStream(),4*1024*1024));
        }finally{c.disconnect();}
    }
    static boolean finished(String status){return java.util.Arrays.asList("completed","paused","blocked","cancelled","failed","approval").contains(status);}
}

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
    JSONObject call(String path,JSONObject body)throws Exception{
        HttpURLConnection c=connect(path);
        try{
            if(body!=null){
                byte[] data=body.toString().getBytes(StandardCharsets.UTF_8);
                c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");
                c.setFixedLengthStreamingMode(data.length);try(OutputStream out=c.getOutputStream()){out.write(data);}
            }
            int status=c.getResponseCode();InputStream stream=status<300?c.getInputStream():c.getErrorStream();
            if(stream==null)throw new IOException("Local runtime HTTP "+status);
            JSONObject result=new JSONObject(new String(bytes(stream,1024*1024),StandardCharsets.UTF_8));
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
    JSONObject approve(String job,String nonce,boolean allow)throws Exception{return call("/v1/jobs/"+id(job)+"/approve",new JSONObject().put("nonce",id(nonce)).put("allow",allow));}
    JSONObject resume(String job,boolean trusted)throws Exception{return call("/v1/jobs/"+id(job)+"/resume",new JSONObject().put("trusted",trusted));}
    JSONObject data(String kind,String project,String job,String path)throws Exception{
        return switch(kind){
            case "projects"->call("/v1/projects",null);
            case "jobs"->call("/v1/jobs"+(project.isEmpty()?"":"?project="+id(project)),null);
            case "job"->call("/v1/jobs/"+id(job),null);
            case "files"->call("/v1/projects/"+id(project)+"/files",null);
            case "read"->call("/v1/projects/"+id(project)+"/read?path="+query(path),null);
            case "diff"->call("/v1/jobs/"+id(job)+"/diff",null);
            default->throw new IllegalArgumentException("Unknown workspace view");
        };
    }
    record Asset(String mime,byte[] content){}
    Asset preview(String project,String path)throws Exception{
        if(path==null||path.length()>240)throw new IOException("Invalid preview path");
        HttpURLConnection c=connect("/v1/projects/"+id(project)+"/preview?path="+query(path));
        try{
            if(c.getResponseCode()!=200)throw new IOException("Preview asset unavailable");
            String mime=c.getContentType();
            if(mime==null)throw new IOException("Preview asset has no content type");
            return new Asset(mime.split(";")[0],bytes(c.getInputStream(),4*1024*1024));
        }finally{c.disconnect();}
    }
    static boolean finished(String status){return java.util.Arrays.asList("completed","paused","blocked","cancelled","failed","approval").contains(status);}
}

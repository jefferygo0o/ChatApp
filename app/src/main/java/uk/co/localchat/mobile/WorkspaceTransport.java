package uk.co.localchat.mobile;

import okhttp3.*;
import org.json.JSONObject;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.io.ByteArrayOutputStream;

final class WorkspaceTransport implements GithubWorkspace.Transport {
    private final String token;
    private final BooleanSupplier cancelled;
    private final OkHttpClient client=new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(25,TimeUnit.SECONDS).build();
    WorkspaceTransport(String token,BooleanSupplier cancelled){this.token=token;this.cancelled=cancelled;}
    public JSONObject request(String method,String path,JSONObject body)throws Exception{
        if(cancelled.getAsBoolean())throw new java.io.InterruptedIOException("Stopped");
        if(!path.equals(GithubWorkspace.ROOT)&&!path.startsWith(GithubWorkspace.ROOT+"/"))throw new IllegalArgumentException("Outside workspace");
        RequestBody data=body==null?null:RequestBody.create(body.toString(),MediaType.get("application/json"));
        Request r=new Request.Builder().url("https://api.github.com"+path).header("Authorization","Bearer "+token)
            .header("Accept","application/vnd.github+json").header("X-GitHub-Api-Version","2022-11-28").method(method,data).build();
        try(Response response=client.newCall(r).execute()){
            if(!response.isSuccessful())throw new GithubWorkspace.ApiError(response.code());
            if(response.body()==null||response.code()==204)return new JSONObject();
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(java.io.InputStream in=response.body().byteStream()){
                byte[] buf=new byte[4096];int n;
                while((n=in.read(buf))!=-1){
                    if(bytes.size()+n>2000000)throw new java.io.IOException("Workspace response too large");
                    bytes.write(buf,0,n);
                }
            }
            return bytes.size()==0?new JSONObject():new JSONObject(bytes.toString("UTF-8"));
        }
    }
}

package uk.co.localchat.mobile;

import org.json.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** The only write boundary for the remote workspace. Never accepts a repository or branch from a model. */
final class GithubWorkspace {
    static final String REPO="jefferygo0o/ChatApp-Workspace";
    static final String ROOT="/repos/"+REPO;
    static final String WEB="https://github.com/"+REPO;
    interface Transport { JSONObject request(String method,String path,JSONObject body)throws Exception; }
    interface RunStore { String get(); void set(String id); }
    static final class ApiError extends Exception {
        final int status;
        ApiError(int status){super("GitHub returned HTTP "+status);this.status=status;}
    }
    private final Transport transport;
    private final BooleanSupplier cancelled;
    private final RunStore runs;
    final String branch;
    private int writes, dispatches;
    private final Map<String,String> observedBlobs=new HashMap<>();
    static final int MAX_FILE=12000;
    GithubWorkspace(Transport transport,String chatId,BooleanSupplier cancelled,RunStore runs){
        if(chatId==null||!chatId.matches("[a-zA-Z0-9_-]{1,60}"))throw new IllegalArgumentException("Invalid conversation ID");
        this.transport=transport; this.cancelled=cancelled; this.runs=runs;
        branch="work/lc-"+chatId.toLowerCase(Locale.ROOT);
    }
    static void verify(Transport t)throws Exception{
        JSONObject repo=t.request("GET",ROOT,null);
        if(!REPO.equalsIgnoreCase(repo.optString("full_name"))||!repo.optBoolean("private"))throw new IllegalArgumentException("A private, dedicated workspace is required.");
    }
    private JSONObject call(String method,String path,JSONObject body)throws Exception{
        if(cancelled.getAsBoolean())throw new java.io.InterruptedIOException("Stopped");
        return transport.request(method,ROOT+path,body);
    }
    static String validPath(String path){
        if(path==null||path.length()>180||path.isEmpty())throw new IllegalArgumentException("Invalid file path");
        for(String s:path.split("/",-1)){
            String n=s.toLowerCase(Locale.ROOT);
            if(!s.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,79}")||n.startsWith("secret")||n.startsWith("credential")||n.equals("node_modules")||n.equals("vendor")||n.matches(".*\\.(pem|key|p12|pfx|keystore|jks)")||n.equals("id_rsa")||n.equals("id_ed25519"))throw new IllegalArgumentException("Restricted file path");
        }
        return path;
    }
    static boolean acceptableText(String text){
        return acceptableFile(text,4500);
    }
    private static boolean acceptableFile(String text,int limit){
        return text!=null&&text.getBytes(StandardCharsets.UTF_8).length<=limit&&!text.contains("\u0000")&&!text.matches("(?s).*(github_pat_[A-Za-z0-9_]{12,}|gh[pousr]_[A-Za-z0-9]{12,}|-----BEGIN [A-Z ]*PRIVATE KEY-----).*");
    }
    private String sha(String ref)throws Exception{
        return validSha(call("GET","/git/ref/heads/"+ref,null).getJSONObject("object").getString("sha"));
    }
    private static String validSha(String s){
        if(s==null||!s.matches("[a-f0-9]{40}"))throw new IllegalArgumentException("Invalid commit or blob SHA");
        return s;
    }
    private String head(boolean create)throws Exception{
        try{return sha(branch);}catch(ApiError e){if(e.status!=404)throw e;}
        String main=sha("main");
        if(create) {
            try{call("POST","/git/refs",new JSONObject().put("ref","refs/heads/"+branch).put("sha",main));}
            catch(ApiError e){if(e.status!=422)throw e;}
            return sha(branch);
        }
        return main;
    }
    JSONObject list()throws Exception{
        String head=head(false);
        JSONObject commit=call("GET","/git/commits/"+head,null);
        String tree=validSha(commit.getJSONObject("tree").getString("sha"));
        JSONObject treeData=call("GET","/git/trees/"+tree+"?recursive=1",null);
        JSONArray items=treeData.getJSONArray("tree"),files=new JSONArray();
        for(int i=0;i<items.length()&&files.length()<80;i++){
            JSONObject f=items.getJSONObject(i);
            if(!"blob".equals(f.optString("type"))||!"100644".equals(f.optString("mode")))continue;
            try{files.put(validPath(f.getString("path")));}catch(IllegalArgumentException ignored){}
        }
        return new JSONObject().put("files",files).put("branch",branch).put("head",head).put("partial",treeData.optBoolean("truncated")||files.length()==80);
    }
    private JSONArray entries(String revision)throws Exception{
        String tree=validSha(call("GET","/git/commits/"+revision,null).getJSONObject("tree").getString("sha"));
        JSONObject treeData=call("GET","/git/trees/"+tree+"?recursive=1",null);
        if(treeData.optBoolean("truncated"))throw new IllegalArgumentException("Workspace tree is too large to verify safely");
        return treeData.getJSONArray("tree");
    }
    private JSONObject regularEntry(String path,String revision)throws Exception{
        JSONArray entries=entries(revision);
        for(int i=0;i<entries.length();i++){
            JSONObject e=entries.getJSONObject(i);
            String name=e.optString("path");
            if(path.startsWith(name+"/")&&!"tree".equals(e.optString("type")))throw new IllegalArgumentException("Path has a non-directory parent");
            if(path.equals(name)){
                if(!"100644".equals(e.optString("mode"))||!"blob".equals(e.optString("type")))throw new IllegalArgumentException("Not a regular text file");
                return e;
            }
        }
        return null;
    }
    private JSONObject readAt(String path,String revision,int limit)throws Exception{
        if(regularEntry(path,revision)==null)throw new IllegalArgumentException("Regular file not found");
        JSONObject f=call("GET","/contents/"+path+"?ref="+revision,null);
        if(!"file".equals(f.optString("type"))||!"base64".equals(f.optString("encoding"))||f.optLong("size")>limit)throw new IllegalArgumentException("File exceeds the supported text size");
        String content=new String(Base64.getMimeDecoder().decode(f.getString("content")),StandardCharsets.UTF_8);
        if(!acceptableFile(content,limit))throw new IllegalArgumentException("File may contain credentials or is not supported");
        return new JSONObject().put("path",path).put("sha",validSha(f.getString("sha"))).put("content",content);
    }
    JSONObject read(String path)throws Exception{
        path=validPath(path);
        JSONObject file=readAt(path,head(false),4500);
        observedBlobs.put(path,file.getString("sha"));
        // The model gets the content, never the blob identity it would need to copy.
        return new JSONObject().put("path",path).put("content",file.getString("content"));
    }
    String readSiteForEdit()throws Exception{
        String revision=head(false);
        if(regularEntry("index.html",revision)==null)return "";
        JSONObject file=readAt("index.html",revision,MAX_FILE);
        observedBlobs.put("index.html",file.getString("sha"));
        return file.getString("content");
    }
    JSONObject write(String path,String content)throws Exception{
        path=validPath(path);
        if(!acceptableFile(content,MAX_FILE))throw new IllegalArgumentException("File too large or contains possible credentials");
        if(writes>=5)throw new IllegalArgumentException("File-write limit reached for this turn");
        String revision=head(true);
        JSONObject entry=regularEntry(path,revision);
        String expected=observedBlobs.get(path);
        if(entry!=null){
            // Never trust a model-generated SHA. Resolve the current exact blob and require a prior read.
            String current=validSha(entry.getString("sha"));
            if(expected==null||!expected.equals(current))throw new IllegalArgumentException("File exists or changed; readFile before replacing it");
        }else if(expected!=null)throw new IllegalArgumentException("Previously read file disappeared; refresh before editing");
        JSONObject body=new JSONObject().put("message","Local Chat: update "+path).put("branch",branch)
            .put("content",Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)));
        if(expected!=null)body.put("sha",expected);
        writes++;
        JSONObject result=call("PUT","/contents/"+path,body);
        String commit=validSha(result.getJSONObject("commit").getString("sha"));
        // An HTTP success alone is not proof of the user-requested content.
        JSONObject confirmed=readAt(path,commit,MAX_FILE);
        if(!content.equals(confirmed.getString("content")))throw new IllegalArgumentException("Write could not be verified by reading the committed file");
        observedBlobs.put(path,confirmed.getString("sha"));
        return new JSONObject().put("path",path).put("commit",commit)
            .put("url",WEB+"/blob/"+commit+"/"+path);
    }
    JSONObject preview()throws Exception{
        String revision=sha(branch); // A preview must come from this conversation, never main.
        return previewAt(revision);
    }
    JSONObject previewAt(String revision)throws Exception{
        revision=validSha(revision);
        if(!revision.equals(sha(branch)))throw new IllegalArgumentException("The branch has changed. Ask for a fresh preview.");
        JSONObject file=readAt("index.html",revision,MAX_FILE);
        String html=file.getString("content");
        SiteDocument.validate(html);
        return new JSONObject().put("revision",revision).put("url",WEB+"/blob/"+revision+"/index.html")
            .put("html",html);
    }
    JSONObject dispatch()throws Exception{
        if(dispatches>=2)throw new IllegalArgumentException("Check limit reached for this turn");
        String commit=sha(branch); // never run main instead of work branch
        String request=UUID.randomUUID().toString();
        runs.set(request+":"+commit);
        dispatches++;
        call("POST","/actions/workflows/workspace-check.yml/dispatches",
            new JSONObject().put("ref","main").put("inputs",new JSONObject().put("commit",commit).put("request_id",request)));
        return new JSONObject().put("request",request).put("commit",commit).put("status","requested")
            .put("url",WEB+"/actions/workflows/workspace-check.yml");
    }
    JSONObject check()throws Exception{
        String stored=runs.get();
        if(stored==null||!stored.matches("[a-f0-9-]{36}(:[a-f0-9]{40})?"))throw new IllegalArgumentException("No check requested in this conversation");
        String request=stored.substring(0,36);
        String commit=stored.length()>36?stored.substring(37):"";
        JSONArray all=call("GET","/actions/workflows/workspace-check.yml/runs?event=workflow_dispatch&per_page=30",null).getJSONArray("workflow_runs");
        for(int i=0;i<all.length();i++){
            JSONObject run=all.getJSONObject(i);
            if(!("Workspace check "+request).equals(run.optString("display_title")))continue;
            long id=run.getLong("id");
            if(id<=0)throw new IllegalArgumentException("Invalid run ID");
            JSONObject result=new JSONObject().put("commit",commit).put("status",run.optString("status")).put("conclusion",run.optString("conclusion","")).put("url",WEB+"/actions/runs/"+id);
            if("completed".equals(run.optString("status"))){
                JSONArray jobs=call("GET","/actions/runs/"+id+"/jobs?per_page=30",null).getJSONArray("jobs");
                JSONArray summary=new JSONArray();
                for(int j=0;j<jobs.length()&&j<12;j++){
                    JSONObject job=jobs.getJSONObject(j);
                    JSONArray steps=job.optJSONArray("steps"), failed=new JSONArray();
                    if(steps!=null)for(int k=0;k<steps.length();k++){JSONObject step=steps.getJSONObject(k);if("failure".equals(step.optString("conclusion")))failed.put(step.optString("name"));}
                    summary.put(new JSONObject().put("name",job.optString("name")).put("conclusion",job.optString("conclusion")).put("failedSteps",failed));
                }
                result.put("jobs",summary);
                JSONArray artifacts=call("GET","/actions/runs/"+id+"/artifacts?per_page=30",null).getJSONArray("artifacts");
                JSONArray available=new JSONArray();
                for(int j=0;j<artifacts.length()&&j<12;j++){JSONObject a=artifacts.getJSONObject(j);if(!a.optBoolean("expired"))available.put(a.optString("name"));}
                result.put("artifacts",available);
            }
            return result;
        }
        return new JSONObject().put("commit",commit).put("status","waiting for run to appear").put("url",WEB+"/actions/workflows/workspace-check.yml");
    }
}

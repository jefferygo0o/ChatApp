package uk.co.localchat.mobile;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.nio.charset.StandardCharsets;

public class GithubWorkspaceTest {
    static final String A="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",B="bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",C="cccccccccccccccccccccccccccccccccccccccc";
    static final String HTML="<!doctype html><html><head><title>Esquire Law Ltd</title><style>body{font-family:serif;color:#123}</style></head><body><h1>Esquire Law Ltd</h1><p>Professional legal support tailored to your circumstances.</p></body></html>";
    static class Store implements GithubWorkspace.RunStore {
        String request="";
        public String get(){return request;}
        public void set(String id){request=id;}
    }
    static class Fake implements GithubWorkspace.Transport {
        boolean branch,file,failWrite,wrongReadback; String request,content="",blob=B,head=A; int writes,dispatches;
        final List<String> calls=new ArrayList<>();
        public JSONObject request(String method,String full,JSONObject body)throws Exception{
            assertTrue(full.startsWith(GithubWorkspace.ROOT));
            String p=full.substring(GithubWorkspace.ROOT.length());
            calls.add(method+" "+p);
            if(p.isEmpty())return new JSONObject().put("private",true).put("full_name",GithubWorkspace.REPO);
            if(p.equals("/git/ref/heads/main"))return new JSONObject().put("object",new JSONObject().put("sha",A));
            if(p.equals("/git/ref/heads/work/lc-chat1")){if(!branch)throw new GithubWorkspace.ApiError(404);return new JSONObject().put("object",new JSONObject().put("sha",head));}
            if(p.equals("/git/refs")){assertEquals("POST",method);assertEquals("refs/heads/work/lc-chat1",body.getString("ref"));assertEquals(A,body.getString("sha"));branch=true;return new JSONObject();}
            if(p.startsWith("/git/commits/"))return new JSONObject().put("tree",new JSONObject().put("sha",B));
            if(p.startsWith("/git/trees/")){JSONArray files=new JSONArray().put(new JSONObject().put("path","README.md").put("type","blob").put("mode","100644").put("sha",A)).put(new JSONObject().put("path",".github/workflows/evil.yml").put("type","blob").put("mode","100644"));if(file)files.put(new JSONObject().put("path","index.html").put("type","blob").put("mode","100644").put("sha",blob));return new JSONObject().put("tree",files);}
            if(p.startsWith("/contents/index.html")&&"GET".equals(method)){
                String actual=wrongReadback?"different content":content;
                return new JSONObject().put("type","file").put("encoding","base64").put("size",actual.getBytes(StandardCharsets.UTF_8).length).put("sha",blob).put("content",Base64.getEncoder().encodeToString(actual.getBytes(StandardCharsets.UTF_8)));
            }
            if(p.equals("/contents/index.html")&&"PUT".equals(method)){
                assertEquals("work/lc-chat1",body.getString("branch"));if(file)assertEquals(blob,body.getString("sha"));else assertFalse(body.has("sha"));
                if(failWrite)throw new GithubWorkspace.ApiError(403);
                content=new String(Base64.getDecoder().decode(body.getString("content")),StandardCharsets.UTF_8);
                file=true;writes++;head=C;
                return new JSONObject().put("commit",new JSONObject().put("sha",C));
            }
            if(p.endsWith("/dispatches")){assertEquals("POST",method);assertEquals("main",body.getString("ref"));assertEquals(C,body.getJSONObject("inputs").getString("commit"));request=body.getJSONObject("inputs").getString("request_id");dispatches++;return new JSONObject();}
            if(p.contains("/runs?"))return new JSONObject().put("workflow_runs",new JSONArray().put(new JSONObject().put("id",99).put("display_title","Workspace check unrelated").put("status","completed").put("conclusion","success")).put(new JSONObject().put("id",42).put("display_title","Workspace check "+request).put("status","completed").put("conclusion","failure")));
            if(p.contains("/42/jobs"))return new JSONObject().put("jobs",new JSONArray().put(new JSONObject().put("name","check").put("conclusion","failure").put("steps",new JSONArray().put(new JSONObject().put("name","Run tests").put("conclusion","failure")))));
            if(p.contains("/42/artifacts"))return new JSONObject().put("artifacts",new JSONArray().put(new JSONObject().put("name","workspace-artifact").put("expired",false)));
            throw new AssertionError(method+" "+p);
        }
    }
    GithubWorkspace workspace(Fake f,Store s){return new GithubWorkspace(f,"chat1",()->false,s);}
    JSONArray history(String request)throws Exception{return new JSONArray().put(new JSONObject().put("role","user").put("content",request));}
    @Test public void nativeShaReadbackAndFailureChecks()throws Exception{
        Fake f=new Fake();Store s=new Store();GithubWorkspace w=workspace(f,s);GithubWorkspace.verify(f);
        assertEquals(1,w.list().getJSONArray("files").length());assertFalse(f.branch);
        assertEquals(C,w.write("index.html",HTML).getString("commit"));assertTrue(f.branch);
        assertFalse(w.read("index.html").has("sha"));
        assertEquals(HTML,w.read("index.html").getString("content"));
        // A new tool session cannot overwrite blindly.
        assertThrows(IllegalArgumentException.class,()->workspace(f,s).write("index.html","overwrite"));
        f.blob=A;
        assertThrows(IllegalArgumentException.class,()->w.write("index.html","stale overwrite"));
        w.read("index.html");w.write("index.html",HTML.replace("Esquire","Other"));
        assertEquals(2,f.writes);w.dispatch();assertEquals(1,f.dispatches);
        JSONObject checked=w.check();assertEquals("failure",checked.getString("conclusion"));assertEquals(C,checked.getString("commit"));
        assertTrue(checked.getString("url").endsWith("/42"));
        assertEquals("Run tests",checked.getJSONArray("jobs").getJSONObject(0).getJSONArray("failedSteps").getString(0));
        assertEquals("workspace-artifact",checked.getJSONArray("artifacts").getString(0));
    }
    @Test public void rejectsUnsafeOperations()throws Exception{
        Fake f=new Fake();GithubWorkspace w=workspace(f,new Store());
        for(String path:Arrays.asList("../main",".github/workflows/check.yml","folder/.env","x/key.pem","https://bad.example/x","a//b","../x","credentials.json"))
            assertThrows(IllegalArgumentException.class,()->w.write(path,"no"));
        assertThrows(IllegalArgumentException.class,()->w.write("index.html","github_pat_abcdefghijklmnop"));
        assertThrows(IllegalArgumentException.class,()->new GithubWorkspace(f,"../main",()->false,new Store()));
        assertEquals(0,f.calls.size());
        AtomicBoolean cancelled=new AtomicBoolean(true);
        assertThrows(java.io.InterruptedIOException.class,()->new GithubWorkspace(f,"chat1",cancelled::get,new Store()).list());
        assertEquals(0,f.calls.size());
    }
    @Test public void actualAgentLoopRunsChecks()throws Exception{
        Fake f=new Fake();Store store=new Store();List<String> events=new ArrayList<>();
        JSONObject call=new JSONObject().put("name","writeFile").put("arguments",new JSONObject().put("path","index.html").put("content",HTML));
        String[] replies={call.toString(),"{\"name\":\"finish\",\"arguments\":{}}"};
        int[] i={0};
        WorkspaceAgent a=new WorkspaceAgent(workspace(f,store),body->{assertEquals("qwen",body.getString("model"));return replies[i[0]++];},(title,detail,state,url)->events.add(state+":"+detail),()->false,()->{});
        String answer=a.run(history("Create index.html"));
        assertTrue(answer.contains("committed and read back"));assertTrue(answer.contains("failure"));
        assertEquals(1,f.writes);assertEquals(1,f.dispatches);assertTrue(events.contains("error:failure"));
    }
    @Test public void reproducesFalseSuccessFromScreenshot()throws Exception{
        Fake f=new Fake();Store store=new Store();List<String> events=new ArrayList<>();
        String[] replies={"{\"name\":\"listWorkspace\",\"arguments\":{}}",
            "{\"name\":\"writeFile\",\"arguments\":{\"path\":\"README.md\",\"content\":\"Landing page\",\"expectedSha\":\"invented\"}}",
            "{\"name\":\"finish\",\"arguments\":{\"answer\":\"Page created https://esquirelaw.ltd\"}}",
            "{\"name\":\"finish\",\"arguments\":{}}"};
        int[] i={0};
        WorkspaceAgent a=new WorkspaceAgent(workspace(f,store),body->replies[i[0]++],(t,d,s,u)->events.add(s),()->false,()->{});
        String answer=a.run(history("Write a project file"));
        assertTrue(answer.contains("No file changes were verified"));assertFalse(answer.contains("esquirelaw.ltd"));assertEquals(0,f.writes);assertEquals(0,f.dispatches);
    }
    @Test public void directWebsiteBuildGeneratesRealHtmlAndPreview()throws Exception{
        Fake f=new Fake();Store store=new Store();List<String> links=new ArrayList<>();
        WorkspaceAgent a=new WorkspaceAgent(workspace(f,store),body->{
            assertFalse(body.has("response_format"));assertTrue(body.toString().contains("Esquire Law Ltd"));return HTML;
        },(t,d,s,u)->links.add(u),()->false,()->{});
        String answer=a.run(history("Create me a beautiful professional landing page for a law firm called Esquire Law Ltd"));
        assertEquals(HTML,f.content);assertEquals(1,f.writes);assertEquals(1,f.dispatches);assertTrue(answer.contains("index.html"));assertTrue(links.contains("preview:"+C));
        assertFalse(answer.contains("https://esquirelaw.ltd"));
        WorkspaceAgent preview=new WorkspaceAgent(workspace(f,store),body->{throw new AssertionError("Preview must not call the model");},(t,d,s,u)->links.add(u),()->false,()->{});
        assertTrue(preview.run(history("Give me a preview link")).contains("private static preview"));
        assertEquals(1,f.writes);
        assertThrows(IllegalArgumentException.class,()->workspace(f,store).previewAt(A));
    }
    @Test public void noPreviewOnFailedWriteOrMissingPage()throws Exception{
        Fake f=new Fake();f.failWrite=true;Store store=new Store();List<String> links=new ArrayList<>();
        WorkspaceAgent a=new WorkspaceAgent(workspace(f,store),body->HTML,(t,d,s,u)->links.add(u),()->false,()->{});
        String answer=a.run(history("Build a website for Esquire"));
        assertTrue(answer.contains("No file changes were verified"));assertTrue(answer.contains("HTTP 403"));assertEquals(0,f.dispatches);assertTrue(links.stream().noneMatch(u->u.startsWith("preview:")));
        WorkspaceAgent preview=new WorkspaceAgent(workspace(f,store),body->{throw new AssertionError("Preview must not call model");},(t,d,s,u)->links.add(u),()->false,()->{});
        assertTrue(preview.run(history("Give me a preview link")).contains("No file changes were verified"));
    }
    @Test public void unverifiedReadbackCannotBeReportedAsSuccess()throws Exception{
        Fake f=new Fake();f.wrongReadback=true;Store store=new Store();
        WorkspaceAgent a=new WorkspaceAgent(workspace(f,store),body->HTML,(t,d,s,u)->{},()->false,()->{});
        String answer=a.run(history("Make a website"));
        assertEquals(1,f.writes);assertTrue(answer.contains("No file changes were verified"));assertEquals(0,f.dispatches);
    }
    @Test public void registryRejectsExtraFieldsAndUnknownTools()throws Exception{
        AgentToolRegistry r=new AgentToolRegistry();r.register("readFile","Read",Collections.singletonMap("path",30),a->a);
        assertThrows(IllegalArgumentException.class,()->r.execute(new JSONObject("{\"name\":\"delete\",\"arguments\":{}}")));
        assertThrows(IllegalArgumentException.class,()->r.execute(new JSONObject("{\"name\":\"readFile\",\"arguments\":{\"path\":\"x\",\"repo\":\"other\"}}")));
        assertEquals("x",r.execute(new JSONObject("{\"name\":\"readFile\",\"arguments\":{\"path\":\"x\"}}")).getString("path"));
    }
    @Test public void staticPreviewValidationAndIsolation(){
        assertThrows(IllegalArgumentException.class,()->SiteDocument.extract("Website created at https://fake.example"));
        assertThrows(IllegalArgumentException.class,()->SiteDocument.extract("<html><body>Unfinished"));
        assertEquals(HTML,SiteDocument.extract("```html\n"+HTML+"\n```"));
        String dangerous=HTML.replace("</body>","<script>alert(1)</script><iframe src='https://evil.net'></iframe><form action='https://evil.net'></form></body>");
        String preview=SiteDocument.offline(dangerous);
        assertFalse(preview.contains("<script>"));assertFalse(preview.contains("<iframe"));assertTrue(preview.contains("form-action 'none'"));assertTrue(preview.contains("default-src 'none'"));
    }
}

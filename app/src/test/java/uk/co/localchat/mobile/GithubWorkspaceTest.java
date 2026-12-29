package uk.co.localchat.mobile;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class GithubWorkspaceTest {
    static final String A="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",B="bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",C="cccccccccccccccccccccccccccccccccccccccc";
    static class Store implements GithubWorkspace.RunStore {
        String request="";
        public String get(){return request;}
        public void set(String id){request=id;}
    }
    static class Fake implements GithubWorkspace.Transport {
        boolean branch, file; String request; int writes,dispatches;
        final List<String> calls=new ArrayList<>();
        public JSONObject request(String method,String full,JSONObject body)throws Exception{
            assertTrue(full.startsWith(GithubWorkspace.ROOT));
            String p=full.substring(GithubWorkspace.ROOT.length());
            calls.add(method+" "+p);
            if(p.isEmpty())return new JSONObject().put("private",true).put("full_name",GithubWorkspace.REPO);
            if(p.equals("/git/ref/heads/main"))return new JSONObject().put("object",new JSONObject().put("sha",A));
            if(p.equals("/git/ref/heads/work/lc-chat1")){if(!branch)throw new GithubWorkspace.ApiError(404);return new JSONObject().put("object",new JSONObject().put("sha",file?C:A));}
            if(p.equals("/git/refs")){assertEquals("POST",method);assertEquals("refs/heads/work/lc-chat1",body.getString("ref"));assertEquals(A,body.getString("sha"));branch=true;return new JSONObject();}
            if(p.startsWith("/git/commits/"))return new JSONObject().put("tree",new JSONObject().put("sha",B));
            if(p.startsWith("/git/trees/")){JSONArray files=new JSONArray().put(new JSONObject().put("path","README.md").put("type","blob").put("mode","100644")).put(new JSONObject().put("path",".github/workflows/evil.yml").put("type","blob").put("mode","100644"));if(file)files.put(new JSONObject().put("path","index.html").put("type","blob").put("mode","100644"));return new JSONObject().put("tree",files);}
            if(p.startsWith("/contents/index.html")&&"GET".equals(method))return new JSONObject().put("type","file").put("encoding","base64").put("size",5).put("sha",B).put("content","aGVsbG8=");
            if(p.equals("/contents/index.html")&&"PUT".equals(method)){assertEquals("work/lc-chat1",body.getString("branch"));if(file)assertEquals(B,body.getString("sha"));else assertFalse(body.has("sha"));file=true;writes++;return new JSONObject().put("commit",new JSONObject().put("sha",C));}
            if(p.endsWith("/dispatches")){assertEquals("POST",method);assertEquals("main",body.getString("ref"));assertEquals(C,body.getJSONObject("inputs").getString("commit"));request=body.getJSONObject("inputs").getString("request_id");dispatches++;return new JSONObject();}
            if(p.contains("/runs?"))return new JSONObject().put("workflow_runs",new JSONArray().put(new JSONObject().put("id",99).put("display_title","Workspace check unrelated").put("status","completed").put("conclusion","success")).put(new JSONObject().put("id",42).put("display_title","Workspace check "+request).put("status","completed").put("conclusion","failure")));
            if(p.contains("/42/jobs"))return new JSONObject().put("jobs",new JSONArray().put(new JSONObject().put("name","check").put("conclusion","failure").put("steps",new JSONArray().put(new JSONObject().put("name","Run tests").put("conclusion","failure")))));
            if(p.contains("/42/artifacts"))return new JSONObject().put("artifacts",new JSONArray().put(new JSONObject().put("name","workspace-artifact").put("expired",false)));
            throw new AssertionError(method+" "+p);
        }
    }
    GithubWorkspace workspace(Fake f,Store s){return new GithubWorkspace(f,"chat1",()->false,s);}
    @Test public void listWriteReadCheckAndFailure()throws Exception{
        Fake f=new Fake();Store s=new Store();GithubWorkspace w=workspace(f,s);GithubWorkspace.verify(f);
        assertEquals(1,w.list().getJSONArray("files").length());assertFalse(f.branch);
        assertEquals(C,w.write("index.html","hello","").getString("commit"));assertTrue(f.branch);
        assertEquals("hello",w.read("index.html").getString("content"));
        assertThrows(IllegalArgumentException.class,()->w.write("index.html","overwrite",""));
        w.write("index.html","updated",B);
        assertEquals(2,f.writes);w.dispatch();assertEquals(1,f.dispatches);
        JSONObject checked=w.check();assertEquals("failure",checked.getString("conclusion"));
        assertTrue(checked.getString("url").endsWith("/42"));
        assertEquals("Run tests",checked.getJSONArray("jobs").getJSONObject(0).getJSONArray("failedSteps").getString(0));
        assertEquals("workspace-artifact",checked.getJSONArray("artifacts").getString(0));
    }
    @Test public void rejectsUnsafeOperations()throws Exception{
        Fake f=new Fake();GithubWorkspace w=workspace(f,new Store());
        for(String path:Arrays.asList("../main",".github/workflows/check.yml","folder/.env","x/key.pem","https://bad.example/x","a//b","../x","credentials.json")){
            assertThrows(IllegalArgumentException.class,()->w.write(path,"no",""));
        }
        assertThrows(IllegalArgumentException.class,()->w.write("index.html","github_pat_abcdefghijklmnop",""));
        assertThrows(IllegalArgumentException.class,()->new GithubWorkspace(f,"../main",()->false,new Store()));
        assertEquals(0,f.calls.size());
        AtomicBoolean cancelled=new AtomicBoolean(true);
        assertThrows(java.io.InterruptedIOException.class,()->new GithubWorkspace(f,"chat1",cancelled::get,new Store()).list());
        assertEquals(0,f.calls.size());
    }
    @Test public void actualAgentLoopRunsChecks()throws Exception{
        Fake f=new Fake();Store store=new Store();List<String> events=new ArrayList<>();
        String[] replies={"{\"name\":\"writeFile\",\"arguments\":{\"path\":\"index.html\",\"content\":\"hello\",\"expectedSha\":\"\"}}",
          "{\"name\":\"finish\",\"arguments\":{\"answer\":\"done\"}}",
          "{\"name\":\"finish\",\"arguments\":{\"answer\":\"Committed the file; tests failed.\"}}"};
        int[] i={0};
        WorkspaceAgent a=new WorkspaceAgent(workspace(f,store),body->{assertEquals("qwen",body.getString("model"));return replies[i[0]++];},(title,detail,state,url)->events.add(state+":"+detail),()->false,()->{});
        assertTrue(a.run(new JSONArray().put(new JSONObject().put("role","user").put("content","Create index.html"))).contains("tests failed"));
        assertEquals(1,f.writes);assertEquals(1,f.dispatches);assertTrue(events.contains("error:failure"));
    }
    @Test public void registryRejectsExtraFieldsAndUnknownTools()throws Exception{
        AgentToolRegistry r=new AgentToolRegistry();r.register("readFile","Read",Collections.singletonMap("path",30),a->a);
        assertThrows(IllegalArgumentException.class,()->r.execute(new JSONObject("{\"name\":\"delete\",\"arguments\":{}}")));
        assertThrows(IllegalArgumentException.class,()->r.execute(new JSONObject("{\"name\":\"readFile\",\"arguments\":{\"path\":\"x\",\"repo\":\"other\"}}")));
        assertEquals("x",r.execute(new JSONObject("{\"name\":\"readFile\",\"arguments\":{\"path\":\"x\"}}")).getString("path"));
    }
}

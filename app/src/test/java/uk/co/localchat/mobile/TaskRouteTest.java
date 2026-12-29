package uk.co.localchat.mobile;

import static org.junit.Assert.*;
import org.junit.Test;
import org.json.*;

public class TaskRouteTest {
    @Test public void screenshotsAndOrdinaryConversationNeverEnterWorkspace(){
        for(boolean project:new boolean[]{false,true}){
            for(String q:new String[]{"Can you have a look at vorlen.co.uk","Can you do an audit on vorlen.co.uk","Summarise example.com","Open https://example.com/index.html","Read https://example.com/about.html","Review https://github.com/owner/repo","What is the time in Pakistan right now","Hello","How do I build a website?","What is GitHub Actions?","Give me an HTML snippet for a slider","Create an interactive fee workspace","Write me an email"})
                assertEquals(q,"normal",TaskRoute.choose(q,false,project));
            assertEquals("normal",TaskRoute.choose("Create a website based on this image",true,project));
        }
        assertEquals("live",Research.route("Can you have a look at vorlen.co.uk","local"));
        assertEquals("live",Research.route("Please take a look at example.com","local"));
        assertEquals("search",Research.route("Summarise example.com","local"));
    }
    @Test public void projectTasksAndContext(){
        for(String q:new String[]{"Create me a beautiful professional landing page for a law firm called esquire law ltd","Make index.html","Build a website based on example.com","Add a link to example.com in README.md","List workspace files","Run GitHub Actions","Read README.md"})
            assertEquals(q,"workspace",TaskRoute.choose(q,false,false));
        assertEquals("workspace",TaskRoute.choose("Give me a preview link",false,true));
        assertEquals("workspace",TaskRoute.choose("Add the footer",false,true));
        assertEquals("normal",TaskRoute.choose("Give me a preview link",false,false));
        assertEquals("normal",TaskRoute.choose("Check example.com",false,true));
    }
    @Test public void strictToolSpecificParametersAndSafeLegacyFinish()throws Exception{
        AgentToolRegistry r=new AgentToolRegistry();
        r.register("listWorkspace","List",java.util.Map.of(),a->a);
        r.register("writeFile","Write",java.util.Map.of("path",180,"content",4500),a->a);
        r.register("finish","Finish",java.util.Map.of(),a->a);
        JSONArray alternatives=r.schema().getJSONArray("anyOf");
        assertEquals(3,alternatives.length());
        assertEquals(2,alternatives.getJSONObject(1).getJSONObject("properties").getJSONObject("arguments").getJSONArray("required").length());
        assertEquals(0,r.execute(new JSONObject("{\"name\":\"listWorkspace\"}")).length());
        assertEquals(0,r.execute(new JSONObject("{\"name\":\"finish\",\"arguments\":{\"answer\":\"invented success\"}}")).length());
        Exception e=assertThrows(IllegalArgumentException.class,()->r.execute(new JSONObject("{\"name\":\"writeFile\",\"arguments\":{\"path\":\"index.html\",\"sha\":\"invented\"}}")));
        assertTrue(e.getMessage().contains("path"));assertTrue(e.getMessage().contains("content"));
    }
}

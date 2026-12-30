package uk.co.localchat.mobile;
import org.junit.Test;
import org.json.*;
import static org.junit.Assert.*;
public class ContextBudgetTest {
    private JSONObject msg(String role,String content)throws Exception{return new JSONObject().put("role",role).put("content",content);}
    @Test public void preservesLatestAndTrimsOlderTurns()throws Exception{
        StringBuilder old=new StringBuilder();for(int i=0;i<1000;i++)old.append("older context ");
        JSONArray history=new JSONArray().put(msg("user",old.toString())).put(msg("assistant","previous answer")).put(msg("user","latest request"));
        ContextBudget.Prepared p=ContextBudget.prepare("system",history,4096,2048);
        assertEquals(2,p.messages().length());assertEquals("latest request",p.messages().getJSONObject(1).getString("content"));
        assertEquals(2048,p.predictionLimit());
    }
    @Test public void refusesOversizedLatest()throws Exception{
        StringBuilder content=new StringBuilder();for(int i=0;i<5000;i++)content.append("too long");
        try{ContextBudget.prepare("system",new JSONArray().put(msg("user",content.toString())),4096,1400);fail("Should reject");}
        catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("context"));}
    }
}

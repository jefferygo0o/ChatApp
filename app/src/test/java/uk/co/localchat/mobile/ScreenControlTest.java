package uk.co.localchat.mobile;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScreenControlTest {
    @Test public void matchEffortAndIntent()throws Exception{
        assertFalse(ScreenControl.requested("Can u make this component?","auto"));
        assertTrue(ScreenControl.requested("Can u make this component in chat?","auto"));
        assertFalse(ScreenControl.requested("Recreate this slider","auto"));
        assertTrue(ScreenControl.requested("Recreate this slider in chat","auto"));
        assertFalse(ScreenControl.requested("Describe this component","auto"));
        assertFalse(ScreenControl.requested("Write React code to make this slider","auto"));
        assertTrue(ScreenControl.effort("Instant Brief reasoning Balanced Deep"));
        assertEquals(2,new JSONObject(ScreenControl.effortJson("Selected: Balanced")).getInt("value"));
        assertEquals(3,new JSONObject(ScreenControl.effortJson("Selected: Deep")).getInt("value"));
        assertTrue(new JSONObject(ScreenControl.SCHEMA).has("properties"));
    }
    @Test public void foregroundAndCorrectionWinOverBackgroundLabels()throws Exception{
        JSONObject observed=ScreenControl.observation(new JSONObject().put("primaryType","checklist")
            .put("observations","Foreground horizontal track with a large thumb and five stops; dimmed choices behind")
            .put("positionCount",5).put("selectedPosition",3).toString());
        assertEquals("slider",observed.getString("primaryType"));
        assertEquals("slider",ScreenControl.target(observed,"Can you create this"));
        JSONObject ambiguous=new JSONObject().put("primaryType","checklist").put("observations","Three boxes visible");
        String correction="The image had a slider not check boxes";
        assertFalse(ScreenControl.requested(correction,"auto"));
        assertEquals("slider",ScreenControl.target(ambiguous,correction));
        assertEquals("checklist",ScreenControl.target(ambiguous,"The image had boxes, not a slider"));
        assertThrows(IllegalArgumentException.class,()->ScreenControl.renderObserved(new JSONObject().put("type","checklist"),ambiguous,correction));
        assertEquals("checklist",new JSONObject(ScreenControl.render(new JSONObject().put("type","checklist")
            .put("title","Thinking effort").put("options",new JSONArray().put("Instant").put("Deep")))).getString("type"));
    }
    @Test public void safeControl()throws Exception{
        JSONObject slider=new JSONObject(ScreenControl.render(new JSONObject()
            .put("type","slider").put("title","Speed").put("min",0).put("max",10)
            .put("value",42).put("script","bad")));
        assertEquals(10,slider.getInt("value"));
        assertFalse(slider.has("script"));
        assertThrows(IllegalArgumentException.class,()->ScreenControl.render(new JSONObject().put("type","script")));
    }
}

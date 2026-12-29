package uk.co.localchat.mobile;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScreenControlTest {
    @Test public void matchEffortAndIntent()throws Exception{
        assertTrue(ScreenControl.requested("Can u make this component?","auto"));
        assertTrue(ScreenControl.requested("Recreate this slider","auto"));
        assertFalse(ScreenControl.requested("Describe this component","auto"));
        assertFalse(ScreenControl.requested("Write React code to make this slider","auto"));
        assertTrue(ScreenControl.effort("Instant Brief reasoning Balanced Deep"));
        assertEquals(2,new JSONObject(ScreenControl.effortJson("Selected: Balanced")).getInt("value"));
        assertEquals(3,new JSONObject(ScreenControl.effortJson("Selected: Deep")).getInt("value"));
        assertTrue(new JSONObject(ScreenControl.SCHEMA).has("properties"));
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

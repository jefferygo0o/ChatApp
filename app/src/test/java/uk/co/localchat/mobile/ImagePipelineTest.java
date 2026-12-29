package uk.co.localchat.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class ImagePipelineTest {
    private static JSONArray question(String text)throws Exception{
        return new JSONArray().put(new JSONObject().put("role","user").put("content",text));
    }

    @Test public void imageThenLiquidEvenWithOcr()throws Exception{
        String original="Make this component";
        JSONArray history=question(original);
        JSONObject second=ImagePipeline.prepare("samplepixels","Selected: Balanced",history,true,first->{
            assertEquals("vision",first.getString("model"));
            assertTrue(first.toString().contains("samplepixels"));
            assertFalse(first.toString().contains(original));
            return "Blue slider and a white thumb";
        });
        assertEquals("liquid",second.getString("model"));
        assertFalse(second.toString().contains("samplepixels"));
        String input=second.getJSONArray("messages").getJSONObject(1).getString("content");
        assertTrue(input.contains("Blue slider and a white thumb"));
        assertTrue(input.contains("Selected: Balanced"));
        assertTrue(input.endsWith(original));
        assertTrue(second.has("response_format"));
        assertEquals(original,history.getJSONObject(0).getString("content"));
    }

    @Test public void ordinaryImageStreamsLiquidOnly()throws Exception{
        JSONObject second=ImagePipeline.prepare("samplepixels","",question("What colour?"),false,first->"Solid red");
        assertEquals("liquid",second.getString("model"));
        assertTrue(second.getBoolean("stream"));
        assertFalse(second.has("response_format"));
        assertTrue(second.toString().contains("Solid red"));
    }

    @Test public void neverGuessWhenVisionFails(){
        assertThrows(java.io.IOException.class,()->ImagePipeline.prepare("samplepixels","lots of text",
            question("read this"),false,first->"  "));
    }
}

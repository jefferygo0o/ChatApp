package uk.co.localchat.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class ImagePipelineTest {
    private static final String KEY="test-attachment", PATH=ReadImageTool.path(KEY);
    private static final String QUESTION="Make this component", INSTRUCTIONS="Identify the slider title, positions and selected level.";
    private static JSONArray question(String text)throws Exception{
        return new JSONArray().put(new JSONObject().put("role","user").put("content",text));
    }
    private static String call(String path,String text,String instructions)throws Exception{
        return new JSONObject().put("name","readImage").put("arguments",new JSONObject()
            .put("path",path).put("instructions",instructions).put("userMessage",text)).toString();
    }

    @Test public void liquidPlansVisionWithItsOwnInstructionsThenProducesComponent()throws Exception{
        List<String> stages=new ArrayList<>();
        JSONArray history=question(QUESTION);
        JSONObject second=ImagePipeline.prepare(KEY,"samplepixels","Selected: Balanced",history,true,true,first->{
            if("liquid".equals(first.getString("model"))){
                stages.add("plan");
                assertTrue(first.toString().contains(PATH));
                assertTrue(first.toString().contains(QUESTION));
                assertFalse(first.toString().contains("samplepixels"));
                assertTrue(first.has("response_format"));
                return call(PATH,QUESTION,INSTRUCTIONS);
            }
            assertEquals("vision",first.getString("model"));
            stages.add("vision");
            assertTrue(first.toString().contains("samplepixels"));
            assertTrue(first.toString().contains(INSTRUCTIONS));
            assertTrue(first.toString().contains(QUESTION));
            return "Blue slider and a white thumb";
        },()->stages.add("inspect"),()->stages.add("answer"));
        assertEquals(List.of("plan","inspect","vision","answer"),stages);
        assertEquals("liquid",second.getString("model"));
        assertFalse(second.toString().contains("samplepixels"));
        String input=second.getJSONArray("messages").getJSONObject(1).getString("content");
        assertTrue(input.contains("readImage tool result"));
        assertTrue(input.contains("Blue slider and a white thumb"));
        assertTrue(input.contains("Selected: Balanced"));
        assertTrue(input.endsWith(QUESTION));
        assertTrue(second.has("response_format"));
        assertEquals(QUESTION,history.getJSONObject(0).getString("content"));
    }

    @Test public void ordinaryImageStreamsLiquidOnly()throws Exception{
        String q="What colour?";
        JSONObject second=ImagePipeline.prepare(KEY,"samplepixels","",question(q),false,false,
            first->"liquid".equals(first.getString("model"))?call(PATH,q,"Report the dominant colour."):"Solid red",
            ()->{},()->{});
        assertEquals("liquid",second.getString("model"));
        assertTrue(second.getBoolean("stream"));
        assertFalse(second.has("response_format"));
        assertTrue(second.toString().contains("Solid red"));
        assertTrue(second.toString().contains("plain Markdown"));
    }

    @Test public void neverGuessWhenVisionFails(){
        assertThrows(IOException.class,()->ImagePipeline.prepare(KEY,"samplepixels","lots of text",
            question(QUESTION),false,true,first->"liquid".equals(first.getString("model"))?call(PATH,QUESTION,INSTRUCTIONS):"  ",
            ()->{},()->fail("No final answer on failure")));
    }

    @Test public void pathAndMessageCannotBeChangedByModel()throws Exception{
        for(String invalid:new String[]{call("file:///sdcard/private.jpg",QUESTION,INSTRUCTIONS),
                call(PATH,"Different request",INSTRUCTIONS),call(PATH,QUESTION,"")}){
            assertThrows(IOException.class,()->ImagePipeline.prepare(KEY,"samplepixels","",question(QUESTION),false,true,
                first->{assertEquals("liquid",first.getString("model"));return invalid;},
                ()->fail("Invalid call must not reach vision"),()->fail("No final answer")));
        }
    }

    @Test public void exactArgumentsSchemaHandlesUnicodeAndNewlines()throws Exception{
        String user="Colour? £\n\"quoted\"";
        JSONObject args=ReadImageTool.callSchema(PATH,user).getJSONObject("properties")
            .getJSONObject("arguments").getJSONObject("properties");
        assertEquals(PATH,args.getJSONObject("path").getJSONArray("enum").getString(0));
        assertEquals(user,args.getJSONObject("userMessage").getJSONArray("enum").getString(0));
        assertEquals(user,ReadImageTool.validate(new JSONObject(call(PATH,user,INSTRUCTIONS)),PATH,user).getString("userMessage"));
    }
}

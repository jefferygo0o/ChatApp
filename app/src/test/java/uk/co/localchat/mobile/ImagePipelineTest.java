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
        ImagePipeline.Prepared prepared=ImagePipeline.prepare(KEY,"samplepixels","Thinking effort, Instant, Quick, Balanced, Deep",history,true,true,first->{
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
            assertTrue(first.has("response_format"));
            assertTrue(first.toString().contains("foremost visible layer"));
            return new JSONObject().put("primaryType","slider").put("observations","Blue track with a white thumb; dimmed radio choices behind").put("positionCount",5).put("selectedPosition",3).toString();
        },()->stages.add("inspect"),()->stages.add("answer"));
        JSONObject second=prepared.request;
        assertEquals(List.of("plan","inspect","vision","answer"),stages);
        assertEquals("liquid",second.getString("model"));
        assertFalse(second.toString().contains("samplepixels"));
        String input=second.getJSONArray("messages").getJSONObject(1).getString("content");
        assertTrue(input.contains("readImage tool result"));
        assertTrue(input.contains("Blue track with a white thumb"));
        assertTrue(input.contains("Thinking effort, Instant, Quick, Balanced, Deep"));
        assertTrue(input.endsWith(QUESTION));
        assertTrue(second.has("response_format"));
        JSONObject props=second.getJSONObject("response_format").getJSONObject("schema").getJSONObject("properties");
        assertEquals("slider",props.getJSONObject("type").getJSONArray("enum").getString(0));
        assertEquals(5,props.getJSONObject("max").getJSONArray("enum").getInt(0));
        assertEquals(3,props.getJSONObject("value").getJSONArray("enum").getInt(0));
        JSONObject slider=new JSONObject(ScreenControl.renderObserved(new JSONObject()
            .put("type","slider").put("title","Level").put("options",new JSONArray())
            .put("min",0).put("max",100).put("value",50),prepared.observation,QUESTION));
        assertEquals("slider",slider.getString("type"));
        assertEquals(5,slider.getInt("positions"));
        assertEquals(3,slider.getInt("value"));
        assertThrows(IllegalArgumentException.class,()->ScreenControl.renderObserved(new JSONObject().put("type","checklist"),prepared.observation,QUESTION));
        assertEquals(QUESTION,history.getJSONObject(0).getString("content"));
    }

    @Test public void ordinaryImageStreamsLiquidOnly()throws Exception{
        String q="What colour?";
        JSONObject second=ImagePipeline.prepare(KEY,"samplepixels","",question(q),false,false,
            first->"liquid".equals(first.getString("model"))?call(PATH,q,"Report the dominant colour."):"Solid red",
            ()->{},()->{}).request;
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

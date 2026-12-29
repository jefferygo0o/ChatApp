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
    private static final String QUESTION="Can you create this?", INSTRUCTIONS="Inspect foreground layout, text, controls, and appearance.";
    private static JSONArray question(String text)throws Exception{
        return new JSONArray().put(new JSONObject().put("role","user").put("content",text));
    }
    private static String call(String path,String text,String instructions)throws Exception{
        return new JSONObject().put("name","readImage").put("arguments",new JSONObject()
            .put("path",path).put("instructions",instructions).put("userMessage",text)).toString();
    }
    private static JSONObject evidence(String observations,String text,String uncertainty,boolean needsDetail)throws Exception{
        return new JSONObject().put("observations",observations).put("visibleText",text)
            .put("uncertainties",uncertainty).put("needsDetail",needsDetail).put("detailInstruction",needsDetail?"Check the small lettering.":"");
    }

    @Test public void genericScreenshotCreationUsesNaturalCodeAnswerNotForcedWidget()throws Exception{
        List<String> stages=new ArrayList<>();
        ImagePipeline.Prepared prepared=ImagePipeline.prepare(KEY,"samplepixels","detailpixels",
            "Thinking effort, Instant, Quick, Balanced, Deep",question(QUESTION),false,true,first->{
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
            return evidence("Blue track with a white thumb; dimmed radio choices behind","High","Other labels not legible",false).toString();
        },()->stages.add("inspect"),()->fail("No extra pass"),()->stages.add("answer"));
        JSONObject second=prepared.request;
        assertEquals(List.of("plan","inspect","vision","answer"),stages);
        assertEquals("liquid",second.getString("model"));
        assertTrue(second.getBoolean("stream"));
        assertFalse(second.has("response_format"));
        assertFalse(second.toString().contains("samplepixels"));
        String input=second.getJSONArray("messages").getJSONObject(1).getString("content");
        assertTrue(input.contains("readImage tool result"));
        assertTrue(input.contains("Blue track with a white thumb"));
        assertTrue(input.contains("Thinking effort, Instant, Quick, Balanced, Deep"));
        assertTrue(input.endsWith(QUESTION));
        assertTrue(second.toString().contains("HTML/CSS"));
        assertTrue(second.toString().contains("Other labels not legible"));
        assertFalse(second.toString().contains("Fee calculator"));
    }

    @Test public void explicitInChatComponentKeepsValidatedControlType()throws Exception{
        String q="Render this interactive widget in chat";
        ImagePipeline.Prepared prepared=ImagePipeline.prepare(KEY,"samplepixels","detailpixels","Thinking effort",question(q),true,true,
            first->"liquid".equals(first.getString("model"))?call(PATH,q,INSTRUCTIONS):
                evidence("Foreground track with a thumb and five stops","High","",false)
                    .put("primaryType","slider").put("positionCount",5).put("selectedPosition",3).toString(),
            ()->{},()->fail("No extra pass"),()->{});
        JSONObject props=prepared.request.getJSONObject("response_format").getJSONObject("schema").getJSONObject("properties");
        assertEquals("slider",props.getJSONObject("type").getJSONArray("enum").getString(0));
        assertEquals(5,props.getJSONObject("max").getJSONArray("enum").getInt(0));
        assertEquals(3,props.getJSONObject("value").getJSONArray("enum").getInt(0));
        JSONObject slider=new JSONObject(ScreenControl.renderObserved(new JSONObject()
            .put("type","slider").put("title","Level").put("options",new JSONArray())
            .put("min",0).put("max",100).put("value",50),prepared.observation,q));
        assertEquals(5,slider.getInt("positions"));
        assertEquals(3,slider.getInt("value"));
        assertThrows(IllegalArgumentException.class,()->ScreenControl.renderObserved(new JSONObject().put("type","checklist"),prepared.observation,q));
    }

    @Test public void allImageTypesPassEvidenceAndUncertaintyToLiquid()throws Exception{
        for(String[] fixture:new String[][]{
            {"What animal is this?","Small brown bird perched on a branch","Species not clear"},
            {"Read this receipt","Printed receipt with a total at the bottom","Some digits are blurred"},
            {"Explain this diagram","Arrows connect three coloured boxes","Labels too small to read"},
            {"What does this error mean?","Terminal screenshot with an error line","Resolution prevents reading full error"}}){
            String q=fixture[0];
            JSONObject second=ImagePipeline.prepare(KEY,"samplepixels","detailpixels","",question(q),false,false,
                first->"liquid".equals(first.getString("model"))?call(PATH,q,"Inspect task-relevant visible evidence."):evidence(fixture[1],"",fixture[2],false).toString(),
                ()->{},()->fail("No extra pass"),()->{}).request;
            assertEquals("liquid",second.getString("model"));
            assertTrue(second.getBoolean("stream"));
            assertFalse(second.has("response_format"));
            assertTrue(second.toString().contains(fixture[1]));
            assertTrue(second.toString().contains(fixture[2]));
            assertTrue(second.toString().contains("plain Markdown"));
        }
    }

    @Test public void onlyOneHigherResolutionPassAndBothEvidenceSetsRetained()throws Exception{
        String q="Read the number in this image";
        List<String> stages=new ArrayList<>();
        JSONObject second=ImagePipeline.prepare(KEY,"samplepixels","detailpixels","OCR: 180",question(q),false,true,first->{
            if("liquid".equals(first.getString("model")))return call(PATH,q,"Find the number visually.");
            if(first.toString().contains("samplepixels")){stages.add("low");return evidence("Number is blurred","18?","Last digit unclear",true).toString();}
            assertTrue(first.toString().contains("detailpixels"));
            assertTrue(first.toString().contains("Check the small lettering"));
            stages.add("high");return evidence("Printed number appears to be 181","181","Last digit may be 1",true).toString();
        },()->stages.add("inspect"),()->stages.add("detail"),()->stages.add("answer")).request;
        assertEquals(List.of("inspect","low","detail","high","answer"),stages);
        assertTrue(second.toString().contains("detailPass"));
        assertTrue(second.toString().contains("Last digit unclear"));
        assertTrue(second.toString().contains("181"));
        assertTrue(second.toString().contains("OCR: 180"));
        assertTrue(second.toString().contains("If observations disagree"));
    }

    @Test public void failedDetailPassKeepsFirstEvidenceAndReportsFailure()throws Exception{
        String q="Read the number";
        JSONObject second=ImagePipeline.prepare(KEY,"samplepixels","detailpixels","",question(q),false,true,first->{
            if("liquid".equals(first.getString("model")))return call(PATH,q,"Find the number.");
            if(first.toString().contains("samplepixels"))return evidence("Blurry text","18?","Last digit unclear",true).toString();
            throw new IOException("Vision failed");
        },()->{},()->{},()->{}).request;
        assertTrue(second.toString().contains("Closer inspection failed"));
        assertTrue(second.toString().contains("18?"));
    }

    @Test public void neverGuessWhenVisionFails(){
        assertThrows(IOException.class,()->ImagePipeline.prepare(KEY,"samplepixels","detailpixels","lots of text",
            question(QUESTION),false,true,first->"liquid".equals(first.getString("model"))?call(PATH,QUESTION,INSTRUCTIONS):evidence("","","",false).toString(),
            ()->{},()->fail(),()->fail("No final answer on failure")));
    }

    @Test public void pathAndMessageCannotBeChangedByModel()throws Exception{
        for(String invalid:new String[]{call("file:///sdcard/private.jpg",QUESTION,INSTRUCTIONS),
                call(PATH,"Different request",INSTRUCTIONS),call(PATH,QUESTION,"")}){
            assertThrows(IOException.class,()->ImagePipeline.prepare(KEY,"samplepixels","detailpixels","",question(QUESTION),false,true,
                first->{assertEquals("liquid",first.getString("model"));return invalid;},
                ()->fail("Invalid call must not reach vision"),()->fail(),()->fail("No final answer")));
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

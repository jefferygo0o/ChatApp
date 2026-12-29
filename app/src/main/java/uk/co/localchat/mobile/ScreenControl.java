package uk.co.localchat.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;

final class ScreenControl {
    // Only explicit in-chat component requests take the specialised widget path.
    // An ordinary request to recreate a screenshot should be answered naturally, often with code.
    static boolean requested(String input,String mode){
        String q=input.toLowerCase(Locale.ROOT).replaceAll("\\s+"," ").trim();
        if("off".equals(mode)||q.matches(".*\\b(don't|do not|explain|describe|how to|how do|source code|code|react|html|css|javascript|flutter|kotlin)\\b.*"))return false;
        boolean create=q.matches(".*\\b(make|create|build|copy|recreate|render|generate|implement|show|design|add)\\b.*");
        boolean explicit=q.matches(".*\\b(genui|in (this |the )?chat|interactive (widget|component|control) (here|in chat)|render (it|this) here)\\b.*");
        return create&&explicit;
    }
    static boolean effort(String raw){
        String s=raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+"," ");
        return s.contains("thinking effort")||s.contains("reasoning effort")||
            (s.contains("balanced")&&(s.contains("instant")||s.contains("quick")||s.contains("deep")));
    }
    static String effortJson(String text){
        String q=text.toLowerCase(Locale.ROOT);
        int level=q.matches("(?s).*selected[^a-z]*instant.*")?0:q.matches("(?s).*selected[^a-z]*quick.*")?1:
            q.matches("(?s).*selected[^a-z]*deep.*")?3:2;
        return "{\"type\":\"effort\",\"title\":\"Thinking effort\",\"value\":"+level+"}";
    }
    static boolean explicitSlider(String input){
        String q=input.toLowerCase(Locale.ROOT).replaceAll("\\s+"," ");
        return q.matches(".*\\bslider\\b.*")&&!q.matches(".*\\b(not|no|without|isn't|isnt|wasn't|wasnt) (a |an |the )?slider\\b.*");
    }
    static final String INSPECT="Inspect the requested control in the foremost visible layer; dimmed background controls, chat, keyboard and OCR are context only. Identify its physical interaction: track with movable thumb and stops = slider; separate square boxes = checklist; radio circles = choices. Count all clearly visible slider stops, including the thumb position, from left to right. Report the selected stop as a one-based index. If unknown use zero. Do not infer labels from obscured background. Describe actual visible features and uncertainty.";
    static final String INSTRUCTIONS="Produce data for the requested interactive control. Respect readImage's primaryType and explicit user corrections. A horizontal track with a movable thumb is a slider, not a checklist or radio group. The dimmed background is not the target. Do not infer controls from OCR labels. Use visible title and options only, or a generic control title; if numeric range is not visible and there are discrete stops use 1 to the stop count. If uncertain use unknown. Return JSON only.";
    static final String OBSERVATION_SCHEMA="""
        {"type":"object","properties":{
        "primaryType":{"type":"string","enum":["effort","slider","choices","checklist","toggle","form","unknown"]},
        "observations":{"type":"string"},"positionCount":{"type":"integer"},"selectedPosition":{"type":"integer"}},
        "required":["primaryType","observations","positionCount","selectedPosition"],"additionalProperties":false}
        """;
    static final String SCHEMA="""
        {"type":"object","properties":{
        "type":{"type":"string","enum":["effort","slider","choices","checklist","toggle","form","unknown"]},
        "title":{"type":"string"},"options":{"type":"array","items":{"type":"string"},"maxItems":8},
        "min":{"type":"integer"},"max":{"type":"integer"},"value":{"type":"integer"}},
        "required":["type","title","options","min","max","value"],"additionalProperties":false}
        """;
    static String target(JSONObject observation,String question){
        if(explicitSlider(question))return "slider";
        String type=observation.optString("primaryType","unknown");
        String facts=observation.optString("observations","").toLowerCase(Locale.ROOT);
        if(observation.optInt("positionCount",0)>=2 && facts.matches("(?s).*\\b(track|bar)\\b.*") && facts.matches("(?s).*\\b(thumb|handle|knob)\\b.*")&&!facts.matches("(?s).*\\b(no|without) (a |the )?(thumb|handle|knob)\\b.*"))return "slider";
        return switch(type){case "effort","slider","choices","checklist","toggle","form"->type;default->"unknown";};
    }
    static JSONObject observation(String raw)throws Exception {
        JSONObject o=new JSONObject(raw);
        String kind=target(o,"");
        String facts=o.getString("observations").trim();
        if(facts.isEmpty())throw new java.io.IOException("No control observations");
        int count=o.optInt("positionCount",0),selected=o.optInt("selectedPosition",0);
        if(count<2||count>12)count=0;
        if(selected<1||selected>count)selected=0;
        return new JSONObject().put("primaryType",kind).put("observations",facts.substring(0,Math.min(1800,facts.length())))
            .put("positionCount",count).put("selectedPosition",selected);
    }
    static JSONObject schema(JSONObject observation,String question)throws Exception{
        JSONObject schema=new JSONObject(SCHEMA);
        String type=target(observation,question);
        schema.getJSONObject("properties").getJSONObject("type").put("enum",new JSONArray().put(type));
        int count=observation.optInt("positionCount"),selected=observation.optInt("selectedPosition");
        if(type.equals("slider")&&count>=2&&count<=12){
            JSONObject props=schema.getJSONObject("properties");
            props.getJSONObject("min").put("enum",new JSONArray().put(1));
            props.getJSONObject("max").put("enum",new JSONArray().put(count));
            if(selected>=1&&selected<=count)props.getJSONObject("value").put("enum",new JSONArray().put(selected));
        }
        return schema;
    }
    static String renderObserved(JSONObject obj,JSONObject observation,String question)throws Exception{
        String expected=target(observation,question);
        if(!expected.equals(obj.optString("type"))||"unknown".equals(expected))throw new IllegalArgumentException("Control did not match the image");
        if("slider".equals(expected)){
            int count=observation.optInt("positionCount"),selected=observation.optInt("selectedPosition");
            if(count>=2&&count<=12){
                if(selected<1||selected>count)selected=Math.max(1,Math.min(count,obj.optInt("value",1)));
                obj.put("min",1).put("max",count).put("value",selected);
                JSONObject rendered=new JSONObject(render(obj)).put("positions",count);
                if(observation.optInt("selectedPosition")==0)rendered.put("description","Selected position was unclear in the image; adjust the slider.");
                return rendered.toString();
            }
        }
        return render(obj);
    }
    static String render(JSONObject obj)throws Exception{
        String type=obj.getString("type"),title=obj.optString("title","").trim();
        if(title.length()>80)title=title.substring(0,80);
        JSONArray labels=new JSONArray(),raw=obj.optJSONArray("options");
        if(raw!=null)for(int i=0;i<Math.min(raw.length(),8);i++){
            String v=raw.getString(i).trim();
            if(!v.isEmpty())labels.put(v.substring(0,Math.min(64,v.length())));
        }
        if(type.equals("effort"))return new JSONObject().put("type","effort").put("title","Thinking effort").put("value",Math.max(0,Math.min(3,obj.optInt("value",2)))).toString();
        JSONObject out=new JSONObject().put("type",type).put("title",title);
        switch(type){
            case "slider":
                int min=obj.optInt("min",0),max=obj.optInt("max",100);
                if(max<=min){min=0;max=100;}
                out.put("label",title).put("min",min).put("max",max).put("value",Math.max(min,Math.min(max,obj.optInt("value",min))));
                break;
            case "toggle":
                out.put("type","ui").put("state",new JSONObject().put("enabled",obj.optInt("value")==1))
                    .put("children",new JSONArray().put(new JSONObject().put("type","toggle").put("label",title).put("bind","enabled")));
                break;
            case "choices":case "checklist":case "form":
                if(labels.length()==0)throw new IllegalArgumentException();
                if(type.equals("form")){
                    JSONArray fields=new JSONArray();
                    for(int i=0;i<labels.length();i++)fields.put(new JSONObject().put("type","text").put("label",labels.getString(i)));
                    out.put("fields",fields);
                }else out.put("options",labels).put("items",labels);
                break;
            default:throw new IllegalArgumentException();
        }
        return out.toString();
    }
}

package uk.co.localchat.mobile;

import org.json.*;
import java.util.*;

/** Typed tool registration and validation. A model never chooses an arbitrary method or URL. */
final class AgentToolRegistry {
    interface Handler { JSONObject execute(JSONObject args)throws Exception; }
    record Tool(String description,Map<String,Integer> fields,Handler handler){}
    private final Map<String,Tool> tools=new LinkedHashMap<>();
    void register(String name,String description,Map<String,Integer> fields,Handler handler){
        if(tools.containsKey(name))throw new IllegalArgumentException("Duplicate tool");
        tools.put(name,new Tool(description,Collections.unmodifiableMap(new LinkedHashMap<>(fields)),handler));
    }
    JSONObject schema()throws Exception{
        JSONObject props=new JSONObject();
        for(Tool tool:tools.values())for(var field:tool.fields.entrySet())props.put(field.getKey(),new JSONObject().put("type","string"));
        return new JSONObject().put("type","object").put("additionalProperties",false)
            .put("required",new JSONArray(Arrays.asList("name","arguments")))
            .put("properties",new JSONObject().put("name",new JSONObject().put("type","string").put("enum",new JSONArray(tools.keySet())))
                .put("arguments",new JSONObject().put("type","object").put("properties",props).put("additionalProperties",false)));
    }
    String descriptions(){
        StringBuilder s=new StringBuilder();
        tools.forEach((name,tool)->s.append(name).append(tool.fields.keySet()).append(": ").append(tool.description).append("\n"));
        return s.toString();
    }
    JSONObject execute(JSONObject call)throws Exception{
        if(call.length()!=2)throw new IllegalArgumentException("Expected name and arguments only");
        Tool tool=tools.get(call.getString("name"));
        if(tool==null)throw new IllegalArgumentException("Unknown tool");
        JSONObject args=call.getJSONObject("arguments");
        Set<String> keys=new HashSet<>();args.keys().forEachRemaining(keys::add);
        if(!keys.equals(tool.fields.keySet()))throw new IllegalArgumentException("Incorrect tool arguments");
        for(var entry:tool.fields.entrySet()){
            Object value=args.get(entry.getKey());
            if(!(value instanceof String)||((String)value).length()>entry.getValue())throw new IllegalArgumentException("Invalid tool parameter");
        }
        return tool.handler.execute(args);
    }
}

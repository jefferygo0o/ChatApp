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
        JSONArray alternatives=new JSONArray();
        for(var entry:tools.entrySet()){
            JSONObject props=new JSONObject();
            for(var field:entry.getValue().fields.entrySet())props.put(field.getKey(),new JSONObject().put("type","string"));
            JSONObject args=new JSONObject().put("type","object").put("properties",props)
                .put("required",new JSONArray(entry.getValue().fields.keySet())).put("additionalProperties",false);
            alternatives.put(new JSONObject().put("type","object").put("additionalProperties",false)
                .put("required",new JSONArray(Arrays.asList("name","arguments")))
                .put("properties",new JSONObject().put("name",new JSONObject().put("type","string").put("enum",new JSONArray().put(entry.getKey())))
                    .put("arguments",args)));
        }
        return new JSONObject().put("anyOf",alternatives);
    }
    String descriptions(){
        StringBuilder s=new StringBuilder();
        tools.forEach((name,tool)->s.append(name).append(tool.fields.keySet()).append(": ").append(tool.description).append("\n"));
        return s.toString();
    }
    JSONObject execute(JSONObject call)throws Exception{
        String name=call.optString("name");
        Tool tool=tools.get(name);
        if(tool==null)throw new IllegalArgumentException("Unknown tool name. Choose a registered tool.");
        String expected=name+" expects arguments "+tool.fields.keySet()+" only.";
        if(call.length()>(call.has("arguments")?2:1))throw new IllegalArgumentException(expected);
        JSONObject args=call.optJSONObject("arguments");
        if(args==null){
            if(tool.fields.isEmpty()&&(!call.has("arguments")||call.isNull("arguments")))args=new JSONObject();
            else throw new IllegalArgumentException(expected);
        }
        // Older model templates may include a fabricated final answer. Never publish it.
        if("finish".equals(name)&&args.has("answer")&&args.length()==1)args=new JSONObject();
        Set<String> keys=new HashSet<>();args.keys().forEachRemaining(keys::add);
        if(!keys.equals(tool.fields.keySet()))throw new IllegalArgumentException(expected);
        for(var entry:tool.fields.entrySet()){
            Object value=args.get(entry.getKey());
            if(!(value instanceof String)||((String)value).length()>entry.getValue())throw new IllegalArgumentException(name+" requires a valid text "+entry.getKey()+".");
        }
        return tool.handler.execute(args);
    }
}

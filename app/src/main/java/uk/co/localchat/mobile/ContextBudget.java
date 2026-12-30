package uk.co.localchat.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

/** Conservative estimate for a fixed local context window; never cuts the latest user message. */
final class ContextBudget {
    record Prepared(JSONArray messages,int predictionLimit){}
    static int estimate(String value){
        return (value.getBytes(StandardCharsets.UTF_8).length+2)/3+8;
    }
    static Prepared prepare(String system,JSONArray history,int context,int requested)throws Exception{
        int fixed=estimate(system)+64;
        if(history.length()==0)throw new IllegalArgumentException("Empty conversation");
        JSONObject latest=history.getJSONObject(history.length()-1);
        int latestCost=estimate(latest.getString("content"));
        if(fixed+latestCost+192>context)throw new IllegalArgumentException("Latest request exceeds the local model context.");
        // Preserve as much desired generation capacity as possible, then fit recent full messages.
        int answer=Math.min(requested,Math.max(192,context-fixed-latestCost));
        int budget=context-fixed-answer;
        int used=latestCost;int start=history.length()-1;
        while(start>0){
            JSONObject next=history.getJSONObject(start-1);int cost=estimate(next.getString("content"));
            if(used+cost>budget)break;
            used+=cost;start--;
        }
        while(start<history.length()-1&&!"user".equals(history.getJSONObject(start).getString("role")))start++;
        JSONArray result=new JSONArray().put(new JSONObject().put("role","system").put("content",system));
        for(int i=start;i<history.length();i++)result.put(history.getJSONObject(i));
        return new Prepared(result,answer);
    }
}

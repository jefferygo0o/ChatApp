package uk.co.localchat.mobile;

import java.util.Locale;
import java.util.regex.Pattern;

final class ModelRoute {
    static final String FAST="liquid", THINK="qwen", VISION="vision";
    private static final Pattern HARD=Pattern.compile("\\b(debug|diagnose|prove|derive|audit|step.by.step|reason through|analyse|analyze|compare|calculate|optimise|optimize|strategy|trade.offs?|algorithm|complex|equation|solve|in depth|think (hard|longer)|multi.step)\\b");
    static String select(String question,String preferred,String effort,boolean image,boolean hasText,boolean evidence) {
        String q=question.toLowerCase(Locale.ROOT);
        if(image && (!hasText || VISION.equals(preferred) ||
                q.matches("(?s).*\\b(photo|colou?rs?|layout|appearance|picture|object|scene|visually|design|where|describe|looks?|position|clothing|graph|chart|diagram)\\b.*"))) return VISION;
        if("deep".equals(effort))return THINK;
        if(THINK.equals(preferred)||FAST.equals(preferred))return preferred;
        if("quick".equals(effort)||evidence||q.length()>900||HARD.matcher(q).find())return THINK;
        return FAST;
    }
    static String label(String route){
        return VISION.equals(route)?"Qwen3-VL":THINK.equals(route)?"Qwen3":"LiquidAI";
    }
}

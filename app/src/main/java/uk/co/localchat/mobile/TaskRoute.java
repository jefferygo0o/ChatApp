package uk.co.localchat.mobile;

import java.util.Locale;
import java.util.regex.Pattern;

/** A workspace permission is not a model or a mode. Only a task needing it enters the write-capable lane. */
final class TaskRoute {
    private static boolean has(String text,String regex){
        return Pattern.compile(regex,Pattern.CASE_INSENSITIVE).matcher(text).find();
    }
    static String choose(String message,boolean image,boolean projectContext){
        if(image)return "normal";
        String q=message.trim().toLowerCase(Locale.ROOT);
        // Advice, explanation and requests for snippets need no repository.
        if(has(q,"^(?:please\\s+)?(?:how (?:do|can|could|should|would) (?:i|we)|how to|explain|what is|what are|teach me|why (?:do|does|is|are)|show me how)\\b"))return "normal";
        if(has(q,"\\b(?:do not|don't|dont|without) (?:edit|write|change|modify|use (?:the )?workspace)\\b"))return "normal";
        boolean create=has(q,"\\b(?:create|build|make|design|develop|generate|redesign|implement|scaffold)\\b")
            &&has(q,"\\b(?:landing page|website|web page|homepage|static site|web app|android app|mobile app|codebase|software project|new repository|crm|dashboard|backend|api service|web service|desktop app|command line tool|cli tool|automation script|python script|node script)\\b");
        boolean file=has(q,"\\b(?:create|make|write|edit|update|modify|read|open|inspect|fix|add|change|review|show)\\b")
            &&has(q,"\\b[\\w/-]+\\.(?:html|css|js|jsx|ts|tsx|py|java|kt|md|json|xml|txt|sql|go|rs|sh|yml|yaml)\\b");
        boolean workspace=has(q,"\\b(?:workspace|repository|repo|codebase|work branch|github actions|workflow|build log|source files|project files)\\b")
            &&has(q,"\\b(?:list|inspect|look at|check|read|show|open|edit|write|create|update|fix|change|run|test|build|review|add|remove|status)\\b");
        if(has(q,"\\b(?:html|css|javascript|python|code) (?:snippet|example|in (?:the )?chat)\\b|\\b(?:give|show|send) (?:me )?(?:the )?(?:html|css|code)\\b")&&!workspace&&!file)return "normal";
        // A public page inspection is not a repository task, even after coding.
        boolean publicPage=!Research.direct(q).isEmpty();
        boolean edit=has(q,"\\b(?:create|write|edit|update|modify|fix|add|change|remove)\\b");
        if(publicPage&&!create&&!(edit&&(file||workspace)))return "normal";
        if(has(q,"\\b(?:interactive|calculator|widget|checklist|quiz)\\b")&&!file&&!create)return "normal";
        if(create||file||workspace)return "workspace";
        if(projectContext&&has(q,"\\b(?:preview(?: link)?|run (?:the )?(?:project )?(?:tests|checks|build)|test (?:it|the (?:app|page|project))|check (?:the )?(?:build|tests|checks)|(?:fix|change|update|improve|add|remove|modify|redesign) (?:it|this|that|the (?:page|site|website|app|project|header|footer|button|layout|design|form|hero|code)))\\b"))return "workspace";
        return "normal";
    }
}

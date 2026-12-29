package uk.co.localchat.mobile;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Validation and an offline-only rendering copy. Repository source is never silently modified. */
final class SiteDocument {
    static String extract(String raw){
        if(raw==null)throw new IllegalArgumentException("The model returned no HTML");
        String text=raw.trim();
        if(text.startsWith("```")){
            int start=text.indexOf('\n');
            if(start<0||!text.endsWith("```"))throw new IllegalArgumentException("The model returned incomplete HTML");
            String label=text.substring(3,start).trim();
            if(!label.isEmpty()&&!"html".equalsIgnoreCase(label))throw new IllegalArgumentException("Expected HTML, not another file type");
            text=text.substring(start+1,text.length()-3).trim();
        }
        validate(text);
        return text;
    }
    static void validate(String html){
        if(html==null||html.getBytes(StandardCharsets.UTF_8).length>GithubWorkspace.MAX_FILE)throw new IllegalArgumentException("HTML is too large for the local preview");
        String lower=html.trim().toLowerCase(Locale.ROOT);
        if(!(lower.startsWith("<!doctype html")||lower.startsWith("<html"))||!lower.endsWith("</html>")||!lower.contains("</body>"))throw new IllegalArgumentException("Incomplete HTML document");
        Document doc=Jsoup.parse(html);
        if(doc.title().trim().isEmpty()||doc.body().text().trim().length()<40)throw new IllegalArgumentException("HTML needs a title and meaningful visible page content");
    }
    static String offline(String html){
        validate(html);
        Document doc=Jsoup.parse(html);
        doc.select("script,iframe,frame,object,embed,base,link,meta[http-equiv]").remove();
        doc.head().prependElement("meta").attr("http-equiv","Content-Security-Policy")
            .attr("content","default-src 'none'; style-src 'unsafe-inline'; img-src data:; font-src data:; form-action 'none'; base-uri 'none'; script-src 'none'; connect-src 'none'; frame-src 'none'");
        return doc.outerHtml();
    }
}

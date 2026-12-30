package uk.co.localchat.mobile;
import static org.junit.Assert.*;
import org.junit.Test;
import org.jsoup.Jsoup;
import org.json.*;
public class ResearchTest {
 @Test public void routes(){
  assertEquals("Asia/Karachi",Research.clockZone("What is the time in Pakistan right now"));
  assertEquals("",Research.clockZone("What time is the flight to Pakistan"));
  assertEquals("",Research.clockZone("What time is it in Pakistan tomorrow"));
  String question="Can you do a audit on vorlen.co.uk";
  assertEquals("https://vorlen.co.uk",Research.direct(question));
  assertEquals("live",Research.route(question,"local"));
  assertTrue(Research.audit(question));
  assertFalse(Research.audit("offline audit vorlen.co.uk"));
  assertEquals("search",Research.route("Summarise vorlen.co.uk","local"));
  assertEquals("local",Research.route("Write me a poem","local"));
  assertEquals("search",Research.route("Fact check this claim","local"));
  assertEquals("search",Research.route("What is a quasar?","search"));
  assertEquals("login",Research.route("Sign in to github.com","local"));
  assertEquals("live",Research.route("Visually check example.com","local"));
  assertEquals("https://example.com",Research.direct("Check example.com."));
  assertEquals("local",Research.route("offline latest news","search"));
  assertEquals("local",Research.route("Without searching the web, what is the fictional QA mascot I asked you to remember?","search"));
  assertEquals("local",Research.route("Remember that the fictional QA mascot is a silver otter. Reply only: saved.","search"));
  assertEquals("local",Research.route("What did I ask you to remember?","search"));
  assertEquals("local",Research.route("Without browsing the internet, explain how to check a site.","live"));
  assertEquals("",Research.query("Remember that my site is example.com","example.com"));
  assertEquals("local",Research.route("OTP 987654","search"));
  assertEquals("local",Research.route("Look up me@example.org","search"));
  assertEquals("Manchester weather",Research.query("Manchester weather today","Manchester weather stolen"));
 }
 @Test public void commands()throws Exception{
  String html="<html><title>Results</title><a class=result__a href='//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fa'>One</a><a class=result__a href='https://example.com/b'>Two</a><a class=result__a href='http://127.0.0.1'>Private</a></html>";
  JSONArray results=TextBrowser.parse(Jsoup.parse(html,"https://html.duckduckgo.com/html/"),true).getJSONArray("links");
  assertEquals(1,results.length());assertEquals("https://example.com/a",results.getJSONObject(0).getString("url"));
  assertTrue(TextBrowser.parse(Jsoup.parse("<input type=password>","https://example.org"),false).getBoolean("login"));
  assertEquals("News",TextBrowser.parse(Jsoup.parse("<main>News<form>secret</form></main>","https://example.org"),false).getString("text"));
  try{new TextBrowser().run("exec","test");fail();}catch(IllegalArgumentException ok){}
 }
}

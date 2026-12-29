package uk.co.localchat.mobile;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
public class ModelRouteTest {
    @Test public void routes() {
        assertEquals("liquid",ModelRoute.select("Hi","auto","balanced",false,false,false));
        assertEquals("qwen",ModelRoute.select("debug my code","auto","balanced",false,false,false));
        assertEquals("qwen",ModelRoute.select("Hi","liquid","deep",false,false,false));
        assertEquals("qwen",ModelRoute.select("What happened?","auto","instant",false,false,true));
        assertEquals("liquid",ModelRoute.select("Describe layout","liquid","deep",true,true,false));
        assertEquals("liquid",ModelRoute.select("Read it","auto","balanced",true,false,false));
        assertEquals("liquid",ModelRoute.select("Read it","auto","balanced",true,true,false));
        assertEquals("liquid",ModelRoute.select("Read it","vision","balanced",true,true,false));
        assertEquals("qwen",ModelRoute.select("Hello","qwen","instant",false,false,false));
    }
}

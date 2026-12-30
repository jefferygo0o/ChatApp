package uk.co.localchat.mobile;
import org.junit.Test;
import static org.junit.Assert.*;
public class MediaClientTest {
    @Test public void explicitMediaRequests(){
        assertEquals("image",MediaClient.route("Create me an image of a castle",false));
        assertEquals("video",MediaClient.route("Can you generate a video of rain?",false));
        assertEquals("image",MediaClient.route("Draw a picture of a cat",false));
        assertEquals("",MediaClient.route("Create a video player",false));
        assertEquals("",MediaClient.route("Make a video script about recruitment",false));
        assertEquals("",MediaClient.route("Generate an image using HTML",false));
        assertEquals("",MediaClient.route("What is in this image?",false));
        assertEquals("",MediaClient.route("Create an image of a castle",true));
        assertEquals("",MediaClient.route("Build a website with images",false));
        assertFalse(MediaClient.validId("../secret"));
        assertTrue(MediaClient.validId("m_test-1"));
    }
}

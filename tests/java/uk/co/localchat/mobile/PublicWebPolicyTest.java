package uk.co.localchat.mobile;
import java.net.InetAddress;
public class PublicWebPolicyTest {
    private static void yes(boolean value){if(!value)throw new AssertionError("false");}
    public static void main(String[] args)throws Exception{
        yes(PublicWebPolicy.shape("https://example.com/page?q=ok"));
        yes(PublicWebPolicy.shape("https://example.org:443/"));
        for(String u:new String[]{"http://example.com","file:///etc/passwd","content://test","javascript:alert(1)","https://127.0.0.1:11434","https://localhost","https://abc.local","https://test.internal","https://[::1]/","https://user:pass@example.com","https://example.com:444/","https://2130706433/","https://example.com./","https://0x7f000001/","https://example.com\\@localhost"})yes(!PublicWebPolicy.shape(u));
        for(String a:new String[]{"127.0.0.1","0.0.0.0","10.0.0.1","192.168.1.1","172.20.0.1","100.64.1.1","169.254.169.254","::1","fc00::1","fe80::1","::ffff:127.0.0.1"})yes(!PublicWebPolicy.publicAddress(InetAddress.getByName(a)));
        yes(PublicWebPolicy.publicAddress(InetAddress.getByName("8.8.8.8")));
        yes(PublicWebPolicy.publicAddress(InetAddress.getByName("2606:4700:4700::1111")));
        System.out.println("PASS: Public HTTPS destination policy");
    }
}

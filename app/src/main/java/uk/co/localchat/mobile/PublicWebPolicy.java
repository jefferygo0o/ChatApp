package uk.co.localchat.mobile;

import java.net.InetAddress;
import java.net.URI;
import java.util.Locale;

/** Public HTTPS only. No arbitrary protocols, credentials, ports or literal IP addresses. */
final class PublicWebPolicy {
    static boolean shape(String raw) {
        try {
            if(raw==null||raw.length()>2200||raw.indexOf('\\')>=0) return false;
            URI u=new URI(raw); String h=u.getHost();
            if(!"https".equalsIgnoreCase(u.getScheme())||h==null||u.getRawUserInfo()!=null||(u.getPort()!=-1&&u.getPort()!=443))return false;
            h=h.toLowerCase(Locale.ROOT);
            if(h.endsWith(".")||!h.contains(".")||h.contains(":")||h.matches("[0-9.]+"))return false;
            if(h.equals("localhost")||h.endsWith(".localhost")||h.endsWith(".local")||h.endsWith(".internal")||h.endsWith(".lan")||h.endsWith(".home.arpa")||h.endsWith(".onion")||h.endsWith(".test")||h.endsWith(".invalid"))return false;
            return h.matches("[a-z0-9.-]+");
        }catch(Exception e){return false;}
    }
    static boolean publicAddress(InetAddress a) {
        if(a.isAnyLocalAddress()||a.isLoopbackAddress()||a.isLinkLocalAddress()||a.isSiteLocalAddress()||a.isMulticastAddress())return false;
        byte[] b=a.getAddress();
        if(b.length==4){int x=b[0]&255,y=b[1]&255;return x!=0&&x!=10&&x!=127&&x<224&&!(x==100&&y>=64&&y<=127)&&!(x==169&&y==254)&&!(x==172&&y>=16&&y<=31)&&!(x==192&&y==168)&&!(x==198&&(y==18||y==19));}
        // Only globally routed IPv6; exclude link-local, unique-local, mapped and unspecified.
        return b.length==16&&(b[0]&0xe0)==0x20;
    }
    static boolean resolvedPublic(String raw) {
        if(!shape(raw))return false;
        try{InetAddress[] addresses=InetAddress.getAllByName(new URI(raw).getHost());if(addresses.length==0)return false;for(InetAddress a:addresses)if(!publicAddress(a))return false;return true;}
        catch(Exception e){return false;}
    }
}

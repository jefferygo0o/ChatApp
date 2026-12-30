package uk.co.localchat.mobile;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.util.Base64;
import java.nio.charset.StandardCharsets;

final class WorkspaceCredentials {
    private final String ALIAS;
    private final android.content.SharedPreferences prefs;
    WorkspaceCredentials(Context context){this(context,"workspace");}
    WorkspaceCredentials(Context context,String purpose){ALIAS="local-chat-"+purpose+"-token";prefs=context.getSharedPreferences(purpose+"_credentials",Context.MODE_PRIVATE);}
    private SecretKey key(boolean create)throws Exception{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(store.containsAlias(ALIAS))return (SecretKey)store.getKey(ALIAS,null);
        if(!create)throw new IllegalStateException("Workspace key unavailable");
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
    synchronized void save(String token)throws Exception{
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key(true));
        if(!prefs.edit().putString("iv",Base64.getEncoder().encodeToString(c.getIV())).putString("token",Base64.getEncoder().encodeToString(c.doFinal(token.getBytes(StandardCharsets.UTF_8)))).commit())throw new IllegalStateException("Unable to save credential");
    }
    synchronized String load()throws Exception{
        String v=prefs.getString("token",null);if(v==null)return null;
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,Base64.getDecoder().decode(prefs.getString("iv",""))));
        return new String(c.doFinal(Base64.getDecoder().decode(v)),StandardCharsets.UTF_8);
    }
    synchronized void clear(){prefs.edit().clear().apply();}
    boolean connected(){try{return load()!=null;}catch(Exception e){return false;}}
}

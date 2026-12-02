package com.starflower.monitor;

import android.content.*;
import android.security.keystore.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Read credentials never fall back to the upload code and never enter diagnostic exports. */
final class ViewerSettings {
    final SharedPreferences p;private final Context context;
    ViewerSettings(Context c){context=c.getApplicationContext();p=context.getSharedPreferences("cloud_viewer",Context.MODE_PRIVATE);}
    String url(){return p.getString("url",new CloudSettings(context).url());}
    boolean ready(){return !url().isEmpty()&&p.contains("read_cipher");}
    long revision(){return p.getLong("revision",0);}
    private static SecretKey key()throws Exception{
        String alias="starflower-cloud-viewer";KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(store.containsAlias(alias))return ((KeyStore.SecretKeyEntry)store.getEntry(alias,null)).getSecretKey();
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");generator.init(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());return generator.generateKey();
    }
    void save(String address,String code)throws Exception{
        address=CloudReading.serverUrl(address);code=code.trim();if(code.isEmpty()&&(!ready()||!address.equals(url())))throw new IllegalArgumentException("请填写此服务器的查看码");
        SharedPreferences.Editor edit=p.edit().putString("url",address).putLong("revision",revision()+1);
        String previousCode="";try{previousCode=code();}catch(Exception absent){}
        HistoryConfig.assignScope(p,edit,url(),previousCode,address,code.isEmpty()?previousCode:code);
        if(!address.equals(url())||!code.isEmpty())edit.remove("alerts_cursor");
        if(!code.isEmpty()){
            if(!code.matches("[A-Za-z0-9_-]{24,256}"))throw new IllegalArgumentException("查看码格式不正确");
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());edit.putString("read_cipher",Base64.getEncoder().encodeToString(cipher.doFinal(code.getBytes(StandardCharsets.UTF_8)))).putString("read_iv",Base64.getEncoder().encodeToString(cipher.getIV()));
        }
        if(!edit.commit())throw new IllegalStateException("查看设置未能保存");HistorySync.kick(context);
    }
    String code()throws Exception{Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.getDecoder().decode(p.getString("read_iv",""))));return new String(cipher.doFinal(Base64.getDecoder().decode(p.getString("read_cipher",""))),StandardCharsets.UTF_8);}
    void clear(){long next=revision()+1;p.edit().clear().putLong("revision",next).apply();}
}

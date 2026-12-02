package com.starflower.monitor;

import android.content.*;
import android.security.keystore.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** A distinct key and preference file keep upload credentials separate from mail and exports. */
final class CloudSecret {
    private static SecretKey key()throws Exception{
        String alias="starflower-cloud-upload";KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(store.containsAlias(alias))return ((KeyStore.SecretKeyEntry)store.getEntry(alias,null)).getSecretKey();
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");generator.init(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());return generator.generateKey();
    }
    static void encrypt(SharedPreferences.Editor edit,String token)throws Exception{
        if(token.length()<24||token.length()>256||!token.matches("[A-Za-z0-9_-]+"))throw new IllegalArgumentException("上传码格式不正确");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());edit.putString("token_cipher",Base64.getEncoder().encodeToString(cipher.doFinal(token.getBytes(StandardCharsets.UTF_8)))).putString("token_iv",Base64.getEncoder().encodeToString(cipher.getIV()));
    }
    static String load(Context c)throws Exception{
        SharedPreferences p=new CloudSettings(c).p;if(!p.contains("token_cipher"))throw new IllegalArgumentException("请先保存上传码");Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.getDecoder().decode(p.getString("token_iv",""))));return new String(cipher.doFinal(Base64.getDecoder().decode(p.getString("token_cipher",""))),StandardCharsets.UTF_8);
    }
}

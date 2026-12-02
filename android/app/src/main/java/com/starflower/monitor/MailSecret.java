package com.starflower.monitor;

import android.content.Context;
import android.security.keystore.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Base64;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Authorization code is encrypted with a non-exportable Android Keystore key. */
public final class MailSecret {
    private static final String ALIAS="starflower-mail-auth";
    private MailSecret(){}
    private static SecretKey key() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(store.containsAlias(ALIAS))return ((KeyStore.SecretKeyEntry)store.getEntry(ALIAS,null)).getSecretKey();
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());return generator.generateKey();
    }
    public static boolean exists(Context context){return new MailSettings(context).p.contains("auth_cipher");}
    public static void save(Context context,String secret) throws Exception {
        if(secret.isEmpty()||secret.equals("[授权码]"))throw new IllegalArgumentException("请输入QQ邮箱生成的真实SMTP授权码");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());
        byte[] encrypted=cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8));
        if(!new MailSettings(context).p.edit().putString("auth_cipher",Base64.getEncoder().encodeToString(encrypted)).putString("auth_iv",Base64.getEncoder().encodeToString(cipher.getIV())).commit())throw new IllegalStateException("授权码保存失败");
    }
    public static String load(Context context) throws Exception {
        MailSettings store=new MailSettings(context);if(!exists(context))throw new IllegalArgumentException("请先配置SMTP授权码");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.getDecoder().decode(store.p.getString("auth_iv",""))));
        return new String(cipher.doFinal(Base64.getDecoder().decode(store.p.getString("auth_cipher",""))),StandardCharsets.UTF_8);
    }
}

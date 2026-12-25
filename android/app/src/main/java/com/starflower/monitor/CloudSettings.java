package com.starflower.monitor;

import android.content.*;
import java.util.UUID;

/**
 * Simple, durable tablet upload settings.
 * Stores one easy-to-remember sync key in app-private SharedPreferences (no KeyStore loss on updates/lockscreen changes),
 * while remaining backward-compatible with legacy encrypted tokens if present.
 */
public final class CloudSettings {
    public final SharedPreferences p;
    private final Context context;

    public CloudSettings(Context c){
        context=c.getApplicationContext();
        p=context.getSharedPreferences("cloud_sync",Context.MODE_PRIVATE);
    }

    public boolean enabled(){return !DeviceRole.viewer(context)&&p.getBoolean("enabled",false);}
    public String url(){return p.getString("url","");}
    public String name(){return p.getString("name","奇迹农场平板");}
    public long revision(){return p.getLong("revision",0);}
    public String device(){return p.getString("device_id","");}

    public String syncKey(){
        String simple=p.getString("sync_key","");
        if(!simple.isEmpty())return simple;
        // Seamless fallback to legacy KeyStore token if it still decrypts
        if(p.contains("token_cipher")){
            try{return CloudSecret.load(context);}catch(Exception ignored){}
        }
        return "";
    }

    public boolean hasKey(){return !syncKey().isEmpty();}

    public String pairLink(){
        if(url().isEmpty()||!hasKey())return "";
        try{return SyncLink.encode(url(),syncKey());}
        catch(Exception e){return "";}
    }

    public void save(Context c,String url,String name,String key,boolean enabled)throws Exception{
        String address=url.trim().isEmpty()?"":CloudReading.serverUrl(url);
        String label=name.trim();
        if(label.isEmpty()||label.length()>60||label.matches("(?s).*[\\p{Cntrl}].*")){
            throw new IllegalArgumentException("平板名称需为 1～60 字，不能包含换行");
        }
        String previousCode=syncKey();
        String chosenKey=key.trim().isEmpty()?previousCode:SyncLink.validateKey(key);
        if(enabled&&(address.isEmpty()||chosenKey.isEmpty())){
            throw new IllegalArgumentException("启用前请填写服务器地址和同步口令（至少 4 位字母/数字）");
        }
        SharedPreferences.Editor edit=p.edit()
            .putString("url",address)
            .putString("name",label)
            .putBoolean("enabled",enabled)
            .putLong("revision",revision()+1);
        if(!chosenKey.isEmpty()){
            edit.putString("sync_key",chosenKey).remove("token_cipher").remove("token_iv");
        }
        HistoryConfig.assignScope(p,edit,url(),previousCode,address,chosenKey);
        if(device().isEmpty())edit.putString("device_id",UUID.randomUUID().toString());
        if(!edit.commit())throw new IllegalStateException("同步配置未能保存");
        CloudSync.configure(c);
        HistorySync.kick(c);
    }
}

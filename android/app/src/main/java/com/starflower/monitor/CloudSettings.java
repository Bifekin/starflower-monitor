package com.starflower.monitor;

import android.content.*;
import java.util.UUID;

public final class CloudSettings {
    public final SharedPreferences p;private final Context context;
    public CloudSettings(Context c){context=c.getApplicationContext();p=c.getSharedPreferences("cloud_sync",Context.MODE_PRIVATE);}
    public boolean enabled(){return !DeviceRole.viewer(context)&&p.getBoolean("enabled",false);}
    public String url(){return p.getString("url","");}
    public String name(){return p.getString("name","农场平板");}
    public long revision(){return p.getLong("revision",0);}
    public String device(){return p.getString("device_id","");}
    public void save(Context c,String url,String name,String token,boolean enabled)throws Exception{
        String address=url.trim().isEmpty()?"":CloudReading.serverUrl(url);String label=name.trim();if(label.isEmpty()||label.length()>60||label.matches("(?s).*[\\p{Cntrl}].*"))throw new IllegalArgumentException("平板名称需为1～60字，不能包含换行");
        if(enabled&&(address.isEmpty()||token.isEmpty()&&!p.contains("token_cipher")))throw new IllegalArgumentException("启用前请填写服务器地址和上传码");
        SharedPreferences.Editor edit=p.edit().putString("url",address).putString("name",label).putBoolean("enabled",enabled).putLong("revision",revision()+1);
        String previousCode="";try{previousCode=CloudSecret.load(c);}catch(Exception absent){}
        HistoryConfig.assignScope(p,edit,url(),previousCode,address,token.isEmpty()?previousCode:token);
        if(device().isEmpty())edit.putString("device_id",UUID.randomUUID().toString());if(!token.isEmpty())CloudSecret.encrypt(edit,token);
        if(!edit.commit())throw new IllegalStateException("同步配置未能保存");CloudSync.configure(c);HistorySync.kick(c);
    }
}

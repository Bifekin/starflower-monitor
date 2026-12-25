package com.starflower.monitor;

import android.content.*;
import java.util.UUID;

final class HistoryConfig {
    final Context context;final boolean viewer;final String scope,url;final long revision;
    HistoryConfig(Context c){context=c.getApplicationContext();viewer=DeviceRole.viewer(c);SharedPreferences p=prefs(c,viewer);url=viewer?new ViewerSettings(c).url():new CloudSettings(c).url();revision=p.getLong("revision",0);scope=scope(p,url);}
    static SharedPreferences prefs(Context c,boolean v){return c.getSharedPreferences(v?"cloud_viewer":"cloud_sync",Context.MODE_PRIVATE);}
    static synchronized String scope(SharedPreferences p,String url){String s=p.getString("history_scope","");if(s.isEmpty()&&!url.isEmpty()){s=UUID.randomUUID().toString();if(!p.edit().putString("history_scope",s).commit())throw new IllegalStateException("统计连接未保存");}return s.isEmpty()?"unbound":s;}
    private static String fingerprint(String url,String code)throws Exception{byte[] bytes=java.security.MessageDigest.getInstance("SHA-256").digest((url+"\n"+code).getBytes(java.nio.charset.StandardCharsets.UTF_8));StringBuilder s=new StringBuilder("history_account_");for(byte b:bytes)s.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return s.toString();}
    static void assignScope(SharedPreferences p,SharedPreferences.Editor edit,String oldUrl,String oldCode,String url,String code)throws Exception{
        String previous=p.getString("history_scope","");if(!previous.isEmpty()&&!oldUrl.isEmpty()&&!oldCode.isEmpty())edit.putString(fingerprint(oldUrl,oldCode),previous);
        if(url.isEmpty()||code.isEmpty()){if(!url.equals(oldUrl))edit.putString("history_scope",UUID.randomUUID().toString());return;}
        String key=fingerprint(url,code),scope=p.getString(key,"");
        if(scope.isEmpty())scope=url.equals(oldUrl)&&code.equals(oldCode)&&!previous.isEmpty()?previous:UUID.randomUUID().toString();
        edit.putString("history_scope",scope).putString(key,scope);
    }
    boolean current(){HistoryConfig n=new HistoryConfig(context);return viewer==n.viewer&&scope.equals(n.scope)&&revision==n.revision;}
    boolean ready(){return !url.isEmpty()&&(viewer?new ViewerSettings(context).ready():new CloudSettings(context).hasKey());}
    boolean captureEnabled(){return !viewer&&new CloudSettings(context).enabled();}
    String code()throws Exception{
        if(viewer)return new ViewerSettings(context).code();
        String k=new CloudSettings(context).syncKey();
        if(k.isEmpty())throw new IllegalArgumentException("请先填写同步口令");
        return k;
    }
    static synchronized String device(Context c){SharedPreferences p=prefs(c,false);String id=p.getString("device_id","");if(id.isEmpty()){id=UUID.randomUUID().toString();if(!p.edit().putString("device_id",id).commit())throw new IllegalStateException("采摘设备编号未保存");}return id;}
}

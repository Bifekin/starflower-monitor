package com.starflower.monitor;

import android.content.*;

/**
 * Simple, durable phone viewer connection settings.
 * Stores server address + single sync key in app-private SharedPreferences (no KeyStore key loss!),
 * with backward fallback to legacy encrypted read tokens.
 */
final class ViewerSettings {
    final SharedPreferences p;
    private final Context context;

    ViewerSettings(Context c){
        context=c.getApplicationContext();
        p=context.getSharedPreferences("cloud_viewer",Context.MODE_PRIVATE);
    }

    String url(){return p.getString("url",new CloudSettings(context).url());}
    boolean ready(){return !url().isEmpty()&&!safeCode().isEmpty();}
    long revision(){return p.getLong("revision",0);}

    String safeCode(){
        String simple=p.getString("sync_key","");
        if(!simple.isEmpty())return simple;
        String shared=new CloudSettings(context).syncKey();
        if(!shared.isEmpty()&&p.getString("url","").isEmpty())return shared;
        return "";
    }

    void save(String address,String code)throws Exception{
        address=CloudReading.serverUrl(address);
        String trimmed=code==null?"":code.trim();
        String previousCode=safeCode();
        String chosen=trimmed.isEmpty()?previousCode:SyncLink.validateKey(trimmed);
        if(chosen.isEmpty()||(!address.equals(url())&&trimmed.isEmpty()&&previousCode.isEmpty())){
            throw new IllegalArgumentException("请填写服务器同步口令（至少 4 位字母/数字）");
        }
        SharedPreferences.Editor edit=p.edit()
            .putString("url",address)
            .putString("sync_key",chosen)
            .remove("read_cipher").remove("read_iv")
            .putLong("revision",revision()+1);
        HistoryConfig.assignScope(p,edit,url(),previousCode,address,chosen);
        if(!address.equals(url())||!trimmed.isEmpty())edit.remove("alerts_cursor");
        if(!edit.commit())throw new IllegalStateException("连接设置未能保存");
        HistorySync.kick(context);
    }

    String code()throws Exception{
        String c=safeCode();
        if(c.isEmpty())throw new IllegalArgumentException("请先填写服务器地址和同步口令");
        return c;
    }

    void clear(){
        long next=revision()+1;
        p.edit().clear().putLong("revision",next).apply();
    }
}

package com.starflower.monitor;

import android.content.*;
import org.json.*;
import java.nio.charset.StandardCharsets;

/** Durable bounded queue. Configuration revisions prevent sending to a changed account. */
final class CloudAlertOutbox {
    private static JSONArray load(Context c){try{return new JSONArray(c.getSharedPreferences("cloud_alert_outbox",0).getString("queue","[]"));}catch(JSONException e){return new JSONArray();}}
    private static void save(Context c,JSONArray queue){if(!c.getSharedPreferences("cloud_alert_outbox",0).edit().putString("queue",queue.toString()).commit())throw new IllegalStateException("提醒队列未能保存");}
    static synchronized void add(Context c,CloudSettings cfg,long revision,JSONObject event)throws JSONException {
        if(!cfg.enabled()||cfg.revision()!=revision)return;
        JSONArray queue=load(c),next=new JSONArray();long now=System.currentTimeMillis();
        for(int i=0;i<queue.length();i++){JSONObject item=queue.getJSONObject(i);if(item.getLong("revision")==revision&&now-item.getJSONObject("event").getLong("observedAt")<FruitAlert.TTL)next.put(item);}
        if(next.length()>=128)next.remove(0);
        next.put(new JSONObject().put("revision",revision).put("event",event));save(c,next);
    }
    static synchronized JSONObject first(Context c,long revision)throws JSONException {
        JSONArray queue=load(c),next=new JSONArray();long now=System.currentTimeMillis();
        for(int i=0;i<queue.length();i++){JSONObject item=queue.getJSONObject(i);if(item.getLong("revision")==revision&&now-item.getJSONObject("event").getLong("observedAt")<FruitAlert.TTL)next.put(item);}
        save(c,next);return next.length()==0?null:next.getJSONObject(0).getJSONObject("event");
    }
    static synchronized void remove(Context c,String id)throws JSONException {
        JSONArray queue=load(c),next=new JSONArray();for(int i=0;i<queue.length();i++){JSONObject item=queue.getJSONObject(i);if(!id.equals(item.getJSONObject("event").getString("eventId")))next.put(item);}save(c,next);
    }
    static void send(Context c,String address,String secret,long revision)throws Exception {
        for(int n=0;n<8;n++){
            if(!new CloudSettings(c).enabled()||new CloudSettings(c).revision()!=revision)return;
            JSONObject event=first(c,revision);if(event==null)return;
            CloudSync.request(address+"/api/alerts",secret,event.toString().getBytes(StandardCharsets.UTF_8));
            remove(c,event.getString("eventId"));
        }
    }
}

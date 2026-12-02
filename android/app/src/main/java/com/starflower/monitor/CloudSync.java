package com.starflower.monitor;

import android.content.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** Coalesced latest snapshots and heartbeat on one independent, bounded network worker. */
public final class CloudSync {
    private static CloudSync instance;
    private final Context context;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private final ConcurrentHashMap<String,Sample> pending=new ConcurrentHashMap<>();
    private final AtomicReference<String> status=new AtomicReference<>("等待状态");
    private ScheduledFuture<?> future;private long due=Long.MAX_VALUE,notBefore;private int failures;
    private static final class Sample {final String plant,slot,text;final long at;Sample(String p,String s,String t,long observedAt){plant=p;slot=s;text=t;at=observedAt;}}
    private CloudSync(Context c){context=c.getApplicationContext();}
    private static synchronized CloudSync get(Context c){if(instance==null)instance=new CloudSync(c);return instance;}
    public static void configure(Context c){CloudSync sync=get(c);synchronized(sync){sync.notBefore=0;sync.failures=0;if(sync.future!=null)sync.future.cancel(false);sync.future=null;sync.due=Long.MAX_VALUE;}sync.schedule(0);}
    public static void sample(Context c,PlantProfile plant,int index,String text){
        sample(c,plant,index,text,System.currentTimeMillis());
    }
    public static void sample(Context c,PlantProfile plant,int index,String text,long observedAt){
        if(!new CloudSettings(c).enabled())return;CloudSync sync=get(c);String slot=HarvestPolicy.slot(index),key=plant.id+"_"+slot;
        if(sync.pending.containsKey(key)||sync.pending.size()<128)sync.pending.put(key,new Sample(plant.id,slot,text,observedAt));sync.schedule(2500);
    }
    public static void status(Context c,String value){
        if(!new CloudSettings(c).enabled())return;CloudSync sync=get(c);String display=UiLog.state(value);String old=sync.status.getAndSet(display);if(!display.equals(old)&&UiLog.info(value)!=null)sync.schedule(2500);
    }
    public static void connected(Context c){if(new CloudSettings(c).enabled())get(c).schedule(0);}
    public static void largeFruit(Context c,PlantProfile plant,String slot,double kg,double percent,double estimate,double threshold){
        CloudSettings cfg=new CloudSettings(c);if(!cfg.enabled()||percent>=100)return;long revision=cfg.revision();
        try{CloudAlertOutbox.add(c,cfg,revision,FruitAlert.create(cfg.device(),cfg.name(),plant.id,plant.name,slot,kg,percent,estimate,threshold,System.currentTimeMillis()));get(c).schedule(0);}
        catch(Exception failed){cfg.p.edit().putString("alert_error","大果远程提醒未能加入队列").apply();}
    }
    public static void maturityNode(Context c,PlantProfile plant,String slot,double kg,double percent,double estimate,long observedAt){
        CloudSettings cfg=new CloudSettings(c);if(!cfg.enabled()||!FruitAlert.node(percent))return;long revision=cfg.revision();
        try{CloudAlertOutbox.add(c,cfg,revision,FruitAlert.node(cfg.device(),cfg.name(),plant.id,plant.name,slot,kg,percent,estimate,observedAt));get(c).schedule(0);}
        catch(Exception failed){cfg.p.edit().putString("alert_error","节点远程提醒未能加入队列").apply();}
    }
    private synchronized void schedule(long delay){
        if(!new CloudSettings(context).enabled()){pending.clear();return;}long target=Math.max(SystemClock.elapsedRealtime()+delay,notBefore);
        if(future!=null&&!future.isDone()&&due<=target)return;if(future!=null)future.cancel(false);due=target;future=worker.schedule(this::upload,Math.max(0,target-SystemClock.elapsedRealtime()),TimeUnit.MILLISECONDS);
    }
    private JSONObject reading(CloudReading r,String slot,boolean selected,long at)throws JSONException{
        return reading(r,slot,selected,at,false);
    }
    private JSONObject reading(CloudReading r,String slot,boolean selected,long at,boolean nodes)throws JSONException{
        boolean measured=selected||nodes;
        return new JSONObject().put("slot",slot).put("selected",selected).put("state",measured?r.state:"kept").put("maturity",measured&&r.maturity!=null?r.maturity:JSONObject.NULL).put("weight",measured&&r.weight!=null?r.weight:JSONObject.NULL).put("estimate",measured&&r.estimate!=null?r.estimate:JSONObject.NULL).put("observedAt",measured?at:0);
    }
    private JSONObject snapshot(CloudSettings cfg)throws Exception{
        SharedPreferences cache=context.getSharedPreferences("cloud_readings",Context.MODE_PRIVATE);SharedPreferences.Editor save=cache.edit();List<PlantProfile> plants=PlantCatalog.get(context).list();Set<String> known=new HashSet<>();for(PlantProfile p:plants)known.add(p.id);
        for(Map.Entry<String,Sample> entry:pending.entrySet()){Sample s=entry.getValue();if(known.contains(s.plant)){JSONObject item=reading(CloudReading.parse(s.text),s.slot,!s.text.startsWith("未勾选"),s.at);item.put("source",s.text);save.putString(entry.getKey(),item.toString());}pending.remove(entry.getKey(),s);}save.apply();
        MonitorService service=MonitorService.instance;boolean connected=service!=null&&service.isConnected();JSONObject root=new JSONObject().put("schema",1).put("deviceId",cfg.device()).put("deviceName",cfg.name()).put("sentAt",System.currentTimeMillis()).put("monitoring",connected&&service.isMonitoring()).put("status",connected?status.get():"无障碍服务未连接");JSONArray list=new JSONArray();Set<String> keys=new HashSet<>();
        for(PlantProfile p:plants){SettingsStore local=new SettingsStore(context,p);JSONObject plant=new JSONObject().put("id",p.id).put("name",p.name).put("capacity",p.capacity).put("mode",local.nodes()?"node":"weight").put("enabled",local.enabled());JSONArray fruits=new JSONArray();Set<String> selected=local.selected();
            for(String slot:p.slots()){String key=p.id+"_"+slot;keys.add(key);String source=local.p.getString("live_"+slot,"");JSONObject r=null;try{r=new JSONObject(cache.getString(key,"{}"));if(!source.equals(r.optString("source"))||!r.has("state"))r=null;}catch(JSONException ignored){}
                if(r==null){CloudReading unknown=CloudReading.parse(source.contains("果位已更新")?source:"");r=reading(unknown,slot,selected.contains(slot),0,local.nodes());}else{r.remove("source");r.put("selected",selected.contains(slot));if(!selected.contains(slot)&&!local.nodes()){r.put("state","kept").put("weight",JSONObject.NULL).put("estimate",JSONObject.NULL).put("maturity",JSONObject.NULL).put("observedAt",0);}}
                fruits.put(r);
            }plant.put("fruits",fruits);list.put(plant);
        }
        SharedPreferences.Editor cleanup=cache.edit();for(String key:cache.getAll().keySet())if(!keys.contains(key))cleanup.remove(key);cleanup.apply();root.put("plants",list);return root;
    }
    private void upload(){
        synchronized(this){future=null;due=Long.MAX_VALUE;if(SystemClock.elapsedRealtime()<notBefore){schedule(notBefore-SystemClock.elapsedRealtime());return;}}
        CloudSettings cfg=new CloudSettings(context);if(!cfg.enabled())return;long revision=cfg.revision();String address=cfg.url();
        String secret;
        try{secret=CloudSecret.load(context);}catch(Exception failed){cfg.p.edit().putString("last_error","上传码无法读取，请重新保存").apply();return;}
        // Alert failures must neither block snapshots nor re-run the local/mail alert.
        boolean alertFailed=false;
        try{CloudAlertOutbox.send(context,address,secret,revision);cfg.p.edit().putString("alert_error","").apply();}
        catch(Exception failed){alertFailed=true;cfg.p.edit().putString("alert_error","远程提醒暂未送达，将重试；请确认服务器已升级").apply();}
        try{
            byte[] payload=snapshot(cfg).toString().getBytes(StandardCharsets.UTF_8);if(payload.length>128*1024)throw new IOException("数据量超过限制");
            if(!new CloudSettings(context).enabled()||new CloudSettings(context).revision()!=revision)return;
            request(address+"/api/snapshot",secret,payload);if(new CloudSettings(context).revision()!=revision)return;
            failures=0;synchronized(this){notBefore=0;}cfg.p.edit().putLong("last_success",System.currentTimeMillis()).putString("last_error","").apply();
        }catch(Exception failed){
            if(new CloudSettings(context).revision()!=revision)return;failures=Math.min(6,failures+1);long delay=Math.min(300000,15000L*(1L<<(failures-1)));synchronized(this){notBefore=SystemClock.elapsedRealtime()+delay;}cfg.p.edit().putString("last_error",failed instanceof javax.net.ssl.SSLException?"HTTPS 证书或连接未确认":failed instanceof IllegalArgumentException?"请检查同步配置":"上传暂未完成，将自动重试").apply();schedule(delay);return;
        }
        MonitorService service=MonitorService.instance;
        try{if(alertFailed||CloudAlertOutbox.first(context,revision)!=null){schedule(15000);return;}}catch(JSONException ignored){}
        if(!pending.isEmpty())schedule(2500);else if(service!=null&&service.isConnected())schedule(60000);
    }
    static void request(String address,String secret,byte[] data)throws Exception{
        HttpsURLConnection connection=(HttpsURLConnection)new URL(address).openConnection();try{connection.setConnectTimeout(5000);connection.setReadTimeout(5000);connection.setInstanceFollowRedirects(false);connection.setRequestMethod("POST");connection.setRequestProperty("Authorization","Bearer "+secret);connection.setRequestProperty("Content-Type","application/json");connection.setDoOutput(true);connection.setFixedLengthStreamingMode(data.length);try(OutputStream out=connection.getOutputStream()){out.write(data);}int status=connection.getResponseCode();if(status!=200)throw new IOException("同步服务返回 "+status);try(InputStream in=connection.getInputStream();ByteArrayOutputStream reply=new ByteArrayOutputStream()){byte[] buffer=new byte[1024];for(int n;(n=in.read(buffer))!=-1;){if(reply.size()+n>8192)throw new IOException("响应过大");reply.write(buffer,0,n);}if(!new JSONObject(new String(reply.toByteArray(),StandardCharsets.UTF_8)).optBoolean("ok",false))throw new IOException("同步响应未确认");}}finally{connection.disconnect();}
    }
    public static void test(Context c,String address,String entered,java.util.function.Consumer<String> done){
        Context app=c.getApplicationContext();new Thread(()->{String result;try{request(CloudReading.serverUrl(address)+"/api/ping",entered.isEmpty()?CloudSecret.load(app):entered,"{}".getBytes(StandardCharsets.UTF_8));result="服务器连接成功";}catch(Exception failed){result="连接未成功，请检查 HTTPS 地址、证书和上传码";}String value=result;new Handler(Looper.getMainLooper()).post(()->done.accept(value));},"cloud-connection-test").start();
    }
    public static String summary(Context c){CloudSettings cfg=new CloudSettings(c);if(!cfg.enabled())return "同步未开启";long at=cfg.p.getLong("last_success",0);return (at>0?"最近上传："+LogTime.at(at):"等待首次上传")+(cfg.p.getString("last_error","").isEmpty()?"":"\n"+cfg.p.getString("last_error",""))+(cfg.p.getString("alert_error","").isEmpty()?"":"\n"+cfg.p.getString("alert_error",""));}
}

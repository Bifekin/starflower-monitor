package com.starflower.monitor;

import android.content.*;
import android.os.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** One worker, persistent writes, explicitly requested downloads only. */
final class HistorySync {
    private static HistorySync instance;
    private final Context context;private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private ScheduledFuture<?> scheduled;private boolean downloading;private int failures;
    private HistorySync(Context c){context=c.getApplicationContext();}
    private static synchronized HistorySync get(Context c){if(instance==null)instance=new HistorySync(c);return instance;}
    static void kick(Context c){get(c).schedule(300);}
    private synchronized void schedule(long delay){if(scheduled!=null&&!scheduled.isDone()){if(delay>300)return;scheduled.cancel(false);}scheduled=worker.schedule(this::upload,delay,TimeUnit.MILLISECONDS);}
    static String status(Context c,String scope){return c.getSharedPreferences("history_status",0).getString(scope,"尚未同步服务器");}
    static boolean notesSupported(Context c,String scope){return c.getSharedPreferences("history_status",0).getBoolean(scope+"_notes",false);}
    private void status(String scope,String s){context.getSharedPreferences("history_status",0).edit().putString(scope,s).apply();}
    private void upload(){
        synchronized(this){scheduled=null;}HistoryConfig cfg=new HistoryConfig(context);HistoryDb db=HistoryDb.get(context);
        if(!cfg.ready())return;String scope=cfg.scope;
        try{
            if(!cfg.viewer)db.bind(scope);int count=0;
            while(cfg.current()&&count++<50){
                JSONObject op=db.queued(scope,"mutation");
                if(op!=null){
                    if(op.optJSONObject("values")!=null&&op.getJSONObject("values").has("note")&&!notesSupported(context,scope))throw new IOException("服务器备注支持尚未确认，请先主动同步服务器数据");
                    status(scope,"正在同步修改到服务器…");
                    try{JSONObject reply=HistoryTransport.request(cfg,"/api/harvests/mutate",op);if(!reply.getBoolean("ok"))throw new IOException("服务器未确认保存");if(op.optJSONObject("values")!=null&&op.getJSONObject("values").has("note")&&(!reply.getJSONObject("record").has("note")||!op.getJSONObject("values").getString("note").equals(reply.getJSONObject("record").getString("note"))))throw new IOException("服务器未确认备注保存，请同步后检查");db.ackMutation(scope,op,reply);status(scope,"已同步到服务器 · "+LogTime.at(System.currentTimeMillis()));}
                    catch(HistoryTransport.Conflict changed){db.conflict(scope,op.getString("recordId"));status(scope,changed.getMessage());}
                    continue;
                }
                JSONObject capture=cfg.captureEnabled()?db.queued(scope,"capture"):null;if(capture==null)break;
                status(scope,"正在上传采摘记录…");JSONObject reply=HistoryTransport.request(cfg,"/api/harvests/upload",new JSONObject().put("schema",1).put("records",new JSONArray().put(capture)));
                if(!reply.getBoolean("ok"))throw new IOException("服务器未确认采摘记录");JSONArray ack=reply.getJSONArray("records");if(ack.length()!=1||!ack.getJSONObject(0).getJSONObject("record").getString("recordId").equals(capture.getString("recordId"))||ack.getJSONObject(0).getLong("ackVersion")!=capture.getLong("tabletVersion"))throw new IOException("采摘回执未确认");
                db.ackCapture(scope,ack.getJSONObject(0));status(scope,"已同步到服务器 · "+LogTime.at(System.currentTimeMillis()));
            }
            failures=0;if(db.pending(scope,true)>0)status(scope,"存在修改冲突：请主动同步，查看服务器记录后重新确认");
            if(db.queued(scope,"mutation")!=null||(cfg.captureEnabled()&&db.queued(scope,"capture")!=null))schedule(500);
        }catch(Exception failed){if(cfg.current()){status(scope,"未同步到服务器，已保存在本机，将自动重试 · "+error(failed));failures=Math.min(5,failures+1);schedule(Math.min(300000,15000L*(1L<<(failures-1))));}}
    }
    static String error(Exception e){if(e instanceof javax.net.ssl.SSLException)return "请检查服务器 HTTPS 证书";if(e instanceof JSONException)return "服务器数据未确认";String m=e.getMessage();if(m!=null&&(m.startsWith("服务器")||m.startsWith("连接码")||m.startsWith("记录")||m.startsWith("统计连接")))return m;return "暂时无法连接服务器";}
    static boolean download(Context c,Runnable callback){return get(c).download(callback);}
    private synchronized boolean download(Runnable callback){
        if(downloading)return false;downloading=true;final HistoryConfig cfg=new HistoryConfig(context);
        worker.execute(()->{
            HistoryDb db=HistoryDb.get(context);String scope=cfg.scope;String batch=UUID.randomUUID().toString();
            try{
                if(!cfg.ready())throw new IOException("连接码未确认，请先完成连接设置");if(!cfg.current())throw new IOException("统计连接已切换");if(!cfg.viewer)db.bind(scope);db.clearStage();String[] meta=db.meta(scope);String cursor=meta[1],epoch="";Long watermark=null;boolean reset=false,noteSupport=false;int pages=0;
                while(true){
                    status(scope,"正在主动同步服务器数据…第 "+(++pages)+" 页");String path="/api/harvests/changes"+(cursor.isEmpty()?"?":"?after="+HistoryProtocol.cursor(cursor)+"&")+(watermark==null?"":"until="+watermark);
                    JSONObject r=HistoryTransport.request(cfg,path,null);if(r.getInt("schema")!=1)throw new JSONException("同步格式未确认");String next=HistoryProtocol.cursor(r.getString("cursor"));String e=r.getString("epoch");long w=r.getLong("watermark");
                    if(!e.matches("[a-f0-9]{32}")||!next.startsWith(e+":"))throw new JSONException("数据库版本未确认");
                    if(watermark!=null&&(watermark!=w||!epoch.equals(e)||r.getBoolean("reset")))throw new IOException("服务器数据库在同步中变化，请重新同步");
                    if(watermark==null){reset=r.getBoolean("reset")||(!meta[0].isEmpty()&&!meta[0].equals(e));epoch=e;watermark=w;noteSupport=r.optBoolean("noteSupported",false);}
                    db.stage(batch,r.getJSONArray("changes"));boolean more=r.getBoolean("hasMore");if(more&&next.equals(cursor))throw new JSONException("同步进度未推进");cursor=next;if(!more)break;
                }
                if(!cfg.current())throw new IOException("统计连接已切换");db.finish(scope,batch,epoch,cursor,reset);context.getSharedPreferences("history_status",0).edit().putBoolean(scope+"_notes",noteSupport).apply();status(scope,"服务器数据已同步到本机 · "+LogTime.at(System.currentTimeMillis()));
            }catch(Exception e){if(cfg.current())status(scope,"下载未完成，保留原数据 · "+error(e));}
            finally{try{db.clearStage();}catch(Exception ignored){}synchronized(this){downloading=false;}new Handler(Looper.getMainLooper()).post(callback);schedule(300);}
        });
        return true;
    }
}

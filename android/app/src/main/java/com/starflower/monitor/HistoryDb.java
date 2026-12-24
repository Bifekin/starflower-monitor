package com.starflower.monitor;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import org.json.*;
import java.util.*;

/** Durable cache and outbox. Network acknowledgement is the only path that clears a queued write. */
final class HistoryDb extends SQLiteOpenHelper {
    private static HistoryDb instance;
    static synchronized HistoryDb get(Context c){if(instance==null)instance=new HistoryDb(c.getApplicationContext());return instance;}
    private HistoryDb(Context c){super(c,"fruit-history.db",null,1);setWriteAheadLoggingEnabled(true);}
    @Override public void onCreate(SQLiteDatabase d){
        d.execSQL("CREATE TABLE cache(scope TEXT, id TEXT, json TEXT NOT NULL, plant TEXT, weight REAL, at INTEGER, outcome TEXT, deleted INTEGER, revision INTEGER, PRIMARY KEY(scope,id))");
        d.execSQL("CREATE INDEX cache_query ON cache(scope,deleted,outcome,plant,at)");
        d.execSQL("CREATE TABLE queue(scope TEXT, id TEXT, kind TEXT, payload TEXT NOT NULL, version INTEGER, conflict INTEGER DEFAULT 0, PRIMARY KEY(scope,id,kind))");
        d.execSQL("CREATE TABLE bindings(scope TEXT, plant TEXT, slot INTEGER, id TEXT, weight REAL NOT NULL, PRIMARY KEY(scope,plant,slot))");
        d.execSQL("CREATE TABLE meta(scope TEXT PRIMARY KEY, epoch TEXT, cursor TEXT, synced INTEGER DEFAULT 0)");
        d.execSQL("CREATE TABLE staging(batch TEXT, id TEXT, json TEXT NOT NULL, PRIMARY KEY(batch,id))");
    }
    @Override public void onUpgrade(SQLiteDatabase d,int a,int b){throw new IllegalStateException("未知统计数据库版本，保留原数据");}
    private static JSONObject json(String s)throws JSONException{return new JSONObject(s);}
    private JSONObject row(SQLiteDatabase d,String scope,String id)throws JSONException{try(Cursor c=d.rawQuery("SELECT json FROM cache WHERE scope=? AND id=?",new String[]{scope,id})){return c.moveToFirst()?json(c.getString(0)):null;}}
    synchronized JSONObject row(String scope,String id)throws JSONException{return row(getReadableDatabase(),scope,id);}
    synchronized void forget(Context c,String plant,int slot){String scope=HistoryConfig.scope(HistoryConfig.prefs(c,false),new CloudSettings(c).url());getWritableDatabase().delete("bindings","scope=? AND plant=? AND slot=?",new String[]{scope,plant,""+slot});}
    private void put(SQLiteDatabase d,String scope,JSONObject r)throws JSONException{
        HistoryProtocol.record(r);ContentValues v=new ContentValues();v.put("scope",scope);v.put("id",r.getString("recordId"));v.put("json",r.toString());v.put("plant",r.getString("plantName"));v.put("weight",r.getDouble("weight"));v.put("at",r.getLong("recordedAt"));v.put("outcome",r.getString("outcome"));v.put("deleted",r.getBoolean("deleted")?1:0);v.put("revision",r.getLong("revision"));replace(d,"cache",v);
    }
    private void replace(SQLiteDatabase d,String table,ContentValues v){if(d.insertWithOnConflict(table,null,v,SQLiteDatabase.CONFLICT_REPLACE)<0)throw new IllegalStateException("统计数据未能写入，可能存储空间不足");}
    private void enqueue(SQLiteDatabase d,String scope,String id,String kind,JSONObject payload,long version){ContentValues v=new ContentValues();v.put("scope",scope);v.put("id",id);v.put("kind",kind);v.put("payload",payload.toString());v.put("version",version);v.put("conflict",0);replace(d,"queue",v);}
    /** First configuration may bind previously offline captures; changing an existing server never migrates its queue. */
    synchronized void bind(String scope){if("unbound".equals(scope))return;SQLiteDatabase d=getWritableDatabase();d.beginTransaction();try{for(String table:new String[]{"cache","queue","bindings"})d.execSQL("UPDATE "+table+" SET scope=? WHERE scope='unbound'",new Object[]{scope});d.setTransactionSuccessful();}finally{d.endTransaction();}}
    synchronized String before(Context c,PlantProfile plant,int slot,double kg)throws Exception{
        String scope=HistoryConfig.scope(HistoryConfig.prefs(c,false),new CloudSettings(c).url());SQLiteDatabase d=getWritableDatabase();d.beginTransaction();String id;
        try{
            JSONObject old=null;double previousWeight=0;try(Cursor cur=d.rawQuery("SELECT id,weight FROM bindings WHERE scope=? AND plant=? AND slot=?",new String[]{scope,plant.id,""+slot})){if(cur.moveToFirst()){old=row(d,scope,cur.getString(0));previousWeight=cur.getDouble(1);}}
            if(old!=null&&kg+0.02<previousWeight)old=null;
            long at=System.currentTimeMillis();id=old==null?UUID.randomUUID().toString():old.getString("recordId");
            JSONObject r=old==null?new JSONObject().put("recordId",id).put("deviceId",HistoryConfig.device(c)).put("deviceName",new CloudSettings(c).name()).put("plantId",plant.id).put("plantName",plant.name).put("slot",HarvestPolicy.slot(slot)).put("firstRecordedAt",at).put("source","tablet").put("revision",0).put("deleted",false).put("manualOverride",false).put("attempts",0).put("tabletVersion",0):old;
            r.put("weight",kg).put("recordedAt",at).put("outcome","pending").put("attempts",r.getLong("attempts")+1).put("tabletVersion",r.getLong("tabletVersion")+1).put("updatedAt",at);put(d,scope,r);enqueue(d,scope,id,"capture",r,r.getLong("tabletVersion"));
            ContentValues v=new ContentValues();v.put("scope",scope);v.put("plant",plant.id);v.put("slot",slot);v.put("id",id);v.put("weight",kg);replace(d,"bindings",v);d.setTransactionSuccessful();
        }finally{d.endTransaction();}
        HistorySync.kick(c);return scope+"/"+id;
    }
    synchronized void outcome(Context c,String receipt,String result,int slot,int capacity)throws Exception{
        if(receipt==null)return;int split=receipt.indexOf('/');String scope=receipt.substring(0,split),id=receipt.substring(split+1);SQLiteDatabase d=getWritableDatabase();d.beginTransaction();
        try{JSONObject r=row(d,scope,id);if(r==null)return;r.put("outcome",result).put("tabletVersion",r.getLong("tabletVersion")+1).put("updatedAt",System.currentTimeMillis());put(d,scope,r);enqueue(d,scope,id,"capture",r,r.getLong("tabletVersion"));
            if("confirmed".equals(result)){
                d.delete("bindings","scope=? AND plant=? AND slot=?",new String[]{scope,r.getString("plantId"),""+slot});
                for(int i=slot+1;i<capacity;i++)d.execSQL("UPDATE bindings SET slot=? WHERE scope=? AND plant=? AND slot=?",new Object[]{i-1,scope,r.getString("plantId"),i});
            }else if("uncertain".equals(result))d.delete("bindings","scope=? AND plant=?",new String[]{scope,r.getString("plantId")});
            d.setTransactionSuccessful();
        }finally{d.endTransaction();}HistorySync.kick(c);
    }
    synchronized JSONObject queued(String scope,String kind)throws JSONException{try(Cursor c=getReadableDatabase().rawQuery("SELECT payload FROM queue WHERE scope=? AND kind=? AND conflict=0 ORDER BY rowid LIMIT 1",new String[]{scope,kind})){return c.moveToFirst()?json(c.getString(0)):null;}}
    private boolean has(SQLiteDatabase d,String s,String id,String kind){try(Cursor c=d.rawQuery("SELECT 1 FROM queue WHERE scope=? AND id=? AND kind=?",new String[]{s,id,kind})){return c.moveToFirst();}}
    synchronized int pending(String s,boolean conflicts){try(Cursor c=getReadableDatabase().rawQuery("SELECT COUNT(*) FROM queue WHERE scope=?"+(conflicts?" AND conflict=1":""),new String[]{s})){c.moveToFirst();return c.getInt(0);}}
    synchronized boolean busy(String s,String id){SQLiteDatabase d=getReadableDatabase();return has(d,s,id,"capture")||has(d,s,id,"mutation");}
    synchronized Set<String> busyIds(String s){Set<String> out=new HashSet<>();try(Cursor c=getReadableDatabase().rawQuery("SELECT DISTINCT id FROM queue WHERE scope=? AND kind IN ('capture','mutation')",new String[]{s})){while(c.moveToNext())out.add(c.getString(0));}return out;}
    synchronized void ackCapture(String s,JSONObject ack)throws Exception{
        SQLiteDatabase d=getWritableDatabase();JSONObject r=HistoryProtocol.record(ack.getJSONObject("record"));String id=r.getString("recordId");d.beginTransaction();try{d.delete("queue","scope=? AND id=? AND kind='capture' AND version<=?",new String[]{s,id,""+ack.getLong("ackVersion")});if(!has(d,s,id,"capture")&&!has(d,s,id,"mutation"))put(d,s,r);d.setTransactionSuccessful();}finally{d.endTransaction();}
    }
    synchronized void ackMutation(String s,JSONObject op,JSONObject answer)throws Exception{
        JSONObject r=HistoryProtocol.record(answer.getJSONObject("record"));if(!r.getString("recordId").equals(op.getString("recordId")))throw new JSONException("服务器回执未确认");SQLiteDatabase d=getWritableDatabase();d.beginTransaction();try{d.delete("queue","scope=? AND id=? AND kind='mutation' AND payload=?",new String[]{s,r.getString("recordId"),op.toString()});put(d,s,r);d.setTransactionSuccessful();}finally{d.endTransaction();}
    }
    synchronized void conflict(String s,String id){getWritableDatabase().execSQL("UPDATE queue SET conflict=1 WHERE scope=? AND id=? AND kind='mutation'",new Object[]{s,id});}
    synchronized String[] meta(String s){try(Cursor c=getReadableDatabase().rawQuery("SELECT epoch,cursor,synced FROM meta WHERE scope=?",new String[]{s})){return c.moveToFirst()?new String[]{c.getString(0),c.getString(1),c.getString(2)}:new String[]{"","","0"};}}
    synchronized void clearStage(){getWritableDatabase().delete("staging",null,null);}
    synchronized void stage(String batch,JSONArray changes)throws Exception{SQLiteDatabase d=getWritableDatabase();d.beginTransaction();try{for(int i=0;i<changes.length();i++){JSONObject r=HistoryProtocol.record(changes.getJSONObject(i));ContentValues v=new ContentValues();v.put("batch",batch);v.put("id",r.getString("recordId"));v.put("json",r.toString());d.insertWithOnConflict("staging",null,v,SQLiteDatabase.CONFLICT_REPLACE);}d.setTransactionSuccessful();}finally{d.endTransaction();}}
    synchronized void finish(String s,String batch,String epoch,String cursor,boolean reset)throws Exception{
        SQLiteDatabase d=getWritableDatabase();d.beginTransaction();try{
            if(reset){d.delete("cache","scope=? AND id NOT IN (SELECT id FROM queue WHERE scope=? AND kind='capture')",new String[]{s,s});d.delete("bindings","scope=?",new String[]{s});d.execSQL("UPDATE queue SET conflict=1 WHERE scope=? AND kind='mutation'",new Object[]{s});}
            try(Cursor c=d.rawQuery("SELECT json FROM staging WHERE batch=?",new String[]{batch})){while(c.moveToNext()){JSONObject r=json(c.getString(0));String id=r.getString("recordId");if(!has(d,s,id,"capture")){
                try(Cursor q=d.rawQuery("SELECT conflict FROM queue WHERE scope=? AND id=? AND kind='mutation'",new String[]{s,id})){if(q.moveToFirst()&&q.getInt(0)==0)continue;}
                JSONObject old=row(d,s,id);if(reset||old==null||r.getLong("revision")>=old.getLong("revision"))put(d,s,r);
            }}}
            ContentValues v=new ContentValues();v.put("scope",s);v.put("epoch",epoch);v.put("cursor",cursor);v.put("synced",System.currentTimeMillis());d.insertWithOnConflict("meta",null,v,SQLiteDatabase.CONFLICT_REPLACE);d.delete("staging","batch=?",new String[]{batch});d.setTransactionSuccessful();
        }finally{d.endTransaction();}
    }
    synchronized void edit(Context c,String s,String action,JSONObject original,JSONObject values)throws Exception{
        SQLiteDatabase d=getWritableDatabase();d.beginTransaction();try{
            String epoch=meta(s)[0];if(epoch.isEmpty())throw new IllegalStateException("请先主动同步服务器数据");String id=original==null?UUID.randomUUID().toString():original.getString("recordId");
            JSONObject r=original==null?new JSONObject().put("recordId",id).put("deviceId","manual-"+HistoryConfig.device(c)).put("deviceName","手工记录").put("plantId","manual").put("slot","-").put("source","manual").put("revision",0).put("deleted",false).put("manualOverride",true).put("tabletVersion",0).put("attempts",1):row(d,s,id);
            if(original!=null&&(r==null||r.getLong("revision")!=original.getLong("revision")||r.getBoolean("deleted")))throw new IllegalStateException("记录已变化，请刷新后重试");
            if(has(d,s,id,"capture"))throw new IllegalStateException("该采摘记录正在上传，请稍后修改");
            try(Cursor q=d.rawQuery("SELECT conflict FROM queue WHERE scope=? AND id=? AND kind='mutation'",new String[]{s,id})){if(q.moveToFirst()&&q.getInt(0)==0)throw new IllegalStateException("该记录正在同步，请等待完成");}
            if(values!=null&&values.has("note"))values.put("note",HistoryProtocol.note(values.getString("note")));
            JSONObject op=new JSONObject().put("schema",1).put("operationId",UUID.randomUUID().toString()).put("recordId",id).put("clientId",HistoryConfig.device(c)).put("epoch",epoch).put("type",action).put("expectedRevision",r.getLong("revision"));
            if("delete".equals(action))r.put("deleted",true);else{op.put("values",values);for(String k:new String[]{"plantName","weight","recordedAt","outcome"})r.put(k,values.get(k));if(values.has("note"))r.put("note",HistoryProtocol.note(values.getString("note")));if(original==null)r.put("firstRecordedAt",values.getLong("recordedAt"));}
            r.put("manualOverride",true).put("updatedAt",System.currentTimeMillis());put(d,s,r);enqueue(d,s,id,"mutation",op,0);d.setTransactionSuccessful();
        }finally{d.endTransaction();}HistorySync.kick(c);
    }
    synchronized List<JSONObject> conflicts(String s)throws JSONException{List<JSONObject> r=new ArrayList<>();try(Cursor c=getReadableDatabase().rawQuery("SELECT payload FROM queue WHERE scope=? AND conflict=1",new String[]{s})){while(c.moveToNext())r.add(json(c.getString(0)));}return r;}
    synchronized void discardConflicts(String s){SQLiteDatabase d=getWritableDatabase();d.beginTransaction();try{d.delete("cache","scope=? AND revision=0 AND id IN (SELECT id FROM queue WHERE scope=? AND kind='mutation' AND conflict=1)",new String[]{s,s});d.delete("queue","scope=? AND kind='mutation' AND conflict=1",new String[]{s});d.setTransactionSuccessful();}finally{d.endTransaction();}}
    static final class Filter {String plant="";long since=0;boolean confirmed=true;String where(){return "scope=? AND deleted=0 AND at>=?"+(confirmed?" AND outcome='confirmed'":"")+(plant.isEmpty()?"":" AND plant=?");}String[] args(String scope){return plant.isEmpty()?new String[]{scope,""+since}:new String[]{scope,""+since,plant};}}
    synchronized List<String> plants(String s){List<String> names=new ArrayList<>();try(Cursor c=getReadableDatabase().rawQuery("SELECT DISTINCT plant FROM cache WHERE scope=? AND deleted=0 ORDER BY plant",new String[]{s})){while(c.moveToNext())names.add(c.getString(0));}return names;}
    synchronized List<JSONObject> page(String s,Filter f,int page)throws JSONException{List<JSONObject> list=new ArrayList<>();try(Cursor c=getReadableDatabase().rawQuery("SELECT json FROM cache WHERE "+f.where()+" ORDER BY at DESC,id LIMIT 50 OFFSET "+(Math.max(0,page)*50),f.args(s))){while(c.moveToNext())list.add(json(c.getString(0)));}return list;}
    synchronized double[] summary(String s,Filter f){try(Cursor c=getReadableDatabase().rawQuery("SELECT COUNT(*),AVG(weight),MIN(weight),MAX(weight),SUM(weight),MAX(0,AVG(weight*weight)-AVG(weight)*AVG(weight)) FROM cache WHERE "+f.where(),f.args(s))){c.moveToFirst();double[] r=new double[6];for(int i=0;i<6;i++)r[i]=c.getDouble(i);return r;}}
    synchronized List<double[]> bins(String s,Filter f,double width){List<double[]> r=new ArrayList<>();try(Cursor c=getReadableDatabase().rawQuery("SELECT CAST(weight/"+Double.toString(width)+" AS INTEGER)*"+Double.toString(width)+",COUNT(*) FROM cache WHERE "+f.where()+" GROUP BY CAST(weight/"+Double.toString(width)+" AS INTEGER) ORDER BY 1",f.args(s))){while(c.moveToNext())r.add(new double[]{c.getDouble(0),c.getDouble(1)});}return r;}
}

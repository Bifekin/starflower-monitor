package com.starflower.monitor;

import android.content.*;
import android.graphics.Rect;
import java.util.*;
import org.json.*;

/**
 * Persistent configuration, global panel calibration, watchlist, and latest scan results
 * for the upgraded dynamic Large Fruit Monitor module.
 */
public final class FruitMonitorSettings {
    public final SharedPreferences p;
    private final Context context;

    public FruitMonitorSettings(Context c){
        this.context=c.getApplicationContext();
        this.p=this.context.getSharedPreferences("fruit_monitor_v2",Context.MODE_PRIVATE);
        autoSeedDeviceProfileIfEmpty();
    }

    private void autoSeedDeviceProfileIfEmpty(){
        DeviceProfile profile=DeviceProfile.current();
        if(profile==null)return;
        Map<String,Rect> defaults=profile.defaultFruitRegions();
        if(defaults.isEmpty())return;
        if(p.getBoolean("fruit_profile_seeded_"+profile.id,false))return;
        if(!regions().isEmpty()||width()>0)return;
        try{
            applyDeviceProfile(profile);
            p.edit().putBoolean("fruit_profile_seeded_"+profile.id,true).apply();
        }catch(Exception ignored){}
    }

    public void applyDeviceProfile(DeviceProfile profile) throws JSONException {
        if(profile==null)return;
        Map<String,Rect> defaults=profile.defaultFruitRegions();
        if(defaults.isEmpty())throw new IllegalStateException("当前机型配置未包含植株管理界面标定");
        saveRegions(defaults,profile.width,profile.height,profile.gamePackage);
        setLastSummary("已载入「"+profile.label+"」大果监测默认标定（"+profile.width+"×"+profile.height+"）");
    }

    public boolean enabled(){return !DeviceRole.viewer(context)&&p.getBoolean("enabled",false);}
    public void setEnabled(boolean value){p.edit().putBoolean("enabled",value).apply();}

    public int scanIntervalSec(){return Math.max(10,Math.min(3600,p.getInt("scan_interval_sec",120)));}
    public void setScanIntervalSec(int sec){p.edit().putInt("scan_interval_sec",Math.max(10,Math.min(3600,sec))).apply();}

    public boolean alertMatureToo(){return p.getBoolean("alert_mature_too",false);}
    public void setAlertMatureToo(boolean value){p.edit().putBoolean("alert_mature_too",value).apply();}

    public int width(){return p.getInt("width",0);}
    public int height(){return p.getInt("height",0);}
    public String game(){return p.getString("game","");}

    public String lastSummary(){return p.getString("last_summary","尚未巡检");}
    public long lastScanAt(){return p.getLong("last_scan_at",0);}
    public void setLastSummary(String text){p.edit().putString("last_summary",text).apply();}

    public List<FruitWatchRule> rules(){
        String raw=p.getString("watch_rules_v1",null);
        if(raw==null)return FruitWatchRule.defaultWatchlist();
        List<FruitWatchRule> out=new ArrayList<>();
        try{
            JSONArray arr=new JSONArray(raw);
            for(int i=0;i<arr.length();i++)out.add(FruitWatchRule.fromJson(arr.getJSONObject(i)));
        }catch(Exception ignored){
            return FruitWatchRule.defaultWatchlist();
        }
        return out;
    }

    public List<FruitWatchRule> enabledRules(){
        List<FruitWatchRule> out=new ArrayList<>();
        for(FruitWatchRule r:rules())if(r.enabled)out.add(r);
        return out;
    }

    public FruitWatchRule findRule(String id){
        for(FruitWatchRule r:rules())if(r.id.equals(id))return r;
        return null;
    }

    public void saveRule(FruitWatchRule rule) throws JSONException {
        List<FruitWatchRule> list=rules();
        String norm=FarmVision.normalizePlantName(rule.name);
        for(FruitWatchRule existing:list){
            if(!existing.id.equals(rule.id)&&FarmVision.normalizePlantName(existing.name).equals(norm)){
                throw new IllegalArgumentException("列表中已存在同名植株「"+existing.name+"」");
            }
        }
        boolean replaced=false;
        for(int i=0;i<list.size();i++){
            if(list.get(i).id.equals(rule.id)){list.set(i,rule);replaced=true;break;}
        }
        if(!replaced)list.add(rule);
        persistRules(list);
    }

    public void deleteRule(String id) throws JSONException {
        List<FruitWatchRule> list=rules();
        list.removeIf(r->r.id.equals(id));
        persistRules(list);
    }

    private void persistRules(List<FruitWatchRule> list) throws JSONException {
        JSONArray arr=new JSONArray();
        for(FruitWatchRule r:list)arr.put(r.toJson());
        p.edit().putString("watch_rules_v1",arr.toString()).apply();
    }

    public Map<String,Rect> regions(){
        Map<String,Rect> map=new LinkedHashMap<>();
        try{
            JSONObject json=new JSONObject(p.getString("regions","{}"));
            for(FruitStep step:FruitStep.ALL){
                if(!json.has(step.key))continue;
                JSONArray a=json.getJSONArray(step.key);
                Rect r=new Rect(a.getInt(0),a.getInt(1),a.getInt(2),a.getInt(3));
                if(r.width()>4&&r.height()>4)map.put(step.key,r);
            }
        }catch(Exception ignored){}
        return map;
    }

    public void saveRegions(Map<String,Rect> map,int w,int h,String pkg) throws JSONException {
        JSONObject out=new JSONObject();
        for(Map.Entry<String,Rect> e:map.entrySet()){
            Rect r=e.getValue();
            if(r!=null)out.put(e.getKey(),new JSONArray(new int[]{r.left,r.top,r.right,r.bottom}));
        }
        SharedPreferences.Editor edit=p.edit().putString("regions",out.toString());
        if(w>0&&h>0)edit.putInt("width",w).putInt("height",h);
        if(pkg!=null&&!pkg.isEmpty())edit.putString("game",pkg);
        edit.apply();
    }

    public void removeRegion(String key){
        Map<String,Rect> map=regions();
        map.remove(key);
        try{saveRegions(map,width(),height(),game());}catch(JSONException ignored){}
    }

    public void clearRegions(){
        p.edit().remove("regions").remove("width").remove("height").remove("game").apply();
    }

    public List<FruitStep> missingSteps(){
        Map<String,Rect> map=regions();
        List<FruitStep> missing=new ArrayList<>();
        for(FruitStep step:FruitStep.ALL){
            if(step.required&&!map.containsKey(step.key))missing.add(step);
        }
        return missing;
    }

    public boolean ready(){
        return missingSteps().isEmpty()&&width()>0&&height()>0&&!game().isEmpty();
    }

    public String calibrationSummary(){
        Map<String,Rect> map=regions();
        int reqTotal=0,reqDone=0;
        for(FruitStep s:FruitStep.ALL){
            if(!s.required)continue;
            reqTotal++;
            if(map.containsKey(s.key))reqDone++;
        }
        if(ready()){
            return "已就绪（必填 "+reqDone+"/"+reqTotal+"，可选已标 "+(map.size()-reqDone)+" 项 · "+width()+"×"+height()+"）";
        }
        if(game().isEmpty()||width()<=0){
            return "未标定（全局只需框 2 个区域：植株列表 + 果实属性卡）";
        }
        return "待补齐（"+reqDone+"/"+reqTotal+"，缺少："+missingSteps().get(0).title+"）";
    }

    public void saveScanResults(List<FruitWatchRule.FruitReading> readings,long scanTimeMs,String summary){
        JSONArray arr=new JSONArray();
        for(FruitWatchRule.FruitReading r:readings){
            try{arr.put(r.toJson());}catch(JSONException ignored){}
        }
        p.edit()
            .putString("last_readings_v1",arr.toString())
            .putLong("last_scan_at",scanTimeMs)
            .putString("last_summary",summary==null?"":summary)
            .apply();
    }

    public List<FruitWatchRule.FruitReading> loadScanResults(){
        List<FruitWatchRule.FruitReading> out=new ArrayList<>();
        String raw=p.getString("last_readings_v1",null);
        if(raw==null||raw.isEmpty())return out;
        try{
            JSONArray arr=new JSONArray(raw);
            for(int i=0;i<arr.length();i++)out.add(FruitWatchRule.FruitReading.fromJson(arr.getJSONObject(i)));
        }catch(Exception ignored){}
        return out;
    }

    public List<FruitWatchRule.FruitReading> readingsForRule(String ruleId){
        List<FruitWatchRule.FruitReading> out=new ArrayList<>();
        if(ruleId==null)return out;
        for(FruitWatchRule.FruitReading r:loadScanResults()){
            if(ruleId.equals(r.ruleId))out.add(r);
        }
        return out;
    }
}

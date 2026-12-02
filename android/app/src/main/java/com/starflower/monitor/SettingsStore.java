package com.starflower.monitor;

import android.content.*;
import android.graphics.*;
import org.json.*;
import java.util.*;

public final class SettingsStore {
    public static final String[] KEYS=CalibrationPlan.KEYS;
    public static final String[] LABELS=CalibrationPlan.LABELS;
    public final SharedPreferences p;
    public final PlantProfile plant;
    private final Context context;private final long epoch;
    public SettingsStore(Context c) {this(c,PlantCatalog.get(c).editing());}
    public SettingsStore(Context c,PlantProfile plant) {this.context=c.getApplicationContext();this.plant=plant;p=new ProfilePreferences(c.getSharedPreferences("monitor",Context.MODE_PRIVATE),plant);epoch=p.getLong("calibration_epoch",0);}
    public String[] keys(){return plant.keys();}public String[] labels(){return plant.labels();}
    public boolean current(){return plant.sameDefinition(PlantCatalog.get(context).find(plant.id))&&epoch==p.getLong("calibration_epoch",0);}
    public boolean enabled(){return p.getBoolean("enabled",plant.id.equals("star"));}
    public boolean nodes() { return p.getBoolean("nodes",plant.id.equals("umbrella")); }
    public boolean harvestEnabled(){return !nodes()&&p.getBoolean("auto_harvest",false);}
    public boolean harvestReview(){return p.getBoolean("harvest_review",false);}
    public int requiredRegions(){return plant.required(nodes(),harvestEnabled());}
    public Set<String> selected() { return plant.slots(p.getStringSet("slots",plant.id.equals("umbrella")?Collections.singleton("A"):Collections.emptySet())); }
    public double threshold() { try { return Double.parseDouble(p.getString("threshold","100")); } catch(Exception e) { return 100; } }
    public long interval() { return p.getInt(nodes()?"node_seconds":"weight_seconds",nodes()?10:60)*1000L; }
    public int width() { return p.getInt("width",0); }
    public int height() { return p.getInt("height",0); }
    public String game() { return p.getString("game",""); }
    public Map<String,Rect> regions() {
        Map<String,Rect> map=new HashMap<>();
        try {
            JSONObject json=new JSONObject(p.getString("regions","{}"));
            for(String key:keys()) if(json.has(key)) {
                JSONArray a=json.getJSONArray(key);
                map.put(key,new Rect(a.getInt(0),a.getInt(1),a.getInt(2),a.getInt(3)));
            }
        } catch(Exception ignored) {}
        return map;
    }
    public void saveRegions(Map<String,Rect> map,int w,int h,String game) throws JSONException {
        if(!current())throw new IllegalStateException("植株定义或标定已重置，请关闭后重新标定");
        JSONObject out=new JSONObject();
        for(Map.Entry<String,Rect> entry:map.entrySet()) {
            Rect r=entry.getValue(); out.put(entry.getKey(),new JSONArray(new int[]{r.left,r.top,r.right,r.bottom}));
        }
        p.edit().putString("regions",out.toString()).putInt("width",w).putInt("height",h).putString("game",game).apply();
    }
    public boolean ready() {
        if(!current())return false;
        Map<String,Rect> map=regions();
        for(int i=0;i<requiredRegions();i++) if(!map.containsKey(keys()[i])) return false;
        return width()>0 && height()>0 && !game().isEmpty();
    }
    public void status(String s) {synchronized(SettingsStore.class){
        String history=LogTime.readable(p.getString("status_history",""));
        if(!s.equals(p.getString("status","")))history=Journal.now()+"  "+s+"\n"+history;
        if(history.length()>32768){int end=history.lastIndexOf('\n',32768);history=history.substring(0,end>0?end:32768);}
        SharedPreferences.Editor edit=p.edit().putString("status",s).putString("status_history",history);
        String info=UiLog.info(s);
        if(info!=null&&!info.equals(p.getString("info_last",""))){
            String recent=p.contains("info_history")?p.getString("info_history",""):UiLog.history(history,false,80);
            recent=Journal.now()+"  "+info+"\n"+recent;
            if(recent.length()>16384){int end=recent.lastIndexOf('\n',16384);recent=recent.substring(0,end>0?end:16384);}
            edit.putString("info_last",info).putString("info_history",recent);
        }
        edit.apply();
    }}
}

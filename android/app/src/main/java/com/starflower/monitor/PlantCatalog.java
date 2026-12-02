package com.starflower.monitor;

import android.content.*;
import android.util.AtomicFile;
import java.io.File;
import java.util.*;

/** Cached plant definitions and atomic preference invalidation, independent from display selection. */
public final class PlantCatalog {
    private static PlantCatalog instance;
    private final Context context;
    private final SharedPreferences raw;
    private PlantRegistry registry;
    private long revision=0;
    private PlantCatalog(Context c){
        context=c.getApplicationContext();raw=context.getSharedPreferences("monitor",Context.MODE_PRIVATE);
        try{registry=PlantRegistry.decode(raw.getString("plant_catalog_v1",null));}
        catch(IllegalArgumentException e){registry=PlantRegistry.decode("");raw.edit().putString("status","植株列表无法读取，已停止巡检。请检查或重新添加植株。").apply();}
        LogText.plants(registry.list());
    }
    public static synchronized PlantCatalog get(Context c){if(instance==null)instance=new PlantCatalog(c);return instance;}
    public synchronized List<PlantProfile> list(){return registry.list();}
    public synchronized long revision(){return revision;}
    public synchronized PlantProfile find(String id){return registry.find(id);}
    public synchronized String defaultDisplay(){return registry.defaultDisplay();}
    public synchronized void validate(PlantProfile p,boolean create){if(create)registry.add(p);else registry.update(p);}
    public synchronized PlantProfile editing(){PlantProfile p=registry.find(raw.getString("editing_plant","star"));return p!=null?p:registry.list().isEmpty()?PlantProfile.STAR:registry.list().get(0);}
    public synchronized void save(PlantProfile plant,boolean create){
        PlantProfile old=registry.find(plant.id);
        PlantRegistry next=create?registry.add(plant):registry.update(plant);
        if(old!=null&&old.sameDefinition(plant))return;
        SharedPreferences.Editor edit=raw.edit().putString("plant_catalog_v1",next.encode()).putString("editing_plant",plant.id);
        CalibrationReset.apply(raw,edit,plant,false);
        if(!edit.commit())throw new IllegalStateException("植株设置未能保存，请重试");
        registry=next;revision++;LogText.plants(registry.list());clearFiles(plant);
    }
    public synchronized void delete(PlantProfile plant){
        PlantRegistry next=registry.delete(plant.id);SharedPreferences.Editor edit=raw.edit().putString("plant_catalog_v1",next.encode());
        CalibrationReset.apply(raw,edit,plant,true);
        if(plant.id.equals(raw.getString("editing_plant","star")))edit.putString("editing_plant",next.defaultDisplay());
        if(plant.id.equals(raw.getString("log_display_plant","star")))edit.putString("log_display_plant",next.defaultDisplay());
        if(!edit.commit())throw new IllegalStateException("删除未能保存，请重试");
        registry=next;revision++;LogText.plants(registry.list());clearFiles(plant);
    }
    public synchronized void reset(PlantProfile plant){
        if(!plant.sameDefinition(registry.find(plant.id)))throw new IllegalArgumentException("植株已改变，请重新打开设置");
        SharedPreferences.Editor edit=raw.edit();CalibrationReset.apply(raw,edit,plant,false);
        if(!edit.commit())throw new IllegalStateException("重置未能保存，请重试");clearFiles(plant);
    }
    private void clearFiles(PlantProfile p){
        String prefix="calibration-draft-"+(p.id.equals("star")?"":p.id+"-");
        new AtomicFile(new File(context.getFilesDir(),prefix+"regions.json")).delete();
        for(String key:new String[]{"plant","fruit_a","fruit_b","fruit_c","fruit_d","toggle","weight_values","basket","manage_exit","manage_entry","header","weight_labels"})new AtomicFile(new File(context.getFilesDir(),prefix+key+".png")).delete();
        new AtomicFile(new File(context.getFilesDir(),"pending-calibration"+(p.id.equals("star")?"":"-"+p.id)+".png")).delete();
    }
}

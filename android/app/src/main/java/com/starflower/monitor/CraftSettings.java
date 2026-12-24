package com.starflower.monitor;

import android.content.*;
import android.graphics.Rect;
import java.util.*;
import org.json.*;

/** Persistent configuration, calibrated screen positions, and durable timer state for Auto Tool Crafting. */
public final class CraftSettings {
    public static final String PHASE_CRAFT="craft";
    public static final String PHASE_COLLECT="collect";

    public final SharedPreferences p;
    private final Context context;

    public CraftSettings(Context c){
        this.context=c.getApplicationContext();
        this.p=this.context.getSharedPreferences("craft_module",Context.MODE_PRIVATE);
        autoSeedDeviceProfileIfEmpty();
    }

    private void autoSeedDeviceProfileIfEmpty(){
        DeviceProfile profile=DeviceProfile.current();
        if(profile==null)return;
        if(p.getBoolean("profile_seeded_"+profile.id,false))return;
        if(!regions().isEmpty()||width()>0)return;
        try{
            applyDeviceProfile(profile);
            p.edit().putBoolean("profile_seeded_"+profile.id,true).apply();
        }catch(Exception ignored){}
    }

    public void applyDeviceProfile(DeviceProfile profile) throws JSONException {
        if(profile==null)return;
        saveRegions(profile.defaultRegions(),profile.width,profile.height,profile.gamePackage);
        setStatus("已载入「"+profile.label+"」默认标定（"+profile.width+"×"+profile.height+"）");
    }

    public boolean enabled(){return !DeviceRole.viewer(context)&&p.getBoolean("enabled",false);}
    public void setEnabled(boolean value){p.edit().putBoolean("enabled",value).apply();}

    public boolean coexistWithFruit(){return p.getBoolean("coexist_fruit",true);}
    public void setCoexistWithFruit(boolean value){p.edit().putBoolean("coexist_fruit",value).apply();}

    public boolean startWithCollect(){return p.getBoolean("start_with_collect",false);}
    public void setStartWithCollect(boolean value){p.edit().putBoolean("start_with_collect",value).apply();}

    public int width(){return p.getInt("width",0);}
    public int height(){return p.getInt("height",0);}
    public String game(){return p.getString("game","");}

    public String phase(){
        String value=p.getString("phase",PHASE_CRAFT);
        return PHASE_COLLECT.equals(value)?PHASE_COLLECT:PHASE_CRAFT;
    }
    public long nextDueAt(){return p.getLong("next_due_at",0);}
    public int completedRounds(){return p.getInt("completed_rounds",0);}
    public String lastStatus(){return p.getString("last_status","尚未运行");}

    public void setStatus(String text){p.edit().putString("last_status",text).apply();}
    public void saveRuntimeState(String phase,long nextDueAt,int completedRounds){
        p.edit().putString("phase",phase).putLong("next_due_at",nextDueAt).putInt("completed_rounds",completedRounds).apply();
    }
    public void resetTimer(boolean collectFirst){
        p.edit().putString("phase",collectFirst?PHASE_COLLECT:PHASE_CRAFT).putLong("next_due_at",0).putInt("completed_rounds",0).apply();
    }

    public List<CraftPreset> presets(){
        String raw=p.getString("presets_v1",null);
        if(raw==null)return new ArrayList<>(CraftPreset.defaults());
        List<CraftPreset> out=new ArrayList<>();
        try{
            JSONArray array=new JSONArray(raw);
            for(int i=0;i<array.length();i++)out.add(CraftPreset.fromJson(array.getJSONObject(i)));
        }catch(Exception ignored){
            return new ArrayList<>(CraftPreset.defaults());
        }
        return out.isEmpty()?new ArrayList<>(CraftPreset.defaults()):out;
    }

    public CraftPreset activePreset(){
        String activeId=p.getString("active_preset","ripen_early_3h");
        for(CraftPreset item:presets())if(item.id.equals(activeId))return item;
        CraftCatalog.Entry builtIn=CraftCatalog.find(activeId);
        if(builtIn!=null)return builtIn.toPreset();
        return CraftCatalog.find("ripen_early_3h").toPreset();
    }

    public List<CraftPreset> customPresets(){
        List<CraftPreset> out=new ArrayList<>();
        for(CraftPreset item:presets()){
            if(CraftCatalog.find(item.id)==null)out.add(item);
        }
        return out;
    }

    public void selectCatalogEntry(CraftCatalog.Entry entry){
        if(entry==null)return;
        // Keep customized timing/loop if user edited this catalog entry before; otherwise select built-in.
        p.edit().putString("active_preset",entry.id).apply();
    }

    public void selectPreset(String id){p.edit().putString("active_preset",id).apply();}

    public void savePreset(CraftPreset preset) throws JSONException {
        List<CraftPreset> list=presets();
        boolean replaced=false;
        for(int i=0;i<list.size();i++){
            if(list.get(i).id.equals(preset.id)){list.set(i,preset);replaced=true;break;}
        }
        if(!replaced)list.add(preset);
        persistPresets(list,preset.id);
    }

    public void deletePreset(String id) throws JSONException {
        List<CraftPreset> list=presets();
        if(list.size()<=1)throw new IllegalArgumentException("至少保留一个工具方案");
        list.removeIf(item->item.id.equals(id));
        persistPresets(list,list.get(0).id);
    }

    private void persistPresets(List<CraftPreset> list,String activeId) throws JSONException {
        JSONArray array=new JSONArray();
        for(CraftPreset item:list)array.put(item.toJson());
        p.edit().putString("presets_v1",array.toString()).putString("active_preset",activeId).apply();
    }

    public Map<String,Rect> regions(){
        Map<String,Rect> map=new LinkedHashMap<>();
        try{
            JSONObject json=new JSONObject(p.getString("regions","{}"));
            for(CraftStep step:CraftStep.ALL){
                if(!json.has(step.key))continue;
                JSONArray a=json.getJSONArray(step.key);
                Rect r=new Rect(a.getInt(0),a.getInt(1),a.getInt(2),a.getInt(3));
                if(r.width()>2&&r.height()>2)map.put(step.key,r);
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

    public List<CraftStep> missingSteps(){
        CraftPreset preset=activePreset();
        Map<String,Rect> map=regions();
        List<CraftStep> missing=new ArrayList<>();
        for(CraftStep step:CraftStep.ALL){
            if(CraftStep.requiredFor(step,preset)&&!map.containsKey(step.key))missing.add(step);
        }
        return missing;
    }

    public boolean ready(){
        return missingSteps().isEmpty()&&width()>0&&height()>0&&!game().isEmpty();
    }

    public String calibrationSummary(){
        CraftPreset preset=activePreset();
        int total=0,done=0;
        Map<String,Rect> map=regions();
        for(CraftStep step:CraftStep.ALL){
            if(!CraftStep.requiredFor(step,preset))continue;
            total++;
            if(map.containsKey(step.key))done++;
        }
        if(ready())return "已就绪（必填 "+done+"/"+total+"，可选已标 "+(map.size()-done)+" 项）";
        if(game().isEmpty()||width()<=0)return "尚未标定（已标 "+done+"/"+total+"，请进入游戏内悬浮标定）";
        return "待补齐（"+done+"/"+total+"，缺少："+missingSteps().get(0).title+"）";
    }

    public String countdownText(long nowWallMs){
        if(!enabled())return "未启用";
        CraftPreset preset=activePreset();
        if(!ready())return "待标定 · "+preset.name;
        long due=nextDueAt();
        if(CraftSettings.PHASE_COLLECT.equals(phase())&&due>nowWallMs){
            long sec=(due-nowWallMs+999)/1000;
            long min=sec/60,remSec=sec%60;
            String clock=LogTime.at(due).substring(11);
            return preset.displayName()+" · "+clock+" 领取（剩 "+(min>0?min+"分"+remSec+"秒":remSec+"秒")+"）";
        }
        return preset.displayName()+" · "+(PHASE_COLLECT.equals(phase())?"即将领取并续做":"待开始制作")+" · 第"+(completedRounds()+1)+"轮";
    }
}

package com.starflower.monitor;

import java.util.*;
import org.json.*;

/** Tool crafting preset: tool name, icon variant tag (e.g. 3小时/9小时), craft wait duration, and search policy. */
public final class CraftPreset {
    public static final String MODE_OCR="ocr";
    public static final String MODE_COORD="coord";

    public final String id,name,variantTag,ocrKeyword,locateMode;
    public final int durationMinutes,maxSwipes,fixedSwipes,repeatCount,stepDelayMs,travelDelayMs;
    public final boolean reenterAfterCollect;

    public CraftPreset(String id,String name,String variantTag,String ocrKeyword,int durationMinutes,String locateMode,
                       int maxSwipes,int fixedSwipes,int repeatCount,int stepDelayMs,int travelDelayMs,
                       boolean reenterAfterCollect){
        if(id==null||id.trim().isEmpty())throw new IllegalArgumentException("方案标识无效");
        if(name==null||name.trim().isEmpty()||name.trim().length()>30)throw new IllegalArgumentException("工具名称需为 1～30 个字");
        if(durationMinutes<1||durationMinutes>1440)throw new IllegalArgumentException("制作耗时等待需在 1～1440 分钟之间");
        if(!MODE_OCR.equals(locateMode)&&!MODE_COORD.equals(locateMode))throw new IllegalArgumentException("定位方式无效");
        if(maxSwipes<0||maxSwipes>20)throw new IllegalArgumentException("最大下滑次数需为 0～20");
        if(fixedSwipes<0||fixedSwipes>20)throw new IllegalArgumentException("固定下滑次数需为 0～20");
        if(repeatCount<0||repeatCount>999)throw new IllegalArgumentException("循环次数需为 0（无限）～999");
        if(stepDelayMs<300||stepDelayMs>5000)throw new IllegalArgumentException("步间等待需在 300～5000 毫秒");
        if(travelDelayMs<500||travelDelayMs>10000)throw new IllegalArgumentException("弹射飞行等待需在 500～10000 毫秒");
        this.id=id.trim();
        this.name=name.trim();
        this.variantTag=variantTag==null?"":variantTag.trim();
        this.ocrKeyword=ocrKeyword==null?"":ocrKeyword.trim();
        this.durationMinutes=durationMinutes;
        this.locateMode=locateMode;
        this.maxSwipes=maxSwipes;
        this.fixedSwipes=fixedSwipes;
        this.repeatCount=repeatCount;
        this.stepDelayMs=stepDelayMs;
        this.travelDelayMs=travelDelayMs;
        this.reenterAfterCollect=reenterAfterCollect;
    }

    public String displayName(){return variantTag.isEmpty()?name:(name+"("+variantTag+")");}
    public String effectiveKeyword(){return ocrKeyword.isEmpty()?name:ocrKeyword;}
    public long durationMillis(){return durationMinutes*60_000L;}

    public String durationLabel(){
        if(durationMinutes%60==0)return (durationMinutes/60)+" 小时";
        if(durationMinutes>60)return (durationMinutes/60)+" 小时 "+(durationMinutes%60)+" 分钟";
        return durationMinutes+" 分钟";
    }

    public String summary(){
        return displayName()+" · 耗时等"+durationLabel()+" · "+(MODE_OCR.equals(locateMode)?"OCR找工具+规格":"固定坐标("+fixedSwipes+"滑)")
            +(repeatCount==0?" · 循环":" · 共"+repeatCount+"轮");
    }

    public JSONObject toJson() throws JSONException {
        return new JSONObject()
            .put("id",id).put("name",name).put("variantTag",variantTag).put("ocrKeyword",ocrKeyword)
            .put("durationMinutes",durationMinutes).put("locateMode",locateMode)
            .put("maxSwipes",maxSwipes).put("fixedSwipes",fixedSwipes)
            .put("repeatCount",repeatCount).put("stepDelayMs",stepDelayMs)
            .put("travelDelayMs",travelDelayMs).put("reenterAfterCollect",reenterAfterCollect);
    }

    public static CraftPreset fromJson(JSONObject o) throws JSONException {
        return new CraftPreset(
            o.getString("id"),
            o.getString("name"),
            o.optString("variantTag",""),
            o.optString("ocrKeyword",""),
            o.optInt("durationMinutes",31),
            o.optString("locateMode",MODE_OCR),
            o.optInt("maxSwipes",8),
            o.optInt("fixedSwipes",3),
            o.optInt("repeatCount",0),
            o.optInt("stepDelayMs",1000),
            o.optInt("travelDelayMs",3600),
            o.optBoolean("reenterAfterCollect",true)
        );
    }

    public static List<CraftPreset> defaults(){
        return Collections.singletonList(CraftCatalog.find("ripen_early_3h").toPreset());
    }

    public static String newId(){return "craft_"+UUID.randomUUID().toString().replace("-","").substring(0,16);}
}

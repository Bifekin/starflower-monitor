package com.starflower.monitor;

import android.graphics.Rect;
import android.os.Build;
import java.util.*;

/**
 * Clean extension point for device-specific adaptation branches (e.g., adapt/vivo-pad-air).
 * On main branch, current() returns null so core code remains 100% hardware-agnostic.
 * Device branches only override this single file to supply pre-verified calibration and swipe tuning,
 * enabling conflict-free merges from main whenever core features or bug fixes land.
 */
public final class DeviceProfile {
    public final String id;
    public final String label;
    public final String modelHint;
    public final String gamePackage;
    public final int width;
    public final int height;
    public final float listSwipeDistanceRatio;
    public final int recommendedMaxSwipes;
    private final Map<String,Rect> regions;
    private final Map<String,Rect> fruitRegions;

    public DeviceProfile(
        String id,String label,String modelHint,String gamePackage,
        int width,int height,float listSwipeDistanceRatio,int recommendedMaxSwipes,
        Map<String,Rect> regions
    ){
        this(id,label,modelHint,gamePackage,width,height,listSwipeDistanceRatio,recommendedMaxSwipes,regions,null);
    }

    public DeviceProfile(
        String id,String label,String modelHint,String gamePackage,
        int width,int height,float listSwipeDistanceRatio,int recommendedMaxSwipes,
        Map<String,Rect> regions,Map<String,Rect> fruitRegions
    ){
        this.id=id;
        this.label=label;
        this.modelHint=modelHint;
        this.gamePackage=gamePackage;
        this.width=width;
        this.height=height;
        this.listSwipeDistanceRatio=listSwipeDistanceRatio;
        this.recommendedMaxSwipes=recommendedMaxSwipes;
        this.regions=copyRegions(regions);
        this.fruitRegions=copyRegions(fruitRegions);
    }

    private static Map<String,Rect> copyRegions(Map<String,Rect> src){
        Map<String,Rect> copy=new LinkedHashMap<>();
        if(src!=null){
            for(Map.Entry<String,Rect> e:src.entrySet()){
                if(e.getValue()!=null)copy.put(e.getKey(),new Rect(e.getValue()));
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    public Map<String,Rect> defaultRegions(){
        Map<String,Rect> copy=new LinkedHashMap<>();
        for(Map.Entry<String,Rect> e:regions.entrySet())copy.put(e.getKey(),new Rect(e.getValue()));
        return copy;
    }

    public Map<String,Rect> defaultFruitRegions(){
        Map<String,Rect> copy=new LinkedHashMap<>();
        for(Map.Entry<String,Rect> e:fruitRegions.entrySet())copy.put(e.getKey(),new Rect(e.getValue()));
        return copy;
    }

    public boolean matchesHardware(){
        if(modelHint==null||modelHint.isEmpty())return true;
        String model=Build.MODEL==null?"":Build.MODEL;
        String device=Build.DEVICE==null?"":Build.DEVICE;
        return model.equalsIgnoreCase(modelHint)||device.equalsIgnoreCase(modelHint);
    }

    /** Active device-branch profile (null on generic main branch). */
    public static DeviceProfile current(){
        return null;
    }

    /** Preferred list swipe fraction inside list_area (overridable by device branches). */
    public static float swipeDistanceRatio(){
        DeviceProfile p=current();
        return p!=null?p.listSwipeDistanceRatio:0.56f;
    }

    /** Minimum recommended maxSwipes for reaching the bottom of the Craft Bench list. */
    public static int minMaxSwipes(int presetMaxSwipes){
        DeviceProfile p=current();
        return p!=null?Math.max(presetMaxSwipes,p.recommendedMaxSwipes):presetMaxSwipes;
    }
}

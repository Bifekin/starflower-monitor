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

    /** Pre-verified calibration profile for vivo Pad Air (PA2353, 2800x1840 3:2 landscape, OriginOS). */
    public static final DeviceProfile VIVO_PAD_AIR=buildVivoPadAir();

    private static DeviceProfile buildVivoPadAir(){
        Map<String,Rect> r=new LinkedHashMap<>();
        r.put(CraftStep.RESET.key,new Rect(2645,1660,2705,1720));       // ① 回家复位 (2675, 1690)
        r.put(CraftStep.EJECT.key,new Rect(2105,1225,2165,1285));       // ② 快速弹射准星 (2135, 1255)
        r.put(CraftStep.SHOP.key,new Rect(2410,730,2490,790));          // ③ 加工商店入口 (2450, 760)
        r.put(CraftStep.OPEN_BENCH.key,new Rect(2105,1225,2165,1285));  // ④ 打开制作台 NPC交互 (2135, 1255)
        r.put(CraftStep.LIST_AREA.key,new Rect(1545,185,2735,1645));    // ⑤ 制作台列表区域 (1190x1460, 4行/屏)
        r.put(CraftStep.PUT_ALL.key,new Rect(2235,1535,2315,1595));     // ⑥ 一键放入 (2275, 1565)
        r.put(CraftStep.SUBMIT.key,new Rect(1255,915,1335,975));        // ⑦ 确定提交 (1295, 945)
        r.put(CraftStep.CONFIRM.key,new Rect(1680,1250,1760,1310));     // ⑧ 确认制作 (1720, 1280)
        r.put(CraftStep.COLLECT.key,new Rect(2105,1225,2165,1285));     // ⑨ 获取工具 NPC交互 (2135, 1255)

        Map<String,Rect> fr=new LinkedHashMap<>();
        fr.put(FruitStep.LIST_AREA.key,new Rect(1540,305,2585,1485));   // ① 植株管理右侧可滑列表区域 (1045x1180)
        fr.put(FruitStep.ATTR_AREA.key,new Rect(775,313,1498,1315));    // ② 屏幕中部果实属性卡片 (含「重量 XX.X公斤」)
        fr.put(FruitStep.EXPAND_ALL.key,new Rect(2320,222,2565,285));   // ③ 右上角「全部展开」按钮
        fr.put(FruitStep.MANAGE_EXIT.key,new Rect(68,70,145,142));      // ④ 左上角退出植株管理返回箭头
        fr.put(FruitStep.MANAGE_ENTRY.key,new Rect(2080,990,2250,1090));// ⑤ 门牌页「植株管理」入口卡片

        return new DeviceProfile(
            "vivo_pad_air_2800x1840",
            "vivo Pad Air",
            "PA2353",
            "com.tencent.letsgo",
            2800,1840,
            0.54f,12,r,fr
        );
    }

    /** Active device-branch profile on adapt/vivo-pad-air branch. */
    public static DeviceProfile current(){
        return VIVO_PAD_AIR;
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

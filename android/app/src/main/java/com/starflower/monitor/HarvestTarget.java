package com.starflower.monitor;

import android.graphics.Rect;
import java.util.Map;

/** The user's basket rectangle supplies the tap position; scenery is not an input. */
public final class HarvestTarget {
    private HarvestTarget() {}
    public static Rect navigation(Map<String,Rect> regions,String key,int width,int height){
        Rect r=regions.get(key);
        if(r==null||r.left<0||r.top<0||r.right>width||r.bottom>height||r.width()<=8||r.height()<=8)throw new IllegalArgumentException("退出或管理入口位置无效，请补标定退出和入口");
        return new Rect(r);
    }
    public static Rect position(Map<String,Rect> regions,int width,int height){
        Rect basket=regions.get("basket");
        if(basket==null)throw new IllegalArgumentException("请标定菜篮按钮位置");
        if(basket.left<0||basket.top<0||basket.right>width||basket.bottom>height||basket.width()<=8||basket.height()<=8)
            throw new IllegalArgumentException("菜篮位置超出画面或框太小，请重新框选按钮");
        for(String key:regions.keySet()){
            if(!(key.equals("plant")||key.startsWith("fruit_")||key.equals("toggle")||key.equals("weight_values")))continue;
            Rect other=regions.get(key);
            if(other!=null&&Rect.intersects(basket,other))throw new IllegalArgumentException("菜篮位置不能与名称、卡片、展开按钮或重量列重叠");
        }
        return new Rect(basket);
    }
}

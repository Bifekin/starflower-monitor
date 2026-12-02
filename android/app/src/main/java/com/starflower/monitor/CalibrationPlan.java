package com.starflower.monitor;

import android.graphics.Rect;
import java.util.*;

/** A saved rectangle is not evidence from the screenshot currently being edited. */
public final class CalibrationPlan {
    private CalibrationPlan(){}
    public static final String[] KEYS={"plant","fruit_a","fruit_b","fruit_c","toggle","weight_values","basket","manage_exit","manage_entry"};
    public static final String[] LABELS={"① 星球花名称（确认管理页）","② 果实A整张卡片（左）","③ 果实B整张卡片（中）","④ 果实C整张卡片或空位（右）","⑤ 星球花展开/收起按钮","⑥ 属性重量数字区域（包含公斤，覆盖上下移动范围）","⑦ 菜篮按钮位置","⑧ 退出管理位置（管理页）","⑨ 管理入口位置（退出后的页面）"};
    public static int required(boolean nodes,boolean harvest){return !nodes&&harvest?7:6;}
    public static boolean same(Rect a,Rect b){return a!=null&&b!=null&&a.left==b.left&&a.top==b.top&&a.right==b.right&&a.bottom==b.bottom;}
    public static Set<String> legacyChanges(Map<String,Rect> draft,Map<String,Rect> accepted){
        Set<String> out=new HashSet<>();for(String key:draft.keySet())if(!same(draft.get(key),accepted.get(key)))out.add(key);return out;
    }
    public static void mergeAccepted(Map<String,Rect> draft,Set<String> changed,Map<String,Rect> accepted){
        for(String key:accepted.keySet())if(!draft.containsKey(key)&&!changed.contains(key))draft.put(key,new Rect(accepted.get(key)));
    }
    public static List<String> ocrKeys(Map<String,Rect> regions,Set<String> changed){
        List<String> out=new ArrayList<>();for(String key:new String[]{"plant","fruit_a","fruit_b","fruit_c","fruit_d"})if(changed.contains(key)&&regions.containsKey(key))out.add(key);return out;
    }
}

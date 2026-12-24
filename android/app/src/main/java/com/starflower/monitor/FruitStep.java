package com.starflower.monitor;

import java.util.*;

/**
 * Global panel calibration steps for the dynamic Large Fruit Monitor module.
 * Calibrated ONCE for the whole farm — no per-plant boxing required.
 */
public final class FruitStep {
    public enum Kind { TAP, BOX }

    public final String key,title,guide;
    public final Kind kind;
    public final boolean required;

    private FruitStep(String key,String title,String guide,Kind kind,boolean required){
        this.key=key;this.title=title;this.guide=guide;this.kind=kind;this.required=required;
    }

    public static final FruitStep LIST_AREA=new FruitStep(
        "fruit_list_area","① 植株列表区域",
        "打开「植株管理」，框选右侧可滑动的植株卡片列表区域（不含上方搜索栏与下方可种植株统计）",
        Kind.BOX,true);
    public static final FruitStep ATTR_AREA=new FruitStep(
        "fruit_attr_area","② 果实属性卡片",
        "点击任意一颗果实，框选屏幕中间弹出的白色果实属性卡片（覆盖底部「重量 XX.X公斤」）",
        Kind.BOX,true);
    public static final FruitStep EXPAND_ALL=new FruitStep(
        "fruit_expand_all","③ 全部展开按钮（可选）",
        "对准植株列表右上角绿色「全部展开」按钮，用于一键展开或收起卡片",
        Kind.TAP,false);
    public static final FruitStep MANAGE_EXIT=new FruitStep(
        "fruit_manage_exit","④ 退出植株管理（可选）",
        "对准左上角「← 植株管理」返回箭头，便于自动刷新或与加工脚本协同",
        Kind.TAP,false);
    public static final FruitStep MANAGE_ENTRY=new FruitStep(
        "fruit_manage_entry","⑤ 门牌·植株管理入口（可选）",
        "在「门牌」页面对准中间蓝色「植株管理」入口卡片，用于离开后自动重进",
        Kind.TAP,false);

    public static final List<FruitStep> ALL=Collections.unmodifiableList(Arrays.asList(
        LIST_AREA,ATTR_AREA,EXPAND_ALL,MANAGE_EXIT,MANAGE_ENTRY
    ));

    public static FruitStep byKey(String key){
        for(FruitStep s:ALL)if(s.key.equals(key))return s;
        return LIST_AREA;
    }
}

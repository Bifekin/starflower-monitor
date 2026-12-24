package com.starflower.monitor;

import java.util.*;

/** Calibration step definitions matching the live Miracle Farm Craft Shop workflow. */
public final class CraftStep {
    public enum Kind { POINT, BOX }

    public final String key,title,guide;
    public final Kind kind;
    public final boolean alwaysRequired;

    private CraftStep(String key,String title,String guide,Kind kind,boolean alwaysRequired){
        this.key=key;this.title=title;this.guide=guide;this.kind=kind;this.alwaysRequired=alwaysRequired;
    }

    public static final CraftStep RESET=new CraftStep("reset","① 复位/回家按键","右下角「回家」复位按钮，防止大风把角色吹偏弹跳板",Kind.POINT,true);
    public static final CraftStep EJECT=new CraftStep("eject","② 快速弹射按键","弹跳板上的准星按钮，点击打开「发射器」菜单",Kind.POINT,true);
    public static final CraftStep SHOP=new CraftStep("shop","③ 加工商店入口","发射器右侧菜单中的「加工商店」位置",Kind.POINT,true);
    public static final CraftStep OPEN_BENCH=new CraftStep("open_bench","④ 打开制作台（NPC交互）","飞到加工商店后，点击发光对话/交互按钮打开「制作台」",Kind.POINT,true);
    public static final CraftStep LIST_AREA=new CraftStep("list_area","⑤ 制作台列表区域（框选）","框住右侧「制作台」整个滚动列表（需包含图标右上角时间、工具名与每行「准备」按钮）",Kind.BOX,true);
    public static final CraftStep PUT_ALL=new CraftStep("put_all","⑥ 一键放入按钮","「提交物品」界面右下角绿色「一键放入」按钮",Kind.POINT,true);
    public static final CraftStep SUBMIT=new CraftStep("submit","⑦ 确定提交按钮","「提交物品」界面中间「确定提交」按钮（自动识别红/黄色防缺料）",Kind.POINT,true);
    public static final CraftStep CONFIRM=new CraftStep("confirm","⑧ 确认制作按钮","「制作物品」弹窗右下角黄色「XX万 制作」按钮",Kind.POINT,true);
    public static final CraftStep COLLECT=new CraftStep("collect","⑨ 获取工具按钮","耗时结束后弹射到加工商店点击领取工具的位置（通常与交互按钮同位）",Kind.POINT,true);
    public static final CraftStep TOOL_POINT=new CraftStep("tool_point","⑩ 固定「准备」位置（仅纯坐标模式）","仅纯坐标模式需要：下滑固定次数后直接点击该工具行的「准备」按钮",Kind.POINT,false);
    public static final CraftStep COLLECT_CONFIRM=new CraftStep("collect_confirm","⑪ 领取确认/关弹窗（可选）","点击获取工具后若有获得弹窗，标定关闭/空白处；无弹窗可留空",Kind.POINT,false);
    public static final CraftStep EXIT_SHOP=new CraftStep("exit_shop","⑫ 退出商店（可选，双模块协同用）","制作完成后返回主界面的按键；留空则在协同切回大果监测时自动点「回家」复位",Kind.POINT,false);

    public static final List<CraftStep> ALL=Collections.unmodifiableList(Arrays.asList(
        RESET,EJECT,SHOP,OPEN_BENCH,LIST_AREA,PUT_ALL,SUBMIT,CONFIRM,COLLECT,TOOL_POINT,COLLECT_CONFIRM,EXIT_SHOP
    ));

    public static CraftStep find(String key){
        for(CraftStep step:ALL)if(step.key.equals(key))return step;
        return null;
    }

    public static boolean requiredFor(CraftStep step,CraftPreset preset){
        if(step.alwaysRequired)return true;
        return step==TOOL_POINT&&preset!=null&&CraftPreset.MODE_COORD.equals(preset.locateMode);
    }
}

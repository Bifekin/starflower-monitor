package com.starflower.monitor;

import java.util.regex.*;

/** Presentation only: detailed status history remains available for diagnostics. */
public final class UiLog {
    private static final Pattern ENTRY=Pattern.compile("^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2})\\s+(.+)$");
    private static final Pattern READ=Pattern.compile("已读取(\\d+)颗");
    private static final Pattern PICK=Pattern.compile("已采摘([A-D])");
    private static final Pattern KG=Pattern.compile("[0-9]+(?:\\.[0-9]+)?\\s*(?:kg|公斤)");
    private UiLog(){}
    private static String brief(String value,int limit){String s=value.replaceAll("\\s+"," ").trim();return s.length()<=limit?s:s.substring(0,limit-1)+"…";}
    public static String info(String value){
        if(value==null||value.trim().isEmpty()||value.startsWith("等待下一轮"))return null;
        String prefix="",s=value.trim();int split=s.indexOf(" · ");
        if(split>0&&split<=35){prefix=s.substring(0,split+3);s=s.substring(split+3);}
        Matcher picked=PICK.matcher(s);if(picked.find())return prefix+"已采摘果实 "+picked.group(1);
        if(s.contains("本轮已尝试3次")||s.contains("本轮3次读取后仍有未读清"))return prefix+"部分果实未读清，下轮重试";
        Matcher read=READ.matcher(s);if(read.find())return prefix+"巡检完成 · "+read.group(1)+" 颗";
        if(s.contains("当前果实为0"))return prefix+"暂无果实，等待长出";
        if(s.contains("暂无可确认卡片"))return prefix+"果位待确认，下轮刷新";
        if(s.contains("补标定退出")||s.contains("请补标退出"))return prefix+"空位刷新需补标退出和入口";
        if(s.contains("采摘暂无变化"))return prefix+"果实未摘下，下轮再试";
        if(s.contains("采摘结果暂未")||s.contains("采摘后的果实文字暂未"))return prefix+"采摘结果待重读";
        if(s.contains("连续3分钟未确认"))return prefix+"管理页未找到，已降低检查频率";
        if(s.contains("已回到植株管理"))return "已回到管理页，恢复巡检";
        if(s.contains("正在加载本地识别模型"))return "监测已开始";
        if(s.startsWith("自动工具")||s.startsWith("自动脚本"))return brief(s,50);
        if(s.contains("标定已保存"))return "标定已保存";
        if(s.contains("标定进度已保留"))return "标定进度已保留";
        if(s.contains("截图已保存"))return "截图已保存，可继续标定";
        if(s.contains("服务已连接")||s.startsWith("待命："))return "服务已连接，等待开始";
        if(s.startsWith("已停止")||s.startsWith("设置已更新")||s.contains("检测已停止"))return "监测已停止";
        for(String noise:new String[]{"正在读取果实","读取未确认（","当前植物已收起","已确认当前植物展开","空位刷新：","空位刷新完成","空位/冷却检查","已展开，有空位","在属性数字区域","刷新并确认成熟果实","采摘成熟果实","已重新读取当前果位","采摘后果位数据已变化","正在截取游戏画面","正在标定","准备标定","请切回游戏，稍后"})if(s.startsWith(noise))return null;
        if(s.startsWith("等待下一轮"))return null;
        s=s.replaceAll("(?:java\\.[A-Za-z0-9_.$]+(?:Exception|Error):\\s*)","");
        return prefix+brief(s,50);
    }
    public static String state(String value){
        if(value==null||value.isEmpty())return "准备就绪";
        if(value.startsWith("等待下一轮 · "))return value.replace("等待下一轮 · ","等待巡检 · ");
        String event=info(value);if(event!=null)return brief(event,44);
        String prefix="",s=value;int split=s.indexOf(" · ");if(split>0&&split<=35){prefix=s.substring(0,split+3);s=s.substring(split+3);}
        if(s.contains("正在读取果实"))return prefix+s.replace("正在读取果实","读取果实 ");
        if(s.contains("读取未确认"))return prefix+"正在重读";
        if(s.contains("空位")||s.contains("冷却"))return prefix+"检查新果实";
        if(s.contains("采摘")||s.contains("成熟果实"))return prefix+"正在采摘";
        if(s.contains("截图")||s.contains("截取"))return "正在截图";
        if(s.contains("标定"))return "正在标定";
        return prefix+"正在巡检";
    }
    public static String history(String source,boolean compact,int maximum){
        StringBuilder out=new StringBuilder();String previous="";int count=0;
        for(String line:source.split("\n")){
            Matcher entry=ENTRY.matcher(line);if(!entry.matches())continue;
            String event=info(entry.group(2));if(event==null||event.equals(previous))continue;previous=event;
            String time=compact?entry.group(1).substring(11):entry.group(1);
            if(out.length()>0)out.append(compact?'\n':"\n\n");out.append(time).append("  ").append(event);
            if(++count>=maximum)break;
        }return out.toString();
    }
    public static String metric(String value,boolean enabled,boolean selected){
        if(!enabled)return "未启用";
        if(!selected)return "保留 · 不监测";
        if(value==null||value.isEmpty()||value.contains("等待读取"))return "等待读取";
        if(value.contains("未读清"))return "未读清 · 下轮重试";
        if(value.contains("无可确认")||value.contains("待确认"))return "待确认 · 下轮刷新";
        if(value.contains("空位"))return "空位 · 等待长出";
        if(value.contains("果位已更新"))return "已更新 · 等待重读";
        return value.replace("保守估重","估重").replace(" · 节点检测","");
    }
    /** Floating rows keep every reading and its timestamp together without rounding values. */
    public static String metricLine(String value,boolean enabled,boolean selected){
        return metric(value,enabled,selected).replaceAll("\\s*\\n\\s*"," · ").replaceAll("\\s+"," ").replaceAll("估重\\s*","").trim();
    }
    public static String metricLegend(int capacity){return capacity+" 个果位 · 当前重量 · 成熟度 · 估重"+(capacity>3?" · 上滑":"");}
    public static int[] estimateRange(String line){Matcher kg=KG.matcher(line);if(!kg.find()||!kg.find())return null;return new int[]{kg.start(),kg.end()};}
}

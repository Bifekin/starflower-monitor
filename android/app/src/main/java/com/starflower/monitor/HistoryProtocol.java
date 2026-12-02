package com.starflower.monitor;

import org.json.*;

/** Strict, credential-free history records shared by cache, upload acknowledgements and downloads. */
final class HistoryProtocol {
    static final String[] OUTCOMES={"confirmed","pending","not_removed","uncertain"};
    static final String[] LABELS={"已确认摘取","待确认","未摘下","结果不确定"};
    static String id(String s)throws JSONException{if(!s.matches("[A-Za-z0-9_-]{1,64}"))throw new JSONException("记录编号未确认");return s;}
    static String cursor(String s)throws JSONException{if(!s.matches("[a-f0-9]{32}:[0-9]{1,18}"))throw new JSONException("同步进度未确认");return s;}
    static String name(String s)throws JSONException{if(s.trim().isEmpty()||s.length()>30||s.matches("(?s).*[\\p{Cntrl}].*"))throw new JSONException("植株名称需为1～30字");return s.trim();}
    static double weight(double kg)throws JSONException{if(!Double.isFinite(kg)||kg<0||kg>1e9)throw new JSONException("重量需为0～十亿公斤");return kg;}
    static long time(long at)throws JSONException{if(at<=0||at>System.currentTimeMillis()+300000)throw new JSONException("采摘时间未确认，不能晚于当前时间");return at;}
    static String outcome(String s)throws JSONException{for(String v:OUTCOMES)if(v.equals(s))return s;throw new JSONException("采摘结果未确认");}
    static String note(String value)throws JSONException{if(value==null)throw new JSONException("备注格式不正确");String s=value.replace("\r\n","\n").replace('\r','\n');if(s.codePointCount(0,s.length())>1000)throw new JSONException("备注最多1000字");for(int i=0;i<s.length();i++){char c=s.charAt(i);if((c<32&&c!='\n'&&c!='\t')||c==127)throw new JSONException("备注包含不支持的控制字符");}return s;}
    static String label(String s){for(int i=0;i<OUTCOMES.length;i++)if(OUTCOMES[i].equals(s))return LABELS[i];return "未知";}
    static JSONObject record(JSONObject r)throws JSONException{
        for(String k:new String[]{"recordId","deviceId","plantId"})id(r.getString(k));
        name(r.getString("plantName"));String device=r.getString("deviceName");if(device.length()>60||device.matches("(?s).*[\\p{Cntrl}].*"))throw new JSONException("设备名称未确认");
        weight(r.getDouble("weight"));time(r.getLong("recordedAt"));time(r.getLong("firstRecordedAt"));outcome(r.getString("outcome"));
        if(!r.getString("slot").matches("[ABCD-]")||!r.getString("source").matches("tablet|manual"))throw new JSONException("记录来源未确认");
        if(r.getLong("revision")<0||r.getLong("tabletVersion")<0||r.getLong("attempts")<1)throw new JSONException("记录版本未确认");
        Object remark=r.opt("note");if(remark!=null&&!(remark instanceof String))throw new JSONException("备注格式不正确");r.put("note",note(remark==null?"":(String)remark));
        r.getBoolean("deleted");r.getBoolean("manualOverride");return r;
    }
    static JSONObject values(String plant,double kg,long at,String result)throws JSONException{return new JSONObject().put("plantName",name(plant)).put("weight",weight(kg)).put("recordedAt",time(at)).put("outcome",outcome(result));}
    static JSONObject values(String plant,double kg,long at,String result,String remark)throws JSONException{return values(plant,kg,at,result).put("note",note(remark));}
}

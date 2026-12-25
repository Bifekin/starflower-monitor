package com.starflower.monitor;

import org.json.*;
import java.util.*;

/** Versioned event protocol supporting schema 1 (legacy A~D) and schema 2 (dynamic multi/single fruit + craft events). */
final class FruitAlert {
    static final long TTL=15*60*1000L;

    static String cursor(String value)throws JSONException {
        if(!value.matches("[a-f0-9]{32}:[0-9]{1,18}"))throw new JSONException("Invalid alert cursor");
        return value;
    }

    static JSONObject create(String device,String deviceName,String plant,String name,String slot,double kg,double percent,double estimate,double threshold,long at)throws JSONException {
        return new JSONObject().put("schema",1).put("kind","large_fruit").put("eventId",UUID.randomUUID().toString())
            .put("deviceId",device).put("deviceName",deviceName).put("plantId",plant).put("plantName",name).put("slot",slot)
            .put("weight",kg).put("maturity",percent).put("estimate",estimate).put("threshold",threshold).put("observedAt",at);
    }

    static JSONObject createV2(String device,String deviceName,String plantId,String plantName,String slotLabel,double kg,double percent,double estimate,double threshold,long at)throws JSONException {
        return new JSONObject().put("schema",2).put("kind","large_fruit").put("eventId",UUID.randomUUID().toString())
            .put("deviceId",device).put("deviceName",deviceName).put("plantId",plantId).put("plantName",plantName)
            .put("slot",slotLabel).put("weight",kg).put("maturity",percent).put("estimate",estimate).put("threshold",threshold).put("observedAt",at);
    }

    static JSONObject craftEvent(String device,String deviceName,String kind,String toolName,String title,String message,long at)throws JSONException {
        return new JSONObject().put("schema",2).put("kind",kind).put("eventId",UUID.randomUUID().toString())
            .put("deviceId",device).put("deviceName",deviceName).put("plantId","craft_workshop")
            .put("plantName",toolName==null||toolName.isEmpty()?"自动加工":toolName.substring(0,Math.min(30,toolName.length())))
            .put("slot","加工工坊")
            .put("title",title==null?"自动加工通知":title.substring(0,Math.min(80,title.length())))
            .put("message",message==null?"":message.substring(0,Math.min(200,message.length())))
            .put("observedAt",at);
    }

    static JSONObject node(String device,String deviceName,String plant,String name,String slot,double percent,long at)throws JSONException {
        if(!node(percent))throw new JSONException("Invalid maturity node");
        return new JSONObject().put("schema",1).put("kind","maturity_node").put("eventId",UUID.randomUUID().toString())
            .put("deviceId",device).put("deviceName",deviceName).put("plantId",plant).put("plantName",name).put("slot",slot)
            .put("maturity",percent).put("observedAt",at);
    }

    static boolean node(double p){return p>=9&&p<=99&&p==Math.floor(p)&&((int)p)%10==9;}

    static JSONObject node(String device,String deviceName,String plant,String name,String slot,double kg,double percent,double estimate,long at)throws JSONException {
        return node(device,deviceName,plant,name,slot,percent,at).put("weight",kg).put("estimate",estimate);
    }

    static String text(JSONObject event,String key,int limit)throws JSONException {
        Object raw=event.get(key);if(!(raw instanceof String))throw new JSONException("Invalid text");String value=(String)raw;
        if(value.isEmpty()||value.length()>limit)throw new JSONException("Invalid text");
        for(int i=0;i<value.length();i++)if(Character.isISOControl(value.charAt(i)))throw new JSONException("Invalid text");
        return value;
    }

    static double number(JSONObject event,String key,double max)throws JSONException {
        Object raw=event.get(key);if(!(raw instanceof Number))throw new JSONException("Invalid number");double value=((Number)raw).doubleValue();
        if(!Double.isFinite(value)||value<0||value>max)throw new JSONException("Invalid number");return value;
    }

    static long integer(JSONObject event,String key)throws JSONException {
        Object raw=event.get(key);if(!(raw instanceof Long)&&!(raw instanceof Integer))throw new JSONException("Invalid integer");long value=((Number)raw).longValue();if(value<0)throw new JSONException("Invalid integer");return value;
    }

    static final class Event {
        final String id,deviceId,device,plant,slot,kind,customTitle,customMessage;
        final boolean nodes,craft;
        final double kg,percent,estimate,threshold;
        final long observed,received,sequence;

        Event(JSONObject raw)throws JSONException {
            long schema=integer(raw,"schema");
            kind=raw.getString("kind");
            if((schema!=1&&schema!=2)||!("large_fruit".equals(kind)||"maturity_node".equals(kind)||"craft_done".equals(kind)||"craft_paused".equals(kind))){
                throw new JSONException("Invalid event");
            }
            nodes="maturity_node".equals(kind);
            craft="craft_done".equals(kind)||"craft_paused".equals(kind);
            id=text(raw,"eventId",64);deviceId=text(raw,"deviceId",64);String plantId=text(raw,"plantId",64);
            if(!id.matches("[A-Za-z0-9_-]+")||!deviceId.matches("[A-Za-z0-9_-]+")||!plantId.matches("[A-Za-z0-9_-]+"))throw new JSONException("Invalid identifier");
            device=text(raw,"deviceName",60);plant=text(raw,"plantName",30);
            slot=text(raw,"slot",schema==1?1:24);
            if(schema==1&&!slot.matches("[A-D]"))throw new JSONException("Invalid slot");

            if(craft){
                customTitle=raw.optString("title","自动加工通知");
                customMessage=raw.optString("message","");
                percent=Double.NaN;kg=Double.NaN;estimate=Double.NaN;threshold=Double.NaN;
            }else{
                customTitle="";customMessage="";
                percent=number(raw,"maturity",100);
                if(nodes){
                    if(!node(percent))throw new JSONException("Invalid maturity node");
                    boolean hasWeight=raw.has("weight"),hasEstimate=raw.has("estimate");
                    if(hasWeight!=hasEstimate)throw new JSONException("Incomplete node weight");
                    kg=hasWeight?number(raw,"weight",1e9):Double.NaN;
                    estimate=hasEstimate?number(raw,"estimate",1e12):Double.NaN;
                    threshold=Double.NaN;
                }else{
                    kg=number(raw,"weight",1e9);estimate=number(raw,"estimate",1e12);threshold=number(raw,"threshold",1e12);
                    if(schema==1&&(percent>=100||estimate<=threshold))throw new JSONException("Invalid large fruit");
                    if(schema==2&&estimate<threshold)throw new JSONException("Below threshold");
                }
            }
            observed=integer(raw,"observedAt");received=integer(raw,"receivedAt");sequence=integer(raw,"sequence");
        }

        boolean fresh(long now){return observed<=now+300000&&received<=now+300000&&now-observed<TTL&&now-received<TTL;}

        String title(){
            if(craft)return customTitle.isEmpty()?("自动加工 · "+plant):customTitle;
            return plant+" · "+slot+(nodes?"达到"+(int)percent+"%":"发现大果");
        }

        String body(){
            if(craft)return device+"\n"+customMessage+"\n时间："+LogTime.at(observed);
            String value=nodes?(Double.isFinite(kg)?String.format(Locale.CHINA,"%s\n当前 %.1fkg · %.0f%% · 估重 %.2fkg\n节点提醒",device,kg,percent,estimate):device+"\n成熟度 "+(int)percent+"% · 节点提醒"):String.format(Locale.CHINA,"%s\n当前 %.1fkg · %.0f%% · 估重 %.2fkg\n超过设定 %.1fkg",device,kg,percent,estimate,threshold);
            return value+"\n测算："+LogTime.at(observed);
        }

        String tag(){return "large-fruit:"+deviceId+":"+id;}
    }

    static final class Batch {
        final String cursor;final long now;final boolean reset;final List<Event> events=new ArrayList<>();
        Batch(String json)throws JSONException {
            JSONObject raw=new JSONObject(json);cursor=FruitAlert.cursor(raw.getString("cursor"));now=integer(raw,"serverTime");
            Object flag=raw.get("reset");if(!(flag instanceof Boolean))throw new JSONException("Invalid reset");reset=(Boolean)flag;
            JSONArray list=raw.getJSONArray("alerts");if(list.length()>256)throw new JSONException("Too many alerts");
            long last=-1,head=Long.parseLong(cursor.substring(cursor.indexOf(':')+1));Set<String> ids=new HashSet<>();
            for(int i=0;i<list.length();i++){Event event=new Event(list.getJSONObject(i));if(event.sequence<=last||event.sequence>head||!ids.add(event.tag()))throw new JSONException("Invalid sequence");last=event.sequence;if(event.fresh(now))events.add(event);}
        }
    }
}

package com.starflower.monitor;

import java.math.*;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.*;

/**
 * Immutable parsed view of server relay snapshots.
 * Supports BOTH schema=2 (dynamic multi/single-fruit v2 + Auto Craft + Task Queue)
 * AND schema=1 (legacy fixed-slot plants).
 */
final class ViewerData {
    final long serverAt;
    final List<Device> devices;

    static final class Device {
        final int schema;
        final String id,name,status;
        final long receivedAt;
        final boolean monitoring;
        final List<Plant> plants;
        final List<FruitV2Plant> fruitV2;
        final CraftInfo craft;
        final QueueInfo queue;

        Device(JSONObject o)throws JSONException{
            schema=o.optInt("schema",1);
            id=id(o,"deviceId");
            name=text(o,"deviceName",60);
            status=text(o,"status",180);
            receivedAt=stamp(o,"receivedAt");
            monitoring=bool(o,"monitoring");
            plants=new ArrayList<>();
            JSONArray a=o.optJSONArray("plants");
            if(a!=null){
                if(a.length()>32)throw invalid();
                Set<String> ids=new HashSet<>();
                for(int i=0;i<a.length();i++){
                    Plant p=new Plant(a.getJSONObject(i));
                    if(!ids.add(p.id))throw invalid();
                    plants.add(p);
                }
            }
            fruitV2=new ArrayList<>();
            JSONArray fv2=o.optJSONArray("fruitV2");
            if(fv2!=null){
                if(fv2.length()>64)throw invalid();
                for(int i=0;i<fv2.length();i++){
                    fruitV2.add(new FruitV2Plant(fv2.getJSONObject(i)));
                }
            }
            JSONObject cObj=o.optJSONObject("craft");
            craft=cObj==null?null:new CraftInfo(cObj);
            JSONObject qObj=o.optJSONObject("queue");
            queue=qObj==null?null:new QueueInfo(qObj);
        }
    }

    static final class FruitV2Plant {
        final String id,name,cardType;
        final double thresholdKg;
        final boolean enabled;
        final int cardCount;
        final long lastScanAt;
        final List<FruitV2Item> fruits;

        FruitV2Plant(JSONObject o)throws JSONException{
            id=id(o,"id");
            name=text(o,"name",30);
            cardType="single".equals(o.optString("cardType","multi"))?"single":"multi";
            Double th=number(o,"thresholdKg",1e9);
            thresholdKg=th==null?100.0:th;
            enabled=o.optBoolean("enabled",true);
            cardCount=Math.max(0,o.optInt("cardCount",0));
            lastScanAt=stampOpt(o,"lastScanAt");
            fruits=new ArrayList<>();
            JSONArray arr=o.optJSONArray("fruits");
            if(arr!=null){
                for(int i=0;i<arr.length();i++)fruits.add(new FruitV2Item(arr.getJSONObject(i)));
            }
        }

        boolean isSingle(){return "single".equals(cardType);}
    }

    static final class FruitV2Item {
        final int cardIndex,fruitIndex;
        final String slotLabel,state;
        final Double maturity,weight,estimate;
        final boolean aboveThreshold;
        final long observedAt;

        FruitV2Item(JSONObject o)throws JSONException{
            cardIndex=Math.max(1,o.optInt("cardIndex",1));
            fruitIndex=Math.max(1,o.optInt("fruitIndex",1));
            slotLabel=text(o,"slotLabel",24);
            state=text(o,"state",12);
            maturity=numberOpt(o,"maturity",100);
            weight=numberOpt(o,"weight",1e9);
            estimate=numberOpt(o,"estimate",1e12);
            aboveThreshold=o.optBoolean("aboveThreshold",false);
            observedAt=stampOpt(o,"observedAt");
        }
    }

    static final class CraftInfo {
        final boolean enabled;
        final String toolName,phase,countdown,lastStatus;
        final long nextDueAt;
        final int completedRounds;

        CraftInfo(JSONObject o){
            enabled=o.optBoolean("enabled",false);
            toolName=o.optString("toolName","");
            phase=o.optString("phase","craft");
            nextDueAt=o.optLong("nextDueAt",0);
            completedRounds=o.optInt("completedRounds",0);
            countdown=o.optString("countdown","");
            lastStatus=o.optString("lastStatus","");
        }
    }

    static final class QueueInfo {
        final String policy,policyLabel,currentTask;
        final List<String> items,recent;

        QueueInfo(JSONObject o){
            policy=o.optString("policy","craft_first");
            policyLabel=o.optString("policyLabel","加工优先");
            currentTask=o.optString("currentTask","待命");
            items=readStrList(o.optJSONArray("items"));
            recent=readStrList(o.optJSONArray("recent"));
        }

        private static List<String> readStrList(JSONArray a){
            List<String> out=new ArrayList<>();
            if(a!=null)for(int i=0;i<a.length();i++)out.add(a.optString(i,""));
            return out;
        }
    }

    static final class Plant {
        final String id,name;final boolean enabled,nodes;final int capacity;final List<Fruit> fruits;
        Plant(JSONObject o)throws JSONException{id=id(o,"id");name=text(o,"name",30);enabled=bool(o,"enabled");String mode=text(o,"mode",8);if(!mode.equals("node")&&!mode.equals("weight"))throw invalid();nodes=mode.equals("node");long count=stamp(o,"capacity");if(count<1||count>4)throw invalid();capacity=(int)count;fruits=new ArrayList<>();JSONArray a=o.getJSONArray("fruits");if(a.length()!=capacity)throw invalid();for(int i=0;i<a.length();i++){Fruit f=new Fruit(a.getJSONObject(i));if(!f.slot.equals(String.valueOf((char)('A'+i))))throw invalid();fruits.add(f);}}
    }
    static final class Fruit {
        final String slot,state;final boolean selected;final Double maturity,weight,estimate;final long observedAt;
        Fruit(JSONObject o)throws JSONException{slot=text(o,"slot",1);state=text(o,"state",12);if(!Arrays.asList("unknown","growing","mature","empty","unread","kept","updated").contains(state))throw invalid();selected=bool(o,"selected");maturity=number(o,"maturity",100);weight=number(o,"weight",1e9);estimate=number(o,"estimate",1e12);observedAt=stamp(o,"observedAt");}
        String label(boolean enabled){if(!enabled)return "未启用";if(!selected)return "保留 · 不监测";switch(state){case "empty":return "空位 · 等待长出";case "unread":return "未读清 · 等待下轮";case "updated":return "已采摘 · 等待重读";case "kept":return "保留 · 不监测";case "mature":return "已成熟";case "growing":return "生长中";default:return "等待读取";}}
        boolean numerical(boolean enabled){return enabled&&selected&&(state.equals("growing")||state.equals("mature"));}
        boolean numerical(boolean enabled,boolean nodes){return enabled&&(selected||nodes)&&(state.equals("growing")||state.equals("mature"));}
        String label(boolean enabled,boolean nodes){if(nodes&&enabled&&!selected&&(state.equals("growing")||state.equals("mature")))return "仅比对 · 不提醒";return label(enabled);}
        String[] values(boolean nodes){return new String[]{nodes&&weight==null?null:kg(weight),percent(maturity),nodes&&estimate==null?null:kg(estimate)};}
    }

    private ViewerData(JSONObject root)throws JSONException{
        serverAt=stamp(root,"serverTime");
        if(serverAt==0)throw invalid();
        devices=new ArrayList<>();
        JSONArray a=root.getJSONArray("devices");
        if(a.length()>8)throw invalid();
        Set<String> ids=new HashSet<>();
        for(int i=0;i<a.length();i++){
            Device d=new Device(a.getJSONObject(i));
            if(!ids.add(d.id))throw invalid();
            devices.add(d);
        }
    }

    static ViewerData parse(String json)throws JSONException{
        if(json.length()>ViewerTransport.MAX_BYTES)throw invalid();
        return new ViewerData(new JSONObject(json));
    }

    static String kg(Double n){return n==null?"—":decimal(n)+"kg";}
    static String percent(Double n){return n==null?"—":decimal(n)+"%";}
    private static String decimal(double n){return BigDecimal.valueOf(n).setScale(2,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();}
    static String time(long at){if(at==0)return "尚无更新时间";SimpleDateFormat f=new SimpleDateFormat("MM-dd HH:mm:ss",Locale.CHINA);f.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));return f.format(new Date(at));}
    private static JSONException invalid(){return new JSONException("服务器数据格式未确认");}
    private static String text(JSONObject o,String key,int max)throws JSONException{Object v=o.get(key);if(!(v instanceof String)||((String)v).length()>max||((String)v).matches("(?s).*[\\p{Cntrl}].*"))throw invalid();return (String)v;}
    private static String id(JSONObject o,String key)throws JSONException{String v=text(o,key,64);if(!v.matches("[A-Za-z0-9_-]{1,64}"))throw invalid();return v;}
    private static boolean bool(JSONObject o,String key)throws JSONException{Object v=o.get(key);if(!(v instanceof Boolean))throw invalid();return (Boolean)v;}
    private static long stamp(JSONObject o,String key)throws JSONException{Object v=o.get(key);if(!(v instanceof Number)||!Double.isFinite(((Number)v).doubleValue())||((Number)v).doubleValue()!=((Number)v).longValue()||((Number)v).longValue()<0||((Number)v).doubleValue()>9007199254740991d)throw invalid();return ((Number)v).longValue();}
    private static long stampOpt(JSONObject o,String key)throws JSONException{return o.has(key)&&!o.isNull(key)?stamp(o,key):0;}
    private static Double number(JSONObject o,String key,double max)throws JSONException{Object v=o.get(key);if(v==JSONObject.NULL)return null;if(!(v instanceof Number))throw invalid();double n=((Number)v).doubleValue();if(!Double.isFinite(n)||n<0||n>max)throw invalid();return n;}
    private static Double numberOpt(JSONObject o,String key,double max)throws JSONException{return o.has(key)?number(o,key,max):null;}
}

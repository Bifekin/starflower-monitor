package com.starflower.monitor;

import java.util.*;

/** Plant identity and capacity are data; detection and harvest share the same pipeline. */
public final class PlantProfile {
    public static final PlantProfile STAR=new PlantProfile("star","星球花",3);
    public static final PlantProfile UMBRELLA=new PlantProfile("umbrella","星梦伞",1);
    public static final PlantProfile[] ALL={STAR,UMBRELLA};
    public final String id,name;public final int capacity;
    public PlantProfile(String id,String name,int capacity){
        if(id==null||!(id.equals("star")||id.equals("umbrella")||id.matches("custom_[a-f0-9]{32}")))throw new IllegalArgumentException("植株标识无效");
        if(name==null||name.replaceAll("[\\s\\u3000]+","").isEmpty()||name.trim().length()>30||name.matches("(?s).*[\\p{Cntrl}].*"))throw new IllegalArgumentException("植株名称需为1～30个字符，不能包含换行");
        if(capacity<1||capacity>4)throw new IllegalArgumentException("果位数量须为1～4个");
        this.id=id;this.name=name.trim();this.capacity=capacity;
    }
    public static PlantProfile of(String id){for(PlantProfile p:ALL)if(p.id.equals(id))return p;return STAR;}
    public String[] keys(){List<String> keys=new ArrayList<>();keys.add("plant");for(int i=0;i<capacity;i++)keys.add("fruit_"+(char)('a'+i));Collections.addAll(keys,"toggle","weight_values","basket","manage_exit","manage_entry");return keys.toArray(new String[0]);}
    public String[] slots(){String[] out=new String[capacity];for(int i=0;i<capacity;i++)out[i]=String.valueOf((char)('A'+i));return out;}
    public boolean sameDefinition(PlantProfile p){return p!=null&&id.equals(p.id)&&name.equals(p.name)&&capacity==p.capacity;}
    public String[] labels(){String[] keys=keys(),out=new String[keys.length];for(int i=0;i<keys.length;i++){
        String k=keys[i];String label=k.equals("plant")?name+"名称（确认管理页）":k.equals("toggle")?name+"展开/收起按钮":k.equals("weight_values")?"属性重量数字区域（包含公斤，覆盖上下移动）":k.equals("basket")?"菜篮按钮位置":k.equals("manage_exit")?"退出管理位置（管理页）":k.equals("manage_entry")?"管理入口位置（退出后的页面）":"果实"+k.substring(6).toUpperCase(Locale.ROOT)+"整张卡片或完整空位";
        out[i]="①②③④⑤⑥⑦⑧⑨⑩".substring(i,i+1)+" "+label;
    }return out;}
    public int required(boolean nodes,boolean harvest){return capacity+2+(!nodes&&harvest?2:1);}
    public Set<String> slots(Set<String> stored){Set<String> out=new HashSet<>();for(int i=0;i<capacity;i++){String s=String.valueOf((char)('A'+i));if(stored.contains(s))out.add(s);}return out;}
    public static boolean scoped(String key){return Arrays.asList("regions","width","height","game","nodes","slots","threshold","weight_seconds","node_seconds","auto_harvest","enabled","harvest_review","harvest_inflight","last_vacancy_refresh","calibration_hint","calibration_epoch").contains(key)||key.startsWith("pending_")||key.startsWith("live_")||key.startsWith("reading_");}
    public String storageKey(String key){return id.equals("star")||!scoped(key)?key:"plant_"+id+"_"+key;}
    public boolean owns(String key){return id.equals("star")?scoped(key):key.startsWith("plant_"+id+"_")&&scoped(key.substring(("plant_"+id+"_").length()));}
}

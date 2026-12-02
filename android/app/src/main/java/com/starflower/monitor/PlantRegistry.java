package com.starflower.monitor;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Immutable catalog. A missing preference migrates legacy defaults; a saved empty catalog stays empty. */
public final class PlantRegistry {
    private final List<PlantProfile> plants;
    private PlantRegistry(List<PlantProfile> values){
        Set<String> ids=new HashSet<>(),names=new HashSet<>();
        for(PlantProfile p:values)if(!ids.add(p.id)||!names.add(normalName(p.name)))throw new IllegalArgumentException("植株名称或标识重复");
        plants=Collections.unmodifiableList(new ArrayList<>(values));
    }
    private static String normalName(String name){return name.replaceAll("[\\s\\u3000]+","");}
    public static PlantRegistry decode(String value){
        if(value==null)return new PlantRegistry(Arrays.asList(PlantProfile.STAR,PlantProfile.UMBRELLA));
        List<PlantProfile> out=new ArrayList<>();
        if(!value.isEmpty())for(String row:value.split("\n",-1)){
            String[] fields=row.split("\t",-1);if(fields.length!=3)throw new IllegalArgumentException("植株列表损坏");
            out.add(new PlantProfile(fields[0],new String(Base64.getDecoder().decode(fields[2]),StandardCharsets.UTF_8),Integer.parseInt(fields[1])));
        }
        return new PlantRegistry(out);
    }
    public String encode(){StringJoiner rows=new StringJoiner("\n");for(PlantProfile p:plants)rows.add(p.id+"\t"+p.capacity+"\t"+Base64.getEncoder().encodeToString(p.name.getBytes(StandardCharsets.UTF_8)));return rows.toString();}
    public List<PlantProfile> list(){return plants;}
    public PlantProfile find(String id){for(PlantProfile p:plants)if(p.id.equals(id))return p;return null;}
    public PlantRegistry add(PlantProfile plant){if(find(plant.id)!=null)throw new IllegalArgumentException("植株已经存在");List<PlantProfile> out=new ArrayList<>(plants);out.add(plant);return new PlantRegistry(out);}
    public PlantRegistry update(PlantProfile plant){List<PlantProfile> out=new ArrayList<>(plants);for(int i=0;i<out.size();i++)if(out.get(i).id.equals(plant.id)){out.set(i,plant);return new PlantRegistry(out);}throw new IllegalArgumentException("植株已被删除，请重新打开设置");}
    public PlantRegistry delete(String id){if(find(id)==null)throw new IllegalArgumentException("植株已被删除");List<PlantProfile> out=new ArrayList<>(plants);out.removeIf(p->p.id.equals(id));return new PlantRegistry(out);}
    public static String newId(){return "custom_"+UUID.randomUUID().toString().replace("-","");}
    public String defaultDisplay(){return find("star")!=null?"star":plants.isEmpty()?"":plants.get(0).id;}
}

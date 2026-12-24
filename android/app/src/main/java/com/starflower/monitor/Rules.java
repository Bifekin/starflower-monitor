package com.starflower.monitor;

import java.util.*;
import java.util.regex.*;

public final class Rules {
    private Rules() {}
    private static final Pattern PERCENT=Pattern.compile("^([0-9]+(?:\\.[0-9]+)?)%$");
    private static final Pattern WEIGHT=Pattern.compile("^([0-9]+(?:\\.[0-9]+)?)(公斤|千克|[kK][gG]|斤|克|g)$");
    public static String clean(String s) { return s.replace("％","%").replace("．",".").replaceAll("\\s+",""); }
    public static double percent(String text) {
        Matcher m=PERCENT.matcher(clean(text));
        if(!m.matches()) throw new IllegalArgumentException("成熟度未读清："+text);
        double p=Double.parseDouble(m.group(1));
        if(p<0 || p>100) throw new IllegalArgumentException("成熟度超出范围");
        return p;
    }
    public static double weight(String text) {
        Matcher m=WEIGHT.matcher(clean(text));
        if(!m.matches()) throw new IllegalArgumentException("重量未读清："+text);
        double n=Double.parseDouble(m.group(1));
        String unit=m.group(2);
        return n*(unit.equals("斤")?.5:unit.equals("克")||unit.equals("g")?.001:1);
    }
    public static double maturity(String text) {
        try { return percent(text); } catch(IllegalArgumentException e) { weight(text); return 100; }
    }
    public static double kilograms(String text){
        if(!clean(text).endsWith("公斤"))throw new IllegalArgumentException("未找到带公斤单位的属性重量："+text);
        return weight(text);
    }
    public static double equivalent(double kg,double p) {
        double correction=p<=5?1:0.8;
        return kg*100/Math.min(100,p+correction);
    }
    /** Exact linear growth final weight: currentWeight / (maturityPercent / 100). */
    public static double linearFinalWeight(double kg,double p) {
        if(!Double.isFinite(kg)||kg<=0||!Double.isFinite(p)||p<=0)return Double.NaN;
        if(p>=100)return kg;
        return kg*100.0/p;
    }
    public static boolean node(double p) { return p>=9 && p<=99 && p==Math.floor(p) && ((int)p)%10==9; }
    public static int next(double p) { for(int n=9;n<=99;n+=10) if(n>=p) return n; return -1; }
    public static final class Alerts {
        private final Set<String> sent=new HashSet<>();
        private final Map<String,double[]> observed=new HashMap<>();
        public void observe(String slot,double kg,double percent){
            double[] previous=observed.get(slot);
            if(previous!=null&&(percent<previous[1]||(percent==100&&previous[1]==100&&Double.isFinite(kg)&&kg<previous[0]-.11)))sent.removeIf(key->key.split(":")[1].equals(slot));
            observed.put(slot,new double[]{kg,percent});
        }
        public boolean node(String slot,double p,Set<String> selected) {
            return selected.contains(slot) && Rules.node(p) && sent.add("n:"+slot+":"+(int)p);
        }
        public boolean weight(String slot,double eq,double threshold) { return eq>threshold && sent.add("w:"+slot); }
        public boolean growingWeight(String slot,double eq,double percent,double threshold){return percent>=0&&percent<100&&weight(slot,eq,threshold);}
        public void remap(int[] oldToNew){
            Set<String> movedSent=new HashSet<>();for(String key:sent){String[] parts=key.split(":");int i=parts[1].charAt(0)-'A';if(i>=0&&i<oldToNew.length)parts[1]=HarvestPolicy.slot(oldToNew[i]);movedSent.add(String.join(":",parts));}sent.clear();sent.addAll(movedSent);
            Map<String,double[]> movedObserved=new HashMap<>();for(Map.Entry<String,double[]> item:observed.entrySet()){int i=item.getKey().charAt(0)-'A';movedObserved.put(i>=0&&i<oldToNew.length?HarvestPolicy.slot(oldToNew[i]):item.getKey(),item.getValue());}observed.clear();observed.putAll(movedObserved);
        }
        public void removed(int index,int count){
            Set<String> shifted=new HashSet<>();
            for(String key:sent){String[] parts=key.split(":");int i=parts[1].charAt(0)-'A';if(i==index)continue;if(i>index&&i<count)parts[1]=HarvestPolicy.slot(i-1);shifted.add(String.join(":",parts));}
            sent.clear();sent.addAll(shifted);
            Map<String,double[]> moved=new HashMap<>();
            for(Map.Entry<String,double[]> entry:observed.entrySet()){
                int i=entry.getKey().charAt(0)-'A';if(i==index)continue;
                moved.put(HarvestPolicy.slot(i>index&&i<count?i-1:i),entry.getValue());
            }
            observed.clear();observed.putAll(moved);
        }
    }
}

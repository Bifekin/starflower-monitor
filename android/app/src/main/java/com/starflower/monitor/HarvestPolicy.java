package com.starflower.monitor;

import java.util.*;

/** Permissions follow the original fruit when the game compacts the row. */
public final class HarvestPolicy {
    private final boolean[] allowed,blocked;
    private final long[] retryAfter;
    private final double[] deferredWeight;
    private int scanFrom;
    private boolean uncertain=false;
    public HarvestPolicy(Set<String> selected){this(selected,3);}
    public HarvestPolicy(Set<String> selected,int capacity){
        if(capacity<1||capacity>4)throw new IllegalArgumentException("果位数量须为1～4个");
        allowed=new boolean[capacity];blocked=new boolean[capacity];retryAfter=new long[capacity];deferredWeight=new double[capacity];Arrays.fill(deferredWeight,Double.NaN);scanFrom=capacity-1;freshRead(selected);
    }
    public static String slot(int index){return String.valueOf((char)('A'+index));}
    public Set<String> selected(){Set<String> out=new HashSet<>();for(int i=0;i<allowed.length;i++)if(allowed[i])out.add(slot(i));return out;}
    public boolean allowed(int index){return index>=0&&index<allowed.length&&!uncertain&&allowed[index]&&!blocked[index];}
    public int next(List<Card> cards,boolean enabled,boolean nodes,boolean complete){
        if(!enabled||nodes||!complete||uncertain)return -1;
        for(int i=cards.size()-1;i>=0;i--)if(allowed(i)&&cards.get(i).percent==100)return i;
        return -1;
    }
    public void noChange(int index){blocked[index]=true;}
    public void uncertain(){uncertain=true;}
    /** A new live scan replaces an uncertain old result; game locks protect retained fruit. */
    public void freshRead(Set<String> selected){
        uncertain=false;
        for(int i=0;i<allowed.length;i++){allowed[i]=selected.contains(slot(i));blocked[i]=false;}
    }
    public int nextMature(List<Card> cards,double[] weights,boolean enabled,boolean nodes,long now){
        if(!enabled||nodes||uncertain||cards.isEmpty()||cards.size()>allowed.length||weights.length<cards.size())return -1;
        for(int offset=0;offset<cards.size();offset++){
            int i=Math.floorMod(Math.min(scanFrom,cards.size()-1)-offset,cards.size());Card card=cards.get(i);
            if(!allowed(i)||card.percent!=100||!Double.isFinite(card.ripeWeight)||!Double.isFinite(weights[i]))continue;
            if(now<retryAfter[i]&&Double.isFinite(deferredWeight[i])&&Math.abs(card.ripeWeight-deferredWeight[i])<=.11)continue;
            return i;
        }
        return -1;
    }
    public void defer(int index,double kg,long now,long interval){
        deferredWeight[index]=kg;retryAfter[index]=now+Math.max(1000,interval);scanFrom=index-1;
        if(scanFrom<0)scanFrom=allowed.length-1;
    }
    public static boolean targetUnchanged(List<Card> before,List<Card> after,int index){
        if(before.size()!=after.size()||index<0||index>=before.size())return false;
        Card a=before.get(index),b=after.get(index);
        return a.percent==100&&b.percent==100&&Double.isFinite(a.ripeWeight)&&Double.isFinite(b.ripeWeight)&&Math.abs(a.ripeWeight-b.ripeWeight)<=.11;
    }
    public void removed(int index,int count){
        boolean replacement=allowed[index];
        for(int i=index;i<count-1;i++){allowed[i]=allowed[i+1];blocked[i]=blocked[i+1];retryAfter[i]=retryAfter[i+1];deferredWeight[i]=deferredWeight[i+1];}
        allowed[count-1]=replacement;blocked[count-1]=false;retryAfter[count-1]=0;deferredWeight[count-1]=Double.NaN;scanFrom=allowed.length-1;
    }
    public static final class Card {
        public final double percent,ripeWeight;
        public Card(double p,double kg){percent=p;ripeWeight=kg;}
    }
    private static boolean same(Card before,Card after){
        if(Double.isNaN(before.percent)&&Double.isNaN(after.percent))return true;
        if(before.percent==100)return after.percent==100&&Double.isFinite(before.ripeWeight)&&Double.isFinite(after.ripeWeight)&&Math.abs(before.ripeWeight-after.ripeWeight)<.011;
        return after.percent>=before.percent&&after.percent<=before.percent+1&&after.percent<100;
    }
    public static boolean unchanged(List<Card> before,List<Card> after){
        if(before.size()!=after.size())return false;
        for(int i=0;i<before.size();i++)if(!same(before.get(i),after.get(i)))return false;
        return true;
    }
    public static boolean confirmedRemoval(List<Card> before,List<Card> after,int index){
        if(index<0||index>=before.size()||before.get(index).percent!=100||after.size()<before.size()-1||after.size()>before.size())return false;
        for(int i=0;i<before.size()-1;i++)if(!same(before.get(i<index?i:i+1),after.get(i)))return false;
        return after.size()==before.size()-1||after.get(after.size()-1).percent<100;
    }
}

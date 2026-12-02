package com.starflower.monitor;

import java.util.*;

/** Conservative permutation matching under the user's at-most-one extra gain assumption. */
public final class NodeTracker {
    // Display rounding and a small residual tolerance; progress truncation is handled separately.
    private static final double KG_ERROR=.11, RELATIVE_TOLERANCE=.03, MIN_TOLERANCE=.5;
    public static final class Sample {
        public final double kg,percent,estimate;
        public final double low,high;
        public Sample(double kg,double percent){
            if(!Double.isFinite(kg)||kg<0||!Double.isFinite(percent)||percent<0||percent>100)throw new IllegalArgumentException("Invalid node sample");
            this.kg=kg;this.percent=percent;estimate=Rules.equivalent(kg,percent);
            // At displayed p%, true progress lies in [p,p+1), except mature fruit.
            low=Math.max(0,kg-KG_ERROR)*100/Math.min(100,percent+1);
            high=percent==0?Double.POSITIVE_INFINITY:(kg+KG_ERROR)*100/percent;
        }
    }
    public static final class Decision {
        public final int[] oldToNew;public final boolean moved;public final String reason;
        Decision(int[] map,String reason){oldToNew=map.clone();this.reason=reason;boolean changed=false;for(int i=0;i<map.length;i++)changed|=map[i]!=i;moved=changed;}
        public Set<String> selected(Set<String> previous){Set<String> out=new HashSet<>();for(String slot:previous){int i=slot.charAt(0)-'A';if(i>=0&&i<oldToNew.length)out.add(HarvestPolicy.slot(oldToNew[i]));}return out;}
        public String changes(){StringJoiner out=new StringJoiner("、");for(int i=0;i<oldToNew.length;i++)if(oldToNew[i]!=i)out.add(HarvestPolicy.slot(i)+"→"+HarvestPolicy.slot(oldToNew[i]));return out.toString();}
    }
    private Sample[] previous;
    public void reset(){previous=null;}
    public Decision observe(Sample[] current,boolean complete){
        if(current.length<1||current.length>4)throw new IllegalArgumentException("Invalid capacity");
        int[] identity=identity(current.length);
        if(!complete){reset();return new Decision(identity,"incomplete");}
        Sample[] before=previous;previous=current.clone();
        if(before==null||before.length!=current.length)return new Decision(identity,"baseline");
        int n=count(current);if(n<0||count(before)!=n)return new Decision(identity,"count_changed");
        if(n<=1)return new Decision(identity,"same_slot");
        List<int[]> candidates=new ArrayList<>();permutations(before,current,n,0,0,new int[n],new boolean[n],candidates);
        if(candidates.size()!=1)return new Decision(identity,candidates.isEmpty()?"multiple_gains_or_changed":"ambiguous");
        int[] candidate=candidates.get(0);for(int i=0;i<n;i++)identity[i]=candidate[i];
        return new Decision(identity,"unique");
    }
    private static int[] identity(int n){int[] map=new int[n];for(int i=0;i<n;i++)map[i]=i;return map;}
    private static int count(Sample[] values){int count=0;boolean empty=false;for(Sample value:values){if(value==null)empty=true;else{if(empty)return -1;count++;}}return count;}
    private static int pair(Sample before,Sample after){
        if(after.percent<before.percent)return -1;
        double tolerance=Math.max(MIN_TOLERANCE,before.estimate*RELATIVE_TOLERANCE);
        if(after.high+tolerance<before.low)return -1;
        return after.low>before.high+tolerance?1:0;
    }
    public static boolean clearlyIncreased(Sample before,Sample after){return pair(before,after)==1;}
    private static void permutations(Sample[] before,Sample[] after,int n,int old,int gains,int[] map,boolean[] used,List<int[]> candidates){
        if(candidates.size()>1)return; // Only a unique mapping may move a tracked target.
        if(old==n){candidates.add(map.clone());return;}
        for(int next=0;next<n;next++)if(!used[next]){
            int extra=pair(before[old],after[next]);if(extra<0||gains+extra>1)continue;
            map[old]=next;used[next]=true;permutations(before,after,n,old+1,gains+extra,map,used,candidates);used[next]=false;
        }
    }
}

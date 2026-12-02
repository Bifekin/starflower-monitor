package com.starflower.monitor;

import java.util.List;

/** Clicking a card refreshes its cached maturity, which can jump by more than 1%. */
public final class ReadPolicy {
    private ReadPolicy() {}
    public static boolean advances(List<HarvestPolicy.Card> before,List<HarvestPolicy.Card> after){
        if(before.size()!=after.size())return false;
        for(int i=0;i<before.size();i++){
            HarvestPolicy.Card a=before.get(i),b=after.get(i);
            if(Double.isNaN(a.percent)&&Double.isNaN(b.percent))continue; // Unchecked: presence only.
            if(!Double.isFinite(b.percent)||b.percent<a.percent||b.percent>100)return false;
            if(a.percent==100&&(!Double.isFinite(a.ripeWeight)||!Double.isFinite(b.ripeWeight)||b.ripeWeight<a.ripeWeight-.11))return false;
        }
        return true;
    }
    public static int selectedCount(List<HarvestPolicy.Card> cards){int n=0;for(HarvestPolicy.Card c:cards)if(Double.isFinite(c.percent))n++;return n;}
    public static boolean targetAdvances(List<HarvestPolicy.Card> before,List<HarvestPolicy.Card> after,int index){
        if(before.size()!=after.size()||index<0||index>=after.size())return false;
        HarvestPolicy.Card a=before.get(index),b=after.get(index);
        if(!Double.isFinite(b.percent)||b.percent<0||b.percent>100)return false;
        if(!Double.isFinite(a.percent))return true;
        if(b.percent<a.percent)return false;
        return a.percent!=100||(Double.isFinite(b.ripeWeight)&&Double.isFinite(a.ripeWeight)&&b.ripeWeight>=a.ripeWeight-.11);
    }
    public static boolean harvestTargetStable(List<HarvestPolicy.Card> observed,List<HarvestPolicy.Card> confirmed,int index){
        if(index<0||index>=observed.size()||!advances(observed,confirmed))return false;
        HarvestPolicy.Card before=observed.get(index),after=confirmed.get(index);
        return before.percent==100&&after.percent==100&&Double.isFinite(before.ripeWeight)&&Double.isFinite(after.ripeWeight)&&Math.abs(before.ripeWeight-after.ripeWeight)<=.11;
    }
    public static boolean selectedUnchanged(List<HarvestPolicy.Card> observed,List<HarvestPolicy.Card> confirmed){
        if(observed.size()!=confirmed.size())return false;
        for(int i=0;i<observed.size();i++){
            HarvestPolicy.Card a=observed.get(i),b=confirmed.get(i);
            if(Double.isNaN(a.percent))continue;
            if(a.percent!=b.percent)return false;
            if(a.percent==100&&(!Double.isFinite(a.ripeWeight)||!Double.isFinite(b.ripeWeight)||Math.abs(a.ripeWeight-b.ripeWeight)>.11))return false;
        }
        return true;
    }
}

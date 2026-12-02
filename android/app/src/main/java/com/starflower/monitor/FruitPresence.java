package com.starflower.monitor;

import java.util.Set;

/** Unknown pixels are not proof that a fruit exists. Keep absence separate from unread labels. */
public final class FruitPresence {
    public static final int UNKNOWN=-1,EMPTY=0,PRESENT=1,OBSCURED=2;
    public enum Action {EMPTY,UNCONFIRMED,READ,RETRY_LABEL}
    private FruitPresence(){}
    public static int resolve(int visual,boolean clearLabel){return clearLabel?PRESENT:visual;}
    public static Action action(int presence,double percent){
        if(presence==EMPTY)return Action.EMPTY;
        if(presence==OBSCURED)return Action.RETRY_LABEL;
        if(presence!=PRESENT)return Action.UNCONFIRMED;
        return Double.isFinite(percent)&&percent>=0&&percent<=100?Action.READ:Action.RETRY_LABEL;
    }
    public static int refreshCount(int[] presence,Set<String> chosen){
        int count=0;for(int i=0;i<presence.length;i++){
            if(presence[i]==PRESENT||presence[i]==OBSCURED||(presence[i]==UNKNOWN&&!chosen.contains(String.valueOf((char)('A'+i)))))count++;
        }return count;
    }
    public static boolean allEmpty(int[] presence){for(int p:presence)if(p!=EMPTY)return false;return true;}
}

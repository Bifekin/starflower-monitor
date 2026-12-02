package com.starflower.monitor;

/** Existing cards refresh when clicked. Only a vacancy requires reopening management. */
public final class RefreshPolicy {
    private RefreshPolicy() {}
    public static boolean due(int fruitCount,boolean navigationReady,long now,long lastAttempt,long interval){
        return due(fruitCount,3,navigationReady,now,lastAttempt,interval);
    }
    public static boolean due(int fruitCount,int capacity,boolean navigationReady,long now,long lastAttempt,long interval){return fruitCount>=0&&fruitCount<capacity&&navigationReady&&(lastAttempt<0||now-lastAttempt>=Math.max(5000,interval));}
}

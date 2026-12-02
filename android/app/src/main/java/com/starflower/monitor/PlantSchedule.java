package com.starflower.monitor;

/** A failure retries only that plant; other due plants remain runnable. */
public final class PlantSchedule {
    private PlantSchedule(){}
    public static int next(long[] due){int result=-1;for(int i=0;i<due.length;i++)if(result<0||due[i]<due[result])result=i;return result;}
    public static long after(long started,long ended,long interval,boolean success,boolean fresh){return fresh?ended+500:success?Math.max(ended+500,started+interval):ended+2000;}
}

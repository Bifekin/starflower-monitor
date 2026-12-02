package com.starflower.monitor;

/** App-wide management-page outage state, timed with a monotonic clock. */
public final class ManagementWatch {
    public static final long GRACE=3*60_000L, STEP=5*60_000L, FAST=2_000L;
    public static final class Unavailable extends IllegalStateException {
        public Unavailable(String reason){super(reason);}
    }
    public static final class State {
        public final boolean active,noticeHandled;
        public final long missingMillis,remainingMillis;
        public final int step;
        public State(boolean active,long missingMillis,int step,long remainingMillis,boolean noticeHandled){
            this.active=active;this.missingMillis=missingMillis;this.step=step;this.remainingMillis=remainingMillis;this.noticeHandled=noticeHandled;
        }
    }
    private boolean active,noticeHandled;
    private long firstMissing,nextCheck;
    private int step;
    public boolean active(){return active;}
    public boolean backingOff(){return active&&step>0;}
    public long missingMillis(long now){return active?Math.max(0,now-firstMissing):0;}
    public long remaining(long now){return active?Math.max(0,nextCheck-now):0;}
    public boolean due(long now){return remaining(now)==0;}
    public long missing(long now){
        if(active&&!due(now))return remaining(now);
        if(!active){active=true;firstMissing=now;}
        long wait=FAST;
        if(missingMillis(now)>=GRACE){
            if(step<Integer.MAX_VALUE)step++;
            wait=step*STEP;
        }
        nextCheck=now+Math.min(wait,Long.MAX_VALUE-now);
        return wait;
    }
    public boolean takeNotice(boolean configured){
        if(!backingOff()||noticeHandled||!configured)return false;
        noticeHandled=true;return true;
    }
    public boolean seen(){
        boolean recovered=active;active=false;noticeHandled=false;firstMissing=nextCheck=0;step=0;return recovered;
    }
    public void checkNow(long now){if(active)nextCheck=now;}
    public State state(long now){return new State(active,missingMillis(now),step,remaining(now),noticeHandled);}
    public static ManagementWatch restore(long now,long awayMillis,State saved){
        ManagementWatch watch=new ManagementWatch();
        if(saved.active){
            long away=Math.min(Long.MAX_VALUE/4,Math.max(0,awayMillis));
            long duration=Math.min(Long.MAX_VALUE/4,Math.max(0,saved.missingMillis));
            watch.active=true;watch.firstMissing=now-duration-away;
            watch.step=Math.max(0,saved.step);watch.noticeHandled=saved.noticeHandled;
            long remaining=Math.max(0,Math.min(Long.MAX_VALUE/4,saved.remainingMillis)-away);
            watch.nextCheck=now+Math.min(remaining,Long.MAX_VALUE-now);
        }
        return watch;
    }
    public static boolean unavailable(Throwable error){
        for(int i=0;error!=null&&i<16;i++,error=error.getCause())if(error instanceof Unavailable)return true;
        return false;
    }
}

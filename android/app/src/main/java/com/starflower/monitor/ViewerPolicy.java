package com.starflower.monitor;

/** Monotonic freshness and foreground request generations, independent of the phone clock. */
final class ViewerPolicy {
    private boolean active;private long generation;
    void resume(){active=true;generation++;}
    void pause(){active=false;generation++;}
    long request(){return ++generation;}
    boolean accepts(long request){return active&&generation==request;}
    static long delay(int failures){return 15000L*(1L<<Math.max(0,Math.min(3,failures)));}
    static long serverNow(long serverAt,long fetchedElapsed,long elapsed){return serverAt+Math.max(0,elapsed-fetchedElapsed);}
    static boolean online(long received,long now){return received>0&&now>=received&&now-received<180000;}
}

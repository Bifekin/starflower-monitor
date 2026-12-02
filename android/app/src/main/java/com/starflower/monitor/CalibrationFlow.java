package com.starflower.monitor;

/** One explicit capture request at a time; stale callbacks cannot replace a newer result. */
public final class CalibrationFlow {
    public enum Stage { IDLE, CAPTURING, READY, OPEN, FAILED }
    private Stage stage=Stage.IDLE;
    private long sequence=0;
    public synchronized long begin() {
        if(stage==Stage.CAPTURING||stage==Stage.OPEN)return -1;
        stage=Stage.CAPTURING;return ++sequence;
    }
    public synchronized boolean current(long token) {return sequence==token&&stage==Stage.CAPTURING;}
    public synchronized boolean ready(long token) {if(!current(token))return false;stage=Stage.READY;return true;}
    public synchronized boolean isReady(long token) {return sequence==token&&stage==Stage.READY;}
    public synchronized boolean failed(long token) {if(!current(token))return false;stage=Stage.FAILED;return true;}
    public synchronized boolean opened() {if(stage==Stage.CAPTURING)return false;stage=Stage.OPEN;return true;}
    public synchronized void closed(boolean pending) {stage=pending?Stage.READY:Stage.IDLE;}
    public synchronized void cancelCapture() {if(stage==Stage.CAPTURING||stage==Stage.READY){++sequence;stage=Stage.IDLE;}}
    public synchronized Stage stage() {return stage;}
    public synchronized boolean busy() {return stage==Stage.CAPTURING||stage==Stage.OPEN;}
}

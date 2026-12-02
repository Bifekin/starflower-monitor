package com.starflower.monitor;

/** The game toggles details on a repeated card click. Refresh once, then ensure selection. */
public final class SelectionFlow {
    private final boolean refresh;private int taps;
    public SelectionFlow(boolean refresh){this.refresh=refresh;}
    public boolean tap(boolean selected){
        if(selected&&(!refresh||taps>0))return false;
        if(taps>=2)throw new IllegalArgumentException("再次点击后仍未确认果实选中，稍后重试");
        taps++;return true;
    }
}

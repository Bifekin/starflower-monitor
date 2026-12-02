package com.starflower.monitor;

import android.view.View;
import android.view.WindowManager;

/** Own a registered window, including the interval before its first attachment. */
final class OverlayWindow {
    private View view;
    boolean present(){return view!=null&&view.getParent()!=null;}
    void add(WindowManager windows,View candidate,WindowManager.LayoutParams params){
        if(view!=null)throw new IllegalStateException("旧浮窗尚未移除");
        view=candidate;
        try{windows.addView(candidate,params);}
        catch(RuntimeException e){if(candidate.getParent()==null)view=null;throw e;}
    }
    void remove(WindowManager windows){
        if(view==null)return;
        try{windows.removeViewImmediate(view);}
        catch(IllegalArgumentException e){if(view.getParent()!=null)throw e;}
        // Keep ownership when removal fails, so a retry cannot create an orphan.
        if(view.getParent()!=null)throw new IllegalStateException("旧浮窗仍在窗口管理器中");
        view=null;
    }
}

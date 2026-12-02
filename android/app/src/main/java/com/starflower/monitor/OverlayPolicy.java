package com.starflower.monitor;
import android.graphics.Rect;

/** Controls stay reachable even when the accessibility window list is empty. */
public final class OverlayPolicy {
    private OverlayPolicy(){}
    /** A hidden/detached toolbar has no screen bounds. Keep the last valid anchor. */
    public static Rect anchor(Rect previous,Rect current){return current==null?previous:new Rect(current);}
    /** Keep a resized or manually positioned dashboard from covering its controls. */
    public static Rect avoidToolbar(Rect panel,Rect toolbar,int width,int height,int gap){
        int w=panel.width(),h=panel.height();
        int x=Math.max(0,Math.min(panel.left,width-w)),y=Math.max(0,Math.min(panel.top,height-h));
        Rect result=new Rect(x,y,x+w,y+h);
        if(toolbar==null||!Rect.intersects(result,toolbar))return result;
        if(toolbar.top-h-gap>=0)y=toolbar.top-h-gap;
        else if(toolbar.bottom+gap+h<=height)y=toolbar.bottom+gap;
        else if(toolbar.right+gap+w<=width)x=toolbar.right+gap;
        else if(toolbar.left-w-gap>=0)x=toolbar.left-w-gap;
        return new Rect(x,y,x+w,y+h);
    }
    /** Find the nearest fitting position clear of all protected screen regions. */
    public static Rect avoidRegions(Rect panel,int width,int height,int gap,Rect... protectedRegions){
        int w=panel.width(),h=panel.height(),maxX=Math.max(0,width-w),maxY=Math.max(0,height-h);
        int ox=Math.max(0,Math.min(panel.left,maxX)),oy=Math.max(0,Math.min(panel.top,maxY));
        java.util.List<Integer> xs=new java.util.ArrayList<>(),ys=new java.util.ArrayList<>();
        xs.add(ox);xs.add(0);xs.add(maxX);ys.add(oy);ys.add(0);ys.add(maxY);
        for(Rect r:protectedRegions)if(r!=null){xs.add(r.left-w-gap);xs.add(r.right+gap);ys.add(r.top-h-gap);ys.add(r.bottom+gap);}
        Rect best=new Rect(ox,oy,ox+w,oy+h);long distance=Long.MAX_VALUE;
        for(int x:xs)for(int y:ys){
            if(x<0||x>maxX||y<0||y>maxY)continue;
            Rect candidate=new Rect(x,y,x+w,y+h);boolean clear=true;
            for(Rect r:protectedRegions)if(r!=null&&candidate.left<r.right+gap&&r.left-gap<candidate.right&&candidate.top<r.bottom+gap&&r.top-gap<candidate.bottom){clear=false;break;}
            if(clear){long dx=x-ox,dy=y-oy,score=dx*dx+dy*dy;if(score<distance){distance=score;best=candidate;}}
        }
        return best;
    }
    public static boolean visible(boolean connected,boolean locked,boolean capturing,boolean tapping,boolean calibrating,boolean settingsPage,boolean preview){
        return connected&&!locked&&!calibrating&&(!settingsPage||preview);
    }
    public static boolean clear(Rect target,Rect... overlays){for(Rect overlay:overlays)if(overlay!=null&&Rect.intersects(target,overlay))return false;return true;}
}

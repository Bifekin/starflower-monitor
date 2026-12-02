package com.starflower.monitor;

import android.graphics.Rect;

/** Image-coordinate rectangle editing, independent of canvas zoom and pan. */
public final class CornerRect {
    public int hit(Rect r,float x,float y,float radius) {
        if(r==null)return 0;
        radius=Math.min(radius,Math.min(r.width(),r.height())*.35f);
        int[] xs={r.left,r.right,r.left,r.right},ys={r.top,r.top,r.bottom,r.bottom};
        double best=radius*radius;int corner=0;
        for(int i=0;i<4;i++){double d=(x-xs[i])*(x-xs[i])+(y-ys[i])*(y-ys[i]);if(d<=best){best=d;corner=i+2;}}
        return corner!=0?corner:r.contains((int)x,(int)y)?1:0;
    }
    public Rect drag(Rect r,int action,float startX,float startY,float x,float y,int w,int h) {
        int dx=Math.round(x-startX),dy=Math.round(y-startY);
        if(r!=null&&action==1){dx=Math.max(-r.left,Math.min(w-r.right,dx));dy=Math.max(-r.top,Math.min(h-r.bottom,dy));return new Rect(r.left+dx,r.top+dy,r.right+dx,r.bottom+dy);}
        int l=Math.round(Math.min(startX,x)),t=Math.round(Math.min(startY,y)),right=Math.round(Math.max(startX,x)),bottom=Math.round(Math.max(startY,y));
        if(r!=null&&action>=2){
            l=(action==2||action==4)?Math.min(r.right-9,Math.round(x)):r.left;
            right=(action==3||action==5)?Math.max(r.left+9,Math.round(x)):r.right;
            t=(action==2||action==3)?Math.min(r.bottom-9,Math.round(y)):r.top;
            bottom=(action==4||action==5)?Math.max(r.top+9,Math.round(y)):r.bottom;
        }
        return new Rect(Math.max(0,l),Math.max(0,t),Math.min(w,right),Math.min(h,bottom));
    }
}

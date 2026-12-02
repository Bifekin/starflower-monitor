package com.starflower.monitor;

import android.graphics.*;

public final class FrameOps {
    private FrameOps() {}
    public static Rect textContext(Rect r,int width,int height){
        int x=Math.max(3,r.height()/3),y=Math.max(3,r.height()/4);
        return new Rect(Math.max(0,r.left-x),Math.max(0,r.top-y),Math.min(width,r.right+x),Math.min(height,r.bottom+y));
    }
    public static Bitmap crop(Bitmap image,Rect rect) {
        if(rect==null || rect.left<0 || rect.top<0 || rect.right>image.getWidth() || rect.bottom>image.getHeight() || rect.width()<3 || rect.height()<3)
            throw new IllegalArgumentException("标定位置超出画面，请重新标定");
        Bitmap crop=Bitmap.createBitmap(image,rect.left,rect.top,rect.width(),rect.height());
        // Android may return image itself for a full-image crop; callers own and recycle crops.
        return crop==image?image.copy(Bitmap.Config.ARGB_8888,false):crop;
    }
    public static int[] pixels(Bitmap image) {int[] out=new int[image.getWidth()*image.getHeight()];image.getPixels(out,0,image.getWidth(),0,0,image.getWidth(),image.getHeight());return out;}
    public static int expansion(Bitmap button){return ToggleVision.direction(pixels(button),button.getWidth(),button.getHeight());}
    private static double gray(int color) {return (((color>>16)&255)*.299+((color>>8)&255)*.587+(color&255)*.114);}
    public static double similarity(Bitmap a,Bitmap template) {
        Bitmap b=Bitmap.createScaledBitmap(a,template.getWidth(),template.getHeight(),true);
        int[] pa=pixels(b),pb=pixels(template);double sa=0,sb=0,aa=0,bb=0,ab=0;
        for(int i=0;i<pa.length;i++) {double x=gray(pa[i]),y=gray(pb[i]);sa+=x;sb+=y;aa+=x*x;bb+=y*y;ab+=x*y;}
        if(b!=a)b.recycle();double n=pa.length;return (ab-sa*sb/n)/Math.sqrt(Math.max(1e-8,(aa-sa*sa/n)*(bb-sb*sb/n)));
    }
    /** 1 confirmed card, 0 confirmed white empty position, -1 unknown. */
    public static int presence(Bitmap card,Bitmap marker) {
        Bitmap normalized=Bitmap.createScaledBitmap(card,83,82,true),small=Bitmap.createScaledBitmap(marker,49,29,true);
        int[] p=pixels(normalized),q=pixels(small);double[] centered=new double[q.length];double mean=0,var=0;
        for(int c:q)mean+=gray(c);mean/=q.length;
        for(int i=0;i<q.length;i++){centered[i]=gray(q[i])-mean;var+=centered[i]*centered[i];}
        double best=-1;
        for(int y=10;y+29<=68;y+=2) for(int x=4;x+49<=79;x+=2) {
            double sum=0,square=0,dot=0;
            for(int ty=0;ty<29;ty++) for(int tx=0;tx<49;tx++) {double v=gray(p[(y+ty)*83+x+tx]);sum+=v;square+=v*v;dot+=v*centered[ty*49+tx];}
            best=Math.max(best,dot/Math.sqrt(Math.max(1e-8,var*(square-sum*sum/q.length))));
        }
        int blank=0,total=0;
        for(int y=10;y<77;y++)for(int x=5;x<78;x++) {
            int c=p[y*83+x],r=(c>>16)&255,g=(c>>8)&255,b=c&255;
            if(Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<25 && (r+g+b)/3>205)blank++;total++;
        }
        if(normalized!=card)normalized.recycle();small.recycle();
        return best>=.73?1:best<.52 && blank/(double)total>=.96?0:-1;
    }
    public static double selected(Bitmap card) {
        Bitmap image=Bitmap.createScaledBitmap(card,166,163,true);int[] p=pixels(image);int yellow=0,total=0;
        for(int y=0;y<163;y++)for(int x=0;x<166;x++)if(x<13||x>=153||y<13||y>=150) {
            int c=p[y*166+x],r=(c>>16)&255,g=(c>>8)&255,b=c&255;
            if(r>175&&g>145&&b<145&&r>b*1.35&&g>b*1.25)yellow++;total++;
        }
        if(image!=card)image.recycle();return yellow/(double)total;
    }
    /** Include a narrow margin so a tight hand-drawn crop cannot clip the selection outline. */
    public static Rect selectionRegion(Rect card,int width,int height){
        int x=Math.max(3,Math.round(card.width()*.08f)),y=Math.max(3,Math.round(card.height()*.08f));
        return new Rect(Math.max(0,card.left-x),Math.max(0,card.top-y),Math.min(width,card.right+x),Math.min(height,card.bottom+y));
    }
    public static boolean selectedCard(Bitmap frame,Rect card){
        Bitmap context=crop(frame,selectionRegion(card,frame.getWidth(),frame.getHeight()));
        Bitmap normalized=null;
        try{normalized=Bitmap.createScaledBitmap(context,200,200,true);return SelectionVision.selected(pixels(normalized),normalized.getWidth(),normalized.getHeight());}
        finally{if(normalized!=null&&normalized!=context)normalized.recycle();context.recycle();}
    }
}

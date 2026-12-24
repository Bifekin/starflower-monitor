package com.starflower.monitor;

import android.graphics.*;

public final class FrameOps {
    private FrameOps() {}
    private static volatile Bitmap cachedMarkerRef;
    private static volatile float[] cachedMarkerCentered;
    private static volatile double cachedMarkerVar;
    private static final Object MARKER_LOCK=new Object();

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
    private static float gray(int color) {return (((color>>16)&255)*.299f+((color>>8)&255)*.587f+(color&255)*.114f);}
    /** Fast mean absolute channel difference between two same-sized ARGB buffers (0..255). */
    public static double meanAbsDiff(int[] a,int[] b) {
        if(a==null||b==null||a.length!=b.length||a.length==0)return 255.0;
        long total=0;
        int step=a.length>4096?2:1,samples=0;
        for(int i=0;i<a.length;i+=step){
            int pa=a[i],pb=b[i];
            if(pa!=pb){
                total+=Math.abs(((pa>>16)&255)-((pb>>16)&255))
                     +Math.abs(((pa>>8)&255)-((pb>>8)&255))
                     +Math.abs((pa&255)-(pb&255));
            }
            samples++;
        }
        return total/(3.0*samples);
    }
    private static float[] markerTemplate(Bitmap marker) {
        if(cachedMarkerRef==marker&&cachedMarkerCentered!=null)return cachedMarkerCentered;
        synchronized(MARKER_LOCK){
            if(cachedMarkerRef==marker&&cachedMarkerCentered!=null)return cachedMarkerCentered;
            Bitmap small=Bitmap.createScaledBitmap(marker,49,29,true);
            int[] q=pixels(small);
            if(small!=marker)small.recycle();
            float[] centered=new float[q.length];
            double mean=0,var=0;
            for(int c:q)mean+=gray(c);
            mean/=q.length;
            for(int i=0;i<q.length;i++){
                float diff=(float)(gray(q[i])-mean);
                centered[i]=diff;
                var+=diff*diff;
            }
            cachedMarkerVar=var;
            cachedMarkerCentered=centered;
            cachedMarkerRef=marker;
            return centered;
        }
    }
    /** 1 confirmed card, 0 confirmed white empty position, -1 unknown. */
    public static int presence(Bitmap card,Bitmap marker) {
        final int W=83,H=82,TW=49,TH=29,TN=TW*TH;
        float[] centered=markerTemplate(marker);
        double var=cachedMarkerVar;
        Bitmap normalized=Bitmap.createScaledBitmap(card,W,H,true);
        int[] p=pixels(normalized);
        if(normalized!=card)normalized.recycle();
        // Precompute grayscale + 2D integral tables for O(1) window sum and sum-of-squares.
        float[] g=new float[W*H];
        double[] intSum=new double[(W+1)*(H+1)];
        double[] intSq=new double[(W+1)*(H+1)];
        int blank=0,total=0;
        for(int y=0;y<H;y++){
            double rowSum=0,rowSq=0;
            int rowOff=y*W,iRow=(y+1)*(W+1),prevRow=y*(W+1);
            for(int x=0;x<W;x++){
                int c=p[rowOff+x];
                int r=(c>>16)&255,gr=(c>>8)&255,b=c&255;
                float gv=r*.299f+gr*.587f+b*.114f;
                g[rowOff+x]=gv;
                rowSum+=gv;rowSq+=gv*(double)gv;
                intSum[iRow+x+1]=intSum[prevRow+x+1]+rowSum;
                intSq[iRow+x+1]=intSq[prevRow+x+1]+rowSq;
                if(y>=10&&y<77&&x>=5&&x<78){
                    if(Math.max(r,Math.max(gr,b))-Math.min(r,Math.min(gr,b))<25&&(r+gr+b)/3>205)blank++;
                    total++;
                }
            }
        }
        double best=-1;
        final int stride=W+1;
        for(int y=10;y+TH<=68;y+=2){
            int y0=y*stride,y1=(y+TH)*stride;
            for(int x=4;x+TW<=79;x+=2){
                int x1=x+TW;
                double sum=intSum[y1+x1]-intSum[y0+x1]-intSum[y1+x]+intSum[y0+x];
                double square=intSq[y1+x1]-intSq[y0+x1]-intSq[y1+x]+intSq[y0+x];
                double dot=0;
                for(int ty=0;ty<TH;ty++){
                    int gOff=(y+ty)*W+x,tOff=ty*TW;
                    for(int tx=0;tx<TW;tx++)dot+=g[gOff+tx]*centered[tOff+tx];
                }
                double denom=Math.sqrt(Math.max(1e-8,var*(square-sum*sum/TN)));
                double score=dot/denom;
                if(score>best)best=score;
            }
        }
        return best>=.73?1:best<.52 && blank/(double)total>=.96?0:-1;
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

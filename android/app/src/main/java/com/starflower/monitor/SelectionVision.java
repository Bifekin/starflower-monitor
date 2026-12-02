package com.starflower.monitor;

/** Require the top and both side outlines; the footer can cover the bottom yellow edge. */
public final class SelectionVision {
    private SelectionVision(){}
    private static boolean yellow(int pixel){int r=(pixel>>16)&255,g=(pixel>>8)&255,b=pixel&255;return r>175&&g>145&&b<145&&r>b*1.35&&g>b*1.25&&g>=r*.90;}
    private static int row(int[] pixels,int w,int h,int from,int to){
        int best=-1;double score=0;
        for(int y=from;y<to;y++){
            int hit=0,inside=0,outside=0,start=w/4,end=w*3/4,step=Math.max(3,h/20),inner=y<h/2?y+step:y-step,outer=Math.max(0,Math.min(h-1,y<h/2?y-step:y+step));
            for(int x=start;x<end;x++){if(yellow(pixels[y*w+x]))hit++;if(yellow(pixels[inner*w+x]))inside++;if(yellow(pixels[outer*w+x]))outside++;}
            if(inside>(end-start)*.65&&outside>(end-start)*.65)continue;
            double value=hit/(double)(end-start);if(value>score){score=value;best=y;}
        }
        return score>=.70?best:-1;
    }
    private static int column(int[] pixels,int w,int h,int from,int to){
        int best=-1;double score=0;
        for(int x=from;x<to;x++){
            int hit=0,inside=0,outside=0,start=h/4,end=h*3/4,step=Math.max(3,w/20),inner=x<w/2?x+step:x-step,outer=Math.max(0,Math.min(w-1,x<w/2?x-step:x+step));
            for(int y=start;y<end;y++){if(yellow(pixels[y*w+x]))hit++;if(yellow(pixels[y*w+inner]))inside++;if(yellow(pixels[y*w+outer]))outside++;}
            if(inside>(end-start)*.65&&outside>(end-start)*.65)continue;
            double value=hit/(double)(end-start);if(value>score){score=value;best=x;}
        }
        return score>=.70?best:-1;
    }
    public static boolean selected(int[] pixels,int width,int height){
        if(width<16||height<16||pixels.length!=width*height)return false;
        int left=column(pixels,width,height,0,width/4),right=column(pixels,width,height,width*3/4,width);
        if(left<0||right<0||right-left<width*.55)return false;
        return row(pixels,width,height,0,height/4)>=0;
    }
}

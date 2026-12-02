package com.starflower.monitor;

/** Read the mint chevron itself; the shared dark button background is not expansion evidence. */
public final class ToggleVision {
    public static final int UNKNOWN=0,EXPANDED=1,COLLAPSED=-1;
    private ToggleVision(){}
    public static int direction(int[] pixels,int width,int height){
        boolean[] green=new boolean[pixels.length],seen=new boolean[pixels.length];
        for(int i=0;i<pixels.length;i++){int c=pixels[i],r=(c>>16)&255,g=(c>>8)&255,b=c&255;green[i]=g>=115&&g-r>=35&&b>=65&&g>=b*.9;}
        int[] queue=new int[pixels.length];double best=0;int result=UNKNOWN;
        for(int start=0;start<pixels.length;start++){
            if(!green[start]||seen[start])continue;
            int head=0,tail=0,left=width,right=0,top=height,bottom=0;seen[start]=true;queue[tail++]=start;
            while(head<tail){int p=queue[head++],x=p%width,y=p/width;left=Math.min(left,x);right=Math.max(right,x);top=Math.min(top,y);bottom=Math.max(bottom,y);
                for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){int nx=x+dx,ny=y+dy;if(nx<0||ny<0||nx>=width||ny>=height)continue;int next=ny*width+nx;if(green[next]&&!seen[next]){seen[next]=true;queue[tail++]=next;}}
            }
            int span=right-left+1,rise=bottom-top+1;if(tail<7||span<5||rise<3||span<width*.18||span<rise*.7||span>rise*4)continue;
            double sumLeft=0,sumRight=0,sumCenter=0;int nLeft=0,nRight=0,nCenter=0;
            for(int j=0;j<tail;j++){int p=queue[j],x=p%width,y=p/width;double relative=(x-left)/(double)Math.max(1,span-1);
                if(relative<=.25){sumLeft+=y;nLeft++;}else if(relative>=.75){sumRight+=y;nRight++;}else if(relative>=.35&&relative<=.65){sumCenter+=y;nCenter++;}
            }
            if(nLeft<2||nRight<2||nCenter<2)continue;
            double a=sumLeft/nLeft,b=sumRight/nRight,center=sumCenter/nCenter;
            if(Math.abs(a-b)>Math.max(2,rise*.4))continue;
            double delta=center-(a+b)/2;if(Math.abs(delta)<Math.max(.8,span*.065))continue;
            double score=Math.abs(delta)/span*Math.sqrt(tail);
            if(score>best){best=score;result=delta<0?EXPANDED:COLLAPSED;}
        }
        return result;
    }
}

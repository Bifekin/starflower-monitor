package com.starflower.monitor;

import ai.onnxruntime.*;
import java.nio.FloatBuffer;
import java.util.*;

/** PP-OCRv4 BGR normalization, DB components and CTC decoder; entirely local. */
public final class PpOcr implements AutoCloseable {
    public static final class Text {
        public final String text; public final double confidence;
        public Text(String s,double c) { text=s;confidence=c; }
    }
    public static final class Line {
        public int left,top,right,bottom; public Text value;
        public Line(int l,int t,int r,int b,Text v) { left=l;top=t;right=r;bottom=b;value=v; }
    }
    private final OrtEnvironment env=OrtEnvironment.getEnvironment();
    private final OrtSession rec,det;
    private final String recInput,detInput;
    private final List<String> chars=new ArrayList<>();
    public PpOcr(String detection,String recognition) throws Exception {
        OrtSession recognitionSession=null,detectionSession=null;
        try {
            try(OrtSession.SessionOptions options=new OrtSession.SessionOptions()) {
                options.setIntraOpNumThreads(2);options.setInterOpNumThreads(1);
                recognitionSession=env.createSession(recognition,options);detectionSession=env.createSession(detection,options);
            }
            rec=recognitionSession;det=detectionSession;
            recInput=rec.getInputNames().iterator().next();detInput=det.getInputNames().iterator().next();
            String dictionary=rec.getMetadata().getCustomMetadataValue("character").orElseThrow(()->new IllegalStateException("OCR字典缺失"));
            chars.add("");Collections.addAll(chars,dictionary.split("\\r?\\n"));chars.add(" ");
        }catch(Exception|Error failure){
            if(recognitionSession!=null)try{recognitionSession.close();}catch(Exception ignored){}
            if(detectionSession!=null)try{detectionSession.close();}catch(Exception ignored){}
            throw failure;
        }
    }
    private static float[] normalize(int[] pixels,int sw,int sh,int w,int h,int contentWidth) {
        float[] data=new float[3*w*h];
        for(int y=0;y<h;y++) {
            double sy=Math.max(0,Math.min(sh-1,(y+.5)*sh/h-.5));int y0=(int)sy,y1=Math.min(sh-1,y0+1);double fy=sy-y0;
            for(int x=0;x<contentWidth;x++) {
                double sx=Math.max(0,Math.min(sw-1,(x+.5)*sw/contentWidth-.5));int x0=(int)sx,x1=Math.min(sw-1,x0+1);double fx=sx-x0;
                int a=pixels[y0*sw+x0],b=pixels[y0*sw+x1],c=pixels[y1*sw+x0],d=pixels[y1*sw+x1];
                for(int channel=0;channel<3;channel++) {
                    int shift=channel*8;
                    double top=((a>>shift)&255)*(1-fx)+((b>>shift)&255)*fx;
                    double bottom=((c>>shift)&255)*(1-fx)+((d>>shift)&255)*fx;
                    data[channel*w*h+y*w+x]=(float)((top*(1-fy)+bottom*fy)/127.5-1);
                }
            }
        }
        return data;
    }
    public Text recognize(int[] pixels,int w,int h) throws Exception {
        int content=Math.max(1,Math.min(2048,(int)Math.ceil(48.*w/h))),width=Math.max(320,content);
        float[] input=normalize(pixels,w,h,width,48,content);
        try(OnnxTensor tensor=OnnxTensor.createTensor(env,FloatBuffer.wrap(input),new long[]{1,3,48,width});OrtSession.Result result=rec.run(Collections.singletonMap(recInput,tensor))) {
            float[][] output=((float[][][])result.get(0).getValue())[0];
            StringBuilder text=new StringBuilder();int previous=-1,count=0;double sum=0;
            for(float[] step:output) {
                int best=0;for(int i=1;i<step.length;i++) if(step[i]>step[best]) best=i;
                if(best!=0 && best!=previous && best<chars.size()) {text.append(chars.get(best));sum+=step[best];count++;}
                previous=best;
            }
            return new Text(text.toString(),count==0?0:sum/count);
        }
    }
    public List<Line> lines(int[] pixels,int w,int h) throws Exception {
        double ratio=Math.min(2,640./Math.max(w,h));
        int iw=Math.max(32,(int)Math.round(w*ratio/32)*32),ih=Math.max(32,(int)Math.round(h*ratio/32)*32);
        float[] data=normalize(pixels,w,h,iw,ih,iw);
        List<Line> out=new ArrayList<>();
        try(OnnxTensor tensor=OnnxTensor.createTensor(env,FloatBuffer.wrap(data),new long[]{1,3,ih,iw});OrtSession.Result result=det.run(Collections.singletonMap(detInput,tensor))) {
            float[][] mask=((float[][][][])result.get(0).getValue())[0][0];int mh=mask.length,mw=mask[0].length;
            boolean[] seen=new boolean[mw*mh];int[] queue=new int[mw*mh];
            for(int y=0;y<mh;y++) for(int x=0;x<mw;x++) {
                int start=y*mw+x;if(seen[start] || mask[y][x]<.3) continue;
                int head=0,tail=0,left=x,right=x,top=y,bottom=y;double score=0;
                seen[start]=true;queue[tail++]=start;
                while(head<tail) {
                    int pos=queue[head++],px=pos%mw,py=pos/mw;
                    left=Math.min(left,px);right=Math.max(right,px);top=Math.min(top,py);bottom=Math.max(bottom,py);score+=mask[py][px];
                    for(int dy=-1;dy<=1;dy++) for(int dx=-1;dx<=1;dx++) {
                        int nx=px+dx,ny=py+dy;
                        if(nx<0||ny<0||nx>=mw||ny>=mh) continue;
                        int p=ny*mw+nx;if(!seen[p] && mask[ny][nx]>=.3) {seen[p]=true;queue[tail++]=p;}
                    }
                }
                if(tail<5 || score/tail<.5 || right-left<2 || bottom-top<2) continue;
                double pad=Math.max(2,(bottom-top)*.45);
                int l=Math.max(0,(int)((left-pad)*w/mw)),r=Math.min(w,(int)Math.ceil((right+pad+1)*w/mw));
                int t=Math.max(0,(int)((top-pad)*h/mh)),b=Math.min(h,(int)Math.ceil((bottom+pad+1)*h/mh));
                if(r<=l||b<=t) continue;
                Text value=recognize(crop(pixels,w,l,t,r,b),r-l,b-t);
                if(value.confidence>=.6) out.add(new Line(l,t,r,b,value));
            }
        }
        out.sort(Comparator.comparingInt(a->a.top));return out;
    }
    public Text maturityLabel(int[] pixels,int w,int h) throws Exception {
        ArrayList<Text> candidates=new ArrayList<>();Text primary=recognize(pixels,w,h);
        try{Rules.maturity(primary.text);if(primary.confidence>=.65)candidates.add(primary);}catch(IllegalArgumentException ignored){}
        for(Line detected:lines(pixels,w,h))try{
            Rules.maturity(detected.value.text);
            // Detection can isolate only the trailing digit (e.g. 5% from 75%).
            // Re-read its entire horizontal band before comparing it with the full label.
            Text evidence=detected.value;
            if(!Rules.clean(primary.text).equals(Rules.clean(evidence.text))){
                Text line=recognize(crop(pixels,w,0,detected.top,w,detected.bottom),w,detected.bottom-detected.top);
                try{Rules.maturity(line.text);if(line.confidence>=.65)evidence=line;}catch(IllegalArgumentException ignored){}
            }
            if(evidence.confidence>=.65)candidates.add(evidence);
        }catch(IllegalArgumentException ignored){}
        return MaturityEvidence.resolve(candidates);
    }
    /** Locate an exact required phrase rather than treating an entire loose box as one text line. */
    public Text requiredText(int[] pixels,int w,int h,String expected,double minimum) throws Exception {
        expected=Rules.clean(expected);
        Text primary=recognize(pixels,w,h);
        if(primary.confidence>=minimum&&Rules.clean(primary.text).contains(expected))return primary;
        for(Line line:lines(pixels,w,h))if(line.value.confidence>=minimum&&Rules.clean(line.value.text).contains(expected))return line.value;
        throw new IllegalArgumentException("需要“"+expected+"”，实际识别“"+primary.text+"”（"+Math.round(primary.confidence*100)+"%）");
    }
    public static int[] crop(int[] pixels,int width,int l,int t,int r,int b) {
        int[] out=new int[(r-l)*(b-t)];for(int y=t;y<b;y++) System.arraycopy(pixels,y*width+l,out,(y-t)*(r-l),r-l);return out;
    }
    @Override public void close() throws Exception {rec.close();det.close();}
}

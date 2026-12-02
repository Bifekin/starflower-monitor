package com.starflower.monitor;

import android.graphics.Rect;
import java.util.*;

/** Recognize a single numeric + 公斤 line in the property value column, independent of labels. */
public final class WeightLocator {
    private WeightLocator(){}
    public static Rect valueSearch(Rect values,int width,int height,boolean expanded){
        int padding=Math.max(3,values.width()/12);
        return new Rect(Math.max(0,values.left-padding),Math.max(0,expanded?height/8:values.top-height/6),Math.min(width,values.right+padding),Math.min(height,expanded?height:values.bottom+height/6));
    }
    public static List<Rect> windows(Rect column){
        List<Rect> out=new ArrayList<>();int size=Math.min(480,column.height()),step=Math.max(1,size-80);
        for(int top=column.top;top<column.bottom;top+=step){int bottom=Math.min(column.bottom,top+size);out.add(new Rect(column.left,top,column.right,bottom));if(bottom==column.bottom)break;}return out;
    }
    public static PpOcr.Line kilogramLine(List<PpOcr.Line> lines){
        PpOcr.Line found=null;
        for(PpOcr.Line line:lines){
            if(line.value.confidence<.8)continue;
            try{Rules.kilograms(line.value.text);}catch(IllegalArgumentException invalid){continue;}
            if(found!=null){
                int distance=Math.abs((found.top+found.bottom)-(line.top+line.bottom))/2;
                if(distance>Math.max(4,Math.min(found.bottom-found.top,line.bottom-line.top)/2)||Math.abs(Rules.kilograms(found.value.text)-Rules.kilograms(line.value.text))>.011)throw new IllegalArgumentException("属性数字区域出现多个公斤读数，请缩窄区域，本轮保留果实");
                if(line.value.confidence>found.value.confidence)found=line;
            }else found=line;
        }
        if(found==null)throw new IllegalArgumentException("属性数字区域暂未读到清晰的公斤数");return found;
    }
    public static PpOcr.Line find(PpOcr ocr,int[] pixels,int width,int height) throws Exception {
        List<PpOcr.Line> lines=new ArrayList<>();
        for(Rect part:windows(new Rect(0,0,width,height))){
            for(PpOcr.Line line:ocr.lines(PpOcr.crop(pixels,width,part.left,part.top,part.right,part.bottom),part.width(),part.height()))lines.add(new PpOcr.Line(line.left,line.top+part.top,line.right,line.bottom+part.top,line.value));
        }
        return kilogramLine(lines);
    }
}

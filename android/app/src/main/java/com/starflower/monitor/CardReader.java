package com.starflower.monitor;

import android.graphics.Bitmap;

/** Shared card evidence for calibration and monitoring. */
public final class CardReader {
    private CardReader() {}
    public static PpOcr.Text label(PpOcr ocr,Bitmap card) throws Exception {
        Bitmap normalized=Bitmap.createScaledBitmap(card,166,163,true);
        try{
            IllegalArgumentException first=null;
            for(int[] box:new int[][]{{8,114,151,42},{4,110,160,53}}){
                Bitmap label=Bitmap.createBitmap(normalized,box[0],box[1],box[2],box[3]);
                try{return ocr.maturityLabel(FrameOps.pixels(label),label.getWidth(),label.getHeight());}
                catch(IllegalArgumentException unread){first=unread;}
                finally{label.recycle();}
            }
            throw first;
        }finally{if(normalized!=card)normalized.recycle();}
    }
    public static int presence(PpOcr ocr,Bitmap card,Bitmap marker) throws Exception {
        int visual=FrameOps.presence(card,marker);
        if(visual>=0)return visual;
        // A changed fruit illustration must still have a clear maturity/weight label.
        try{return label(ocr,card).confidence>=.7?1:-1;}
        catch(IllegalArgumentException unread){return -1;}
    }
}

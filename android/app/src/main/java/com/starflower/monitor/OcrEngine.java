package com.starflower.monitor;

import android.content.*;
import android.content.pm.PackageInfo;
import android.graphics.*;
import java.io.*;
import java.util.*;

public final class OcrEngine implements AutoCloseable {
    private final PpOcr ocr;
    public OcrEngine(Context c) throws Exception {
        this.ocr=open(c);
    }
    private static PpOcr open(Context c) throws Exception {
        boolean eco=PowerPolicy.ecoMode(c);
        try {
            return new PpOcr(asset(c,"det.onnx",false).getPath(),asset(c,"rec.onnx",false).getPath(),eco);
        }catch(Exception first){
            // Self-heal if cached model files were truncated or corrupted.
            try{return new PpOcr(asset(c,"det.onnx",true).getPath(),asset(c,"rec.onnx",true).getPath(),eco);}
            catch(Exception ignored){throw first;}
        }
    }
    private static long appVersion(Context c){
        try{PackageInfo info=c.getPackageManager().getPackageInfo(c.getPackageName(),0);return info.getLongVersionCode();}
        catch(Exception ignored){return 0;}
    }
    private static File asset(Context c,String name,boolean force) throws Exception {
        File out=new File(c.getFilesDir(),name);
        SharedPreferences prefs=c.getSharedPreferences("ocr_assets",Context.MODE_PRIVATE);
        long version=appVersion(c);
        String verKey="ver_"+name;
        boolean stale=force||!out.isFile()||out.length()==0||prefs.getLong(verKey,-1)!=version;
        if(stale) {
            File temporary=new File(c.getFilesDir(),name+".tmp");
            try(InputStream in=c.getAssets().open(name);OutputStream stream=new FileOutputStream(temporary)) {
                byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)stream.write(b,0,n);
            }
            java.nio.file.Files.move(temporary.toPath(),out.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            prefs.edit().putLong(verKey,version).apply();
        }
        return out;
    }
    public PpOcr.Line kilogram(Bitmap image) throws Exception {return WeightLocator.find(ocr,FrameOps.pixels(image),image.getWidth(),image.getHeight());}
    public PpOcr.Text line(Bitmap image) throws Exception {return ocr.recognize(FrameOps.pixels(image),image.getWidth(),image.getHeight());}
    public PpOcr.Text requiredText(Bitmap image,String expected,double minimum) throws Exception {return ocr.requiredText(FrameOps.pixels(image),image.getWidth(),image.getHeight(),expected,minimum);}
    public List<PpOcr.Line> lines(Bitmap image) throws Exception {return ocr.lines(FrameOps.pixels(image),image.getWidth(),image.getHeight());}
    public PpOcr.Text card(Bitmap card) throws Exception {
        return CardReader.label(ocr,card);
    }
    public FarmVision.TileLabel tileLabel(int[] listPixels,int listW,int listH,FarmVision.TileSlot tile) throws Exception {
        return FarmVision.readTileLabel(ocr,listPixels,listW,listH,tile);
    }
    public int presence(Bitmap card,Bitmap marker) throws Exception {return CardReader.presence(ocr,card,marker);}
    @Override public void close() throws Exception {ocr.close();}
}

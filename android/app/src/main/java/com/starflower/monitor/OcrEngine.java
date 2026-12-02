package com.starflower.monitor;

import android.content.*;
import android.graphics.*;
import java.io.*;
import java.util.*;

public final class OcrEngine implements AutoCloseable {
    private final PpOcr ocr;
    public OcrEngine(Context c) throws Exception {
        ocr=new PpOcr(asset(c,"det.onnx").getPath(),asset(c,"rec.onnx").getPath());
    }
    private static File asset(Context c,String name) throws Exception {
        File out=new File(c.getFilesDir(),name);
        if(!out.exists()) {
            File temporary=new File(c.getFilesDir(),name+".tmp");
            try(InputStream in=c.getAssets().open(name);OutputStream stream=new FileOutputStream(temporary)) {byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)stream.write(b,0,n);}
            java.nio.file.Files.move(temporary.toPath(),out.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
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
    public int presence(Bitmap card,Bitmap marker) throws Exception {return CardReader.presence(ocr,card,marker);}
    @Override public void close() throws Exception {ocr.close();}
}

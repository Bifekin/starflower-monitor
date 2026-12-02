package com.starflower.monitor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.AtomicFile;
import java.io.*;

/** Keep a captured frame across app switches and process recreation. Never uploaded. */
public final class PendingCalibration {
    private static File file(Context c) {return new File(c.getFilesDir(),"pending-calibration"+(new SettingsStore(c).plant.id.equals("star")?"":"-"+new SettingsStore(c).plant.id)+".png");}
    public static synchronized boolean exists(Context c) {
        return file(c).isFile()&&!packageName(c).isEmpty();
    }
    public static String captureId(Context c){return new SettingsStore(c).p.getString("pending_capture_id","legacy-capture");}
    public static String packageName(Context c) {return new SettingsStore(c).p.getString("pending_package","");}
    public static synchronized void save(Context c,Bitmap bitmap,String pkg) throws IOException {
        AtomicFile target=new AtomicFile(file(c));FileOutputStream out=null;
        try {
            out=target.startWrite();
            if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("标定截图保存失败");
            target.finishWrite(out);out=null;
            if(!new SettingsStore(c).p.edit().putString("pending_package",pkg).putString("pending_capture_id",java.util.UUID.randomUUID().toString()).commit())throw new IOException("标定信息保存失败");
        }catch(IOException|RuntimeException e){if(out!=null)target.failWrite(out);throw e;}
    }
    public static synchronized Bitmap load(Context c) throws IOException {
        if(!exists(c))throw new IOException("没有待标定截图，请先回游戏点浮条标定");
        try(InputStream in=new AtomicFile(file(c)).openRead()) {
            Bitmap bitmap=BitmapFactory.decodeStream(in);
            if(bitmap==null)throw new IOException("标定截图无法读取，请重新截图");
            return bitmap;
        }
    }
    public static synchronized void clear(Context c) {
        new AtomicFile(file(c)).delete();new SettingsStore(c).p.edit().remove("pending_package").remove("pending_capture_id").apply();
    }
}

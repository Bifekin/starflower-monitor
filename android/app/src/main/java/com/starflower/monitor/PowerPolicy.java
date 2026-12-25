package com.starflower.monitor;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Pure-Java + prefs battery-saving policy for 24/7 tablet hang-up.
 * Prioritizes minimum power draw over peak OCR speed:
 *  - ONNX Runtime spin-wait disabled + 2-thread cap in eco mode
 *  - Releases ONNX models between scans whenever idle >= 45s
 *  - Auto-slows fruit scan interval (5~10 min) when all watched fruits are 100% mature
 *  - Skips OCR completely when in-place screen has zero visual change (ignoring pet toasts)
 *  - Optional 1% screen backlight dimming while running in game
 */
public final class PowerPolicy {
    public static final long WATCHDOG_INTERVAL_MS=15_000L;
    public static final long CLOUD_IDLE_HEARTBEAT_MS=120_000L;
    public static final long CRAFT_IDLE_WAKE_CAP_MS=120_000L;
    public static final long MODEL_RELEASE_IDLE_MS=45_000L;
    public static final double UNCHANGED_FRAME_MAD=2.2;

    private PowerPolicy(){}

    private static SharedPreferences prefs(Context c){
        return c.getApplicationContext().getSharedPreferences("power_policy",Context.MODE_PRIVATE);
    }

    /** Eco power-saving mode (ON by default for 24/7 tablet battery life). */
    public static boolean ecoMode(Context c){
        return prefs(c).getBoolean("eco_mode",true);
    }

    public static void setEcoMode(Context c,boolean value){
        prefs(c).edit().putBoolean("eco_mode",value).apply();
    }

    /** Optional minimum-brightness backlight dimming while running in-game (default OFF until user enables). */
    public static boolean dimScreen(Context c){
        return prefs(c).getBoolean("dim_screen",false);
    }

    public static void setDimScreen(Context c,boolean value){
        prefs(c).edit().putBoolean("dim_screen",value).apply();
    }

    /** Recommended ONNX intra-op thread count (lower threads avoids high-voltage big-core power spikes). */
    public static int ocrThreads(int availableProcessors,boolean eco){
        if(eco)return Math.max(1,Math.min(2,availableProcessors));
        return Math.max(2,Math.min(4,availableProcessors/2));
    }

    /** Release ONNX models during idle waits >= 45s in eco mode (or >= 120s in normal mode). */
    public static boolean shouldReleaseModels(long waitMs,boolean eco){
        return waitMs>=(eco?MODEL_RELEASE_IDLE_MS:120_000L);
    }

    /**
     * Compute next fruit-scan interval.
     * While any fruit is growing, uses the exact user interval.
     * When all watched fruits are already 100% mature (zero growing fruits) and eco mode is enabled,
     * relaxes to 3x interval (clamped to 5~10 minutes) to save battery until new growth starts.
     */
    public static long nextFruitIntervalMs(int baseIntervalSec,boolean eco,boolean allMature){
        long baseMs=Math.max(10,Math.min(3600,baseIntervalSec))*1000L;
        if(!eco||!allMature)return baseMs;
        long relaxed=Math.max(baseMs*3L,300_000L);
        return Math.min(600_000L,Math.max(baseMs,relaxed));
    }

    /**
     * Fast sampled RGB mean absolute difference between two same-sized list_panel frames,
     * ignoring neon-green pet skill toast overlays so floating toasts don't defeat unchanged-frame skipping.
     */
    public static double listDiffIgnoringToasts(int[] a,int[] b,int w,int h){
        if(a==null||b==null||a.length<w*h||b.length<w*h||w<40||h<40)return 255.0;
        long sum=0;
        int count=0;
        int stepX=Math.max(4,w/64),stepY=Math.max(4,h/64);
        for(int y=0;y<h;y+=stepY){
            int off=y*w;
            for(int x=0;x<w;x+=stepX){
                int ca=a[off+x],cb=b[off+x];
                if(isToast(ca)||isToast(cb))continue;
                if(ca!=cb){
                    sum+=Math.abs(((ca>>16)&255)-((cb>>16)&255))
                        +Math.abs(((ca>>8)&255)-((cb>>8)&255))
                        +Math.abs((ca&255)-(cb&255));
                }
                count++;
            }
        }
        return count<30?255.0:(sum/(3.0*count));
    }

    private static boolean isToast(int c){
        int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
        return g>=195&&g-b>=95&&r>=65&&g-r>=45;
    }
}

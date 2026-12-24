package com.starflower.monitor;

import android.content.*;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class Journal {
    private static final long MAX_BYTES=4L*1024*1024;
    private static final ZoneId BEIJING=ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter ISO=DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX",Locale.ROOT).withZone(BEIJING);
    public static String now() {return LogTime.at(System.currentTimeMillis());}
    private static String isoNow() {return ISO.format(Instant.now());}
    public static synchronized void append(Context c,JSONObject value) {
        try {
            File current=new File(c.getFilesDir(),"observations.jsonl");
            if(current.isFile()&&current.length()>=MAX_BYTES){
                File backup=new File(c.getFilesDir(),"observations.jsonl.1");
                if(backup.exists())backup.delete();
                current.renameTo(backup);
            }
            value.put("timestamp",isoNow());
            try(Writer out=new OutputStreamWriter(new FileOutputStream(current,true),StandardCharsets.UTF_8)){out.write(value.toString());out.write('\n');}
        }catch(Exception ignored){}
    }
}

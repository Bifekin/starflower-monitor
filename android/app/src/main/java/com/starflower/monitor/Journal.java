package com.starflower.monitor;

import android.content.*;
import org.json.*;
import java.io.*;
import java.text.*;
import java.util.*;

public final class Journal {
    public static String now() {return LogTime.at(System.currentTimeMillis());}
    private static String isoNow() {SimpleDateFormat f=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX",Locale.ROOT);f.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));return f.format(new Date());}
    public static synchronized void append(Context c,JSONObject value) {
        try {value.put("timestamp",isoNow());try(Writer out=new OutputStreamWriter(c.openFileOutput("observations.jsonl",Context.MODE_APPEND),"UTF-8")){out.write(value.toString());out.write('\n');}}catch(Exception ignored){}
    }
}

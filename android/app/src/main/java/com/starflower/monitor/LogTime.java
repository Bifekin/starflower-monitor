package com.starflower.monitor;

import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.*;

/** Human-readable log times always use Beijing time, regardless of device settings. */
public final class LogTime {
    private static final ZoneId BEIJING=ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DISPLAY=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss",Locale.ROOT).withZone(BEIJING);
    private static final Pattern LEGACY=Pattern.compile("\\b\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d{1,9})?(?:Z|[+-]\\d{2}:\\d{2})\\b");
    private LogTime(){}
    public static String at(long millis){return DISPLAY.format(Instant.ofEpochMilli(millis));}
    public static String readable(String text){
        Matcher matcher=LEGACY.matcher(text);StringBuffer out=new StringBuffer();
        while(matcher.find()){
            String replacement=matcher.group();
            try{replacement=DISPLAY.format(OffsetDateTime.parse(replacement).toInstant());}catch(DateTimeException ignored){}
            matcher.appendReplacement(out,Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);return out.toString();
    }
}

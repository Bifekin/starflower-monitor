package com.starflower.monitor;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

final class HistoryTransport {
    static final class Conflict extends IOException {Conflict(){super("记录已被其他设备修改，请主动同步后重新确认");}}
    static JSONObject request(HistoryConfig cfg,String path,JSONObject payload)throws Exception{
        String root=CloudReading.serverUrl(cfg.url),code=cfg.code();if(!code.matches("[A-Za-z0-9_-]{24,256}"))throw new IOException("连接码未确认，请检查连接设置");
        if(!cfg.current())throw new IOException("统计连接已切换");
        HttpsURLConnection c=(HttpsURLConnection)new URL(root+path).openConnection();
        try{
            c.setConnectTimeout(5000);c.setReadTimeout(5000);c.setInstanceFollowRedirects(false);c.setRequestMethod(payload==null?"GET":"POST");c.setRequestProperty("Accept","application/json");c.setRequestProperty("Authorization","Bearer "+code);
            if(payload!=null){byte[] bytes=payload.toString().getBytes(StandardCharsets.UTF_8);if(bytes.length>128*1024)throw new IOException("上传数据超过限制");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json; charset=utf-8");c.setFixedLengthStreamingMode(bytes.length);try(OutputStream out=c.getOutputStream()){out.write(bytes);}}
            int status=c.getResponseCode();if(status==409)throw new Conflict();if(status==401||status==403)throw new IOException("连接码未确认，请检查连接设置");if(status==404)throw new IOException("服务器尚未升级果实统计服务");if(status!=200)throw new IOException("服务器暂未保存，请稍后重试");
            String type=c.getContentType();if(type==null||!type.toLowerCase(Locale.ROOT).startsWith("application/json"))throw new IOException("服务器回执未确认");if(c.getContentLengthLong()>2*1024*1024)throw new IOException("数据超过限制");
            long start=System.nanoTime();try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buffer=new byte[8192];for(int n;(n=in.read(buffer))!=-1;){if(out.size()+n>2*1024*1024||System.nanoTime()-start>15000000000L)throw new IOException("服务器读取超时或数据过大");out.write(buffer,0,n);}
                if(!cfg.current())throw new IOException("统计连接已切换");return new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8));
            }
        }finally{c.disconnect();}
    }
}

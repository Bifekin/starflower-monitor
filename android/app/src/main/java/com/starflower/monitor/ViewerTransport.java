package com.starflower.monitor;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Read-only native transport supporting BOTH HTTP (LAN/VPS) and HTTPS with simple sync key or legacy read token. */
final class ViewerTransport {
    static final int MAX_BYTES=2*1024*1024;
    static final class Unauthorized extends IOException {Unauthorized(){super("同步口令不正确，请确认与平板/服务端一致");}}
    private volatile boolean cancelled;
    private volatile HttpURLConnection connection;

    void cancel(){cancelled=true;}
    private void check()throws InterruptedIOException{if(cancelled||Thread.currentThread().isInterrupted())throw new InterruptedIOException("读取已取消");}

    String get(String root,String code)throws IOException{
        return getPath(root,code,"/api/status");
    }

    String alerts(String root,String code,String cursor)throws IOException{
        if(!cursor.isEmpty()&&!cursor.matches("[a-f0-9]{32}:[0-9]{1,18}"))throw new IllegalArgumentException("提醒进度未确认");
        return getPath(root,code,"/api/alerts?kinds=large_fruit,maturity_node,craft_done,craft_paused"+(cursor.isEmpty()?"":"&after="+cursor));
    }

    private String getPath(String root,String code,String path)throws IOException{
        String address=CloudReading.serverUrl(root);
        SyncLink.validateKey(code);
        check();
        HttpURLConnection c=(HttpURLConnection)new URL(address+path).openConnection();
        connection=c;
        try{
            check();
            c.setConnectTimeout(5000);c.setReadTimeout(5000);c.setInstanceFollowRedirects(false);
            c.setRequestMethod("GET");
            c.setRequestProperty("Accept","application/json");
            c.setRequestProperty("Authorization","Bearer "+code.trim());
            int status=c.getResponseCode();
            check();
            if(status==401||status==403)throw new Unauthorized();
            if(status!=200)throw new IOException("服务器暂时无法读取（HTTP "+status+"）");
            String type=c.getContentType();
            if(type==null||!type.toLowerCase(Locale.ROOT).startsWith("application/json"))throw new IOException("服务器响应格式异常");
            if(c.getContentLengthLong()>MAX_BYTES)throw new IOException("服务器数据超过限制");
            long started=System.nanoTime();
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buffer=new byte[8192];
                for(int n;(n=in.read(buffer))!=-1;){
                    check();
                    if(out.size()+n>MAX_BYTES||System.nanoTime()-started>15000000000L)throw new IOException("服务器数据超过读取限制");
                    out.write(buffer,0,n);
                }
                check();
                return new String(out.toByteArray(),StandardCharsets.UTF_8);
            }
        }finally{
            c.disconnect();
            if(connection==c)connection=null;
        }
    }
}

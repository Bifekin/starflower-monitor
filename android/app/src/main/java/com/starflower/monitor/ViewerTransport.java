package com.starflower.monitor;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;

/** Read-only native transport. No redirects, cookies, upload paths or custom TLS trust. */
final class ViewerTransport {
    static final int MAX_BYTES=2*1024*1024;
    static final class Unauthorized extends IOException {Unauthorized(){super("查看码未确认，请检查连接设置");}}
    private volatile boolean cancelled;private volatile HttpsURLConnection connection;
    // Never close a potentially blocked TLS stream on the UI thread; the worker has 5s timeouts.
    void cancel(){cancelled=true;}
    private void check()throws InterruptedIOException{if(cancelled||Thread.currentThread().isInterrupted())throw new InterruptedIOException("读取已取消");}
    String get(String root,String code)throws IOException{
        return getPath(root,code,"/api/status");
    }
    String alerts(String root,String code,String cursor)throws IOException{
        if(!cursor.isEmpty()&&!cursor.matches("[a-f0-9]{32}:[0-9]{1,18}"))throw new IllegalArgumentException("提醒进度未确认");
        return getPath(root,code,"/api/alerts?kinds=large_fruit,maturity_node"+(cursor.isEmpty()?"":"&after="+cursor));
    }
    private String getPath(String root,String code,String path)throws IOException{
        String address=CloudReading.serverUrl(root);
        if(code==null||!code.matches("[A-Za-z0-9_-]{24,256}"))throw new IllegalArgumentException("请填写正确的查看码");
        check();HttpsURLConnection c=(HttpsURLConnection)new URL(address+path).openConnection();connection=c;
        try{
            check();c.setConnectTimeout(5000);c.setReadTimeout(5000);c.setInstanceFollowRedirects(false);c.setRequestMethod("GET");c.setRequestProperty("Accept","application/json");c.setRequestProperty("Authorization","Bearer "+code);
            int status=c.getResponseCode();check();if(status==401||status==403)throw new Unauthorized();if(status!=200)throw new IOException("服务器暂时无法读取");
            String type=c.getContentType();if(type==null||!type.toLowerCase(Locale.ROOT).startsWith("application/json"))throw new IOException("服务器响应未确认");
            if(c.getContentLengthLong()>MAX_BYTES)throw new IOException("服务器数据超过限制");long started=System.nanoTime();
            try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buffer=new byte[8192];for(int n;(n=in.read(buffer))!=-1;){check();if(out.size()+n>MAX_BYTES||System.nanoTime()-started>15000000000L)throw new IOException("服务器数据超过读取限制");out.write(buffer,0,n);}
                check();return new String(out.toByteArray(),StandardCharsets.UTF_8);
            }
        }finally{c.disconnect();if(connection==c)connection=null;}
    }
}

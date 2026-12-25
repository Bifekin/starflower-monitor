package com.starflower.monitor;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/**
 * Dead-simple single-key pairing helper shared between Tablet uploader and Phone viewer.
 * Format: farm://sync?url=http://192.168.5.10:8080&key=farm4829
 */
public final class SyncLink {
    private static final String DIGITS="23456789";
    private static final SecureRandom RNG=new SecureRandom();

    public static final class Pair {
        public final String url;
        public final String key;
        public Pair(String url,String key){this.url=url;this.key=key;}
    }

    private SyncLink(){}

    public static String validateKey(String raw){
        String k=raw==null?"":raw.trim();
        if(!k.matches("[A-Za-z0-9_-]{4,256}")){
            throw new IllegalArgumentException("同步口令需为 4～64 位字母、数字、下划线或短横线（如 farm8888）");
        }
        return k;
    }

    public static String randomKey(){
        StringBuilder sb=new StringBuilder("farm");
        for(int i=0;i<4;i++)sb.append(DIGITS.charAt(RNG.nextInt(DIGITS.length())));
        return sb.toString();
    }

    public static String encode(String url,String key){
        String cleanUrl=CloudReading.serverUrl(url);
        String cleanKey=validateKey(key);
        try{
            return "farm://sync?url="+URLEncoder.encode(cleanUrl,"UTF-8")+"&key="+URLEncoder.encode(cleanKey,"UTF-8");
        }catch(Exception impossible){
            return "farm://sync?url="+cleanUrl+"&key="+cleanKey;
        }
    }

    /** Parse a farm://sync?url=...&key=... pairing string (or two whitespace-separated tokens: url + key). */
    public static Pair decode(String input){
        if(input==null||input.trim().isEmpty())throw new IllegalArgumentException("剪贴板为空，请先在平板点「复制配对口令」");
        String trimmed=input.trim();
        int schemeIdx=trimmed.indexOf("farm://sync?");
        if(schemeIdx>=0){
            String query=trimmed.substring(schemeIdx+"farm://sync?".length());
            // Stop at whitespace if pasted inside a chat message
            int ws=firstWhitespace(query);
            if(ws>0)query=query.substring(0,ws);
            String foundUrl="",foundKey="";
            for(String part:query.split("&")){
                int eq=part.indexOf('=');
                if(eq<=0)continue;
                String k=part.substring(0,eq).trim();
                String v=decodePart(part.substring(eq+1));
                if("url".equals(k))foundUrl=v;
                else if("key".equals(k))foundKey=v;
            }
            if(foundUrl.isEmpty()||foundKey.isEmpty()){
                throw new IllegalArgumentException("配对口令不完整，请重新复制");
            }
            return new Pair(CloudReading.serverUrl(foundUrl),validateKey(foundKey));
        }
        // Fallback: user pasted "http://192.168.5.10:8080 farm8888" across spaces or lines
        String[] tokens=trimmed.split("\\s+");
        if(tokens.length==2){
            return new Pair(CloudReading.serverUrl(tokens[0]),validateKey(tokens[1]));
        }
        throw new IllegalArgumentException("未能识别配对口令，请粘贴 farm://sync?... 链接或「地址 口令」");
    }

    private static int firstWhitespace(String s){
        for(int i=0;i<s.length();i++)if(Character.isWhitespace(s.charAt(i)))return i;
        return -1;
    }

    private static String decodePart(String raw){
        try{return URLDecoder.decode(raw,StandardCharsets.UTF_8.name());}
        catch(Exception e){return raw;}
    }
}

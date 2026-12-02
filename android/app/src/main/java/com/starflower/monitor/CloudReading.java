package com.starflower.monitor;

import java.net.URI;
import java.util.regex.*;

/** The uploaded values come from completed local readings, never from screenshots. */
public final class CloudReading {
    private static final Pattern KG=Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*(?:kg|公斤)");
    private static final Pattern PERCENT=Pattern.compile("([0-9]+(?:\\.[0-9]+)?)%");
    public final String state;public final Double maturity,weight,estimate;
    private CloudReading(String s,Double p,Double w,Double e){state=s;maturity=p;weight=w;estimate=e;}
    public static CloudReading parse(String value){
        if(value.startsWith("未勾选"))return new CloudReading("kept",null,null,null);
        if(value.contains("未读清")||value.contains("无可确认")||value.contains("待确认"))return new CloudReading("unread",null,null,null);
        if(value.startsWith("空位"))return new CloudReading("empty",null,null,null);
        if(value.contains("果位已更新"))return new CloudReading("updated",null,null,null);
        Matcher percent=PERCENT.matcher(value);if(!percent.find())return new CloudReading("unknown",null,null,null);
        double p=Double.parseDouble(percent.group(1));if(!Double.isFinite(p)||p<0||p>100)return new CloudReading("unknown",null,null,null);
        Matcher kg=KG.matcher(value);Double w=kg.find()?Double.valueOf(kg.group(1)):null,e=kg.find()?Double.valueOf(kg.group(1)):null;
        if(w!=null&&!Double.isFinite(w)||e!=null&&!Double.isFinite(e))return new CloudReading("unread",null,null,null);
        return new CloudReading(p==100?"mature":"growing",p,w,e);
    }
    public static String serverUrl(String value){
        try{URI uri=new URI(value.trim());if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null||!(uri.getPath().isEmpty()||uri.getPath().equals("/")))throw new Exception();
            if(uri.getPort()!=-1&&(uri.getPort()<1||uri.getPort()>65535))throw new Exception();return new URI("https",null,uri.getHost(),uri.getPort(),null,null,null).toASCIIString();
        }catch(Exception invalid){throw new IllegalArgumentException("请填写 HTTPS 服务器根地址，例如 https://服务器IP");}
    }
}

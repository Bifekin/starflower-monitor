package com.starflower.monitor;

import java.util.Locale;

public final class MailConfig {
    public final String host,user,from,recipient,reply;
    public final int port;
    public MailConfig(String host,int port,String user,String from,String recipient,String reply){
        this.host=host.trim();this.port=port;this.user=user.trim();this.from=from.trim();this.recipient=recipient.trim();this.reply=reply.trim();
    }
    public static boolean address(String value){return value!=null&&value.length()<=254&&value.matches("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?");}
    public void validate(){
        if(!host.matches("[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?")||host.length()>253)throw new IllegalArgumentException("请填写SMTP服务器域名，不包含http://");
        if(port<1||port>65535)throw new IllegalArgumentException("SMTP端口须为1～65535");
        if(host.toLowerCase(Locale.ROOT).equals("smtp.qq.com")&&port!=465&&port!=587)throw new IllegalArgumentException("QQ邮箱端口应为465或587；465使用SSL/TLS");
        if(user.isEmpty()||user.indexOf('\r')>=0||user.indexOf('\n')>=0)throw new IllegalArgumentException("请填写SMTP用户名");
        if(!address(from)||!address(recipient)||(!reply.isEmpty()&&!address(reply)))throw new IllegalArgumentException("请填写有效的发件、收件及回信邮箱；收件邮箱请填一个地址");
    }
    public MailConfig to(String target){return new MailConfig(host,port,user,from,target,reply);}
}

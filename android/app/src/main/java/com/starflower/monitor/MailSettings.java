package com.starflower.monitor;

import android.content.*;

public final class MailSettings {
    public static final String ACCOUNT="";
    public final SharedPreferences p;
    public MailSettings(Context context){p=context.getSharedPreferences("mail_settings",Context.MODE_PRIVATE);}
    public boolean enabled(){return p.getBoolean("enabled",false);}
    public boolean local(){return p.getBoolean("local",false);}
    public boolean managementAlert(){return p.getBoolean("management_alert",false);}
    public boolean managementAlertReady(Context context){
        if(!enabled()||!managementAlert()||!MailSecret.exists(context))return false;
        try{config().validate();return true;}catch(IllegalArgumentException invalid){return false;}
    }
    public MailConfig config(){return new MailConfig(p.getString("host","smtp.qq.com"),p.getInt("port",465),p.getString("user",ACCOUNT),p.getString("from",ACCOUNT),p.getString("recipient",""),p.getString("reply",ACCOUNT));}
    public void save(MailConfig config,boolean enabled,boolean local){p.edit().putString("host",config.host).putInt("port",config.port).putString("user",config.user).putString("from",config.from).putString("recipient",config.recipient).putString("reply",config.reply).putBoolean("enabled",enabled).putBoolean("local",local).apply();}
}

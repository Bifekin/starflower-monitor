package com.starflower.monitor;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.util.*;

/** Bounded local diagnostics, including exits where onDestroy cannot run. */
public final class RuntimeDiagnostics extends Application {
    @Override public void onCreate(){
        super.onCreate();ThemeSettings.refresh(this);
        Thread.UncaughtExceptionHandler previous=Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread,error)->{
            try{String stack=android.util.Log.getStackTraceString(error);record(this,"程序异常",thread.getName()+" · "+stack.substring(0,Math.min(stack.length(),6000)));}catch(Throwable ignored){}
            if(previous!=null)previous.uncaughtException(thread,error);else android.os.Process.killProcess(android.os.Process.myPid());
        });
        try{
            List<ApplicationExitInfo> exits=getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(getPackageName(),0,1);
            if(!exits.isEmpty()){
                ApplicationExitInfo exit=exits.get(0);SettingsStore store=new SettingsStore(this);
                if(exit.getTimestamp()>store.p.getLong("exit_recorded",0)){
                    String reason;
                    switch(exit.getReason()){
                        case ApplicationExitInfo.REASON_LOW_MEMORY:reason="系统内存不足回收";break;
                        case ApplicationExitInfo.REASON_CRASH:case ApplicationExitInfo.REASON_CRASH_NATIVE:reason="程序异常退出";break;
                        case ApplicationExitInfo.REASON_ANR:reason="程序无响应";break;
                        case ApplicationExitInfo.REASON_USER_REQUESTED:reason="用户或系统请求停止";break;
                        default:reason="系统退出原因码 "+exit.getReason();
                    }
                    if(ExitDiagnosis.vivoForcedStop(exit.getDescription()))reason="vivo系统组件强制停止；请检查允许后台高耗电与自启动";
                    record(this,"上次进程退出",reason+" · "+LogTime.at(exit.getTimestamp())+" · "+exit.getDescription());
                    store.p.edit().putLong("exit_recorded",exit.getTimestamp()).apply();
                }
            }
        }catch(RuntimeException ignored){}
        MailDispatcher.kick(this);
        HistorySync.kick(this);
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration configuration){super.onConfigurationChanged(configuration);ThemeSettings.refresh(this);}
    public static synchronized void record(Context context,String event,String detail){
        String line=Journal.now()+"  "+event+"："+detail;
        try{
            android.content.SharedPreferences.Editor edit=new SettingsStore(context).p.edit().putString("runtime_diagnostic",line);
            if(event.equals("程序异常"))edit.putString("last_crash",line);
            if(event.equals("上次进程退出"))edit.putString("last_exit",line);
            edit.commit();
            File file=new File(context.getFilesDir(),"runtime-diagnostics.txt");
            try(Writer out=new OutputStreamWriter(new FileOutputStream(file,file.length()<131072),"UTF-8")){out.write(line);out.write('\n');}
        }catch(Throwable ignored){}
    }
    public static String summary(Context context){
        SettingsStore store=new SettingsStore(context);StringBuilder out=new StringBuilder();
        for(String key:new String[]{"last_crash","last_exit","runtime_diagnostic"}){
            String text=LogTime.readable(store.p.getString(key,""));if(!text.isEmpty()&&out.indexOf(text)<0)out.append(text).append('\n');
        }
        return out.length()==0?"暂无异常记录":out.toString().trim();
    }
    public static String versionName(Context context){
        try{return context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionName;}
        catch(Exception ignored){return "0.13.0";}
    }
    public static void export(Context context,OutputStream destination) throws IOException {
        Writer out=new OutputStreamWriter(destination,"UTF-8");SettingsStore store=new SettingsStore(context);
        out.write("奇迹农场工具箱运行诊断 "+versionName(context)+"\n设备："+Build.MANUFACTURER+" "+Build.MODEL+" / Android "+Build.VERSION.RELEASE+" / API "+Build.VERSION.SDK_INT+"\n");
        out.write("无障碍服务："+store.p.getString("service_state","")+"\n运行保护："+store.p.getString("foreground_state","")+"\n");
        out.write("界面等待："+store.p.getString("management_wait_status","正常或已停止")+"\n");
        out.write(summary(context)+"\n\n最近完整日志：\n"+LogTime.readable(store.p.getString("status_history",""))+"\n历史运行诊断：\n");out.flush();
        File file=new File(context.getFilesDir(),"runtime-diagnostics.txt");if(file.isFile())try(BufferedReader in=new BufferedReader(new InputStreamReader(new FileInputStream(file),"UTF-8"))){String line;while((line=in.readLine())!=null){out.write(LogTime.readable(line));out.write('\n');}}out.flush();
    }

}

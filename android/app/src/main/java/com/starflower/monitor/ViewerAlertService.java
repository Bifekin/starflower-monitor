package com.starflower.monitor;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.*;
import java.util.concurrent.*;

/** User-enabled remote event receiver. UI snapshot polling remains foreground-only. */
public final class ViewerAlertService extends Service {
    static final String CHANNEL="remote_large_fruit",STATUS="remote_alert_status";
    private static final int ONGOING=20,ALERT=21;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private ViewerSettings settings;private ViewerTransport call;private long generation;private int failures;private boolean active;
    private final Runnable tick=this::receive;
    static boolean enabled(Context c){return new ViewerSettings(c).p.getBoolean("alerts_enabled",false);}
    static boolean allowed(Context c){
        NotificationManager nm=c.getSystemService(NotificationManager.class);
        if(!nm.areNotificationsEnabled()||(Build.VERSION.SDK_INT>=33&&c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED))return false;
        NotificationChannel channel=nm.getNotificationChannel(CHANNEL);return channel==null||channel.getImportance()!=NotificationManager.IMPORTANCE_NONE;
    }
    static void disable(Context c){new ViewerSettings(c).p.edit().putBoolean("alerts_enabled",false).putString("alerts_status","远程提醒已关闭").apply();c.stopService(new Intent(c,ViewerAlertService.class));}
    static void roleChanged(Context c){if(!DeviceRole.viewer(c))c.stopService(new Intent(c,ViewerAlertService.class));}
    // Called only by a visible Activity, or resumed by Android for an existing foreground service.
    static void ensure(Context c){
        ViewerSettings cfg=new ViewerSettings(c);
        if(!DeviceRole.viewer(c)||!cfg.ready()||!enabled(c)){c.stopService(new Intent(c,ViewerAlertService.class));return;}
        if(!allowed(c)){cfg.p.edit().putString("alerts_status","请在系统设置允许通知及“远程果实提醒”通知类别").apply();return;}
        try{c.startForegroundService(new Intent(c,ViewerAlertService.class));}
        catch(RuntimeException failed){cfg.p.edit().putString("alerts_status","提醒接收尚未启动，请重新打开查看端").apply();}
    }
    @Override public void onCreate(){super.onCreate();settings=new ViewerSettings(this);channels(this);}
    private static void channels(Context context){
        NotificationManager nm=context.getSystemService(NotificationManager.class);
        NotificationChannel state=new NotificationChannel(STATUS,"远程提醒接收状态",NotificationManager.IMPORTANCE_LOW);state.setSound(null,null);state.enableVibration(false);nm.createNotificationChannel(state);
        NotificationChannel alerts=new NotificationChannel(CHANNEL,"远程果实提醒",NotificationManager.IMPORTANCE_HIGH);alerts.setSound(null,null);alerts.enableVibration(false);nm.createNotificationChannel(alerts);
    }
    static void test(Activity activity){
        channels(activity);
        if(!allowed(activity)){activity.startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,activity.getPackageName()));return;}
        PendingIntent open=PendingIntent.getActivity(activity,23,new Intent(activity,ViewerActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        String body="这是本机通知测试。看到此提示说明手机允许显示远程通知；远程接收还需显示“远程提醒已连接”。";
        activity.getSystemService(NotificationManager.class).notify("large-fruit:test",ALERT,new Notification.Builder(activity,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("手机通知测试").setContentText(body).setStyle(new Notification.BigTextStyle().bigText(body)).setContentIntent(open).setAutoCancel(true).build());
    }
    private PendingIntent open(){return PendingIntent.getActivity(this,20,new Intent(this,ViewerActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
    private Notification state(String message){
        PendingIntent stop=PendingIntent.getService(this,22,new Intent(this,ViewerAlertService.class).setAction("stop"),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,STATUS).setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("远程提醒接收中").setContentText(message).setContentIntent(open()).setOngoing(true).setOnlyAlertOnce(true).addAction(new Notification.Action.Builder(null,"关闭提醒",stop).build()).build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null&&"stop".equals(intent.getAction())){disable(this);return START_NOT_STICKY;}
        if(!DeviceRole.viewer(this)||!settings.ready()||!enabled(this)||!allowed(this)){stopSelf();return START_NOT_STICKY;}
        try{Notification notice=state("接收所有已连接平板的大果和节点事件 · 点击查看");if(Build.VERSION.SDK_INT>=34)startForeground(ONGOING,notice,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);else startForeground(ONGOING,notice);}
        catch(RuntimeException failed){settings.p.edit().putString("alerts_status","系统未允许启动提醒接收，请重新打开查看端").apply();stopSelf();return START_NOT_STICKY;}
        if(!active){active=true;failures=0;main.post(tick);}return START_STICKY;
    }
    private boolean valid(long token,long revision){return active&&token==generation&&DeviceRole.viewer(this)&&enabled(this)&&settings.ready()&&settings.revision()==revision;}
    private void receive(){
        if(!active)return;
        if(!DeviceRole.viewer(this)||!enabled(this)||!settings.ready()){stopSelf();return;}
        if(!allowed(this)){status("通知权限已关闭，请在系统设置允许通知");stopSelf();return;}
        final long token=generation,revision=settings.revision();final String address=settings.url();
        final String cursor=settings.p.getString("alerts_cursor","");final ViewerTransport transport=new ViewerTransport();call=transport;
        worker.execute(()->{
            FruitAlert.Batch batch=null;String error="";boolean auth=false;
            try{if(settings.revision()!=revision)throw new java.io.InterruptedIOException();String code=settings.code();if(settings.revision()!=revision)throw new java.io.InterruptedIOException();batch=new FruitAlert.Batch(transport.alerts(address,code,cursor));}
            catch(ViewerTransport.Unauthorized failed){error="查看码未确认，请重新保存连接设置";auth=true;}
            catch(Exception failed){error="提醒通道暂未连接，将自动重试；请确认服务器已升级";}
            final FruitAlert.Batch result=batch;final String message=error;final boolean unauthorized=auth;
            main.post(()->{
                call=null;if(!valid(token,revision)){if(active)main.post(tick);return;}
                if(result!=null){
                    try{
                        if(!allowed(this))throw new SecurityException();
                        for(FruitAlert.Event event:result.events){
                            Notification n=new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle(event.title()).setContentText(event.body().replace('\n',' ')).setStyle(new Notification.BigTextStyle().bigText(event.body())).setContentIntent(open()).setAutoCancel(true).setOnlyAlertOnce(true).setWhen(event.observed).setShowWhen(true).setVisibility(Notification.VISIBILITY_PRIVATE).build();
                            // Stable event tags prevent a retried delivery from alerting twice.
                            NotificationManager manager=getSystemService(NotificationManager.class);
                            android.service.notification.StatusBarNotification[] shown=manager.getActiveNotifications();
                            int count=0;android.service.notification.StatusBarNotification oldest=null;boolean replacing=false;
                            for(android.service.notification.StatusBarNotification previous:shown)if(previous.getTag()!=null&&previous.getTag().startsWith("large-fruit:")){count++;if(event.tag().equals(previous.getTag()))replacing=true;if(oldest==null||previous.getPostTime()<oldest.getPostTime())oldest=previous;}
                            if(!replacing&&count>=32&&oldest!=null)manager.cancel(oldest.getTag(),ALERT);
                            manager.notify(event.tag(),ALERT,n);
                            if(!settings.p.edit().putString("alerts_cursor",result.cursor.substring(0,result.cursor.indexOf(':')+1)+event.sequence).commit())throw new IllegalStateException();
                        }
                        if(!settings.p.edit().putString("alerts_cursor",result.cursor).commit())throw new IllegalStateException();
                        failures=0;status(result.reset?"提醒通道已重新连接，从现在起接收远程提醒":"远程提醒已连接 · 后台继续接收");
                    }catch(Exception failed){failures=Math.min(4,failures+1);status("系统通知尚未显示，请检查通知权限，将自动重试");}
                }else{failures=Math.min(4,failures+1);status(message);}
                if(unauthorized){active=false;stopSelf();return;}
                main.postDelayed(tick,failures==0?10000:Math.min(120000,15000L*(1L<<(failures-1))));
            });
        });
    }
    private void status(String message){settings.p.edit().putString("alerts_status",message).apply();try{getSystemService(NotificationManager.class).notify(ONGOING,state(message));}catch(SecurityException ignored){}}
    @Override public void onDestroy(){active=false;generation++;main.removeCallbacksAndMessages(null);if(call!=null)call.cancel();worker.shutdownNow();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
    @Override public IBinder onBind(Intent intent){return null;}
}

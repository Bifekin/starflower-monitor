package com.starflower.monitor;

import android.accessibilityservice.*;
import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.hardware.HardwareBuffer;
import android.os.*;
import android.view.*;
import android.view.accessibility.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.json.*;

public final class MonitorService extends AccessibilityService {
    public static volatile MonitorService instance;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final AtomicLong generation=new AtomicLong();
    private final AtomicLong captureSequence=new AtomicLong();
    private volatile long lastCaptureElapsed=0;
    private final CalibrationFlow calibration=new CalibrationFlow();
    private volatile boolean running=false,editingPlants=false;
    private volatile boolean capturing=false;
    private volatile boolean interacting=false;
    private boolean connected=false,settingsPage=false,previewControls=false,destroying=false,foregroundRun=false;
    private KeyguardManager keyguard;
    private boolean freshAfterHarvest=false, outsideManagement=false;
    private long lastEmptyRefresh=-1;
    private ManagementWatch managementWatch=new ManagementWatch();
    private volatile String panelWaiting="";
    private final List<PlantRun> plantRuns=new ArrayList<>();
    private static final class PlantRun {
        final SettingsStore store;Map<String,Rect> regions;final Rules.Alerts alerts=new Rules.Alerts();final HarvestPolicy harvest;final NodeTracker nodes=new NodeTracker();
        boolean fresh;long refresh=-1,next;
        PlantRun(SettingsStore s){store=s;regions=s.regions();harvest=new HarvestPolicy(s.selected(),s.plant.capacity);if(s.harvestReview())harvest.uncertain();}
    }
    private void activate(PlantRun r){settings=r.store;regions=r.regions;alerts=r.alerts;harvestPolicy=r.harvest;nodeTracker=r.nodes;freshAfterHarvest=r.fresh;lastEmptyRefresh=r.refresh;}
    private void retain(PlantRun r){r.regions=regions;r.fresh=freshAfterHarvest;r.refresh=lastEmptyRefresh;}

    public String displayStatus(String fallback){return running&&!panelWaiting.isEmpty()?panelWaiting:fallback;}
    private void panelWaiting(String value){
        panelWaiting=value;main.post(()->{if(liveLog!=null)liveLog.waiting(panelWaiting);});
    }
    private void scheduleNext(long token,long due,String subject){
        if(!running||generation.get()!=token)return;
        long now=SystemClock.elapsedRealtime();panelWaiting(NextCheck.text(System.currentTimeMillis(),now,due,subject));
        main.postDelayed(tick,Math.max(100,due-now));
    }
    private void restoreManagementWatch(){
        SharedPreferences p=getSharedPreferences("monitor",MODE_PRIVATE);
        ManagementWatch.State saved=new ManagementWatch.State(p.getBoolean("management_watch_active",false),p.getLong("management_watch_missing",0),p.getInt("management_watch_step",0),p.getLong("management_watch_remaining",0),p.getBoolean("management_watch_notice",false));
        long away=Math.max(0,System.currentTimeMillis()-p.getLong("management_watch_saved",System.currentTimeMillis()));
        managementWatch=ManagementWatch.restore(SystemClock.elapsedRealtime(),away,saved);
    }
    private boolean persistManagementWatch(boolean durable){
        ManagementWatch.State state=managementWatch.state(SystemClock.elapsedRealtime());
        SharedPreferences.Editor edit=getSharedPreferences("monitor",MODE_PRIVATE).edit().putBoolean("management_watch_active",state.active).putLong("management_watch_missing",state.missingMillis).putInt("management_watch_step",state.step).putLong("management_watch_remaining",state.remainingMillis).putBoolean("management_watch_notice",state.noticeHandled).putLong("management_watch_saved",System.currentTimeMillis());
        if(durable)return edit.commit();edit.apply();return true;
    }
    private void managementSeen(){
        if(!managementWatch.seen())return;
        settings.p.edit().remove("management_wait_status").apply();persistManagementWatch(false);
        for(PlantRun run:plantRuns)run.next=0;
        status("已回到植株管理，恢复各植物原检测间隔");
    }
    private void managementMissing(long now,Exception failure){
        long delay=managementWatch.missing(now);
        String reason=failure==null?"本次仍未能确认管理界面":message(failure);
        String text;
        if(managementWatch.backingOff()){
            text="连续3分钟未确认植株管理；检查间隔延长为"+(delay/60_000)+"分钟，请检查游戏是否掉线并回到管理界面";
            settings.p.edit().putString("management_wait_status",text).apply();
            closeModels();
        }else text=reason+"；等待回到植株管理（已持续"+(managementWatch.missingMillis(now)/1000)+"秒，3分钟后降低检查频率）";
        persistManagementWatch(false);
        MailSettings mail=new MailSettings(this);
        if(managementWatch.takeNotice(mail.managementAlertReady(this))){
            if(persistManagementWatch(true)){
                String body="连续3分钟仍未能确认植株管理界面。可能退出了管理界面、游戏掉线或账号在其他设备登录。请检查平板，并回到植株管理。\n最近原因："+reason+"\n程序将每隔5、10、15、20、25分钟递增检查；本次异常只提醒一次，识别到管理界面后恢复正常巡检。";
                MailDispatcher.enqueue(this,"[异常] 农场连续3分钟未回到植株管理",body,false);
            }else RuntimeDiagnostics.record(this,"异常提醒未入队","异常提醒状态未能保存；本次未加入邮件队列");
        }
        status(text);
    }

    private final Map<Bitmap,List<Rect>> occlusions=Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<Bitmap,CardSnapshot> cardFrames=new WeakHashMap<>();
    private final int[][] cardPixelCache=new int[4][];
    private final int[] cardVisualCache=new int[4];
    private final double[] cardPercentCache=new double[4];
    private final double[] cardKgCache=new double[4];
    private final String[] cardRawCache=new String[4];
    private final boolean[] cardReadCache=new boolean[4];
    private void clearCardCache(){Arrays.fill(cardPixelCache,null);Arrays.fill(cardReadCache,false);}
    private LiveLog liveLog;
    private HarvestPolicy harvestPolicy;
    private volatile SettingsStore settings;
    private OcrEngine ocr;
    private Bitmap marker;
    private WindowManager windows;
    private LinearLayout toolbar,calibrateMenu;
    private final OverlayWindow toolbarWindow=new OverlayWindow();
    private TextView stateText,calibrationHint;
    private WindowManager.LayoutParams toolbarPosition;
    private Map<String,Rect> regions;
    private Rules.Alerts alerts;
    private NodeTracker nodeTracker;
    private FloatingCalibrator floatingCalibrator;
    private CraftRunner craftRunner;
    private FruitMonitorRunner fruitRunner;
    private volatile boolean craftRunning=false,dynamicFruitRunning=false,screenOff=false;
    private long craftRetryAfterElapsed=0,dynamicFruitNextElapsed=0;
    private volatile TaskQueue.TaskType lastCompletedTask=TaskQueue.TaskType.NONE;
    private volatile TaskQueue.TaskType urgentTask=TaskQueue.TaskType.NONE;

    public long fruitRemainingMs(){
        if(!running||!dynamicFruitRunning)return 0;
        return Math.max(0,dynamicFruitNextElapsed-SystemClock.elapsedRealtime());
    }
    public long craftRemainingMs(){
        if(!running||!craftRunning)return 0;
        CraftSettings cfg=new CraftSettings(this);
        return Math.max(0,cfg.nextDueAt()-System.currentTimeMillis());
    }
    public void enqueueUrgent(TaskQueue.TaskType task){
        if(!running||task==null||task==TaskQueue.TaskType.NONE)return;
        urgentTask=task;
        String label=task==TaskQueue.TaskType.CRAFT?"自动加工":"大果监测";
        TaskQueue.setCurrentTask(this,"已插队："+label+"（即将执行）");
        status("任务队列 · 已插队「"+label+"」，马上执行");
        CloudSync.notifyUpdated(this);
        main.removeCallbacks(tick);
        main.post(tick);
    }
    private boolean screenReceiverRegistered=false;
    private final BroadcastReceiver screenReceiver=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent intent){
            if(intent==null||destroying)return;
            String act=intent.getAction();
            if(Intent.ACTION_SCREEN_OFF.equals(act)){
                screenOff=true;
                main.removeCallbacks(overlayWatchdog);
            }else if(Intent.ACTION_SCREEN_ON.equals(act)||Intent.ACTION_USER_PRESENT.equals(act)){
                screenOff=false;
                if(connected&&!DeviceRole.viewer(MonitorService.this)){
                    ensureOverlays();restoreOverlays();
                    main.removeCallbacks(overlayWatchdog);main.postDelayed(overlayWatchdog,PowerPolicy.WATCHDOG_INTERVAL_MS);
                }
            }
        }
    };
    private final Runnable tick=()->submitCycle(generation.get());
    private final Runnable overlayRefresh=this::restoreOverlays;
    private final Runnable overlayWatchdog=new Runnable(){public void run(){if(!connected||destroying||screenOff||DeviceRole.viewer(MonitorService.this))return;ensureOverlays();restoreOverlays();main.postDelayed(this,PowerPolicy.WATCHDOG_INTERVAL_MS);}};

    @Override protected void onServiceConnected() {
        super.onServiceConnected();settings=new SettingsStore(this);windows=(WindowManager)getSystemService(WINDOW_SERVICE);keyguard=getSystemService(KeyguardManager.class);
        craftRunner=new CraftRunner(this);
        fruitRunner=new FruitMonitorRunner(this);
        floatingCalibrator=new FloatingCalibrator(this,windows,new FloatingCalibrator.Callbacks(){
            @Override public String foregroundPackage(){return activePackage();}
            @Override public void testStep(boolean isBox,Rect target,Runnable finished){dispatchCalibratorTest(isBox,target,finished);}
            @Override public void onClosed(FloatingCalibrator.Mode mode,boolean changed){
                if(changed){
                    if(mode==FloatingCalibrator.Mode.FRUIT)status("大果监测界面标定已保存："+new FruitMonitorSettings(MonitorService.this).calibrationSummary());
                    else status("脚本悬浮标定已保存："+new CraftSettings(MonitorService.this).calibrationSummary());
                }
                restoreOverlays();
                if(liveLog!=null)liveLog.refreshRows();
            }
            @Override public void onFeedback(String message){status(message);}
        });
        if(!screenReceiverRegistered){
            IntentFilter filter=new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            registerReceiver(screenReceiver,filter);
            screenReceiverRegistered=true;
        }
        connected=true;destroying=false;settingsPage=MainActivity.foreground;instance=this;
        restoreManagementWatch();settings.p.edit().remove("management_wait_status").apply();
        settings.p.edit().putString("service_error","").putString("toolbar_error","").putString("log_error","").putString("service_state","connected").apply();
        try{AccessibilityServiceInfo info=getServiceInfo();if(info!=null){info.flags|=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;setServiceInfo(info);}}
        catch(RuntimeException e){diagnostic("service_error","窗口读取配置未生效："+message(e));}
        for(PlantProfile plant:PlantCatalog.get(this).list()){SettingsStore stored=new SettingsStore(this,plant);if(stored.p.getBoolean("harvest_inflight",false))stored.p.edit().putBoolean("harvest_review",true).apply();}
        try{createChannels();}catch(RuntimeException e){diagnostic("service_error","通知初始化失败："+message(e));}
        if(DeviceRole.viewer(this)){deviceRoleChanged();return;}
        ensureOverlays();status(settings.ready()||new FruitMonitorSettings(this).ready()||new CraftSettings(this).ready()?"服务已连接，检测未自动开始；回游戏点浮条“开始”":"待命：回游戏点浮条“标定”配置大果界面或自动脚本");restoreOverlays();
        CloudSync.connected(this);
        main.removeCallbacks(overlayWatchdog);main.postDelayed(overlayWatchdog,PowerPolicy.WATCHDOG_INTERVAL_MS);
        if(PendingCalibration.exists(this))settings.p.edit().putString("calibration_hint","有未保存的标定截图；回首页点“继续标定”。这条提示不是退出原因。").apply();
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {if(connected&&!capturing&&!interacting&&!DeviceRole.viewer(this)){main.removeCallbacks(overlayRefresh);main.postDelayed(overlayRefresh,60);}}
    @Override public void onInterrupt() {RuntimeDiagnostics.record(this,"无障碍中断","系统调用 onInterrupt；请检查无障碍状态");stopMonitor("无障碍被系统中断，请重新连接服务");}
    @Override public boolean onUnbind(Intent intent){RuntimeDiagnostics.record(this,"无障碍断开","系统解除服务连接；不会自动重新开启权限");connected=false;stopMonitor("无障碍连接已断开，请在系统设置重新开启");return super.onUnbind(intent);}
    @Override public void onTrimMemory(int level){super.onTrimMemory(level);if(level!=TRIM_MEMORY_UI_HIDDEN&&level>=TRIM_MEMORY_RUNNING_LOW){RuntimeDiagnostics.record(this,"内存压力","level="+level+"；本轮后释放识别模型，下轮自动重载");if(!worker.isShutdown())worker.execute(()->{closeModels();});}}
    private void closeModels(){try{if(ocr!=null)ocr.close();}catch(Exception ignored){}ocr=null;}
    private void ensureOcr() throws Exception {if(ocr==null)ocr=new OcrEngine(this);}
    private void ensureResources() throws Exception {
        ensureOcr();
        if(marker==null)try(InputStream in=getAssets().open("planet-marker.png")){marker=BitmapFactory.decodeStream(in);}
        if(marker==null)throw new IOException("果实定位资源未加载，请重试");
    }
    public boolean isMonitoring() {return running;}
    public boolean isConnected(){return connected&&!destroying;}
    public void deviceRoleChanged(){
        if(!isConnected())return;
        main.removeCallbacks(overlayWatchdog);main.removeCallbacks(overlayRefresh);
        if(DeviceRole.viewer(this)){
            if(floatingCalibrator!=null)floatingCalibrator.close();
            stopMonitor("已切换为远程查看端，本机监测已停止");
            removeToolbar();removeLog();
            if(!worker.isShutdown())worker.execute(()->{closeModels();if(marker!=null){marker.recycle();marker=null;}});
        }else{settingsPage=MainActivity.foreground;ensureOverlays();restoreOverlays();main.postDelayed(overlayWatchdog,PowerPolicy.WATCHDOG_INTERVAL_MS);}
    }
    private void diagnostic(String key,String value){if(settings!=null)settings.p.edit().putString(key,value).apply();android.util.Log.w("StarflowerOverlay",value);}
    private boolean overlayNight;
    private boolean removeToolbar(){
        try{toolbarWindow.remove(windows);toolbar=null;calibrateMenu=null;stateText=null;calibrationHint=null;return true;}
        catch(RuntimeException e){diagnostic("toolbar_error","控制条移除待重试："+message(e));return false;}
    }
    private boolean removeLog(){
        try{if(liveLog!=null)liveLog.destroy();liveLog=null;return true;}
        catch(RuntimeException e){diagnostic("log_error","日志浮窗移除待重试："+message(e));return false;}
    }
    private void ensureOverlays(){
        if(DeviceRole.viewer(this))return;
        boolean changed=overlayNight!=AppTheme.night();
        int x=toolbarPosition==null?dp(8):toolbarPosition.x,y=toolbarPosition==null?Math.max(dp(40),getResources().getDisplayMetrics().heightPixels-dp(56)):toolbarPosition.y;
        String display=liveLog==null?"star":liveLog.displayPlant();
        if(changed){
            if(capturing||interacting)return;
            if(!removeToolbar()||!removeLog())return;
            overlayNight=AppTheme.night();
        }
        // addView registers a parent before the asynchronous first attachment.
        // A registered window must never be abandoned just because attachment is pending.
        if(toolbar!=null&&!toolbarWindow.present()&&!removeToolbar())return;
        if(toolbar==null)try{
            showToolbar();if(changed){toolbarPosition.x=x;toolbarPosition.y=y;}
            settings.p.edit().putString("toolbar_error","").apply();
        }catch(RuntimeException e){removeToolbar();diagnostic("toolbar_error","控制条创建失败："+message(e));}
        if(liveLog!=null&&!liveLog.attached()&&!removeLog())return;
        if(liveLog==null)try{liveLog=new LiveLog(this,display);liveLog.waiting(panelWaiting);settings.p.edit().putString("log_error","").apply();}
        catch(RuntimeException e){diagnostic("log_error","日志浮窗创建失败："+message(e));}
    }
    public void settingsPageChanged(boolean visible){settingsPage=visible;previewControls=false;restoreOverlays();}
    public void resetOverlayPositions(){
        if(!isConnected())return;ensureOverlays();previewControls=true;
        if(toolbar!=null){toolbarPosition.x=dp(8);toolbarPosition.y=Math.max(dp(8),getResources().getDisplayMetrics().heightPixels-dp(58));toolbar.post(this::clampToolbar);}
        if(liveLog!=null)liveLog.resetPosition();
        status(toolbar==null?settings.p.getString("toolbar_error","控制条创建失败，请查看下方诊断"):"已重置浮条位置；切回游戏后保持显示");restoreOverlays();
    }
    public String overlayDiagnostics(){
        StringBuilder out=new StringBuilder(isConnected()?"服务已连接":"服务未连接");
        out.append("；控制条：").append(toolbar==null?"未创建":toolbar.getVisibility()==View.VISIBLE?"显示中":"暂时隐藏");
        for(String key:new String[]{"service_error","toolbar_error","log_error","runtime_diagnostic"}){String value=LogTime.readable(settings.p.getString(key,""));if(!value.isEmpty())out.append('\n').append(value);}
        return out.toString();
    }
    private int dp(float value) {return Math.round(value*getResources().getDisplayMetrics().density);}
    private void status(String text) {
        SettingsStore cur=settings;
        boolean skipPrefix=text.startsWith("自动工具")||text.startsWith("自动脚本")||text.startsWith("大果监测")||text.startsWith("脚本悬浮")||dynamicFruitRunning||plantRuns.isEmpty();
        final String shown=running&&cur!=null&&!skipPrefix&&!text.startsWith(cur.plant.name+" · ")?cur.plant.name+" · "+text:text;
        if(cur!=null)cur.status(shown);
        CloudSync.status(this,shown);
        main.post(()->{try{if(stateText!=null){boolean capture=calibration.stage()==CalibrationFlow.Stage.CAPTURING,failed=calibration.stage()==CalibrationFlow.Stage.FAILED;stateText.setText(capture?"截图中":failed?"标定失败":running?"运行中":"已停止");stateText.setTextColor(failed?AppTheme.RED:capture?AppTheme.readingColor(0xff996316):running?AppTheme.readingColor(0xff1565c0):AppTheme.MUTED);stateText.setBackground(AppTheme.shape(this,AppTheme.night()?AppTheme.SOFT:failed?0xfffbeceb:capture?0xfffff3db:running?0xffe8f1fb:AppTheme.BG,0,10));}if(liveLog!=null)liveLog.status(shown);}catch(RuntimeException e){diagnostic("log_error","日志更新失败："+message(e));}});
    }
    private void calibrationFeedback(String text) {
        status(text);new SettingsStore(this).p.edit().putString("calibration_hint",text).apply();
        main.post(()->{if(calibrationHint!=null){calibrationHint.setText(UiLog.state(text));calibrationHint.setVisibility(text.isEmpty()?View.GONE:View.VISIBLE);toolbar.post(this::clampToolbar);}});
    }
    public boolean calibrationBusy() {return calibration.busy();}
    public boolean calibrationCapturing() {return calibration.stage()==CalibrationFlow.Stage.CAPTURING;}
    public interface CalibrationWork {void run(OcrEngine reader) throws Exception;}
    public void validateCalibration(CalibrationWork work,java.util.function.Consumer<String> callback){
        worker.execute(()->{
            String error=null;
            try{ensureOcr();work.run(ocr);}
            catch(OutOfMemoryError e){error="标定核对内存不足，请关闭标定页后重试";RuntimeDiagnostics.record(this,"标定内存不足",error);}
            catch(Exception e){error=message(e);}
            finally{closeModels();}
            final String result=error;main.post(()->callback.accept(result));
        });
    }
    public boolean calibrationOpened() {
        boolean opened=calibration.opened();
        if(opened){stopMonitor("正在打开标定，当前检测已停止");worker.execute(this::closeModels);}
        if(opened){getSystemService(NotificationManager.class).cancel(4);calibrationFeedback("正在标定，可保留进度后回游戏补充截图");restoreOverlays();}
        return opened;
    }
    public void calibrationClosed(boolean saved) {
        calibration.closed(PendingCalibration.exists(this));
        if(liveLog!=null)liveLog.calibrationChanged();
        if(saved){calibrationFeedback("");status("标定已保存；返回游戏后点浮条开始");}
        else calibrationFeedback("标定进度已保留，回游戏调整画面后可再次点标定");
        restoreOverlays();
    }
    private void createChannels() {
        NotificationManager nm=getSystemService(NotificationManager.class);
        NotificationChannel status=new NotificationChannel("status","检测运行状态",NotificationManager.IMPORTANCE_LOW);
        status.setSound(null,null);status.enableVibration(false);nm.createNotificationChannel(status);
        NotificationChannel alert=new NotificationChannel("alerts","果实无声提醒",NotificationManager.IMPORTANCE_HIGH);
        alert.setSound(null,null);alert.enableVibration(false);nm.createNotificationChannel(alert);
    }
    private Notification notification(String title,String body,String channel,boolean ongoing) {
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,channel).setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle(title).setContentText(body)
                .setContentIntent(open).setOnlyAlertOnce(true).setSound(null).setVibrate(new long[0]).setDefaults(0).setOngoing(ongoing).setAutoCancel(!ongoing).build();
    }
    private void notifyStatus(boolean visible) {
        try {
            if(visible){
                boolean hasFruit=dynamicFruitRunning||!plantRuns.isEmpty();
                String desc=hasFruit&&craftRunning?"大果监测 + 自动工具制作并行协同中":craftRunning?"自动工具制作脚本运行中 · 按设定定时领取与续做":dynamicFruitRunning?"大果监测动态巡检中 · 自动识别单果/多果卡片":"按已启用植物分别巡检 · 保持各自检测模式";
                Notification notice=notification("农场自动化正在运行",desc,"status",true);
                if(Build.VERSION.SDK_INT>=34)startForeground(1,notice,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);else startForeground(1,notice);
                foregroundRun=true;settings.p.edit().putString("foreground_state","运行保护已启用").apply();
            }else{if(foregroundRun)stopForeground(STOP_FOREGROUND_REMOVE);foregroundRun=false;getSystemService(NotificationManager.class).cancel(1);}
        }catch(RuntimeException e){settings.p.edit().putString("foreground_state","运行保护未启用："+message(e)).apply();diagnostic("service_error","运行保护未启用："+message(e));RuntimeDiagnostics.record(this,"运行保护失败",message(e));}
    }
    private Button button(String label,Runnable action) {
        Button b=AppTheme.button(this,label,false);b.setTextColor(AppTheme.INK);b.setTextSize(11);b.setMinWidth(0);b.setMinimumWidth(0);b.setMinHeight(dp(40));b.setMinimumHeight(dp(40));b.setPadding(dp(5),0,dp(5),0);b.setLayoutParams(new LinearLayout.LayoutParams(dp(38),dp(40)));b.setOnClickListener(v->action.run());return b;
    }
    private void toggleCalibrateMenu(){
        if(calibrateMenu==null){calibrate();return;}
        boolean show=calibrateMenu.getVisibility()!=View.VISIBLE;
        calibrateMenu.setVisibility(show?View.VISIBLE:View.GONE);
        if(toolbar!=null)toolbar.post(this::clampToolbar);
    }
    private void showToolbar() {
        toolbar=new LinearLayout(this);toolbar.setOrientation(LinearLayout.VERTICAL);toolbar.setPadding(dp(4),0,dp(4),0);toolbar.setBackground(AppTheme.shape(this,AppTheme.WHITE,AppTheme.LINE,14));
        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);toolbar.addView(row,new LinearLayout.LayoutParams(-2,dp(40)));
        stateText=new TextView(this);stateText.setText(running?"运行中":"已停止");stateText.setTextSize(11);stateText.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL));stateText.setTextColor(AppTheme.MUTED);stateText.setGravity(Gravity.CENTER);stateText.setBackground(AppTheme.shape(this,AppTheme.BG,0,10));row.addView(stateText,new LinearLayout.LayoutParams(dp(44),dp(32)));
        row.addView(button("开始",this::startMonitor));row.addView(button("停止",()->stopMonitor("已停止")));row.addView(button("标定",this::toggleCalibrateMenu));
        row.addView(button("设置",()->{try{startActivity(new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));}catch(RuntimeException e){calibrationFeedback("请从手机桌面打开星球花观察器："+message(e));}}));
        calibrateMenu=new LinearLayout(this);calibrateMenu.setGravity(Gravity.CENTER_VERTICAL);calibrateMenu.setPadding(dp(2),dp(2),dp(2),dp(4));calibrateMenu.setVisibility(View.GONE);
        Button fruitCal=AppTheme.button(this,"大果标定",true);fruitCal.setTextSize(11);fruitCal.setMinHeight(dp(32));fruitCal.setMinimumHeight(dp(32));fruitCal.setPadding(dp(8),0,dp(8),0);
        fruitCal.setOnClickListener(v->{calibrateMenu.setVisibility(View.GONE);openFruitCalibrator(null);});
        Button craftCal=AppTheme.button(this,"脚本标定",false);craftCal.setTextSize(11);craftCal.setMinHeight(dp(32));craftCal.setMinimumHeight(dp(32));craftCal.setPadding(dp(8),0,dp(8),0);
        craftCal.setOnClickListener(v->{calibrateMenu.setVisibility(View.GONE);openFloatingCalibrator(null);});
        Button openWorkshop=AppTheme.button(this,"加工工坊",false);openWorkshop.setTextSize(11);openWorkshop.setMinHeight(dp(32));openWorkshop.setMinimumHeight(dp(32));openWorkshop.setPadding(dp(8),0,dp(8),0);
        openWorkshop.setOnClickListener(v->{calibrateMenu.setVisibility(View.GONE);try{startActivity(new Intent(this,CraftActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));}catch(RuntimeException ignored){}});
        LinearLayout.LayoutParams calLp=new LinearLayout.LayoutParams(-2,dp(32));calLp.rightMargin=dp(4);
        LinearLayout.LayoutParams calLp2=new LinearLayout.LayoutParams(-2,dp(32));calLp2.rightMargin=dp(4);
        calibrateMenu.addView(fruitCal,calLp);calibrateMenu.addView(craftCal,calLp2);calibrateMenu.addView(openWorkshop,new LinearLayout.LayoutParams(-2,dp(32)));
        toolbar.addView(calibrateMenu,new LinearLayout.LayoutParams(-2,-2));
        calibrationHint=new TextView(this);calibrationHint.setTextSize(12);calibrationHint.setTextColor(AppTheme.readingColor(0xff20336b));calibrationHint.setPadding(dp(8),0,dp(8),dp(6));String hint=settings.p.getString("calibration_hint","");calibrationHint.setText(UiLog.state(hint));calibrationHint.setVisibility(hint.isEmpty()?View.GONE:View.VISIBLE);
        toolbar.addView(calibrationHint,new LinearLayout.LayoutParams(Math.min(dp(420),getResources().getDisplayMetrics().widthPixels-dp(24)),-2));
        toolbarPosition=new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,PixelFormat.TRANSLUCENT);
        toolbarPosition.gravity=Gravity.TOP|Gravity.LEFT;toolbarPosition.x=dp(8);toolbarPosition.y=Math.max(dp(40),getResources().getDisplayMetrics().heightPixels-dp(56));
        stateText.setOnTouchListener(new View.OnTouchListener(){float x,y;int ox,oy;public boolean onTouch(View v,android.view.MotionEvent e){if(e.getAction()==MotionEvent.ACTION_DOWN){x=e.getRawX();y=e.getRawY();ox=toolbarPosition.x;oy=toolbarPosition.y;return true;}if(e.getAction()==MotionEvent.ACTION_MOVE){toolbarPosition.x=ox+Math.round(e.getRawX()-x);toolbarPosition.y=oy+Math.round(e.getRawY()-y);clampToolbar();return true;}return true;}});
        toolbarWindow.add(windows,toolbar,toolbarPosition);
        toolbar.post(this::clampToolbar);
    }
    private void clampToolbar() {
        if(toolbar==null||!toolbar.isAttachedToWindow()||destroying)return;toolbarPosition.x=Math.max(0,Math.min(toolbarPosition.x,getResources().getDisplayMetrics().widthPixels-toolbar.getWidth()));toolbarPosition.y=Math.max(0,Math.min(toolbarPosition.y,getResources().getDisplayMetrics().heightPixels-Math.max(dp(46),toolbar.getHeight())));
        try{windows.updateViewLayout(toolbar,toolbarPosition);if(liveLog!=null)liveLog.anchorAbove(bounds(toolbar));}catch(RuntimeException e){diagnostic("toolbar_error","浮条位置更新失败："+message(e));}
    }
    @Override public void onConfigurationChanged(Configuration c) {super.onConfigurationChanged(c);main.post(()->{clampToolbar();if(liveLog!=null)liveLog.orientationChanged();});}
    private String activePackage() {
        List<WindowTarget.Candidate> candidates=new ArrayList<>();
        try {
            for(AccessibilityWindowInfo window:getWindows())try {
                if(window.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION)continue;
                AccessibilityNodeInfo root=window.getRoot();if(root==null)continue;
                try{candidates.add(new WindowTarget.Candidate(root.getPackageName()==null?"":root.getPackageName().toString(),true,window.isFocused(),window.isActive()));}finally{root.recycle();}
            }finally{window.recycle();}
            if(!candidates.isEmpty())return WindowTarget.choose(candidates,"");
            AccessibilityNodeInfo root=getRootInActiveWindow();if(root==null)return "";
            try{return root.getPackageName()==null?"":root.getPackageName().toString();}finally{root.recycle();}
        }catch(RuntimeException e){return "";}
    }
    private void checkGame() {
        checkGamePackage(settings.game());
    }
    private void checkGamePackage(String expectedPackage) {
        if(getSystemService(KeyguardManager.class).isKeyguardLocked())throw new ManagementWatch.Unavailable("手机已锁屏，等待回到游戏");
        if(expectedPackage==null||expectedPackage.isEmpty()||!expectedPackage.equals(activePackage()))throw new ManagementWatch.Unavailable("等待你回到已标定的游戏界面");
    }
    private void check(long token) {
        if(!running||generation.get()!=token||Thread.currentThread().isInterrupted())throw new CancellationException();checkGame();
    }
    private void checkTokenAndGame(long token,String expectedPackage) {
        if(generation.get()!=token||Thread.currentThread().isInterrupted())throw new CancellationException();
        checkGamePackage(expectedPackage);
    }
    private Bitmap capture() throws Exception {
        // Android 11+ AccessibilityService.takeScreenshot enforces ~1s minimum interval; pace calls cleanly.
        long waitMs=1050L-(SystemClock.elapsedRealtime()-lastCaptureElapsed);
        if(waitMs>0)Thread.sleep(waitMs);
        long captureId=captureSequence.incrementAndGet();
        CompletableFuture<Bitmap> future=new CompletableFuture<>();
        main.post(()->{
            capturing=true;
            main.postDelayed(()->{
                if(future.isDone())return;
                lastCaptureElapsed=SystemClock.elapsedRealtime();
                try{final List<Rect> covered=overlayBounds();takeScreenshot(Display.DEFAULT_DISPLAY,getMainExecutor(),new TakeScreenshotCallback(){
                public void onSuccess(ScreenshotResult result){
                    Bitmap hardware=null,bitmap=null;
                    try(HardwareBuffer buffer=result.getHardwareBuffer()) {
                        if(future.isDone())return;
                        hardware=Bitmap.wrapHardwareBuffer(buffer,result.getColorSpace());
                        if(hardware==null)throw new IOException("截图不可读");
                        bitmap=hardware.copy(Bitmap.Config.ARGB_8888,false);
                        if(bitmap==null)throw new IOException("截图复制失败");
                        occlusions.put(bitmap,covered);if(future.complete(bitmap))bitmap=null;
                    }catch(OutOfMemoryError e){future.completeExceptionally(new IOException("截图内存暂时不足，下轮继续重试",e));}
                    catch(Exception e){future.completeExceptionally(e);}
                    finally{if(hardware!=null)hardware.recycle();if(bitmap!=null)bitmap.recycle();}
                }
                public void onFailure(int error){future.completeExceptionally(new IOException(screenshotError(error)));}
                });}catch(RuntimeException e){future.completeExceptionally(new IOException("截图调用失败："+message(e),e));}
            },180);
        });
        try{return future.get(10,TimeUnit.SECONDS);}catch(TimeoutException e){throw new IOException("系统截图超过10秒没有返回，请停止后重新截图",e);}finally{future.cancel(false);main.post(()->{if(captureSequence.get()==captureId){capturing=false;restoreOverlays();}});}
    }
    private static String screenshotError(int error) {
        switch(error){
            case ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS:return "截图失败：无障碍截图权限未生效（2），请重新连接服务";
            case ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT:return "截图过于频繁（3），请稍后重试";
            case ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY:return "截图失败：屏幕不可用（4），请回到手机主屏幕中的游戏";
            case ERROR_TAKE_SCREENSHOT_SECURE_WINDOW:return "系统不允许截取当前受保护画面（6）";
            default:return "系统截图失败，错误码"+error+"；可回观察器首页查看状态";
        }
    }
    private void restoreOverlays() {
        if(settings==null||destroying)return;
        boolean locked=keyguard!=null&&keyguard.isKeyguardLocked();
        boolean floatCalOpen=floatingCalibrator!=null&&floatingCalibrator.isOpen();
        boolean visible=!DeviceRole.viewer(this)&&!floatCalOpen&&OverlayPolicy.visible(connected,locked,capturing,interacting,calibration.stage()==CalibrationFlow.Stage.OPEN,settingsPage,previewControls);
        if(toolbar!=null){
            toolbar.setVisibility(visible?View.VISIBLE:View.INVISIBLE);
            if(toolbarPosition!=null&&toolbar.isAttachedToWindow()){
                boolean dim=visible&&running&&!settingsPage&&!capturing&&!interacting&&PowerPolicy.dimScreen(this);
                float wantedBright=dim?0.01f:WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
                if(Float.compare(toolbarPosition.screenBrightness,wantedBright)!=0){
                    toolbarPosition.screenBrightness=wantedBright;
                    try{windows.updateViewLayout(toolbar,toolbarPosition);}catch(RuntimeException ignored){}
                }
            }
        }
        if(liveLog!=null)liveLog.visible(visible);
    }
    public void openFloatingCalibrator(String initialStepKey) {
        if(DeviceRole.viewer(this)||!isConnected()||floatingCalibrator==null)return;
        stopMonitor("进入游戏内脚本悬浮标定，监测已暂停");
        main.post(()->{
            if(destroying||!connected)return;
            floatingCalibrator.show(FloatingCalibrator.Mode.CRAFT,initialStepKey);
            restoreOverlays();
        });
    }
    public void openFruitCalibrator(String initialStepKey) {
        if(DeviceRole.viewer(this)||!isConnected()||floatingCalibrator==null)return;
        stopMonitor("进入大果监测悬浮标定，监测已暂停");
        main.post(()->{
            if(destroying||!connected)return;
            floatingCalibrator.show(FloatingCalibrator.Mode.FRUIT,initialStepKey);
            restoreOverlays();
        });
    }
    public void requestCraftCalibration(long delayMs,String initialStepKey) {
        if(DeviceRole.viewer(this)||!isConnected())return;
        stopMonitor("准备脚本悬浮标定，请切回游戏");
        long token=generation.get();
        main.postDelayed(()->{
            if(connected&&!destroying&&generation.get()==token)openFloatingCalibrator(initialStepKey);
        },Math.max(0,delayMs));
    }
    public void requestFruitCalibration(long delayMs,String initialStepKey) {
        if(DeviceRole.viewer(this)||!isConnected())return;
        stopMonitor("准备大果监测界面标定，请切回游戏");
        long token=generation.get();
        main.postDelayed(()->{
            if(connected&&!destroying&&generation.get()==token)openFruitCalibrator(initialStepKey);
        },Math.max(0,delayMs));
    }
    public void runFruitTestScan(long delayMs) {
        if(DeviceRole.viewer(this)||!isConnected())return;
        FruitMonitorSettings fruit=new FruitMonitorSettings(this);
        if(!fruit.ready()){status("大果监测界面尚未标定："+fruit.calibrationSummary());return;}
        if(fruit.enabledRules().isEmpty()){status("请先在大果监测中至少启用一种植株");return;}
        stopMonitor("请切回「植株管理」界面，稍后开始单次大果试扫");
        long token=generation.incrementAndGet();
        main.postDelayed(()->{
            if(!connected||destroying||generation.get()!=token)return;
            worker.execute(()->{
                try{
                    if(generation.get()!=token)return;
                    ensureOcr();
                    fruitRunner.runScan(craftHost,token,true);
                    main.post(()->{if(liveLog!=null)liveLog.refreshRows();});
                }catch(CancellationException ignored){}
                catch(Exception e){
                    new FruitMonitorSettings(this).setLastSummary("试扫未完成："+message(e));
                    status("大果监测试扫未完成："+message(e));
                }
            });
        },Math.max(0,delayMs));
    }
    public void runCraftTest(boolean collectOnly,long delayMs) {
        if(DeviceRole.viewer(this)||!isConnected())return;
        CraftSettings craft=new CraftSettings(this);
        if(!craft.ready()){status("自动工具尚未标定完成："+craft.calibrationSummary());return;}
        stopMonitor("请切回游戏，稍后开始单次脚本测试");
        long token=generation.incrementAndGet();
        main.postDelayed(()->{
            if(!connected||destroying||generation.get()!=token)return;
            worker.execute(()->{
                try{
                    if(generation.get()!=token)return;
                    if(CraftPreset.MODE_OCR.equals(new CraftSettings(this).activePreset().locateMode))ensureOcr();
                    craftRunner.runTest(craftHost,token,collectOnly);
                }catch(CancellationException ignored){}
                catch(Exception e){
                    new CraftSettings(this).setStatus("测试未完成："+message(e));
                    status("自动工具测试未完成："+message(e));
                }
            });
        },Math.max(0,delayMs));
    }
    private void dispatchCalibratorTest(boolean isBox,Rect target,Runnable finished) {
        main.postDelayed(()->{
            if(destroying||!connected){finished.run();return;}
            Path path=new Path();
            long duration;
            if(isBox){
                float cx=target.exactCenterX();
                path.moveTo(cx,target.top+target.height()*0.76f);
                path.lineTo(cx,target.top+target.height()*0.26f);
                duration=420;
            }else{
                path.moveTo(target.exactCenterX(),target.exactCenterY());
                duration=70;
            }
            try{
                boolean ok=dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(path,0,duration)).build(),new GestureResultCallback(){
                    @Override public void onCompleted(GestureDescription d){main.postDelayed(finished,450);}
                    @Override public void onCancelled(GestureDescription d){main.post(finished);}
                },main);
                if(!ok)main.post(finished);
            }catch(RuntimeException e){main.post(finished);}
        },140);
    }
    public void calibrate() {
        requestCalibration(0);
    }
    public void requestCalibration(long delay) {
        if(DeviceRole.viewer(this))return;
        if(editingPlants){calibrationFeedback("正在更新植株设置，请稍候");return;}
        if(PlantCatalog.get(this).list().isEmpty()){calibrationFeedback("请先在设置中新增植株");return;}
        if(calibration.busy()){calibrationFeedback("标定正在进行，请等待截图，或先关闭已打开的标定页");return;}
        stopMonitor("准备标定，请保持当前植物展开");
        long token=calibration.begin();if(token<0)return;
        calibrationFeedback(delay>0?"请在5秒内切回游戏，将截取一次画面":"正在截取游戏画面，请稍候…");
        main.postDelayed(()->{if(calibration.current(token))captureCalibration(token);},delay);
    }
    private void captureCalibration(long token) {
        worker.execute(()->{
            settings=new SettingsStore(this);Bitmap frame=null;
            try {
                if(!calibration.current(token))return;
                if(getSystemService(KeyguardManager.class).isKeyguardLocked())throw new IllegalArgumentException("请先解锁手机，再回游戏截图标定");
                String pkg=activePackage();
                if(pkg.isEmpty()||pkg.equals(getPackageName())||pkg.startsWith("com.android."))throw new IllegalArgumentException("先打开游戏的植株管理，展开当前植物，再点浮条标定");
                closeModels();frame=capture();
                if(!calibration.current(token))return;
                if(!pkg.equals(activePackage()))throw new IllegalArgumentException("截图时前台应用发生变化，请回游戏重试");
                PendingCalibration.save(this,frame,pkg);
                if(!calibration.ready(token))return;
                main.post(()->{
                    if(!calibration.isReady(token))return;
                    calibrationFeedback("截图已保存；若标定页未打开，请回观察器首页点“继续标定”");
                    try{getSystemService(NotificationManager.class).notify(4,notification("标定截图已就绪","回观察器点“继续标定”；可分多次截图保留进度","status",false));}catch(SecurityException ignored){}
                    try{startActivity(new Intent(this,CalibrationActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));}
                    catch(RuntimeException e){calibrationFeedback("截图已保存。请从桌面打开观察器，再点“继续标定”");}
                });
            }catch(OutOfMemoryError e){if(calibration.failed(token))calibrationFeedback("截图标定内存暂时不足，请重试");}
            catch(Exception e){if(calibration.failed(token))calibrationFeedback("标定未完成："+message(e));}finally{if(frame!=null)frame.recycle();}
        });
    }
    public void editPlants(Runnable mutation,java.util.function.Consumer<String> callback){
        if(calibration.busy()||editingPlants){callback.accept("请先关闭标定页，或等待当前保存完成");return;}
        if(worker.isShutdown()){callback.accept("服务正在关闭，请稍后重试");return;}
        editingPlants=true;stopMonitor("植株设置正在更新，检测已停止");
        worker.execute(()->{
            String error=null;
            try{mutation.run();plantRuns.clear();settings=new SettingsStore(this);closeModels();}
            catch(Exception failure){error=message(failure);}
            final String result=error;
            main.post(()->{editingPlants=false;if(liveLog!=null)liveLog.refreshRows();callback.accept(result);});
        });
    }
    public void startMonitor() {
        if(DeviceRole.viewer(this))return;
        if(running)return;
        if(editingPlants){status("正在更新植株设置，请稍候");return;}
        if(calibration.busy()||(floatingCalibrator!=null&&floatingCalibrator.isOpen())){status("请先完成或关闭标定");return;}
        FruitMonitorSettings fruitV2=new FruitMonitorSettings(this);
        final boolean dynFruitOn=fruitV2.enabled();
        if(dynFruitOn){
            if(!fruitV2.ready()){status("大果监测界面尚未标定："+fruitV2.calibrationSummary());return;}
            if(fruitV2.enabledRules().isEmpty()){status("大果监测已开启，但尚未勾选任何要监测的植株");return;}
        }
        final List<PlantRun> planned=new ArrayList<>();
        if(!dynFruitOn){
            for(PlantProfile plant:PlantCatalog.get(this).list()){SettingsStore s=new SettingsStore(this,plant);if(!s.enabled())continue;
                if(s.selected().isEmpty())continue;
                if(!s.ready()){status(plant.name+(s.nodes()&&!s.regions().containsKey("weight_values")?"节点追踪需补标属性重量数字区域，原有标定保留":"尚未完成标定，请补齐或取消启用该植物"));return;}
                planned.add(new PlantRun(s));
            }
        }
        CraftSettings craft=new CraftSettings(this);
        final boolean craftOn=craft.enabled();
        if(craftOn&&!craft.ready()){status("自动工具制作尚未标定完整："+craft.calibrationSummary());return;}
        boolean anyFruit=dynFruitOn||!planned.isEmpty();
        if(!anyFruit&&!craftOn){status("请至少启用「大果监测」或「自动加工工坊」模块之一");return;}
        if(anyFruit&&craftOn&&!craft.coexistWithFruit()){status("当前关闭了双模块并行协同；请只启用「大果监测」或「自动工具制作」之一，或开启并行协同");return;}
        if(craftOn&&craft.nextDueAt()==0){
            craft.saveRuntimeState(craft.startWithCollect()?CraftSettings.PHASE_COLLECT:CraftSettings.PHASE_CRAFT,0,craft.completedRounds());
        }
        calibration.closed(PendingCalibration.exists(this));calibrationFeedback("");
        running=true;craftRunning=craftOn;dynamicFruitRunning=dynFruitOn;
        craftRetryAfterElapsed=0;dynamicFruitNextElapsed=0;panelWaiting("");
        lastCompletedTask=TaskQueue.TaskType.NONE;urgentTask=TaskQueue.TaskType.NONE;
        TaskQueue.setCurrentTask(this,"队列启动中（策略："+TaskQueue.getPolicy(this).label+"）");
        if(fruitRunner!=null)fruitRunner.resetAlerts();
        long token=generation.incrementAndGet();
        plantRuns.clear();plantRuns.addAll(planned);
        String startMsg=anyFruit&&craftOn?"任务队列启动（"+TaskQueue.getPolicy(this).label+" · 大果+加工协同）":craftOn?"自动工具制作模块已启动…":dynFruitOn?"大果监测动态巡检启动中（线性估重模式）…":"正在加载本地识别模型，按各植物间隔轮流巡检…";
        status(startMsg);notifyStatus(true);CloudSync.notifyUpdated(this);
        worker.execute(()->{
            if(!running||generation.get()!=token)return;
            outsideManagement=false;
            managementWatch.checkNow(SystemClock.elapsedRealtime());
            if(settings!=null)settings.p.edit().remove("management_wait_status").apply();
            main.post(()->submitCycle(token));
        });
    }
    public void stopMonitor(String reason) {running=false;craftRunning=false;dynamicFruitRunning=false;urgentTask=TaskQueue.TaskType.NONE;panelWaiting("");generation.incrementAndGet();TaskQueue.setCurrentTask(this,"已停止");for(PlantProfile plant:PlantCatalog.get(this).list()){SettingsStore s=new SettingsStore(this,plant);if(s.p.getBoolean("harvest_inflight",false))s.p.edit().putBoolean("harvest_review",true).apply();}calibration.cancelCapture();main.removeCallbacks(tick);if(settings!=null)settings.p.edit().remove("management_wait_status").apply();status(reason);notifyStatus(false);CloudSync.notifyUpdated(this);}
    public void requestDelayedStart(long delay) {
        if(DeviceRole.viewer(this))return;
        stopMonitor("请切回游戏，稍后开始运行");notifyStatus(true);long token=generation.get();
        main.postDelayed(()->{if(generation.get()==token&&!running)startMonitor();},delay);
    }
    private final AutomationHost craftHost=new AutomationHost(){
        @Override public void checkActive(long token,String expectedPackage){checkTokenAndGame(token,expectedPackage);}
        @Override public Bitmap capture(long token) throws Exception {if(generation.get()!=token||Thread.currentThread().isInterrupted())throw new CancellationException();return MonitorService.this.capture();}
        @Override public void tap(Rect target,long token,String expectedPackage) throws Exception {MonitorService.this.tapForPackage(target,token,expectedPackage);}
        @Override public void swipe(float x1,float y1,float x2,float y2,long durationMs,long token,String expectedPackage) throws Exception {MonitorService.this.swipeForPackage(x1,y1,x2,y2,durationMs,token,expectedPackage);}
        @Override public OcrEngine ocr() throws Exception {ensureOcr();return ocr;}
        @Override public void status(String message){MonitorService.this.status(message);}
        @Override public void notifyUser(String title,String body){main.post(()->showAlert(title,body,false));}
        @Override public void sleep(long millis,long token,String expectedPackage) throws Exception {
            long end=SystemClock.elapsedRealtime()+millis;
            while(true){
                checkTokenAndGame(token,expectedPackage);
                long remain=end-SystemClock.elapsedRealtime();
                if(remain<=0)break;
                Thread.sleep(Math.min(250,remain));
            }
        }
        @Override public void pressBack(){main.post(()->performGlobalAction(GLOBAL_ACTION_BACK));}
    };
    private void submitCycle(long token) {
        if(!running||generation.get()!=token)return;
        worker.execute(()->{
            if(!running||generation.get()!=token)return;
            long nowElapsed=SystemClock.elapsedRealtime(),nowWall=System.currentTimeMillis();
            boolean dynFruit=dynamicFruitRunning;
            boolean fruitActive=dynFruit||!plantRuns.isEmpty();
            CraftSettings craftCfg=new CraftSettings(this);
            boolean craftActive=craftRunning&&craftCfg.enabled();
            if(!fruitActive&&!craftActive){stopMonitor("所有模块均已结束");return;}

            int plantIndex=-1;
            long fruitDue=Long.MAX_VALUE;
            String fruitSubject="大果巡检";
            if(dynFruit){
                fruitDue=dynamicFruitNextElapsed;
                fruitSubject="大果动态巡检";
            }else if(!plantRuns.isEmpty()){
                long[] due=new long[plantRuns.size()];for(int i=0;i<due.length;i++)due[i]=plantRuns.get(i).next;
                plantIndex=PlantSchedule.next(due);
                if(plantIndex>=0){fruitDue=plantRuns.get(plantIndex).next;fruitSubject=plantRuns.get(plantIndex).store.plant.name;}
            }
            long craftDueWall=craftActive?Math.max(craftCfg.nextDueAt(),craftRetryAfterElapsed>nowElapsed?(nowWall+(craftRetryAfterElapsed-nowElapsed)):0):Long.MAX_VALUE;
            String craftSubject=craftActive?("工具："+craftCfg.activePreset().name):"自动工具";

            TaskQueue.TaskType takeUrgent=urgentTask;
            urgentTask=TaskQueue.TaskType.NONE;
            TaskQueue.Decision decision=TaskQueue.decide(
                TaskQueue.getPolicy(this),lastCompletedTask,takeUrgent,
                fruitActive,fruitDue,fruitSubject,
                fruitActive&&managementWatch.active(),fruitActive?managementWatch.remaining(nowElapsed):0,
                craftActive,craftDueWall,craftSubject,
                nowElapsed,nowWall
            );

            if(decision.action==ModuleSchedule.Action.NONE){stopMonitor("所有模块均已停止");return;}
            if(decision.action==ModuleSchedule.Action.WAIT){
                long waitMs=Math.max(0,decision.waitUntilElapsed-nowElapsed);
                if(PowerPolicy.shouldReleaseModels(waitMs,PowerPolicy.ecoMode(this)))closeModels();
                TaskQueue.setCurrentTask(this,"排队等待 · 下一项："+decision.subject);
                scheduleNext(token,decision.waitUntilElapsed,decision.subject);
                return;
            }

            if(decision.action==ModuleSchedule.Action.RUN_CRAFT){
                panelWaiting("");
                String toolName=craftCfg.activePreset().displayName();
                TaskQueue.setCurrentTask(this,"正在执行：自动加工 · "+toolName);
                CloudSync.notifyUpdated(this);
                try{
                    if(CraftPreset.MODE_OCR.equals(craftCfg.activePreset().locateMode))ensureOcr();
                    CraftRunner.Outcome outcome=craftRunner.runScheduled(craftHost,token,fruitActive);
                    craftRetryAfterElapsed=0;
                    lastCompletedTask=TaskQueue.TaskType.CRAFT;
                    TaskQueue.recordCompleted(this,"✓ 自动加工 · "+toolName);
                    if(outcome.finishedAll)craftRunning=false;
                    if(outcome.shouldReenterManagement&&fruitActive){
                        outsideManagement=true;
                        managementWatch.seen();
                        dynamicFruitNextElapsed=0;
                        for(PlantRun r:plantRuns)r.next=0;
                    }
                }catch(CancellationException ignored){return;}
                catch(ScriptEngine.TargetNotFoundException|ScriptEngine.InsufficientMaterialException|ScriptEngine.SafetyAbortException stopCraft){
                    craftRunning=false;
                    String msg=message(stopCraft);
                    craftCfg.setStatus("已安全暂停："+msg);
                    TaskQueue.recordCompleted(this,"⚠ 自动加工暂停："+toolName);
                    status("自动工具已安全暂停："+msg);
                    CloudSync.craftAlert(this,"craft_paused",toolName,"自动加工已安全暂停",msg);
                    main.post(()->showAlert("自动加工已安全暂停",msg,false));
                }catch(OutOfMemoryError oom){
                    closeModels();
                    craftRetryAfterElapsed=SystemClock.elapsedRealtime()+15_000L;
                    status("自动工具内存不足，15秒后重试");
                }catch(Exception e){
                    craftCfg.setStatus("等待重试："+message(e));
                    status("自动工具："+message(e));
                    craftRetryAfterElapsed=SystemClock.elapsedRealtime()+(ManagementWatch.unavailable(e)?5_000L:30_000L);
                }
                CloudSync.notifyUpdated(this);
                if(running&&generation.get()==token)scheduleNext(token,SystemClock.elapsedRealtime()+500,fruitActive?"排队切回大果监测":craftSubject);
                return;
            }

            // RUN_FRUIT — Dynamic Large Fruit Monitor v2
            if(dynFruit){
                panelWaiting("");
                long started=nowElapsed;
                boolean success=false;
                boolean allMature=false;
                Exception failure=null;
                FruitMonitorSettings fruitCfg=new FruitMonitorSettings(this);
                boolean eco=PowerPolicy.ecoMode(this);
                TaskQueue.setCurrentTask(this,"正在执行：大果监测（"+fruitCfg.enabledRules().size()+" 种植株）");
                CloudSync.notifyUpdated(this);
                try{
                    ensureOcr();
                    FruitMonitorRunner.ScanResult scanRes=fruitRunner.runScan(craftHost,token,false);
                    managementSeen();
                    success=true;
                    allMature=scanRes.allMature();
                    lastCompletedTask=TaskQueue.TaskType.FRUIT;
                    if(!scanRes.skippedUnchanged){
                        TaskQueue.recordCompleted(this,"✓ 大果监测 · "+scanRes.readings.size()+" 颗"+(scanRes.alertCount>0?"（★"+scanRes.alertCount+" 达标）":""));
                    }
                    main.post(()->{if(liveLog!=null)liveLog.refreshRows();});
                }catch(CancellationException ignored){return;}
                catch(OutOfMemoryError e){
                    closeModels();
                    status("大果监测内存暂时不足，下轮继续重试");
                    RuntimeDiagnostics.record(this,"识别内存不足","大果监测已释放模型，下轮自动重载");
                }catch(Exception e){
                    failure=e;
                    fruitCfg.setLastSummary("等待重试："+message(e));
                    status("大果监测："+message(e));
                }finally{
                    long end=SystemClock.elapsedRealtime();
                    long baseMs=fruitCfg.scanIntervalSec()*1000L;
                    long intervalMs=PowerPolicy.nextFruitIntervalMs(fruitCfg.scanIntervalSec(),eco,allMature);
                    if(success&&intervalMs>baseMs){
                        status("大果监测 · 全株已成熟，省电降频 "+(intervalMs/60_000L)+" 分钟后再查");
                    }
                    dynamicFruitNextElapsed=success?(started+intervalMs):(end+Math.min(15_000L,baseMs));
                    if(PowerPolicy.shouldReleaseModels(Math.max(0,dynamicFruitNextElapsed-end),eco))closeModels();
                    CloudSync.notifyUpdated(this);
                    if(running&&generation.get()==token){
                        if(ManagementWatch.unavailable(failure)||managementWatch.active())managementMissing(end,failure);
                        long next=dynamicFruitNextElapsed;
                        String subject="大果动态巡检";
                        if(managementWatch.active()){next=end+managementWatch.remaining(end);subject="管理界面检查";}
                        CraftSettings latestCraft=new CraftSettings(this);
                        if(craftRunning&&latestCraft.enabled()){
                            long craftRemain=Math.max(0,latestCraft.nextDueAt()-System.currentTimeMillis());
                            long craftWake=Math.max(end+craftRemain,craftRetryAfterElapsed);
                            if(craftWake<next){next=craftWake;subject="工具："+latestCraft.activePreset().name;}
                        }
                        scheduleNext(token,next,subject);
                    }
                }
                return;
            }

            // RUN_FRUIT
            if(plantIndex<0)return;
            PlantRun chosen=plantRuns.get(plantIndex);
            panelWaiting("");activate(chosen);long started=nowElapsed;boolean success=false;Exception failure=null;
            try{check(token);ensureResources();cycle(token);success=true;}
            catch(CancellationException ignored){}
            catch(ReadRetry.Exhausted e){success=true;failure=e;status(message(e));}
            catch(ReadRetry.Dispatched e){success=true;failure=e;status("采摘结果暂未读清，下轮自动重新读取并继续："+message(e));}
            catch(OutOfMemoryError e){closeModels();status("识别内存暂时不足，下轮继续重试");RuntimeDiagnostics.record(this,"识别内存不足","已释放模型，保持原重试节奏");}
            catch(Exception e){failure=e;status(message(e));}
            finally{
                retain(chosen);long end=SystemClock.elapsedRealtime();
                chosen.next=PlantSchedule.after(started,end,chosen.store.interval(),success,chosen.fresh);
                if(running&&generation.get()==token){
                    if(ManagementWatch.unavailable(failure)||managementWatch.active())managementMissing(end,failure);
                    long next=Long.MAX_VALUE;String subject="植物巡检";
                    for(PlantRun r:plantRuns)if(r.next<next){next=r.next;subject=r.store.plant.name;}
                    if(managementWatch.active()){next=end+managementWatch.remaining(end);subject="管理界面检查";}
                    CraftSettings latestCraft=new CraftSettings(this);
                    if(craftRunning&&latestCraft.enabled()){
                        long craftRemain=Math.max(0,latestCraft.nextDueAt()-System.currentTimeMillis());
                        long craftWake=Math.max(end+craftRemain,craftRetryAfterElapsed);
                        if(craftWake<next){next=craftWake;subject="工具："+latestCraft.activePreset().name;}
                    }
                    scheduleNext(token,next,subject);
                }
            }
        });
    }
    private void tap(Rect r,long token) throws Exception {
        tapForPackage(r,token,settings.game());
    }
    private void tapForPackage(Rect r,long token,String expectedPackage) throws Exception {
        checkTokenAndGame(token,expectedPackage);CompletableFuture<Boolean> future=new CompletableFuture<>();
        main.post(()->{
            if(future.isDone()||generation.get()!=token){future.complete(false);return;}
            interacting=true;
            main.postDelayed(()->{
            if(future.isDone()||generation.get()!=token){future.complete(false);return;}
            if(!OverlayPolicy.clear(r,overlayBounds().toArray(new Rect[0]))){future.completeExceptionally(new IOException("点击位置被日志或浮条挡住，请拖动或收成小按钮"));return;}
            Path path=new Path();path.moveTo(r.exactCenterX(),r.exactCenterY());
            try{boolean accepted=dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(path,0,70)).build(),new GestureResultCallback(){
                public void onCompleted(GestureDescription d){future.complete(true);}public void onCancelled(GestureDescription d){future.complete(false);}
            },main);if(!accepted)future.complete(false);}catch(RuntimeException e){future.completeExceptionally(e);}
            },80);
        });
        try{if(!future.get(5,TimeUnit.SECONDS))throw new IOException("点击未完成，稍后重试");Thread.sleep(450);checkTokenAndGame(token,expectedPackage);}
        finally{future.cancel(false);main.post(()->{interacting=false;restoreOverlays();});}
    }
    private void swipeForPackage(float x1,float y1,float x2,float y2,long durationMs,long token,String expectedPackage) throws Exception {
        checkTokenAndGame(token,expectedPackage);CompletableFuture<Boolean> future=new CompletableFuture<>();
        Rect sweepStart=new Rect(Math.round(x1)-4,Math.round(y1)-4,Math.round(x1)+4,Math.round(y1)+4);
        main.post(()->{
            if(future.isDone()||generation.get()!=token){future.complete(false);return;}
            interacting=true;
            main.postDelayed(()->{
            if(future.isDone()||generation.get()!=token){future.complete(false);return;}
            if(!OverlayPolicy.clear(sweepStart,overlayBounds().toArray(new Rect[0]))){future.completeExceptionally(new IOException("滑动起点被日志或浮条挡住，请拖动或收成小按钮"));return;}
            Path path=new Path();path.moveTo(x1,y1);path.lineTo(x2,y2);
            // Two-phase stroke with stationary hold at endpoint eliminates UE4/Unity ScrollView fling overshoot.
            GestureDescription.StrokeDescription drag=new GestureDescription.StrokeDescription(path,0,Math.max(300,durationMs),true);
            Path holdPath=new Path();holdPath.moveTo(x2,y2);
            GestureDescription.StrokeDescription hold=drag.continueStroke(holdPath,0,140,false);
            try{
                boolean accepted=dispatchGesture(new GestureDescription.Builder().addStroke(drag).build(),new GestureResultCallback(){
                    public void onCompleted(GestureDescription d){
                        boolean holdOk=dispatchGesture(new GestureDescription.Builder().addStroke(hold).build(),new GestureResultCallback(){
                            public void onCompleted(GestureDescription d2){future.complete(true);}
                            public void onCancelled(GestureDescription d2){future.complete(false);}
                        },main);
                        if(!holdOk)future.complete(false);
                    }
                    public void onCancelled(GestureDescription d){future.complete(false);}
                },main);
                if(!accepted)future.complete(false);
            }catch(RuntimeException e){future.completeExceptionally(e);}
            },80);
        });
        try{if(!future.get(6,TimeUnit.SECONDS))throw new IOException("滑动未完成，稍后重试");Thread.sleep(250);checkTokenAndGame(token,expectedPackage);}
        finally{future.cancel(false);main.post(()->{interacting=false;restoreOverlays();});}
    }
    private static Rect bounds(View view){
        if(view==null||view.getVisibility()!=View.VISIBLE||view.getWidth()==0||view.getHeight()==0)return null;
        int[] xy=new int[2];view.getLocationOnScreen(xy);return new Rect(xy[0],xy[1],xy[0]+view.getWidth(),xy[1]+view.getHeight());
    }
    private List<Rect> overlayBounds(){
        List<Rect> out=new ArrayList<>();for(Rect r:new Rect[]{bounds(toolbar),liveLog==null?null:liveLog.bounds()})if(r!=null)out.add(r);return out;
    }
    private void readable(Bitmap frame,Rect region){
        List<Rect> covered=occlusions.get(frame);if(covered!=null&&!OverlayPolicy.clear(region,covered.toArray(new Rect[0])))throw new IllegalArgumentException("识别位置被日志或浮条挡住，请拖动或收成小按钮");
    }
    private Bitmap labelCrop(Bitmap frame,Rect region){
        Bitmap crop=FrameOps.crop(frame,region);List<Rect> covered=occlusions.get(frame);
        if(covered==null||OverlayPolicy.clear(region,covered.toArray(new Rect[0])))return crop;
        Bitmap masked=crop.copy(Bitmap.Config.ARGB_8888,true);crop.recycle();Canvas canvas=new Canvas(masked);Paint paint=new Paint();paint.setColor(Color.WHITE);
        for(Rect r:covered)if(Rect.intersects(r,region))canvas.drawRect(Math.max(0,r.left-region.left),Math.max(0,r.top-region.top),Math.min(region.width(),r.right-region.left),Math.min(region.height(),r.bottom-region.top),paint);
        return masked;
    }
    private void screenSize(Bitmap frame) {
        if(frame.getWidth()!=settings.width()||frame.getHeight()!=settings.height())throw new IllegalArgumentException("屏幕方向或尺寸改变，请回到标定时的横屏或重新标定");
    }
    private PpOcr.Text regionText(Bitmap image,Rect rect) throws Exception {
        readable(image,rect);Bitmap crop=FrameOps.crop(image,rect);try{return ocr.line(crop);}finally{crop.recycle();}
    }
    private PpOcr.Text anchorText(Bitmap image,String key,String expected,double confidence) throws Exception {
        Rect r=FrameOps.textContext(regions.get(key),image.getWidth(),image.getHeight());readable(image,r);
        Bitmap crop=FrameOps.crop(image,r);try{return ocr.requiredText(crop,expected,confidence);}finally{crop.recycle();}
    }
    private void verify(Bitmap frame,long token) throws Exception {
        check(token);screenSize(frame);
        if(!confirmPlant(frame))throw new ManagementWatch.Unavailable("未确认"+settings.plant.name+"，请回到管理页面后重试");
        managementSeen();
    }
    private boolean confirmPlant(Bitmap frame) throws Exception {
        try{anchorText(frame,"plant",settings.plant.name,.7);return true;}catch(IllegalArgumentException unread){}
        Rect previous=regions.get("plant");Rect context=FrameOps.textContext(previous,frame.getWidth(),frame.getHeight());
        Rect column=new Rect(context.left,frame.getHeight()/10,context.right,frame.getHeight()*9/10);
        Bitmap crop=labelCrop(frame,column);List<PpOcr.Line> lines;try{lines=ocr.lines(crop);}finally{crop.recycle();}
        List<PpOcr.Line> found=new ArrayList<>();for(PpOcr.Line line:lines)if(line.value.confidence>=.7&&Rules.clean(line.value.text).contains(Rules.clean(settings.plant.name)))found.add(line);
        if(found.size()!=1)return false;
        PpOcr.Line line=found.get(0);int y=column.top+(line.top+line.bottom)/2,delta=y-previous.centerY();
        Map<String,Rect> shifted=new HashMap<>();
        for(String key:settings.keys()){
            if(!(key.equals("plant")||key.startsWith("fruit_")||key.equals("toggle")))continue;
            if(!regions.containsKey(key))continue;Rect r=new Rect(regions.get(key));r.offset(0,delta);if(r.top<0||r.bottom>frame.getHeight())return false;shifted.put(key,r);
        }
        Rect plant=FrameOps.textContext(shifted.get("plant"),frame.getWidth(),frame.getHeight());Bitmap sample=labelCrop(frame,plant);
        try{ocr.requiredText(sample,settings.plant.name,.7);}catch(IllegalArgumentException unread){return false;}finally{sample.recycle();}
        regions.putAll(shifted);return true;
    }
    private int arrow(Bitmap frame) {readable(frame,regions.get("toggle"));Bitmap crop=FrameOps.crop(frame,regions.get("toggle"));try{return FrameOps.expansion(crop);}finally{crop.recycle();}}
    private boolean managementVisible(Bitmap frame) throws Exception {
        screenSize(frame);boolean visible=confirmPlant(frame);if(visible)managementSeen();return visible;
    }
    /** Takes ownership of frame and returns the expanded frame. */
    private Bitmap expanded(Bitmap frame,long token) throws Exception {
        try{
            verify(frame,token);
            int state=arrow(frame);
            if(state==ToggleVision.UNKNOWN)throw new IllegalArgumentException("未确认当前植物展开箭头，请检查展开按钮项：只框对应黑色小按钮");
            if(state==ToggleVision.COLLAPSED){
                status("当前植物已收起：点击展开，确认后再读取");tap(regions.get("toggle"),token);frame.recycle();frame=null;
                for(int attempt=0;attempt<3;attempt++){
                    if(attempt>0)Thread.sleep(350);frame=capture();verify(frame,token);
                    if(arrow(frame)==ToggleVision.EXPANDED)break;
                    frame.recycle();frame=null;
                }
                if(frame==null)throw new IllegalArgumentException("点击后仍未确认当前植物展开，请检查展开按钮项：按钮位置");
                status("已确认当前植物展开");
            }
            Bitmap out=frame;frame=null;return out;
        }finally{if(frame!=null&&!frame.isRecycled())frame.recycle();}
    }
    private Rect navigation(String key){return HarvestTarget.navigation(regions,key,settings.width(),settings.height());}
    private Bitmap enterManagement(long token) throws Exception {
        status("空位刷新：重新进入植株管理");tap(navigation("manage_entry"),token);
        for(int attempt=0;attempt<3;attempt++){
            check(token);Thread.sleep(400);Bitmap frame=capture();
            try{
                if(managementVisible(frame)){outsideManagement=false;Bitmap owned=frame;frame=null;Bitmap ready=expanded(owned,token);status("空位刷新完成：已重新进入并展开当前植物");settings.p.edit().putString("last_vacancy_refresh",Journal.now()).apply();return ready;}
            }finally{if(frame!=null&&!frame.isRecycled())frame.recycle();}
        }
        throw new ManagementWatch.Unavailable("管理入口未打开页面，请检查管理入口位置；暂不采摘");
    }
    private Bitmap prepare(long token,boolean justHarvested) throws Exception {
        Bitmap frame=capture();
        try{
            boolean navigationReady=regions.containsKey("manage_exit")&&regions.containsKey("manage_entry");
            if(!managementVisible(frame)){
                if(!outsideManagement||!navigationReady)throw new ManagementWatch.Unavailable("请回到植株管理，或补标定退出与管理入口");
                frame.recycle();frame=null;return enterManagement(token);
            }
            outsideManagement=false;
            Bitmap owned=frame;frame=null;frame=expanded(owned,token);
            CardSnapshot observed=cards(frame);int count=FruitPresence.refreshCount(observed.presence,settings.selected());
            if(count<settings.plant.capacity&&!navigationReady)status("已展开，有空位或果位待确认：补标定退出、管理入口后可自动刷新");
            else if(count<settings.plant.capacity)status("已展开，有空位或果位待确认；按检测间隔退出重进查询新果实");
            if(!justHarvested&&RefreshPolicy.due(count,settings.plant.capacity,navigationReady,SystemClock.elapsedRealtime(),lastEmptyRefresh,settings.interval())){
                navigation("manage_exit");navigation("manage_entry");
                lastEmptyRefresh=SystemClock.elapsedRealtime();status("空位/冷却检查：退出植株管理，刷新新长果实");outsideManagement=true;
                tap(navigation("manage_exit"),token);frame.recycle();frame=null;
                boolean closed=false;
                for(int attempt=0;attempt<3;attempt++){Thread.sleep(350);Bitmap checkFrame=capture();try{if(!managementVisible(checkFrame)){closed=true;break;}}finally{checkFrame.recycle();}}
                if(!closed)throw new IllegalArgumentException("未确认退出植株管理，请检查退出位置");
                return enterManagement(token);
            }
            Bitmap out=frame;frame=null;return out;
        }finally{if(frame!=null&&!frame.isRecycled())frame.recycle();}
    }
    private PpOcr.Text weight(Bitmap frame) throws Exception {
        Exception last=null;
        for(boolean expanded:new boolean[]{false,true})try{
            Rect search=WeightLocator.valueSearch(regions.get("weight_values"),frame.getWidth(),frame.getHeight(),expanded);
            Bitmap crop=labelCrop(frame,search);PpOcr.Line line;try{line=ocr.kilogram(crop);}finally{crop.recycle();}
            readable(frame,new Rect(search.left+line.left,search.top+line.top,search.left+line.right,search.top+line.bottom));
            return line.value;
        }catch(IllegalArgumentException e){last=e;if(!expanded)status("在属性数字区域扩大搜索，查找带公斤单位的重量");}
        throw new IllegalArgumentException("重量未确认，保留果实并稍后重读："+(last==null?"未找到":last.getMessage()));
    }
    private static final class CardSnapshot {
        final List<HarvestPolicy.Card> cards=new ArrayList<>();
        final List<String> raw=new ArrayList<>();
        final int[] presence;
        CardSnapshot(int capacity){presence=new int[capacity];}
    }
    private Rect fruitRect(int index){return regions.get("fruit_"+HarvestPolicy.slot(index).toLowerCase(Locale.ROOT));}
    private CardSnapshot cards(Bitmap frame) throws Exception {
        CardSnapshot cached=cardFrames.get(frame);if(cached!=null)return cached;
        CardSnapshot result=new CardSnapshot(settings.plant.capacity);boolean empty=false;Set<String> chosen=settings.selected();
        for(int i=0;i<settings.plant.capacity;i++){
            String slot=HarvestPolicy.slot(i);boolean read=settings.nodes()||chosen.contains(slot);
            String obstruction=null;if(read)try{readable(frame,fruitRect(i));}catch(IllegalArgumentException blocked){obstruction=blocked.getMessage();}
            Bitmap card=FrameOps.crop(frame,fruitRect(i));
            try{
                int[] curPixels=obstruction==null?FrameOps.pixels(card):null;
                if(curPixels!=null&&read&&cardReadCache[i]&&cardPixelCache[i]!=null&&FrameOps.meanAbsDiff(cardPixelCache[i],curPixels)<1.2){
                    int visual=cardVisualCache[i];result.presence[i]=visual;
                    if(visual==FruitPresence.EMPTY){empty=true;continue;}
                    if(empty){
                        if(result.presence[i]==FruitPresence.PRESENT)throw new IllegalArgumentException("果实位置出现空隙，请刷新管理页面");
                        continue;
                    }
                    result.cards.add(new HarvestPolicy.Card(cardPercentCache[i],cardKgCache[i]));result.raw.add(cardRawCache[i]);
                    continue;
                }
                int visual=obstruction==null?FrameOps.presence(card,marker):FruitPresence.OBSCURED;result.presence[i]=visual;
                if(visual==FruitPresence.EMPTY){
                    cardPixelCache[i]=curPixels;cardVisualCache[i]=visual;cardReadCache[i]=read;
                    empty=true;continue;
                }
                double percent=Double.NaN,kg=Double.NaN;String raw="未勾选，已跳过";
                if(obstruction!=null)raw=obstruction;
                else if(read)try{
                    PpOcr.Text text=ocr.card(card);
                    if(text.confidence<.7)throw new IllegalArgumentException("果实"+slot+"成熟度未读清");
                    percent=Rules.maturity(text.text);raw=text.text;
                    if(percent==100)try{kg=Rules.weight(text.text);}catch(IllegalArgumentException ignored){}
                    result.presence[i]=FruitPresence.resolve(visual,true);
                }catch(IllegalArgumentException unread){raw=unread.getMessage();}
                if(curPixels!=null&&read&&Double.isFinite(percent)){
                    cardPixelCache[i]=curPixels;cardVisualCache[i]=result.presence[i];
                    cardPercentCache[i]=percent;cardKgCache[i]=kg;cardRawCache[i]=raw;cardReadCache[i]=true;
                }else{cardPixelCache[i]=null;cardReadCache[i]=false;}
                if(empty){
                    if(result.presence[i]==FruitPresence.PRESENT)throw new IllegalArgumentException("果实位置出现空隙，请刷新管理页面");
                    continue;
                }
                result.cards.add(new HarvestPolicy.Card(percent,kg));result.raw.add(raw);
            }finally{card.recycle();}
        }
        cardFrames.put(frame,result);return result;
    }
    private void selected(Bitmap frame,int index){
        if(!selectionVisible(frame,index))throw new IllegalArgumentException("未确认果实"+HarvestPolicy.slot(index)+"被选中，取消后续操作");
    }
    private boolean selectionVisible(Bitmap frame,int index){
        Rect card=fruitRect(index);readable(frame,FrameOps.selectionRegion(card,frame.getWidth(),frame.getHeight()));
        return FrameOps.selectedCard(frame,card);
    }
    /** Owns input frame; returns a selected frame, or recycles it on failure. */
    private Bitmap selectFruit(Bitmap frame,int index,long token,boolean refresh)throws Exception{
        try{
            SelectionFlow flow=new SelectionFlow(refresh);
            while(true){
                if(cards(frame).presence[index]!=FruitPresence.PRESENT)throw new IllegalArgumentException("当前果位未确认有果实，先重新检查空位");
                if(!flow.tap(selectionVisible(frame,index)))break;
                tap(fruitRect(index),token);frame.recycle();frame=null;frame=capture();verify(frame,token);
            }
            Bitmap result=frame;frame=null;return result;
        }finally{if(frame!=null&&!frame.isRecycled())frame.recycle();}
    }
    private void live(int index,String text){
        live(index,text,System.currentTimeMillis());
    }
    private void live(int index,String text,long observedAt){
        settings.p.edit().putString("live_"+HarvestPolicy.slot(index),text).apply();
        CloudSync.sample(this,settings.plant,index,text,observedAt);
        main.post(()->{if(liveLog!=null)liveLog.refreshRows();});
    }
    private void cycle(long token) throws Exception {
        check(token);clearCardCache();final boolean useFresh=freshAfterHarvest;freshAfterHarvest=false;
        try{ReadRetry.run(attempt->{check(token);clearCardCache();readCycle(token,useFresh,attempt==ReadRetry.MAX_ATTEMPTS);return null;},
            (attempt,failure)->status("读取未确认（"+attempt+"/3）："+message(failure)+"；重新截图读取（第"+(attempt+1)+"/3次）"));}
        catch(Exception failed){if(settings.nodes()&&nodeTracker!=null)nodeTracker.reset();throw failed;}
    }
    private void recordReading(Bitmap frame,int index,double kg,double percent,String rawPercent,String rawWeight,boolean nodes,long token,long observedAt)throws Exception{
        if(percent<100)forgetHarvestBinding(index);
        String slot=HarvestPolicy.slot(index);boolean watched=settings.selected().contains(slot);alerts.observe(slot,kg,percent);double eq=Rules.equivalent(kg,percent);String clock=LogTime.at(observedAt).substring(11);
        JSONObject row=new JSONObject().put("plant",settings.plant.name).put("mode",nodes?"maturity":"weight").put("slot",slot).put("selected",watched).put("maturity_percent",percent).put("raw_percent",rawPercent).put("weight_kg",kg).put("equivalent_kg",eq).put("raw_weight",rawWeight).put("observed_at",observedAt);
        String shortText=String.format(Locale.CHINA,"%.1fkg · %.0f%%\n估重 %.2fkg · %s",kg,percent,eq,clock)+(nodes&&!watched?" · 仅比对":"");
        String summary=String.format(Locale.CHINA,"%s：%.1fkg / %.0f%%，估重 %.2fkg",slot,kg,percent,eq);
        boolean alert=nodes?alerts.node(slot,percent,settings.selected()):watched&&alerts.growingWeight(slot,eq,percent,settings.threshold());
        check(token);row.put("alert",alert);Journal.append(this,row);live(index,shortText,observedAt);settings.p.edit().putString("reading_"+slot,clock+"  "+summary).apply();
        if(alert){
            if(nodes)CloudSync.maturityNode(this,settings.plant,slot,kg,percent,eq,observedAt);else CloudSync.largeFruit(this,settings.plant,slot,kg,percent,eq,settings.threshold());
            String title=settings.plant.name+" · "+(nodes?"果实"+slot+"达到"+(int)percent+"%":"果实"+slot+"估重超过"+settings.threshold()+"kg");
            main.post(()->{if(running&&generation.get()==token)showAlert(title,summary+" · "+clock,false);});
        }
    }
    private void readCycle(long token,boolean useFresh,boolean finalAttempt) throws Exception {
        Bitmap frame=prepare(token,useFresh);boolean nodes=settings.nodes();Set<String> chosen=settings.selected();
        double[] weights=new double[settings.plant.capacity];Arrays.fill(weights,Double.NaN);int count=0,unconfirmed=0;boolean partial=false;
        NodeTracker.Sample[] nodeSamples=new NodeTracker.Sample[weights.length];String[] nodePercent=new String[weights.length],nodeWeight=new String[weights.length];long[] nodeAt=new long[weights.length];
        try {
            check(token);CardSnapshot snapshot=cards(frame);
            harvestPolicy.freshRead(chosen);
            if(settings.harvestReview()||settings.p.getBoolean("harvest_inflight",false)){
                settings.p.edit().putBoolean("harvest_review",false).putBoolean("harvest_inflight",false).apply();
                status("已重新读取当前果位，自动恢复持续采摘");
            }
            for(int i=0;i<settings.plant.capacity;i++){
                check(token);String slot=HarvestPolicy.slot(i);
                if(!nodes&&!chosen.contains(slot)){live(i,"未勾选 · 已跳过");settings.p.edit().putString("reading_"+slot,slot+"：未勾选，跳过点击和重量读取").apply();continue;}
                try{
                    HarvestPolicy.Card card=i<snapshot.cards.size()?snapshot.cards.get(i):new HarvestPolicy.Card(Double.NaN,Double.NaN);
                    FruitPresence.Action action=FruitPresence.action(snapshot.presence[i],card.percent);
                    if(action==FruitPresence.Action.EMPTY){forgetHarvestBinding(i);live(i,"空位 · 等待长出");settings.p.edit().putString("reading_"+slot,slot+"：空位，等待长出").apply();continue;}
                    if(action==FruitPresence.Action.UNCONFIRMED){unconfirmed++;live(i,"无可确认卡片 · 可能冷却中");settings.p.edit().putString("reading_"+slot,slot+"：已展开，未发现可确认卡片；等待下轮刷新").apply();continue;}
                    if(action==FruitPresence.Action.RETRY_LABEL)throw new IllegalArgumentException(i<snapshot.raw.size()?snapshot.raw.get(i):"果位被遮挡或文字未读清");
                    status("正在读取果实"+slot);
                    double kg=Double.NaN,percent;String rawWeight="";
                    if(card.percent==100&&Double.isFinite(card.ripeWeight)){
                        kg=card.ripeWeight;percent=100;rawWeight=snapshot.raw.get(i);
                    }else{
                        Bitmap owned=frame;frame=null;frame=selectFruit(owned,i,token,true);
                        CardSnapshot current=cards(frame);
                        if(!ReadPolicy.targetAdvances(snapshot.cards,current.cards,i))throw new IllegalArgumentException("当前果实数据仍在更新，重新读取");
                        snapshot=current;percent=snapshot.cards.get(i).percent;
                        {
                            // A click may refresh 99% directly to a kilogram label.
                            if(percent==100&&Double.isFinite(snapshot.cards.get(i).ripeWeight)){
                                kg=snapshot.cards.get(i).ripeWeight;rawWeight=snapshot.raw.get(i);
                            }else{
                                PpOcr.Text raw=weight(frame);boolean settled=false;
                                for(int confirmAttempt=0;confirmAttempt<2;confirmAttempt++){
                                    check(token);Thread.sleep(300);frame.recycle();frame=null;Bitmap confirm=capture();
                                    try{
                                        verify(confirm,token);selected(confirm,i);CardSnapshot refreshed=cards(confirm);
                                        if(!ReadPolicy.targetAdvances(snapshot.cards,refreshed.cards,i))throw new IllegalArgumentException("当前果实属性仍在切换");
                                        PpOcr.Text next=weight(confirm);boolean stable=Math.abs(Rules.weight(next.text)-Rules.weight(raw.text))<=.11;
                                        frame=confirm;confirm=null;snapshot=refreshed;raw=next;
                                        if(stable){settled=true;break;}
                                    }finally{if(confirm!=null)confirm.recycle();}
                                }
                                if(!settled)throw new IllegalArgumentException("重量仍在更新，重新读取");
                                percent=snapshot.cards.get(i).percent;kg=Rules.weight(raw.text);rawWeight=raw.text;
                                if(percent==100&&Double.isFinite(snapshot.cards.get(i).ripeWeight)&&Math.abs(kg-snapshot.cards.get(i).ripeWeight)>.11)throw new IllegalArgumentException("成熟卡片与属性重量暂不一致，重新读取");
                            }
                        }
                    }
                    long observedAt=System.currentTimeMillis();
                    if(nodes){nodeSamples[i]=new NodeTracker.Sample(kg,percent);nodePercent[i]=snapshot.raw.get(i);nodeWeight[i]=rawWeight;nodeAt[i]=observedAt;}
                    else recordReading(frame,i,kg,percent,snapshot.raw.get(i),rawWeight,false,token,observedAt);
                    weights[i]=kg;count++;
                }catch(CancellationException cancelled){throw cancelled;}
                catch(InterruptedException interrupted){throw interrupted;}
                catch(Exception failure){
                    weights[i]=Double.NaN;String reason="果实"+slot+"本次未读清："+message(failure);live(i,"未读清 · "+Journal.now().substring(11,19));settings.p.edit().putString("reading_"+slot,reason).apply();
                    Journal.append(this,new JSONObject().put("plant",settings.plant.name).put("event","read_error").put("slot",slot).put("reason",message(failure)));
                    if(!finalAttempt||ManagementWatch.unavailable(failure))throw new IllegalArgumentException(reason,failure);
                    partial=true;
                    if(frame==null){frame=capture();verify(frame,token);snapshot=cards(frame);}
                }
            }
            if(nodes)finishNodeRound(frame,nodeSamples,nodePercent,nodeWeight,nodeAt,chosen,!partial&&unconfirmed==0,token);
            int pick=harvestPolicy.nextMature(snapshot.cards,weights,settings.harvestEnabled(),nodes,SystemClock.elapsedRealtime());
            if(pick>=0){Bitmap owned=frame;frame=null;if(harvestOne(pick,owned,token))return;}
            if(FruitPresence.allEmpty(snapshot.presence)||count==0&&unconfirmed>0){
                boolean navigationReady=regions.containsKey("manage_exit")&&regions.containsKey("manage_entry");
                status("已展开，"+(FruitPresence.allEmpty(snapshot.presence)?"当前果实为0，等待长出":"勾选果位暂无可确认卡片，可能仍在冷却")+"；"+(navigationReady?"按原间隔重新进入管理刷新":"请补标退出和入口以自动刷新"));
            }else status((partial?"本轮3次读取后仍有未读清；已读取":"已读取")+count+"颗；"+(unconfirmed>0?unconfirmed+"个果位待下轮刷新；":"")+(nodes?"节点模式，不采摘":settings.harvestEnabled()?"勾选果实成熟即摘，结果不明下轮自动重读":"采摘关闭")+"；等待下一轮");
        }finally{if(frame!=null)frame.recycle();}
    }
    private void finishNodeRound(Bitmap frame,NodeTracker.Sample[] samples,String[] rawPercent,String[] rawWeight,long[] at,Set<String> chosen,boolean complete,long token)throws Exception{
        check(token);CardSnapshot latest=cards(frame);
        for(int i=0;i<samples.length;i++)if(samples[i]!=null&&(i>=latest.cards.size()||!Double.isFinite(latest.cards.get(i).percent)||latest.cards.get(i).percent<samples[i].percent||(samples[i].percent==100&&Math.abs(latest.cards.get(i).ripeWeight-samples[i].kg)>.11))){nodeTracker.reset();throw new IllegalArgumentException("本轮果位可能变化，重新读取节点和重量");}
        if(!settings.selected().equals(chosen)){nodeTracker.reset();throw new CancellationException();}
        NodeTracker.Decision decision=nodeTracker.observe(samples,complete);
        if(decision.moved){
            Set<String> moved=decision.selected(chosen);
            if(!settings.p.edit().putStringSet("slots",moved).commit()){nodeTracker.reset();throw new IOException("节点追踪位置保存未完成，下轮重新比对");}
            alerts.remap(decision.oldToNew);
            Journal.append(this,new JSONObject().put("plant",settings.plant.name).put("event","node_reordered").put("mapping",new JSONArray(decision.oldToNew)).put("selected_before",new JSONArray(chosen)).put("selected_after",new JSONArray(moved)));
            status("节点追踪换位："+decision.changes()+"，已同步移动勾选与提醒记录");
        }else if(!"unique".equals(decision.reason)&&!"baseline".equals(decision.reason)&&!"same_slot".equals(decision.reason)){
            Journal.append(this,new JSONObject().put("plant",settings.plant.name).put("event","node_tracking_fallback").put("reason",decision.reason));
        }
        for(int i=0;i<samples.length;i++)if(samples[i]!=null)recordReading(frame,i,samples[i].kg,samples[i].percent,rawPercent[i],rawWeight[i],true,token,at[i]);
    }
    /** Owns the latest frame. One basket click per attempt; uncertain results resume on a fresh round. */
    private boolean harvestOne(int index,Bitmap before,long token) throws Exception {
        Bitmap after=null;boolean sent=false,resolved=false,historyHandled=false;String historyReceipt=null;
        HarvestPolicy permission=harvestPolicy;Rules.Alerts eventAlerts=alerts;String slot=HarvestPolicy.slot(index);
        try{
            if(!settings.harvestEnabled()||!settings.selected().contains(slot)||!permission.allowed(index))return false;
            clearCardCache();
            status("刷新并确认成熟果实"+slot);verify(before,token);
            Bitmap owned=before;before=null;before=selectFruit(owned,index,token,true);
            CardSnapshot baseline=cards(before);
            if(index>=baseline.cards.size()||baseline.cards.get(index).percent!=100||!Double.isFinite(baseline.cards.get(index).ripeWeight))throw new IllegalArgumentException("当前目标还未确认成熟公斤数，重新读取");
            double current=baseline.cards.get(index).ripeWeight;
            Rect basket=HarvestTarget.position(regions,before.getWidth(),before.getHeight());
            before.recycle();before=null;check(token);
            if(!settings.harvestEnabled()||!settings.selected().contains(slot))return false;
            if(!settings.p.edit().putBoolean("harvest_inflight",true).commit())throw new IOException("采摘凭据保存失败，下轮自动重读");
            historyReceipt=HistoryDb.get(this).before(this,settings.plant,index,current);
            sent=true;status("采摘成熟果实"+slot);tap(basket,token);
            clearCardCache();
            Thread.sleep(350);check(token);after=capture();verify(after,token);CardSnapshot result=cards(after);
            if(HarvestPolicy.confirmedRemoval(baseline.cards,result.cards,index)){
                historyHandled=true;harvestHistory(historyReceipt,"confirmed",index,baseline.cards.size());
                permission.removed(index,baseline.cards.size());eventAlerts.removed(index,baseline.cards.size());
                android.content.SharedPreferences.Editor edit=settings.p.edit().putStringSet("slots",permission.selected()).putBoolean("harvest_inflight",false).putBoolean("harvest_review",false);
                for(int i=index;i<settings.plant.capacity;i++){
                    String moved=HarvestPolicy.slot(i);edit.putString("live_"+moved,"果位已更新，等待重读").putString("reading_"+moved,"采摘后重新读取");
                }
                if(!edit.commit())throw new IOException("采摘后位置保存未完成，下轮自动读取当前果位");
                Journal.append(this,new JSONObject().put("plant",settings.plant.name).put("event","harvest").put("slot",slot).put("weight_kg",current).put("result","confirmed").put("selected_after",new JSONArray(permission.selected())));
                resolved=true;freshAfterHarvest=true;status("已采摘"+slot+"；立即重读当前果位");return true;
            }
            if(HarvestPolicy.targetUnchanged(baseline.cards,result.cards,index)){
                historyHandled=true;harvestHistory(historyReceipt,"not_removed",index,baseline.cards.size());
                permission.defer(index,current,SystemClock.elapsedRealtime(),settings.interval());
                settings.p.edit().putBoolean("harvest_inflight",false).putBoolean("harvest_review",false).apply();resolved=true;freshAfterHarvest=false;
                Journal.append(this,new JSONObject().put("plant",settings.plant.name).put("event","harvest").put("slot",slot).put("result","unchanged_retry_later"));
                status("果实"+slot+"采摘暂无变化，可能强锁；按正常周期再试，其他果实继续巡检");return true;
            }
            boolean changed=result.cards.size()!=baseline.cards.size()||(index<result.cards.size()&&Double.isFinite(result.cards.get(index).percent));
            if(changed){
                historyHandled=true;harvestHistory(historyReceipt,"uncertain",index,baseline.cards.size());
                settings.p.edit().putBoolean("harvest_inflight",false).putBoolean("harvest_review",false).apply();resolved=true;freshAfterHarvest=true;
                Journal.append(this,new JSONObject().put("plant",settings.plant.name).put("event","harvest").put("slot",slot).put("result","changed_rebase"));
                status("采摘后果位数据已变化，自动重读当前勾选位置");return true;
            }
            throw new IOException("采摘后的果实文字暂未读清，下轮自动重新确认");
        }catch(Exception failure){
            if(sent)throw new ReadRetry.Dispatched(failure);throw failure;
        }finally{
            if(historyReceipt!=null&&sent&&!historyHandled)harvestHistory(historyReceipt,"uncertain",index,settings.plant.capacity);
            if(sent&&!resolved){permission.uncertain();freshAfterHarvest=false;settings.p.edit().putBoolean("harvest_review",true).apply();status("采摘结果暂未确认；下轮自动重读后继续，无需手动恢复");}
            if(before!=null)before.recycle();if(after!=null)after.recycle();
        }
    }
    private void harvestHistory(String receipt,String outcome,int index,int capacity){try{HistoryDb.get(this).outcome(this,receipt,outcome,index,capacity);}catch(Exception failed){RuntimeDiagnostics.record(this,"采摘统计待核对","采前数据已保留，结果更新未完成；请在统计页核对");}}
    private void forgetHarvestBinding(int index){try{HistoryDb.get(this).forget(this,settings.plant.id,index);}catch(Exception failed){RuntimeDiagnostics.record(this,"采摘统计关联待核对","本机关联更新未完成");}}
    public void testAlert() {showAlert("测试提醒：果实B达到19%","这是无声提醒测试，不代表游戏当前的成熟度。",true);}
    public void mailDeliveryStatus(String text){main.post(()->{if(!destroying&&liveLog!=null)liveLog.status(text);});}
    private void showAlert(String title,String body,boolean test) {
        status(title+" · "+body+(test?"（本机测试）":""));
        MailSettings mail=new MailSettings(this);
        if(!test&&mail.enabled())MailDispatcher.enqueue(this,title,body,false);
        if(test||!mail.enabled()||mail.local())try{getSystemService(NotificationManager.class).notify(test?3:2,notification(title,body,"alerts",false));}catch(SecurityException ignored){}
    }
    private static String message(Throwable e) {while((e instanceof ExecutionException||e instanceof CompletionException)&&e.getCause()!=null)e=e.getCause();return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
    @Override public void onDestroy() {
        destroying=true;connected=false;main.removeCallbacks(overlayWatchdog);main.removeCallbacks(overlayRefresh);
        if(screenReceiverRegistered){try{unregisterReceiver(screenReceiver);}catch(RuntimeException ignored){}screenReceiverRegistered=false;}
        if(floatingCalibrator!=null)floatingCalibrator.close();
        stopMonitor("服务已关闭");if(instance==this)instance=null;
        if(settings!=null)settings.p.edit().putString("service_state","disconnected").apply();
        removeToolbar();removeLog();
        RuntimeDiagnostics.record(this,"服务结束","onDestroy；无障碍连接已关闭");
        worker.execute(()->{closeModels();if(marker!=null)marker.recycle();});worker.shutdown();super.onDestroy();
    }
}

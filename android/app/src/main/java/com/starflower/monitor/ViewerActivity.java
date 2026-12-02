package com.starflower.monitor;

import android.app.*;
import android.content.*;
import android.os.*;
import android.text.*;
import android.text.style.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Native, foreground-only read client. It never starts the game, OCR or accessibility. */
public final class ViewerActivity extends ThemeActivity {
    private int blue(){return AppTheme.readingColor(0xff1565c0);}private int purple(){return AppTheme.readingColor(0xff713e9d);}
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ViewerPolicy session=new ViewerPolicy();
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,20,TimeUnit.SECONDS,new ArrayBlockingQueue<>(1));
    private ViewerSettings settings;private ViewerTransport call;private Future<?> future;
    private ViewerData data;private long fetchedElapsed;private String selected="",notice="",deviceSignature="";private int failures,restoreY;
    private boolean foreground,destroyed,dialogOpen,building,routed,loading,authFailed;
    private TextView badge,connection,summary,alertState;private Button refresh,alertButton;private Spinner devices;private ScrollView scroll;
    private LinearLayout cards,root;
    private AlertDialog configDialog,roleDialog,guideDialog,remoteDialog,appearanceDialog;
    private final Runnable poll=this::refresh;
    private final SharedPreferences.OnSharedPreferenceChangeListener alertChanges=(prefs,key)->{if("alerts_status".equals(key)||"alerts_enabled".equals(key))main.post(this::renderAlerts);};
    private static final class Retained {final ViewerData data;final long elapsed;final String url;Retained(ViewerData d,long e,String u){data=d;elapsed=e;url=u;}}
    private int dp(float n){return AppTheme.dp(this,n);}
    private TextView text(LinearLayout parent,String value,int size,int color,boolean bold){TextView t=AppTheme.text(this,value,size,color,bold);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(6);lp.bottomMargin=dp(4);parent.addView(t,lp);return t;}
    private Button button(LinearLayout p,String title,boolean primary,Runnable action){Button b=AppTheme.button(this,title,primary);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(44));lp.topMargin=dp(10);p.addView(b,lp);b.setOnClickListener(v->action.run());return b;}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        if(!DeviceRole.viewer(this)){routed=true;startActivity(new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));finish();return;}
        worker.allowCoreThreadTimeOut(true);settings=new ViewerSettings(this);selected=settings.p.getString("device","");restoreY=saved==null?0:saved.getInt("scroll",0);
        Object retained=getLastNonConfigurationInstance();if(retained instanceof Retained){Retained r=(Retained)retained;if(settings.ready()&&r.url.equals(settings.url())){data=r.data;fetchedElapsed=r.elapsed;}}
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        root=AppTheme.column(this);root.setBackgroundColor(AppTheme.BG);root.setPadding(dp(16),0,dp(16),0);setContentView(root);
        root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());root.setPadding(dp(16)+safe.left,safe.top,dp(16)+safe.right,safe.bottom);return insets;});
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);header.setPadding(0,dp(16),0,dp(12));root.addView(header,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout title=AppTheme.column(this);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));title.addView(AppTheme.text(this,"我的农场",25,AppTheme.INK,true));text(title,"远程查看端 · 不需要无障碍",12,AppTheme.MUTED,false);
        Button stats=AppTheme.button(this,"统计",false);header.addView(stats,new LinearLayout.LayoutParams(dp(64),dp(42)));stats.setOnClickListener(v->startActivity(new Intent(this,StatisticsActivity.class)));
        Button role=AppTheme.button(this,"切换角色",false);header.addView(role,new LinearLayout.LayoutParams(dp(94),dp(42)));role.setOnClickListener(v->roleDialog=DeviceRoleUi.choose(this));
        scroll=new ScrollView(this);scroll.setFillViewport(false);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));LinearLayout body=AppTheme.column(this);scroll.addView(body,new android.widget.FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_HORIZONTAL));
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            android.widget.FrameLayout.LayoutParams lp=(android.widget.FrameLayout.LayoutParams)body.getLayoutParams();int width=Math.min(dp(900),r-l);
            if(width>0){
                if(lp.width!=width){lp.width=width;body.setLayoutParams(lp);}
                // Align the top actions to the centered cards without moving the title.
                int right=(r-l-width+1)/2;if(header.getPaddingRight()!=right)header.setPadding(0,dp(16),right,dp(12));
            }
        });
        LinearLayout state=AppTheme.card(body,null,null);LinearLayout actions=new LinearLayout(this);actions.setGravity(Gravity.CENTER_VERTICAL);state.addView(actions,new LinearLayout.LayoutParams(-1,-2));
        badge=AppTheme.text(this,"等待连接",13,blue(),true);actions.addView(badge,new LinearLayout.LayoutParams(0,-2,1));
        Button remote=AppTheme.button(this,"远程提醒",false);LinearLayout.LayoutParams remoteLp=new LinearLayout.LayoutParams(dp(96),dp(42));remoteLp.rightMargin=dp(6);actions.addView(remote,remoteLp);remote.setOnClickListener(v->remoteAlerts());
        Button config=AppTheme.button(this,"连接设置",false);actions.addView(config,new LinearLayout.LayoutParams(dp(96),dp(42)));config.setOnClickListener(v->configure());
        connection=text(state,"",13,AppTheme.MUTED,false);refresh=button(state,"立即刷新",true,this::refresh);
        devices=AppTheme.picker(body,Collections.singletonList("等待平板上传"));devices.setContentDescription("选择远程平板");
        devices.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){if(building||data==null||n<0||n>=data.devices.size()||n!=devices.getSelectedItemPosition()||data.devices.get(n).id.equals(selected))return;selected=data.devices.get(n).id;settings.p.edit().putString("device",selected).apply();render();}});
        summary=text(body,"",13,AppTheme.MUTED,false);cards=AppTheme.column(this);body.addView(cards);
        button(body,"外观 · "+ThemeSettings.label(this),false,()->appearanceDialog=ThemeSettings.show(this));
        button(body,"使用指南",false,()->{if(guideDialog==null||!guideDialog.isShowing())guideDialog=UserGuide.show(this);});
        text(body,"蓝色：当前重量    绿色：成熟度    紫色：估重\n显示平板最后读数；切到后台停止读数刷新；开启远程提醒后仍接收大果和节点提醒。",12,AppTheme.MUTED,false).setPadding(dp(4),0,dp(4),dp(20));render();
    }
    private void cancelRead(){main.removeCallbacks(poll);if(call!=null)call.cancel();call=null;if(future!=null)future.cancel(true);future=null;worker.purge();loading=false;}
    private void remoteAlerts(){
        if(remoteDialog!=null&&remoteDialog.isShowing())return;
        LinearLayout form=AppTheme.column(this);form.setPadding(dp(18),dp(12),dp(18),dp(18));ScrollView content=new ScrollView(this);content.addView(form);
        text(form,"接收所有已连接平板的达标大果和成熟节点提醒，沿用平板所选模式及果位。开启后退到后台仍接收，通知栏保留接收状态；默认无声。",14,AppTheme.MUTED,false);
        alertState=text(form,"",13,AppTheme.MUTED,false);alertButton=button(form,"开启远程提醒",false,this::toggleAlerts);
        button(form,"测试手机通知",false,()->ViewerAlertService.test(this));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("远程提醒").setView(content).setPositiveButton("收起",null).create();remoteDialog=dialog;
        dialog.setOnDismissListener(d->{if(remoteDialog==dialog){remoteDialog=null;alertState=null;alertButton=null;}});renderAlerts();dialog.show();
    }
    private void toggleAlerts(){
        if(ViewerAlertService.enabled(this)){ViewerAlertService.disable(this);render();return;}
        if(!settings.ready()){if(remoteDialog!=null)remoteDialog.dismiss();configure();return;}
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            if(settings.p.getBoolean("notification_asked",false)&&!shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS)){startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()));return;}
            settings.p.edit().putBoolean("notification_asked",true).apply();requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},71);return;
        }
        enableAlerts();
    }
    private void enableAlerts(){
        if(!ViewerAlertService.allowed(this)){
            startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()));return;
        }
        settings.p.edit().putBoolean("alerts_enabled",true).remove("alerts_cursor").putString("alerts_status","正在连接远程提醒…").apply();ViewerAlertService.ensure(this);render();
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){super.onRequestPermissionsResult(request,permissions,grants);if(request==71&&grants.length>0&&grants[0]==android.content.pm.PackageManager.PERMISSION_GRANTED)enableAlerts();else if(request==71){settings.p.edit().putString("alerts_status","请允许系统通知后再开启远程提醒").apply();render();}}
    private void refresh(){
        if(!foreground||destroyed||dialogOpen||!DeviceRole.viewer(this))return;
        cancelRead();if(!settings.ready()){render();return;}
        final long request=session.request(),revision=settings.revision();final String address=settings.url();final ViewerTransport active=new ViewerTransport();call=active;loading=true;render();
        try{future=worker.submit(()->{
            ViewerData received=null;String error="";boolean credentials=false;
            try{
                if(settings.revision()!=revision)throw new InterruptedIOException();String code=settings.code();if(settings.revision()!=revision)throw new InterruptedIOException();received=ViewerData.parse(active.get(address,code));
            }catch(ViewerTransport.Unauthorized failed){error="查看码未确认，请检查连接设置";credentials=true;}
            catch(javax.net.ssl.SSLException failed){error="HTTPS 连接未确认，请检查服务器证书";}
            catch(org.json.JSONException failed){error="服务器数据未确认，保留上次读数";}
            catch(IOException failed){error="暂时连不上服务器，保留上次读数";}
            catch(Exception failed){error="查看码无法读取，请重新填写连接设置";credentials=true;}
            final ViewerData result=received;final String message=error;final boolean auth=credentials;final long at=SystemClock.elapsedRealtime();
            main.post(()->{
                if(destroyed||!session.accepts(request)||settings.revision()!=revision||!DeviceRole.viewer(this))return;
                call=null;future=null;loading=false;authFailed=auth;
                if(result!=null){data=result;fetchedElapsed=at;failures=0;notice="";}else{failures=Math.min(3,failures+1);notice=message;}
                render();if(foreground&&!dialogOpen&&!authFailed)main.postDelayed(poll,ViewerPolicy.delay(failures));
            });
        });}catch(RejectedExecutionException failed){loading=false;notice="正在结束上次连接，稍后重试";render();main.postDelayed(poll,1000);}
    }
    private void render(){
        if(root==null)return;int y=Math.max(restoreY,scroll.getScrollY());restoreY=0;
        renderAlerts();
        refresh.setEnabled(settings.ready()&&!loading);refresh.setText(loading?"正在读取…":"立即刷新");
        badge.setText(!settings.ready()?"等待连接":loading?"正在连接":!notice.isEmpty()?"连接待恢复":data==null?"等待数据":"已连接服务器");badge.setTextColor(notice.isEmpty()?blue():AppTheme.RED);
        connection.setText(!settings.ready()?"填写 HTTPS 地址和查看码，即可在 APP 内查看。":!notice.isEmpty()?notice+(authFailed?"":"\n"+(ViewerPolicy.delay(failures)/1000)+" 秒后重试"):"前台每 15 秒刷新 · 查看码加密保存在本机");
        building=true;List<CharSequence> names=new ArrayList<>();StringBuilder signature=new StringBuilder();int index=0;
        if(data!=null)for(int i=0;i<data.devices.size();i++){ViewerData.Device d=data.devices.get(i);names.add(d.name);signature.append(d.id).append(':').append(d.name).append('\n');if(d.id.equals(selected))index=i;}
        if(names.isEmpty())names.add("等待平板上传");if(!deviceSignature.equals(signature.toString())){AppTheme.options(devices,names);deviceSignature=signature.toString();}devices.setSelection(index);devices.setEnabled(data!=null&&!data.devices.isEmpty());building=false;
        cards.removeAllViews();
        if(data==null){summary.setText(settings.ready()?"连接后显示已上传的植株与果位。":"查看端不读取本机画面，也不会操作或采摘果实。");empty(settings.ready()?"等待连接服务器":"连接你的农场",settings.ready()?"网络异常时保留本次打开期间的上次读数。":"使用服务器的查看码；不要填写平板上传码。");}
        else if(data.devices.isEmpty()){summary.setText("服务器连接正常");empty("等待平板首次上传","在平板的监测上传端开启服务器同步后，这里会显示作物数据。");}
        else{
            ViewerData.Device d=data.devices.get(index);selected=d.id;
            long now=ViewerPolicy.serverNow(data.serverAt,fetchedElapsed,SystemClock.elapsedRealtime());boolean online=ViewerPolicy.online(d.receivedAt,now);
            summary.setText((online?(d.monitoring?"平板在线 · 正在监测":"平板在线 · 监测已停止"):"平板暂未更新 · 以下保留上次读数")+"\n"+d.status+"\n最后上传："+ViewerData.time(d.receivedAt));
            if(d.plants.isEmpty())empty("尚无植株","平板添加植株并完成下一次上传后会显示在这里。");
            for(ViewerData.Plant p:d.plants){
                LinearLayout card=AppTheme.card(cards,null,null);TextView heading=text(card,p.name,19,plantColor(p),true);heading.setPadding(0,0,0,dp(3));text(card,p.capacity+" 个果位 · "+(p.nodes?"节点追踪":"重量巡检")+(p.enabled?"":" · 未启用"),12,AppTheme.MUTED,false);
                for(ViewerData.Fruit fruit:p.fruits){
                    View line=new View(this);line.setBackgroundColor(AppTheme.LINE);LinearLayout.LayoutParams lineLp=new LinearLayout.LayoutParams(-1,dp(1));lineLp.topMargin=dp(10);card.addView(line,lineLp);
                    LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.TOP);LinearLayout.LayoutParams rowLp=new LinearLayout.LayoutParams(-1,-2);rowLp.topMargin=dp(12);card.addView(row,rowLp);
                    TextView slot=AppTheme.text(this,fruit.slot,16,AppTheme.INK,true);row.addView(slot,new LinearLayout.LayoutParams(dp(28),-2));LinearLayout values=AppTheme.column(this);row.addView(values,new LinearLayout.LayoutParams(0,-2,1));
                    if(fruit.numerical(p.enabled,p.nodes)){TextView numbers=AppTheme.text(this,"",16,AppTheme.INK,true);numbers.setText(numbers(fruit,p.nodes));numbers.setLineSpacing(dp(4),1);values.addView(numbers);text(values,fruit.label(p.enabled,p.nodes),12,AppTheme.MUTED,false);}
                    else text(values,fruit.label(p.enabled,p.nodes),15,fruit.state.equals("unread")?AppTheme.RED:AppTheme.MUTED,false);
                    if(p.enabled&&(fruit.selected||p.nodes))text(values,"测算："+ViewerData.time(fruit.observedAt),12,AppTheme.MUTED,false);
                }
            }
        }
        scroll.post(()->{if(!destroyed)scroll.scrollTo(0,y);});
    }
    private int plantColor(ViewerData.Plant p){if(p.id.equals("star"))return AppTheme.readingColor(0xff9a440b);if(p.id.equals("umbrella"))return AppTheme.readingColor(0xffb12766);int[] colors={0xff006b75,0xff5946a1,0xff386523};return AppTheme.readingColor(colors[Math.floorMod(p.id.hashCode(),colors.length)]);}
    private void empty(String title,String note){AppTheme.card(cards,title,note);}
    private CharSequence numbers(ViewerData.Fruit f,boolean nodes){String[] values=f.values(nodes);SpannableStringBuilder out=new SpannableStringBuilder();if(values[0]!=null){color(out,values[0],blue());out.append(" · ");}color(out,values[1],AppTheme.GREEN);if(values[2]!=null){out.append(" · ");color(out,values[2],purple());}return out;}
    private void color(SpannableStringBuilder out,String value,int color){int start=out.length();out.append(value);out.setSpan(new ForegroundColorSpan(color),start,out.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);}
    private void renderAlerts(){if(destroyed||alertButton==null)return;boolean alerts=ViewerAlertService.enabled(this);alertButton.setText(alerts?"关闭远程提醒":"开启远程提醒");alertState.setText(alerts&&!ViewerAlertService.allowed(this)?"通知权限未开启，请在系统设置允许通知":settings.p.getString("alerts_status","远程提醒尚未开启").replace("大果提醒","远程提醒").replace("大果系统提醒","远程提醒"));}
    private EditText field(LinearLayout form,String title,String value){AppTheme.label(form,title);EditText e=new EditText(this);e.setSingleLine(true);e.setText(value);e.setSaveEnabled(false);AppTheme.editor(e);form.addView(e,new LinearLayout.LayoutParams(-1,dp(48)));return e;}
    private void configure(){
        dialogOpen=true;session.pause();cancelRead();LinearLayout form=AppTheme.column(this);form.setPadding(dp(18),dp(12),dp(18),dp(18));ScrollView content=new ScrollView(this);content.addView(form);
        text(form,"只填写查看码。上传码和邮件授权码不用于这里。",13,AppTheme.MUTED,false);
        EditText address=field(form,"HTTPS 服务器地址",settings.url());address.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);address.setHint("https://服务器IP");
        EditText code=field(form,"查看码","");code.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);code.setHint(settings.ready()?"已保存，留空保留；换服务器需重填":"填写服务器生成的查看码");TextView error=text(form,"",12,AppTheme.RED,false);
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle("连接远程农场").setView(content).setNegativeButton("取消",null).setPositiveButton("保存并连接",null);
        if(settings.ready())builder.setNeutralButton("清除连接",(d,which)->{ViewerAlertService.disable(this);settings.clear();data=null;notice="";authFailed=false;failures=0;selected="";});
        AlertDialog dialog=builder.create();configDialog=dialog;dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{try{settings.save(address.getText().toString(),code.getText().toString());data=null;notice="";authFailed=false;failures=0;dialog.dismiss();}catch(Exception failed){error.setText(failed instanceof IllegalArgumentException?failed.getMessage():"连接设置未能保存，请重试");}}));
        dialog.setOnDismissListener(d->{code.setText("");configDialog=null;dialogOpen=false;if(foreground&&!destroyed){ViewerAlertService.ensure(this);session.resume();if(settings.ready())refresh();else render();}});dialog.show();
    }
    @Override public Object onRetainNonConfigurationInstance(){return data==null?null:new Retained(data,fetchedElapsed,settings.url());}
    @Override protected void onSaveInstanceState(Bundle out){if(scroll!=null)out.putInt("scroll",scroll.getScrollY());super.onSaveInstanceState(out);}
    @Override protected void onResume(){super.onResume();if(routed)return;foreground=true;settings.p.registerOnSharedPreferenceChangeListener(alertChanges);MainActivity.foreground=true;if(MonitorService.instance!=null)MonitorService.instance.settingsPageChanged(true);ViewerAlertService.ensure(this);session.resume();if(!dialogOpen)refresh();}
    @Override protected void onPause(){foreground=false;session.pause();cancelRead();if(!routed){settings.p.unregisterOnSharedPreferenceChangeListener(alertChanges);MainActivity.foreground=false;if(MonitorService.instance!=null)MonitorService.instance.settingsPageChanged(false);}super.onPause();}
    @Override protected void onDestroy(){destroyed=true;if(appearanceDialog!=null)appearanceDialog.dismiss();if(remoteDialog!=null)remoteDialog.dismiss();if(guideDialog!=null)guideDialog.dismiss();if(configDialog!=null)configDialog.dismiss();if(roleDialog!=null)roleDialog.dismiss();session.pause();cancelRead();main.removeCallbacksAndMessages(null);worker.shutdownNow();super.onDestroy();}
}

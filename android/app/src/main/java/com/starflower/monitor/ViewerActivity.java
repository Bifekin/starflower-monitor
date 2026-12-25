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

/**
 * Streamlined Phone Remote Receiver.
 * One-tap paste pairing link -> live view of:
 *  - Tablet online status & active Task Queue (current / next / recent)
 *  - Auto Tool Crafting workshop progress & countdown
 *  - All watched plants & fruits (multi-fruit/variable per-plant cards + fixed single-fruit collapsed cards)
 *  - Background phone notifications for large fruits & craft alerts
 */
public final class ViewerActivity extends ThemeActivity {
    private int blue(){return AppTheme.readingColor(0xff1565c0);}
    private int purple(){return AppTheme.readingColor(0xff713e9d);}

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
    private TextView text(LinearLayout parent,String value,int size,int color,boolean bold){TextView t=AppTheme.text(this,value,size,color,bold);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(5);lp.bottomMargin=dp(3);parent.addView(t,lp);return t;}
    private Button button(LinearLayout p,String title,boolean primary,Runnable action){Button b=AppTheme.button(this,title,primary);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(42));lp.topMargin=dp(8);p.addView(b,lp);b.setOnClickListener(v->action.run());return b;}
    private Button rowButton(LinearLayout p,String title,boolean primary,Runnable action){Button b=AppTheme.button(this,title,primary);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(40),1);lp.setMargins(dp(3),dp(6),dp(3),dp(2));p.addView(b,lp);b.setOnClickListener(v->action.run());return b;}

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        if(!DeviceRole.viewer(this)){routed=true;startActivity(new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));finish();return;}
        worker.allowCoreThreadTimeOut(true);settings=new ViewerSettings(this);selected=settings.p.getString("device","");restoreY=saved==null?0:saved.getInt("scroll",0);
        Object retained=getLastNonConfigurationInstance();if(retained instanceof Retained){Retained r=(Retained)retained;if(settings.ready()&&r.url.equals(settings.url())){data=r.data;fetchedElapsed=r.elapsed;}}
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        root=AppTheme.column(this);root.setBackgroundColor(AppTheme.BG);root.setPadding(dp(16),0,dp(16),0);setContentView(root);
        root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());root.setPadding(dp(16)+safe.left,safe.top,dp(16)+safe.right,safe.bottom);return insets;});

        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);header.setPadding(0,dp(14),0,dp(10));root.addView(header,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout title=AppTheme.column(this);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        title.addView(AppTheme.text(this,"我的奇迹农场",23,AppTheme.INK,true));
        text(title,"手机接收端 · 无需无障碍 · 实时查看平板数据",12,AppTheme.MUTED,false);
        Button role=AppTheme.button(this,"切换角色",false);header.addView(role,new LinearLayout.LayoutParams(dp(90),dp(38)));role.setOnClickListener(v->roleDialog=DeviceRoleUi.choose(this));

        scroll=new ScrollView(this);scroll.setFillViewport(false);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout body=AppTheme.column(this);scroll.addView(body,new android.widget.FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_HORIZONTAL));
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            android.widget.FrameLayout.LayoutParams lp=(android.widget.FrameLayout.LayoutParams)body.getLayoutParams();int width=Math.min(dp(900),r-l);
            if(width>0){if(lp.width!=width){lp.width=width;body.setLayoutParams(lp);}int right=(r-l-width+1)/2;if(header.getPaddingRight()!=right)header.setPadding(0,dp(14),right,dp(10));}
        });

        // Connection & Quick-Pair card
        LinearLayout state=AppTheme.card(body,null,null);
        LinearLayout topRow=new LinearLayout(this);topRow.setGravity(Gravity.CENTER_VERTICAL);state.addView(topRow,new LinearLayout.LayoutParams(-1,-2));
        badge=AppTheme.text(this,"待连接",14,blue(),true);topRow.addView(badge,new LinearLayout.LayoutParams(0,-2,1));
        Button remote=AppTheme.button(this,"后台提醒",false);LinearLayout.LayoutParams remoteLp=new LinearLayout.LayoutParams(dp(86),dp(36));remoteLp.rightMargin=dp(6);topRow.addView(remote,remoteLp);remote.setOnClickListener(v->remoteAlerts());
        Button config=AppTheme.button(this,"连接设置",false);topRow.addView(config,new LinearLayout.LayoutParams(dp(86),dp(36)));config.setOnClickListener(v->configure());
        connection=text(state,"",12,AppTheme.MUTED,false);
        LinearLayout quickBtns=new LinearLayout(this);quickBtns.setGravity(Gravity.CENTER_VERTICAL);state.addView(quickBtns,new LinearLayout.LayoutParams(-1,-2));
        refresh=rowButton(quickBtns,"立即刷新",true,this::refresh);
        rowButton(quickBtns,"粘贴配对口令",false,this::pastePairFromClipboard);

        devices=AppTheme.picker(body,Collections.singletonList("等待平板上传"));devices.setContentDescription("选择挂机平板");
        devices.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){if(building||data==null||n<0||n>=data.devices.size()||n!=devices.getSelectedItemPosition()||data.devices.get(n).id.equals(selected))return;selected=data.devices.get(n).id;settings.p.edit().putString("device",selected).apply();render();}});
        summary=text(body,"",13,AppTheme.MUTED,false);
        cards=AppTheme.column(this);body.addView(cards);

        LinearLayout footerRow=new LinearLayout(this);footerRow.setGravity(Gravity.CENTER_VERTICAL);body.addView(footerRow,new LinearLayout.LayoutParams(-1,-2));
        rowButton(footerRow,"外观 · "+ThemeSettings.label(this),false,()->appearanceDialog=ThemeSettings.show(this));
        rowButton(footerRow,"统计",false,()->startActivity(new Intent(this,StatisticsActivity.class)));
        text(body,"蓝字：当前重量   绿字：成熟度   紫字：线性估重   红标：达到大果阈值",11,AppTheme.MUTED,false).setPadding(dp(4),dp(6),dp(4),dp(20));
        render();
    }

    private void pastePairFromClipboard(){
        try{
            android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            if(cm==null||!cm.hasPrimaryClip()||cm.getPrimaryClip().getItemCount()==0){
                Toast.makeText(this,"剪贴板为空，请先在平板点「复制配对口令」",Toast.LENGTH_SHORT).show();return;
            }
            CharSequence txt=cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            SyncLink.Pair pair=SyncLink.decode(txt==null?"":txt.toString());
            settings.save(pair.url,pair.key);
            data=null;notice="";authFailed=false;failures=0;
            Toast.makeText(this,"✓ 已配对 "+pair.url,Toast.LENGTH_SHORT).show();
            refresh();
        }catch(Exception e){
            Toast.makeText(this,e.getMessage()==null?"剪贴板中不是有效的配对口令":e.getMessage(),Toast.LENGTH_SHORT).show();
        }
    }

    private void cancelRead(){main.removeCallbacks(poll);if(call!=null)call.cancel();call=null;if(future!=null)future.cancel(true);future=null;worker.purge();loading=false;}

    private void remoteAlerts(){
        if(remoteDialog!=null&&remoteDialog.isShowing())return;
        LinearLayout form=AppTheme.column(this);form.setPadding(dp(18),dp(12),dp(18),dp(18));ScrollView content=new ScrollView(this);content.addView(form);
        text(form,"开启后，手机退到后台也会自动接收平板上传的「大果达标」和「加工完成/异常暂停」通知。",13,AppTheme.MUTED,false);
        alertState=text(form,"",13,AppTheme.MUTED,false);alertButton=button(form,"开启后台提醒",true,this::toggleAlerts);
        button(form,"测试手机通知",false,()->ViewerAlertService.test(this));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("手机后台提醒").setView(content).setPositiveButton("收起",null).create();remoteDialog=dialog;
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
        if(!ViewerAlertService.allowed(this)){startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()));return;}
        settings.p.edit().putBoolean("alerts_enabled",true).remove("alerts_cursor").putString("alerts_status","正在连接提醒通道…").apply();ViewerAlertService.ensure(this);render();
    }

    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){super.onRequestPermissionsResult(request,permissions,grants);if(request==71&&grants.length>0&&grants[0]==android.content.pm.PackageManager.PERMISSION_GRANTED)enableAlerts();else if(request==71){settings.p.edit().putString("alerts_status","请允许通知权限后再开启").apply();render();}}

    private void refresh(){
        if(!foreground||destroyed||dialogOpen||!DeviceRole.viewer(this))return;
        cancelRead();if(!settings.ready()){render();return;}
        final long request=session.request(),revision=settings.revision();final String address=settings.url();final ViewerTransport active=new ViewerTransport();call=active;loading=true;render();
        try{future=worker.submit(()->{
            ViewerData received=null;String error="";boolean credentials=false;
            try{
                if(settings.revision()!=revision)throw new InterruptedIOException();
                String code=settings.code();
                if(settings.revision()!=revision)throw new InterruptedIOException();
                received=ViewerData.parse(active.get(address,code));
            }catch(ViewerTransport.Unauthorized failed){error="同步口令不正确，请核对平板与服务器口令";credentials=true;}
            catch(javax.net.ssl.SSLException failed){error="HTTPS 连接未确认（局域网服务器请填 http://）";}
            catch(org.json.JSONException failed){error="服务器数据格式暂未识别，保留上次读数";}
            catch(IOException failed){error="暂时连不上服务器，保留上次读数";}
            catch(Exception failed){error=failed.getMessage()==null?"请重新填写服务器地址和同步口令":failed.getMessage();credentials=true;}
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
        refresh.setEnabled(settings.ready()&&!loading);refresh.setText(loading?"刷新中…":"立即刷新");
        badge.setText(!settings.ready()?"未配对":loading?"同步中":!notice.isEmpty()?"连接待恢复":data==null?"等待数据":"已连接服务器");
        badge.setTextColor(notice.isEmpty()?blue():AppTheme.RED);
        connection.setText(!settings.ready()?"点下方「粘贴配对口令」或「连接设置」，填写服务器地址与同步口令即可。":!notice.isEmpty()?notice+(authFailed?"":"\n"+(ViewerPolicy.delay(failures)/1000)+" 秒后重试"):"已连 "+settings.url()+" · 口令 "+settings.safeCode()+" · 每 15 秒自动刷新");

        building=true;List<CharSequence> names=new ArrayList<>();StringBuilder signature=new StringBuilder();int index=0;
        if(data!=null)for(int i=0;i<data.devices.size();i++){ViewerData.Device d=data.devices.get(i);names.add(d.name);signature.append(d.id).append(':').append(d.name).append('\n');if(d.id.equals(selected))index=i;}
        if(names.isEmpty())names.add("等待平板上传");
        if(!deviceSignature.equals(signature.toString())){AppTheme.options(devices,names);deviceSignature=signature.toString();}
        devices.setSelection(index);devices.setEnabled(data!=null&&!data.devices.isEmpty());building=false;

        cards.removeAllViews();
        if(data==null){
            summary.setText(settings.ready()?"连接后显示平板的大果监测、自动加工与任务队列。":"手机端只接收展示，不操作游戏。");
            empty(settings.ready()?"等待连接服务器":"2 步连上平板挂机数据","1. 在平板「总控 → 复制配对口令」\n2. 回到手机点上方「粘贴配对口令」即可直接接收！");
        }else if(data.devices.isEmpty()){
            summary.setText("服务器连接正常");
            empty("等待平板首次上传","在平板端开启「同步上传」并保持挂机，数据会自动同步到这里。");
        }else{
            ViewerData.Device d=data.devices.get(index);selected=d.id;
            long now=ViewerPolicy.serverNow(data.serverAt,fetchedElapsed,SystemClock.elapsedRealtime());
            boolean online=ViewerPolicy.online(d.receivedAt,now);
            summary.setText((online?(d.monitoring?"● 平板在线 · 挂机运行中":"○ 平板在线 · 当前待命"):"⚠ 平板暂未更新 · 以下保留上次数据")+"\n"+d.status+"\n最后同步："+ViewerData.time(d.receivedAt));

            // 1. Live Task Queue Card (schema=2)
            if(d.queue!=null){
                LinearLayout qCard=AppTheme.card(cards,"任务队列 · "+d.queue.policyLabel,null);
                text(qCard,"▶ "+d.queue.currentTask,14,AppTheme.GREEN,true);
                for(String item:d.queue.items){
                    text(qCard,item,12,AppTheme.INK,false);
                }
                if(!d.queue.recent.isEmpty()){
                    StringBuilder rec=new StringBuilder("最近完成：");
                    int lim=Math.min(3,d.queue.recent.size());
                    for(int i=0;i<lim;i++)rec.append("\n· ").append(d.queue.recent.get(i));
                    text(qCard,rec.toString(),11,AppTheme.MUTED,false);
                }
            }

            // 2. Auto Craft Workshop Card (schema=2)
            if(d.craft!=null&&d.craft.enabled){
                LinearLayout cCard=AppTheme.card(cards,"自动加工工坊 · "+d.craft.toolName,null);
                text(cCard,d.craft.countdown,14,blue(),true);
                text(cCard,"已完成 "+d.craft.completedRounds+" 轮 · "+d.craft.lastStatus,12,AppTheme.MUTED,false);
            }

            // 3. Dynamic Fruit Monitor v2 Cards (multi-fruit/variable + fixed single-fruit collapsed)
            if(!d.fruitV2.isEmpty()){
                for(ViewerData.FruitV2Plant p:d.fruitV2){
                    LinearLayout card=AppTheme.card(cards,null,null);
                    TextView heading=text(card,p.name,18,plantColor(p.id),true);
                    String meta=(p.isSingle()?("固定单果 · 共 "+p.fruits.size()+" 颗"):("多果/可变 · 共 "+p.cardCount+" 株 "+p.fruits.size()+" 颗"))
                        +" · 阈值 ≥"+ViewerData.kg(p.thresholdKg)+(p.enabled?"":" · 未启用");
                    text(card,meta,12,AppTheme.MUTED,false);
                    if(p.fruits.isEmpty()){
                        text(card,"暂无果实读数（等待下次巡检）",12,AppTheme.MUTED,false);
                    }else{
                        for(ViewerData.FruitV2Item f:p.fruits){
                            View line=new View(this);line.setBackgroundColor(AppTheme.LINE);
                            LinearLayout.LayoutParams lLp=new LinearLayout.LayoutParams(-1,dp(1));lLp.topMargin=dp(6);card.addView(line,lLp);
                            LinearLayout r=new LinearLayout(this);r.setGravity(Gravity.CENTER_VERTICAL);
                            LinearLayout.LayoutParams rLp=new LinearLayout.LayoutParams(-1,-2);rLp.topMargin=dp(7);card.addView(r,rLp);
                            TextView sl=AppTheme.text(this,f.slotLabel,13,f.aboveThreshold?AppTheme.RED:AppTheme.INK,true);
                            r.addView(sl,new LinearLayout.LayoutParams(dp(92),-2));
                            TextView vals=AppTheme.text(this,"",14,AppTheme.INK,true);
                            vals.setText(formatV2Numbers(f));
                            r.addView(vals,new LinearLayout.LayoutParams(0,-2,1));
                        }
                    }
                }
            }else if(!d.plants.isEmpty()){
                // Legacy schema=1 fallback
                for(ViewerData.Plant p:d.plants){
                    LinearLayout card=AppTheme.card(cards,null,null);text(card,p.name,18,plantColor(p.id),true);
                    text(card,p.capacity+" 个果位 · "+(p.nodes?"节点追踪":"重量巡检")+(p.enabled?"":" · 未启用"),12,AppTheme.MUTED,false);
                    for(ViewerData.Fruit fruit:p.fruits){
                        View line=new View(this);line.setBackgroundColor(AppTheme.LINE);LinearLayout.LayoutParams lineLp=new LinearLayout.LayoutParams(-1,dp(1));lineLp.topMargin=dp(8);card.addView(line,lineLp);
                        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.TOP);LinearLayout.LayoutParams rowLp=new LinearLayout.LayoutParams(-1,-2);rowLp.topMargin=dp(8);card.addView(row,rowLp);
                        TextView slot=AppTheme.text(this,fruit.slot,15,AppTheme.INK,true);row.addView(slot,new LinearLayout.LayoutParams(dp(28),-2));
                        LinearLayout values=AppTheme.column(this);row.addView(values,new LinearLayout.LayoutParams(0,-2,1));
                        if(fruit.numerical(p.enabled,p.nodes)){TextView numbers=AppTheme.text(this,"",15,AppTheme.INK,true);numbers.setText(numbers(fruit,p.nodes));values.addView(numbers);}
                        else text(values,fruit.label(p.enabled,p.nodes),14,fruit.state.equals("unread")?AppTheme.RED:AppTheme.MUTED,false);
                    }
                }
            }else{
                empty("暂无大果监测数据","平板完成一次大果扫描后，各植株读数会自动同步显示在这里。");
            }
        }
        scroll.post(()->{if(!destroyed)scroll.scrollTo(0,y);});
    }

    private CharSequence formatV2Numbers(ViewerData.FruitV2Item f){
        SpannableStringBuilder out=new SpannableStringBuilder();
        if("mature".equals(f.state)){
            color(out,ViewerData.kg(f.weight),blue());
            out.append(" · ");
            color(out,"已成熟",AppTheme.GREEN);
            if(f.aboveThreshold){out.append("  ");color(out,"★大果",AppTheme.RED);}
            return out;
        }
        if("growing".equals(f.state)){
            color(out,ViewerData.kg(f.weight),blue());
            out.append(" / ");
            color(out,ViewerData.percent(f.maturity),AppTheme.GREEN);
            if(f.estimate!=null){
                out.append(" → 估 ");
                color(out,ViewerData.kg(f.estimate),purple());
            }
            if(f.aboveThreshold){out.append("  ");color(out,"★达标",AppTheme.RED);}
            return out;
        }
        out.append("未读清");
        return out;
    }

    private int plantColor(String id){if("star".equals(id)||"fw_starflower".equals(id))return AppTheme.readingColor(0xff9a440b);if("umbrella".equals(id)||"fw_star_umbrella".equals(id))return AppTheme.readingColor(0xffb12766);int[] colors={0xff006b75,0xff5946a1,0xff386523};return AppTheme.readingColor(colors[Math.floorMod(id.hashCode(),colors.length)]);}
    private void empty(String title,String note){AppTheme.card(cards,title,note);}
    private CharSequence numbers(ViewerData.Fruit f,boolean nodes){String[] values=f.values(nodes);SpannableStringBuilder out=new SpannableStringBuilder();if(values[0]!=null){color(out,values[0],blue());out.append(" · ");}color(out,values[1],AppTheme.GREEN);if(values[2]!=null){out.append(" · ");color(out,values[2],purple());}return out;}
    private void color(SpannableStringBuilder out,String value,int color){int start=out.length();out.append(value);out.setSpan(new ForegroundColorSpan(color),start,out.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);}
    private void renderAlerts(){if(destroyed||alertButton==null)return;boolean alerts=ViewerAlertService.enabled(this);alertButton.setText(alerts?"关闭后台提醒":"开启后台提醒");alertState.setText(alerts&&!ViewerAlertService.allowed(this)?"通知权限未开启，请先允许通知":settings.p.getString("alerts_status","后台提醒未开启"));}
    private EditText field(LinearLayout form,String title,String value){AppTheme.label(form,title);EditText e=new EditText(this);e.setSingleLine(true);e.setText(value);e.setSaveEnabled(false);AppTheme.editor(e);form.addView(e,new LinearLayout.LayoutParams(-1,dp(46)));return e;}

    private void configure(){
        dialogOpen=true;session.pause();cancelRead();
        LinearLayout form=AppTheme.column(this);form.setPadding(dp(18),dp(12),dp(18),dp(18));ScrollView content=new ScrollView(this);content.addView(form);
        text(form,"填写与平板端相同的服务器地址和「同步口令」，或直接点下方粘贴配对口令。",13,AppTheme.MUTED,false);
        EditText address=field(form,"服务器地址（支持 http:// 和 https://）",settings.url());
        address.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        address.setHint("如 http://192.168.5.10:8080");
        EditText code=field(form,"同步口令（与平板共用）",settings.safeCode());
        code.setHint("如 farm8888");
        TextView error=text(form,"",12,AppTheme.RED,false);

        Button pasteBtn=AppTheme.button(this,"从剪贴板一键填入配对口令",false);
        form.addView(pasteBtn,new LinearLayout.LayoutParams(-1,dp(40)));
        pasteBtn.setOnClickListener(v->{
            try{
                android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                CharSequence txt=cm!=null&&cm.hasPrimaryClip()&&cm.getPrimaryClip().getItemCount()>0?cm.getPrimaryClip().getItemAt(0).coerceToText(this):"";
                SyncLink.Pair pair=SyncLink.decode(txt==null?"":txt.toString());
                address.setText(pair.url);code.setText(pair.key);
                error.setText("✓ 已解析配对口令，点「保存并连接」即可");error.setTextColor(AppTheme.GREEN);
            }catch(Exception e){
                error.setText(e.getMessage()==null?"剪贴板无有效配对口令":e.getMessage());error.setTextColor(AppTheme.RED);
            }
        });

        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle("连接平板同步服务").setView(content).setNegativeButton("取消",null).setPositiveButton("保存并连接",null);
        if(settings.ready())builder.setNeutralButton("断开清除",(d,which)->{ViewerAlertService.disable(this);settings.clear();data=null;notice="";authFailed=false;failures=0;selected="";});
        AlertDialog dialog=builder.create();configDialog=dialog;
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{settings.save(address.getText().toString(),code.getText().toString());data=null;notice="";authFailed=false;failures=0;dialog.dismiss();}
            catch(Exception failed){error.setTextColor(AppTheme.RED);error.setText(failed instanceof IllegalArgumentException?failed.getMessage():"连接设置未能保存，请重试");}
        }));
        dialog.setOnDismissListener(d->{configDialog=null;dialogOpen=false;if(foreground&&!destroyed){ViewerAlertService.ensure(this);session.resume();if(settings.ready())refresh();else render();}});
        dialog.show();
    }

    @Override public Object onRetainNonConfigurationInstance(){return data==null?null:new Retained(data,fetchedElapsed,settings.url());}
    @Override protected void onSaveInstanceState(Bundle out){if(scroll!=null)out.putInt("scroll",scroll.getScrollY());super.onSaveInstanceState(out);}
    @Override protected void onResume(){super.onResume();if(routed)return;foreground=true;settings.p.registerOnSharedPreferenceChangeListener(alertChanges);MainActivity.foreground=true;if(MonitorService.instance!=null)MonitorService.instance.settingsPageChanged(true);ViewerAlertService.ensure(this);session.resume();if(!dialogOpen)refresh();}
    @Override protected void onPause(){foreground=false;session.pause();cancelRead();if(!routed){settings.p.unregisterOnSharedPreferenceChangeListener(alertChanges);MainActivity.foreground=false;if(MonitorService.instance!=null)MonitorService.instance.settingsPageChanged(false);}super.onPause();}
    @Override protected void onDestroy(){destroyed=true;if(appearanceDialog!=null)appearanceDialog.dismiss();if(guideDialog!=null)guideDialog.dismiss();if(roleDialog!=null)roleDialog.dismiss();if(configDialog!=null)configDialog.dismiss();if(remoteDialog!=null)remoteDialog.dismiss();session.pause();cancelRead();main.removeCallbacksAndMessages(null);worker.shutdownNow();super.onDestroy();}
}

package com.starflower.monitor;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

/** Four persistent pages. Choosing a plant replaces only the form, never the page or its scroll. */
public final class MainActivity extends ThemeActivity {
    public static volatile boolean foreground=false;
    private static final String[] TABS={"概览","植株","记录","设置"};
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ScrollView[] scrolls=new ScrollView[4];
    private final View[] pages=new View[4];
    private final Button[] tabs=new Button[4];
    private final int[] scrollY=new int[4];
    private final Map<String,CheckBox> slots=new LinkedHashMap<>();
    private final TextView[] metrics=new TextView[4];
    private SharedPreferences ui;
    private SettingsStore store;
    private List<PlantProfile> profiles=Collections.emptyList();
    private EditText threshold,weightSeconds,nodeSeconds;
    private Spinner mode,plants,displayPlants;
    private Switch autoHarvest,plantEnabled,overviewCraftToggle;
    private TextView status,summary,permissions,calibrationStatus,overlayStatus,diagnostics,mailStatus,cloudStatus,records,recordHeading,plantSummary,feedback,overviewCraftInfo;
    private Button continueCalibration;
    private AlertDialog roleDialog,guideDialog,appearanceDialog;
    private LinearLayout plantHost,weightFields,nodeFields,weightInterval,root;
    private String displayId="star",lastRecords="";
    private int page=0;
    private boolean initialized=false,syncing=false,buildingSelectors=false,details=false,redirecting=false;
    private final Runnable refresh=new Runnable(){public void run(){updateStatus();handler.postDelayed(this,1000);}};
    private int dp(float n){return AppTheme.dp(this,n);}
    private TextView text(LinearLayout p,String value,int size,int color,boolean bold){TextView t=AppTheme.text(this,value,size,color,bold);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(8);lp.bottomMargin=dp(4);p.addView(t,lp);return t;}
    private Button button(LinearLayout p,String label,boolean primary,Runnable action){Button b=AppTheme.button(this,label,primary);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(46));lp.topMargin=dp(10);p.addView(b,lp);b.setOnClickListener(v->action.run());return b;}
    private LinearLayout row(LinearLayout p){LinearLayout r=new LinearLayout(this);r.setGravity(Gravity.CENTER_VERTICAL);p.addView(r,new LinearLayout.LayoutParams(-1,-2));return r;}
    private Button rowButton(LinearLayout p,String label,boolean primary,Runnable action){Button b=AppTheme.button(this,label,primary);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(44),1);lp.setMargins(dp(3),dp(10),dp(3),dp(2));p.addView(b,lp);b.setOnClickListener(v->action.run());return b;}
    private LinearLayout scrollPage(int index){ScrollView s=new ScrollView(this);s.setFillViewport(false);s.setClipToPadding(false);s.setPadding(0,dp(6),0,dp(12));scrolls[index]=s;LinearLayout body=AppTheme.column(this);s.addView(body);pages[index]=s;return body;}
    private void notice(String message){if(message==null||message.isEmpty())return;feedback.setText(message);Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);ui=getSharedPreferences("monitor",MODE_PRIVATE);DeviceRole.migrate(this);
        if(DeviceRole.viewer(this)){redirecting=true;startActivity(new Intent(this,ViewerActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));finish();return;}
        profiles=PlantCatalog.get(this).list();store=new SettingsStore(this);
        page=saved==null?ui.getInt("ui_page",0):saved.getInt("ui_page",0);page=Math.max(0,Math.min(3,page));
        for(int i=0;i<4;i++)scrollY[i]=Math.max(0,saved==null?ui.getInt("ui_scroll_"+i,0):saved.getInt("ui_scroll_"+i,0));
        displayId=saved==null?"star":saved.getString("ui_display_plant","star");
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        root=AppTheme.column(this);root.setBackgroundColor(AppTheme.BG);root.setPadding(dp(16),0,dp(16),0);root.setFocusableInTouchMode(true);setContentView(root);
        root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());root.setPadding(dp(16)+safe.left,safe.top,dp(16)+safe.right,safe.bottom);return insets;});
        LinearLayout header=row(root);header.setPadding(dp(4),dp(14),dp(4),dp(12));
        TextView mark=AppTheme.text(this,"✦",27,AppTheme.ON_GREEN,true);mark.setGravity(Gravity.CENTER);mark.setBackground(AppTheme.shape(this,AppTheme.GREEN,0,14));header.addView(mark,new LinearLayout.LayoutParams(dp(44),dp(44)));
        LinearLayout brand=AppTheme.column(this);LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(0,-2,1);bp.leftMargin=dp(12);header.addView(brand,bp);brand.addView(AppTheme.text(this,"奇迹农场工具箱",21,AppTheme.INK,true));TextView sub=AppTheme.text(this,"大果监测 · 自动制作 · 本地自动化",12,AppTheme.MUTED,false);sub.setPadding(0,dp(5),0,0);brand.addView(sub);
        permissions=AppTheme.text(this,"待连接",12,AppTheme.GREEN,true);permissions.setPadding(dp(10),dp(8),dp(10),dp(8));permissions.setBackground(AppTheme.shape(this,AppTheme.SOFT,0,14));header.addView(permissions);
        LinearLayout roleBar=row(root);TextView roleLabel=AppTheme.text(this,"当前设备 · 监测上传端",12,AppTheme.GREEN,true);roleBar.addView(roleLabel,new LinearLayout.LayoutParams(0,-2,1));
        Button stats=AppTheme.button(this,"统计",false);LinearLayout.LayoutParams statsLp=new LinearLayout.LayoutParams(dp(64),dp(36));statsLp.rightMargin=dp(6);roleBar.addView(stats,statsLp);stats.setOnClickListener(v->{if(save(false))startActivity(new Intent(this,StatisticsActivity.class));});
        Button role=AppTheme.button(this,"切换角色",false);roleBar.addView(role,new LinearLayout.LayoutParams(dp(94),dp(36)));role.setOnClickListener(v->{if(save(false))roleDialog=DeviceRoleUi.choose(this);});
        LinearLayout nav=row(root);for(int i=0;i<4;i++){final int target=i;tabs[i]=rowButton(nav,TABS[i],i==page,()->showPage(target));}
        FrameLayout frame=new FrameLayout(this);LinearLayout.LayoutParams fp=new LinearLayout.LayoutParams(-1,0,1);fp.topMargin=dp(10);root.addView(frame,fp);
        buildOverview();buildPlantPage();buildRecords();buildSettings();
        int maxWidth=Math.min(dp(900),getResources().getDisplayMetrics().widthPixels-dp(32));
        for(int i=0;i<4;i++){FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(maxWidth,-1,Gravity.CENTER_HORIZONTAL);frame.addView(pages[i],lp);pages[i].setVisibility(i==page?View.VISIBLE:View.GONE);}
        frame.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int width=Math.min(dp(900),r-l);if(width<=0)return;
            for(View child:pages){FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)child.getLayoutParams();if(lp.width!=width){lp.width=width;child.setLayoutParams(lp);}}
            // Match the right edge of the centered page, including odd-pixel margins.
            int right=(r-l-width+1)/2;if(roleBar.getPaddingRight()!=right)roleBar.setPadding(0,0,right,0);
        });
        DeviceProfile devProf=DeviceProfile.current();
        feedback=AppTheme.text(this,RuntimeDiagnostics.versionName(this)+(devProf!=null?" · "+devProf.label+" 专版":" · 模块化农场自动化助手"),11,AppTheme.MUTED,false);feedback.setSingleLine(true);feedback.setEllipsize(android.text.TextUtils.TruncateAt.END);feedback.setPadding(dp(4),dp(5),dp(4),dp(7));root.addView(feedback,new LinearLayout.LayoutParams(-1,dp(26)));
        if(saved!=null&&mode!=null&&store.plant.id.equals(saved.getString("ui_form_plant",""))){threshold.setText(saved.getString("ui_threshold",threshold.getText().toString()));weightSeconds.setText(saved.getString("ui_weight_interval",weightSeconds.getText().toString()));nodeSeconds.setText(saved.getString("ui_node_interval",nodeSeconds.getText().toString()));}
        applyTabStyles();restoreScroll(page);updateStatus();
        if(!DeviceRole.chosen(this))root.post(()->roleDialog=DeviceRoleUi.choose(this));
    }
    private void buildOverview(){
        LinearLayout body=scrollPage(0);LinearLayout hero=AppTheme.card(body,null,null);
        GradientDrawable gradient=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff205f49,0xff34795c});gradient.setCornerRadius(dp(22));hero.setBackground(gradient);
        text(hero,"自动化模块中心",13,0xffcbe4d3,false);status=text(hero,"准备就绪",22,0xffffffff,true);status.setMinLines(2);status.setMaxLines(4);
        summary=text(hero,"",13,0xffd9eddf,false);LinearLayout actions=row(hero);rowButton(actions,"开始运行",false,this::start);Button stop=rowButton(actions,"停止",false,()->{if(MonitorService.instance!=null)MonitorService.instance.stopMonitor("已停止");});stop.setTextColor(AppTheme.RED);
        LinearLayout craftCard=AppTheme.card(body,"扩展模块 · 自动加工工坊","独立加工管理界面：支持 21 种灌溉器、活动喷枪（自选原料）及雷击/流星魔杖与 6 重防误点校验，可与大果监测并行协同。");
        overviewCraftToggle=toggle(craftCard,"启用自动加工模块",new CraftSettings(this).enabled());
        overviewCraftToggle.setOnCheckedChangeListener((v,on)->{if(syncing)return;new CraftSettings(this).setEnabled(on);if(MonitorService.instance!=null&&MonitorService.instance.isMonitoring())MonitorService.instance.stopMonitor("模块开关已更改，请重新开始");updateStatus();});
        overviewCraftInfo=text(craftCard,"",13,AppTheme.MUTED,false);
        LinearLayout craftBtns=row(craftCard);
        rowButton(craftBtns,"打开加工工坊 →",true,()->{if(save(false))startActivity(new Intent(this,CraftActivity.class));});
        rowButton(craftBtns,"游戏内悬浮标定",false,()->{MonitorService svc=MonitorService.instance;if(svc==null||!svc.isConnected()){notice("请先到设置页连接检测服务");showPage(3);return;}svc.requestCraftCalibration(3000,null);notice("请在 3 秒内切回游戏，悬浮标定条将自动出现");});
        LinearLayout readings=AppTheme.card(body,"主模块 · 大果监测一览","切换这里只改变显示，已启用植株会继续巡检。");
        displayPlants=AppTheme.picker(readings,Collections.singletonList("暂无植株"));displayPlants.setContentDescription("选择要显示读数的植株");
        for(int i=0;i<4;i++){metrics[i]=text(readings,"",15,AppTheme.INK,false);metrics[i].setPadding(dp(12),dp(12),dp(12),dp(12));metrics[i].setBackground(AppTheme.shape(this,AppTheme.BG,0,12));}
        displayPlants.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){if(!buildingSelectors&&n>=0&&n<profiles.size())displayId=profiles.get(n).id;updateMetrics();}});
        button(body,"管理植株与标定",false,()->showPage(1));updateSelectors();
    }
    private void buildPlantPage(){
        LinearLayout container=AppTheme.column(this);pages[1]=container;
        LinearLayout selector=AppTheme.card(container,"植株设置",null);selector.setPadding(dp(16),dp(12),dp(16),dp(12));LinearLayout.LayoutParams cp=(LinearLayout.LayoutParams)selector.getLayoutParams();cp.bottomMargin=dp(6);
        plants=AppTheme.picker(selector,Collections.singletonList("暂无植株"));plants.setContentDescription("选择要配置的植株");plantSummary=text(selector,"",12,AppTheme.MUTED,false);
        plants.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){if(buildingSelectors||!initialized||n<0||n>=profiles.size()||profiles.get(n).id.equals(store.plant.id))return;switchPlant(profiles.get(n));}});
        ScrollView s=new ScrollView(this);s.setFillViewport(false);s.setPadding(0,dp(4),0,dp(12));scrolls[1]=s;container.addView(s,new LinearLayout.LayoutParams(-1,0,1));
        buildPlantForm();updateSelectors();
    }
    private void updateSelectors(){
        buildingSelectors=true;List<CharSequence> names=new ArrayList<>();int edit=0,display=0;
        if(PlantCatalog.get(this).find(displayId)==null)displayId=PlantCatalog.get(this).defaultDisplay();
        for(int i=0;i<profiles.size();i++){PlantProfile p=profiles.get(i);names.add(LogText.format(p.name+"  ·  "+p.capacity+" 个果位"));if(p.id.equals(store.plant.id))edit=i;if(p.id.equals(displayId))display=i;}
        if(names.isEmpty())names.add("尚未添加植株");
        if(plants!=null){AppTheme.options(plants,names);plants.setSelection(edit);plants.setEnabled(!profiles.isEmpty());}
        if(displayPlants!=null){AppTheme.options(displayPlants,names);displayPlants.setSelection(display);displayPlants.setEnabled(!profiles.isEmpty());}
        buildingSelectors=false;
    }
    private void switchPlant(PlantProfile target){
        MonitorService svc=MonitorService.instance;
        if(svc!=null&&svc.calibrationBusy()){notice("请先完成或关闭标定页");updateSelectors();return;}
        if(!save(false)){updateSelectors();return;}
        scrollY[1]=scrolls[1].getScrollY();ui.edit().putString("editing_plant",target.id).apply();store=new SettingsStore(this,target);buildPlantForm();restoreScroll(1);
    }
    private void reloadCatalog(){
        scrollY[1]=scrolls[1].getScrollY();profiles=PlantCatalog.get(this).list();store=new SettingsStore(this);buildPlantForm();updateSelectors();restoreScroll(1);updateStatus();
    }
    private void buildPlantForm(){
        initialized=false;syncing=true;slots.clear();mode=null;plantEnabled=null;autoHarvest=null;continueCalibration=null;calibrationStatus=null;
        plantHost=AppTheme.column(this);scrolls[1].removeAllViews();scrolls[1].addView(plantHost);
        if(profiles.isEmpty()){
            LinearLayout empty=AppTheme.card(plantHost,"添加第一株植物","填写游戏中的名称和果位数量，随后回游戏标定位置。");button(empty,"＋ 新增植株",true,()->PlantUi.edit(this,null,this::reloadCatalog));plantSummary.setText("支持 1～4 个果位");syncing=false;initialized=true;return;
        }
        plantSummary.setText("独立保存 · 切换植株保留当前位置");
        LinearLayout monitor=AppTheme.card(plantHost,"巡检安排",null);
        plantEnabled=toggle(monitor,"启用这株植物",store.enabled());
        AppTheme.label(monitor,"检测方式");mode=AppTheme.picker(monitor,Arrays.asList("重量巡检 · 生长期间达标提醒","成熟节点 · 9%、19%…99%提醒"));mode.setSelection(store.nodes()?1:0);
        AppTheme.label(monitor,"监测果位  ·  从左到右");LinearLayout slotRow=row(monitor);
        for(String slot:store.plant.slots()){CheckBox box=new CheckBox(this);AppTheme.check(box);box.setText(slot);box.setContentDescription("监测果实 "+slot);box.setChecked(store.selected().contains(slot));slotRow.addView(box,new LinearLayout.LayoutParams(0,dp(44),1));slots.put(slot,box);box.setOnCheckedChangeListener((v,checked)->{if(initialized&&!syncing)save(false);});}
        text(monitor,"重量模式：未勾选果位不点击、不读属性。节点模式：整株读取重量用于换位比对，仅勾选目标提醒；确认换位后勾选随目标移动。",12,AppTheme.MUTED,false);
        weightFields=AppTheme.column(this);monitor.addView(weightFields);threshold=number(weightFields,"提醒阈值（kg）",store.p.getString("threshold","100"));
        weightInterval=AppTheme.column(this);monitor.addView(weightInterval);weightSeconds=number(weightInterval,"重量巡检间隔（秒）",String.valueOf(store.p.getInt("weight_seconds",60)));
        nodeFields=AppTheme.column(this);monitor.addView(nodeFields);nodeSeconds=number(nodeFields,"节点巡检间隔（秒）",String.valueOf(store.p.getInt("node_seconds",10)));text(nodeFields,"需标定属性重量数字区域。按估重误差区间比对换位，证据不足时保留原果位；节点模式不自动采摘。",12,AppTheme.MUTED,false);
        LinearLayout harvest=AppTheme.card(plantHost,"成熟后采摘","保留果实请在游戏内加强锁；节点模式只提醒。");autoHarvest=toggle(harvest,"自动摘取勾选的成熟果实",store.harvestEnabled());text(harvest,"达标果实成熟后也摘取；重量提醒在生长期间触发。",12,AppTheme.MUTED,false);
        LinearLayout calibration=AppTheme.card(plantHost,"位置标定","名称、果位和展开按钮按植株分别标定。可分几次截图补齐。");
        calibrationStatus=text(calibration,"",13,AppTheme.GREEN,true);
        button(calibration,"获取游戏截图 · 5 秒后",true,()->{if(!save(false))return;MonitorService service=MonitorService.instance;if(service==null){notice("请先到设置页连接检测服务");return;}service.requestCalibration(5000);notice("请在 5 秒内切回游戏，并展开当前植株");});
        continueCalibration=button(calibration,"继续标定",false,()->{if(!PendingCalibration.exists(this)){notice("先获取一次游戏截图");return;}MonitorService service=MonitorService.instance;if(service!=null&&service.calibrationCapturing()){notice("正在截图，请稍候");return;}startActivity(new Intent(this,CalibrationActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));});
        button(calibration,"重新标定…",false,()->{if(save(false))PlantUi.reset(this,store.plant,this::reloadCatalog);});
        LinearLayout management=AppTheme.card(plantHost,"管理植株",null);LinearLayout manage=row(management);rowButton(manage,"＋ 新增",false,()->{if(save(false))PlantUi.edit(this,null,this::reloadCatalog);});rowButton(manage,"编辑名称",false,()->{if(save(false))PlantUi.edit(this,store.plant,this::reloadCatalog);});Button delete=rowButton(manage,"删除",false,()->PlantUi.delete(this,store.plant,this::reloadCatalog));delete.setTextColor(AppTheme.RED);
        text(management,"修改名称或果位数量后，需要重新标定这株植物。",12,AppTheme.MUTED,false);
        button(plantHost,"保存设置",true,()->save(true));text(plantHost,"参数会自动保存；修改参数后，回游戏重新开始监测。",12,AppTheme.MUTED,false);
        plantEnabled.setOnCheckedChangeListener((v,checked)->{if(initialized&&!syncing)save(false);});autoHarvest.setOnCheckedChangeListener((v,checked)->{if(initialized&&!syncing)save(false);});
        final int initialMode=store.nodes()?1:0;final int[] previous={initialMode};mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){modeVisibility();if(initialized&&!syncing&&n!=previous[0]){previous[0]=n;save(false);}}});
        modeVisibility();syncing=false;plantHost.post(()->{initialized=true;updatePlantStatus();});
    }
    private Switch toggle(LinearLayout parent,String label,boolean checked){Switch s=new Switch(this);s.setText(label);s.setTextSize(14);s.setTextColor(AppTheme.INK);s.setChecked(checked);int[][] states={new int[]{android.R.attr.state_checked},new int[]{}};s.setThumbTintList(new android.content.res.ColorStateList(states,new int[]{AppTheme.GREEN,0xffa9bbb0}));s.setTrackTintList(new android.content.res.ColorStateList(states,new int[]{0xffa9cfb7,0xffdce5df}));s.setPadding(0,dp(12),0,dp(10));parent.addView(s,new LinearLayout.LayoutParams(-1,dp(52)));return s;}
    private EditText number(LinearLayout parent,String label,String value){AppTheme.label(parent,label);EditText e=new EditText(this);e.setSingleLine(true);e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);e.setText(value);AppTheme.editor(e);parent.addView(e,new LinearLayout.LayoutParams(-1,dp(48)));e.setOnFocusChangeListener((v,focus)->{if(!focus&&initialized&&!syncing)save(false);});return e;}
    private void modeVisibility(){if(mode==null)return;boolean nodes=mode.getSelectedItemPosition()==1;weightFields.setVisibility(nodes?View.GONE:View.VISIBLE);weightInterval.setVisibility(nodes?View.GONE:View.VISIBLE);nodeFields.setVisibility(nodes?View.VISIBLE:View.GONE);if(autoHarvest!=null){autoHarvest.setEnabled(!nodes);autoHarvest.setAlpha(nodes?.45f:1);}}
    private boolean save(boolean announce){
        if(mode==null)return true;
        try{
            if(!store.current())throw new IllegalArgumentException("植株设置已改变，请重新选择植株");
            double kg=Double.parseDouble(threshold.getText().toString());int w=Integer.parseInt(weightSeconds.getText().toString()),n=Integer.parseInt(nodeSeconds.getText().toString());
            if(!Double.isFinite(kg)||kg<=0||w<5||w>3600||n<2||n>60)throw new IllegalArgumentException("阈值须大于0；重量间隔5～3600秒，节点间隔2～60秒");
            Set<String> chosen=new HashSet<>();for(Map.Entry<String,CheckBox> e:slots.entrySet())if(e.getValue().isChecked())chosen.add(e.getKey());
            boolean nodes=mode.getSelectedItemPosition()==1,harvest=autoHarvest.isChecked()&&!nodes;syncing=true;if(nodes)autoHarvest.setChecked(false);syncing=false;modeVisibility();
            boolean changed=kg!=store.threshold()||w!=store.p.getInt("weight_seconds",60)||n!=store.p.getInt("node_seconds",10)||nodes!=store.nodes()||!chosen.equals(store.selected())||harvest!=store.p.getBoolean("auto_harvest",false)||plantEnabled.isChecked()!=store.enabled();
            if(changed){if(MonitorService.instance!=null)MonitorService.instance.stopMonitor("设置已更新，请回游戏点浮条开始");store.p.edit().putBoolean("enabled",plantEnabled.isChecked()).putBoolean("nodes",nodes).putBoolean("auto_harvest",harvest).putStringSet("slots",chosen).putString("threshold",threshold.getText().toString()).putInt("weight_seconds",w).putInt("node_seconds",n).apply();}
            if(announce)notice("设置已保存");updatePlantStatus();return true;
        }catch(Exception e){syncing=false;notice(e.getMessage()==null?"请填写有效数字":e.getMessage());return false;}
    }
    private void buildRecords(){
        LinearLayout body=scrollPage(2);LinearLayout card=AppTheme.card(body,"运行记录","日常只展示结果与提醒；需要排错时再查看诊断详情。");
        Spinner level=AppTheme.picker(card,Arrays.asList("日常记录 · INFO","诊断详情 · 完整日志"));level.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){details=n==1;lastRecords="";updateRecords();}});
        recordHeading=text(card,"最近动态",13,AppTheme.MUTED,true);records=text(card,"暂无记录",14,AppTheme.INK,false);records.setTextIsSelectable(true);records.setLineSpacing(dp(4),1);
        LinearLayout exports=row(body);rowButton(exports,"导出检测数据",false,()->export(22));rowButton(exports,"导出完整诊断",false,()->export(23));
    }
    private void buildSettings(){
        LinearLayout body=scrollPage(3);LinearLayout appearance=AppTheme.card(body,"界面外观","设置保存在本机，平板和手机可分别选择。\n当前："+ThemeSettings.label(this));button(appearance,"外观 · 夜间模式",false,()->{if(save(false))appearanceDialog=ThemeSettings.show(this);});LinearLayout connection=AppTheme.card(body,"连接与浮窗","监测需要游戏保持在前台、屏幕点亮。");
        overlayStatus=text(connection,"",13,AppTheme.MUTED,false);
        button(connection,"连接检测服务",true,()->startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        button(connection,"允许通知",false,()->{if(Build.VERSION.SDK_INT>=33)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},12);else notice("当前系统无需单独授予通知权限");});
        button(connection,"显示 / 重置浮窗位置",false,()->{MonitorService service=MonitorService.instance;if(service==null||!service.isConnected()){notice("先连接检测服务");return;}service.resetOverlayPositions();notice("已重置浮窗位置");});
        LinearLayout mail=AppTheme.card(body,"邮件提醒","生长期间发现达标果实，按配置发送提醒。");mailStatus=text(mail,"",13,AppTheme.MUTED,false);button(mail,"配置邮件",true,()->MailUi.show(this,this::updateStatus));
        LinearLayout tests=row(mail);rowButton(tests,"测试邮件",false,()->MailDispatcher.enqueue(this,"星球花邮件提醒测试","这是一封配置测试邮件，不代表游戏果实当前状态。",true));rowButton(tests,"测试本机提醒",false,()->{if(MonitorService.instance!=null)MonitorService.instance.testAlert();else notice("请先连接检测服务");});
        LinearLayout cloud=AppTheme.card(body,"远程查看","平板上传最新读数，手机 APP 或浏览器查看。");cloudStatus=text(cloud,CloudUi.summary(this),13,AppTheme.MUTED,false);button(cloud,"配置服务器同步",false,()->CloudUi.show(this,this::updateStatus));button(cloud,"切换到远程查看端",false,()->{if(save(false))CloudUi.viewer(this);});
        LinearLayout guide=AppTheme.card(body,"使用与帮助",null);button(guide,"查看使用指南",false,()->{if(guideDialog==null||!guideDialog.isShowing())guideDialog=UserGuide.show(this);});
        button(guide,"打开应用系统设置",false,()->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName()))));
        diagnostics=text(guide,"",12,AppTheme.MUTED,false);text(body,"奇迹农场工具箱 "+RuntimeDiagnostics.versionName(this)+"\n大果监测 · 自动化脚本 · 本机识别",12,AppTheme.MUTED,false);
    }
    private void showPage(int next){
        if(next==page)return;if(page==1&&!save(false))return;
        rememberScroll();root.clearFocus();page=next;for(int i=0;i<4;i++)pages[i].setVisibility(i==page?View.VISIBLE:View.GONE);applyTabStyles();restoreScroll(page);persistNavigation();updateStatus();
    }
    private void applyTabStyles(){for(int i=0;i<4;i++){tabs[i].setTextColor(i==page?AppTheme.ON_GREEN:AppTheme.MUTED);tabs[i].setBackground(AppTheme.shape(this,i==page?AppTheme.GREEN:AppTheme.WHITE,i==page?0:AppTheme.LINE,12));}}
    private void rememberScroll(){if(scrolls[page]!=null)scrollY[page]=scrolls[page].getScrollY();}
    private void restoreScroll(int target){
        ScrollView view=scrolls[target];if(view==null)return;final int wanted=scrollY[target];
        view.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener(){public void onGlobalLayout(){view.getViewTreeObserver().removeOnGlobalLayoutListener(this);view.scrollTo(0,wanted);}});view.requestLayout();
    }
    private void persistNavigation(){SharedPreferences.Editor edit=ui.edit().putInt("ui_page",page);for(int i=0;i<4;i++)edit.putInt("ui_scroll_"+i,scrollY[i]);edit.apply();}
    private void start(){CraftSettings craft=new CraftSettings(this);if(profiles.isEmpty()&&!craft.enabled()){notice("请先添加一株植物或开启自动加工");startActivity(new Intent(this,CraftActivity.class));return;}if(!save(false))return;MonitorService service=MonitorService.instance;if(service==null||!service.isConnected()){notice("请先连接检测服务");showPage(3);return;}service.requestDelayedStart(5000);notice("请在 5 秒内切回游戏");}
    private void updateMetrics(){if(displayPlants==null)return;PlantProfile p=PlantCatalog.get(this).find(displayId);if(p==null){for(int i=0;i<4;i++)metrics[i].setVisibility(i==0?View.VISIBLE:View.GONE);metrics[0].setText("添加植株后，果实读数会出现在这里。");return;}SettingsStore selected=new SettingsStore(this,p);for(int i=0;i<4;i++){metrics[i].setVisibility(i<p.capacity?View.VISIBLE:View.GONE);if(i>=p.capacity)continue;String slot=HarvestPolicy.slot(i);LogText.set(metrics[i],"果实 "+slot+"    "+UiLog.metric(selected.p.getString("live_"+slot,""),selected.enabled(),selected.selected().contains(slot)||selected.nodes()));}}
    private void updatePlantStatus(){if(calibrationStatus==null)return;MonitorService svc=MonitorService.instance;continueCalibration.setEnabled(PendingCalibration.exists(this)&&(svc==null||!svc.calibrationCapturing()));calibrationStatus.setText(store.ready()?"位置已就绪":store.nodes()&&!store.regions().containsKey("weight_values")?"节点追踪需补标属性重量数字区域":"标定待补齐");String hint=store.p.getString("calibration_hint","");if(hint.contains("失败")||hint.contains("未完成"))calibrationStatus.setText(UiLog.state(hint));}
    private void updateRecords(){if(records==null)return;if(!lastRecords.isEmpty()&&scrolls[2].getScrollY()>dp(48))return;String source=details?RuntimeDiagnostics.summary(this)+"\n\n"+LogTime.readable(ui.getString("status_history","")):LogTime.readable(ui.getString("info_history",ui.getString("status_history","")));if(source.equals(lastRecords))return;lastRecords=source;recordHeading.setText(details?"完整诊断 · 可长按复制":"最近动态");LogText.set(records,details?source:UiLog.history(source,false,100));if(records.getText().length()==0)records.setText("运行开始后，这里会显示采摘、制作、提醒与异常。");}
    private void updateStatus(){
        if(permissions==null)return;MonitorService service=MonitorService.instance;boolean connected=service!=null&&service.isConnected(),running=connected&&service.isMonitoring();permissions.setText(connected?(running?"运行中":"已连接"):"未连接");
        if(page==3&&cloudStatus!=null)cloudStatus.setText(CloudUi.summary(this));
        String raw=ui.getString("status","准备就绪");String current=service==null?raw:service.displayStatus(raw);String stateText=UiLog.state(current);status.setTextSize(stateText.length()>22?16:22);status.setText(stateText);int active=0;for(PlantProfile p:profiles)if(new SettingsStore(this,p).enabled())active++;
        CraftSettings craft=new CraftSettings(this);
        String moduleLine="大果 "+active+" 株 · 加工 "+(craft.enabled()?craft.activePreset().displayName():"关闭");
        summary.setText(moduleLine+"   ·   "+(running?"模块运行中":connected?"回游戏即可开始":"先到设置连接服务"));
        if(page==0){
            updateMetrics();
            if(overviewCraftToggle!=null){syncing=true;overviewCraftToggle.setChecked(craft.enabled());syncing=false;}
            if(overviewCraftInfo!=null)overviewCraftInfo.setText(craft.countdownText(System.currentTimeMillis())+"\n标定："+craft.calibrationSummary());
        }
        if(page==1){syncing=true;for(String slot:slots.keySet())slots.get(slot).setChecked(store.selected().contains(slot));syncing=false;updatePlantStatus();}
        if(page==2)updateRecords();
        if(page==3){overlayStatus.setText(connected?"服务已连接 · 浮条与日志切回游戏后显示":"服务未连接 · 点击下方按钮开启检测服务");mailStatus.setText(MailUi.summary(this));diagnostics.setText("完整运行诊断可在“记录 → 诊断详情”查看。");}
    }
    private void export(int request){Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(request==22?"application/json":"text/plain").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,request==22?"星球花检测记录.jsonl":"星球花运行诊断.txt");startActivityForResult(intent,request);}
    @Override protected void onSaveInstanceState(Bundle saved){if(root==null){super.onSaveInstanceState(saved);return;}rememberScroll();saved.putInt("ui_page",page);for(int i=0;i<4;i++)saved.putInt("ui_scroll_"+i,scrollY[i]);saved.putString("ui_display_plant",displayId);if(mode!=null){saved.putString("ui_form_plant",store.plant.id);saved.putString("ui_threshold",threshold.getText().toString());saved.putString("ui_weight_interval",weightSeconds.getText().toString());saved.putString("ui_node_interval",nodeSeconds.getText().toString());}super.onSaveInstanceState(saved);}
    @Override protected void onResume(){super.onResume();if(redirecting)return;foreground=true;if(MonitorService.instance!=null)MonitorService.instance.settingsPageChanged(true);handler.removeCallbacks(refresh);handler.post(refresh);}
    @Override protected void onPause(){if(root!=null){rememberScroll();persistNavigation();foreground=false;if(MonitorService.instance!=null)MonitorService.instance.settingsPageChanged(false);}handler.removeCallbacks(refresh);super.onPause();}
    @Override protected void onDestroy(){if(appearanceDialog!=null)appearanceDialog.dismiss();if(guideDialog!=null)guideDialog.dismiss();if(roleDialog!=null)roleDialog.dismiss();handler.removeCallbacksAndMessages(null);super.onDestroy();}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if((request==22||request==23)&&result==RESULT_OK&&data!=null)new Thread(()->{try(OutputStream out=getContentResolver().openOutputStream(data.getData())){if(out==null)throw new IOException("无法打开导出目标");if(request==23)RuntimeDiagnostics.export(this,out);else try(InputStream in=openFileInput("observations.jsonl")){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);}handler.post(()->notice("记录已导出"));}catch(Exception e){handler.post(()->notice("暂无记录或导出未完成"));}},"export-records").start();}
}

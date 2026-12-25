package com.starflower.monitor;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

/**
 * Streamlined 4-tab console:
 *  0 总控 (One-screen cockpit: Start/Stop + Ordered Task Queue + Module toggles + Simple Sync pairing + Live Fruit summary)
 *  1 大果 (Watchlist with multi/variable & fixed single-fruit rules + auto-collapsed panel calibration)
 *  2 记录 (Activity logs & export)
 *  3 设置 (Accessibility, Simple Sync, Theme, Role switch, collapsible Mail)
 */
public final class MainActivity extends ThemeActivity {
    public static volatile boolean foreground=false;
    private static final String[] TABS={"总控","大果","记录","设置"};
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ScrollView[] scrolls=new ScrollView[4];
    private final View[] pages=new View[4];
    private final Button[] tabs=new Button[4];
    private final int[] scrollY=new int[4];
    private final Map<String,CheckBox> slots=new LinkedHashMap<>();

    private SharedPreferences ui;
    private SettingsStore store;
    private FruitMonitorSettings fruitSettings;
    private List<PlantProfile> profiles=Collections.emptyList();
    private List<FruitWatchRule> watchRules=Collections.emptyList();

    // Tab 0 (总控) views
    private Switch overviewFruitToggle,overviewCraftToggle;
    private TextView status,summary,permissions,overviewFruitSub,overviewCraftSub,overviewSyncInfo,queueCurrentText,queueBodyText;
    private LinearLayout queuePolicyRow,queueUrgentRow,overviewReadingsHost;
    private Button[] policyChips=new Button[3];
    private Spinner displayPlants;
    private String lastOverviewRuleSig="",lastOverviewReadingSig="",lastQueueSig="";

    // Tab 1 (大果) views
    private Switch v2EnabledSwitch,v2AlertMatureSwitch,v2EcoSwitch,v2DimSwitch;
    private EditText v2IntervalEdit;
    private TextView v2LastSummary,v2CalHeader,v2CalStatus,legacyToggleHeader;
    private LinearLayout v2RuleList,v2CalBody,v2StepList,legacyBody;
    private String lastRuleListSig="",lastStepListSig="";
    private boolean calExpanded=false,legacyExpanded=false,mailExpanded=false;

    // Legacy fixed-box views (collapsed inside Tab 1)
    private EditText threshold,weightSeconds,nodeSeconds;
    private Spinner mode,plants;
    private Switch autoHarvest,plantEnabled;
    private TextView calibrationStatus,plantSummary;
    private Button continueCalibration;
    private LinearLayout plantHost,weightFields,nodeFields,weightInterval;

    // Tab 2 & 3 views
    private TextView overlayStatus,diagnostics,mailStatus,cloudStatus,records,recordHeading,feedback,mailToggleHeader;
    private LinearLayout mailBody;
    private AlertDialog roleDialog,guideDialog,appearanceDialog;
    private LinearLayout root;

    private String displayId="",lastRecords="";
    private int page=0;
    private boolean initialized=false,syncing=false,buildingSelectors=false,details=false,redirecting=false;
    private final Runnable refresh=new Runnable(){public void run(){updateStatus();handler.postDelayed(this,1000);}};

    private int dp(float n){return AppTheme.dp(this,n);}
    private TextView text(LinearLayout p,String value,int size,int color,boolean bold){TextView t=AppTheme.text(this,value,size,color,bold);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(5);lp.bottomMargin=dp(3);p.addView(t,lp);return t;}
    private Button button(LinearLayout p,String label,boolean primary,Runnable action){Button b=AppTheme.button(this,label,primary);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(42));lp.topMargin=dp(8);p.addView(b,lp);b.setOnClickListener(v->action.run());return b;}
    private LinearLayout row(LinearLayout p){LinearLayout r=new LinearLayout(this);r.setGravity(Gravity.CENTER_VERTICAL);p.addView(r,new LinearLayout.LayoutParams(-1,-2));return r;}
    private Button rowButton(LinearLayout p,String label,boolean primary,Runnable action){Button b=AppTheme.button(this,label,primary);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(40),1);lp.setMargins(dp(3),dp(6),dp(3),dp(2));p.addView(b,lp);b.setOnClickListener(v->action.run());return b;}
    private LinearLayout scrollPage(int index){ScrollView s=new ScrollView(this);s.setFillViewport(false);s.setClipToPadding(false);s.setPadding(0,dp(4),0,dp(12));scrolls[index]=s;LinearLayout body=AppTheme.column(this);s.addView(body);pages[index]=s;return body;}
    private void notice(String message){if(message==null||message.isEmpty())return;if(feedback!=null)feedback.setText(message);Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);ui=getSharedPreferences("monitor",MODE_PRIVATE);DeviceRole.migrate(this);
        if(DeviceRole.viewer(this)){redirecting=true;startActivity(new Intent(this,ViewerActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));finish();return;}
        profiles=PlantCatalog.get(this).list();store=new SettingsStore(this);
        fruitSettings=new FruitMonitorSettings(this);
        watchRules=fruitSettings.rules();
        calExpanded=!fruitSettings.ready();
        page=saved==null?ui.getInt("ui_page",0):saved.getInt("ui_page",0);page=Math.max(0,Math.min(3,page));
        for(int i=0;i<4;i++)scrollY[i]=Math.max(0,saved==null?ui.getInt("ui_scroll_"+i,0):saved.getInt("ui_scroll_"+i,0));
        displayId=saved==null?(watchRules.isEmpty()?"":watchRules.get(0).id):saved.getString("ui_display_plant","");
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        root=AppTheme.column(this);root.setBackgroundColor(AppTheme.BG);root.setPadding(dp(16),0,dp(16),0);root.setFocusableInTouchMode(true);setContentView(root);
        root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());root.setPadding(dp(16)+safe.left,safe.top,dp(16)+safe.right,safe.bottom);return insets;});

        // Clean compact header
        LinearLayout header=row(root);header.setPadding(dp(2),dp(12),dp(2),dp(8));
        TextView mark=AppTheme.text(this,"✦",24,AppTheme.ON_GREEN,true);mark.setGravity(Gravity.CENTER);mark.setBackground(AppTheme.shape(this,AppTheme.GREEN,0,12));header.addView(mark,new LinearLayout.LayoutParams(dp(40),dp(40)));
        LinearLayout brand=AppTheme.column(this);LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(0,-2,1);bp.leftMargin=dp(10);header.addView(brand,bp);
        brand.addView(AppTheme.text(this,"奇迹农场工具箱",20,AppTheme.INK,true));
        brand.addView(AppTheme.text(this,"平板挂机端 · 大果监测 · 自动加工 · 云端同步",11,AppTheme.MUTED,false));
        permissions=AppTheme.text(this,"待连接",11,AppTheme.GREEN,true);permissions.setPadding(dp(10),dp(6),dp(10),dp(6));permissions.setBackground(AppTheme.shape(this,AppTheme.SOFT,0,12));header.addView(permissions);

        LinearLayout nav=row(root);for(int i=0;i<4;i++){final int target=i;tabs[i]=rowButton(nav,TABS[i],i==page,()->showPage(target));}
        FrameLayout frame=new FrameLayout(this);LinearLayout.LayoutParams fp=new LinearLayout.LayoutParams(-1,0,1);fp.topMargin=dp(6);root.addView(frame,fp);
        buildOverview();buildPlantPage();buildRecords();buildSettings();
        int maxWidth=Math.min(dp(900),getResources().getDisplayMetrics().widthPixels-dp(32));
        for(int i=0;i<4;i++){FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(maxWidth,-1,Gravity.CENTER_HORIZONTAL);frame.addView(pages[i],lp);pages[i].setVisibility(i==page?View.VISIBLE:View.GONE);}
        frame.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int width=Math.min(dp(900),r-l);if(width<=0)return;
            for(View child:pages){FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)child.getLayoutParams();if(lp.width!=width){lp.width=width;child.setLayoutParams(lp);}}
        });
        DeviceProfile devProf=DeviceProfile.current();
        feedback=AppTheme.text(this,RuntimeDiagnostics.versionName(this)+(devProf!=null?" · "+devProf.label+" 专版":" · 通用版"),11,AppTheme.MUTED,false);feedback.setSingleLine(true);feedback.setEllipsize(android.text.TextUtils.TruncateAt.END);feedback.setPadding(dp(4),dp(4),dp(4),dp(6));root.addView(feedback,new LinearLayout.LayoutParams(-1,dp(24)));
        applyTabStyles();restoreScroll(page);updateStatus();
        if(!DeviceRole.chosen(this))root.post(()->roleDialog=DeviceRoleUi.choose(this));
    }

    private void buildOverview(){
        LinearLayout body=scrollPage(0);

        // 1. Compact Hero Console
        LinearLayout hero=AppTheme.card(body,null,null);
        GradientDrawable gradient=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff205f49,0xff34795c});gradient.setCornerRadius(dp(20));hero.setBackground(gradient);
        status=text(hero,"准备就绪",20,0xffffffff,true);status.setMinLines(1);status.setMaxLines(3);
        summary=text(hero,"",12,0xffd9eddf,false);
        LinearLayout actions=row(hero);
        rowButton(actions,"开始挂机",false,this::start);
        Button stop=rowButton(actions,"停止",false,()->{if(MonitorService.instance!=null)MonitorService.instance.stopMonitor("已停止");});
        stop.setTextColor(AppTheme.RED);

        // 2. Unified Task Queue & Module Switches Card
        LinearLayout queueCard=AppTheme.card(body,"任务队列与挂机模块","同时开启两个模块时，按下方队列顺序自动切换页面并执行，完成后立即同步到手机。");

        // Module row 1: 大果监测
        LinearLayout fruitRow=row(queueCard);
        LinearLayout fruitCol=AppTheme.column(this);
        fruitRow.addView(fruitCol,new LinearLayout.LayoutParams(0,-2,1));
        fruitCol.addView(AppTheme.text(this,"大果监测（植株管理）",14,AppTheme.INK,true));
        overviewFruitSub=AppTheme.text(this,"",11,AppTheme.MUTED,false);
        fruitCol.addView(overviewFruitSub);
        Button fruitGo=AppTheme.button(this,"配置",false);fruitGo.setTextSize(11);fruitGo.setMinimumHeight(dp(34));fruitGo.setPadding(dp(10),0,dp(10),0);
        fruitGo.setOnClickListener(v->showPage(1));
        LinearLayout.LayoutParams goLp=new LinearLayout.LayoutParams(-2,dp(34));goLp.rightMargin=dp(6);
        fruitRow.addView(fruitGo,goLp);
        overviewFruitToggle=miniSwitch(fruitSettings.enabled());
        overviewFruitToggle.setOnCheckedChangeListener((v,on)->{
            if(syncing)return;
            fruitSettings.setEnabled(on);
            if(MonitorService.instance!=null&&MonitorService.instance.isMonitoring())MonitorService.instance.stopMonitor("模块开关已更改，请重新开始");
            lastQueueSig="";updateStatus();
        });
        fruitRow.addView(overviewFruitToggle);

        View div=new View(this);div.setBackgroundColor(AppTheme.LINE);
        LinearLayout.LayoutParams divLp=new LinearLayout.LayoutParams(-1,dp(1));divLp.topMargin=dp(8);divLp.bottomMargin=dp(8);
        queueCard.addView(div,divLp);

        // Module row 2: 自动加工
        LinearLayout craftRow=row(queueCard);
        LinearLayout craftCol=AppTheme.column(this);
        craftRow.addView(craftCol,new LinearLayout.LayoutParams(0,-2,1));
        craftCol.addView(AppTheme.text(this,"自动加工工坊",14,AppTheme.INK,true));
        overviewCraftSub=AppTheme.text(this,"",11,AppTheme.MUTED,false);
        craftCol.addView(overviewCraftSub);
        Button craftGo=AppTheme.button(this,"工坊",false);craftGo.setTextSize(11);craftGo.setMinimumHeight(dp(34));craftGo.setPadding(dp(10),0,dp(10),0);
        craftGo.setOnClickListener(v->{if(save(false))startActivity(new Intent(this,CraftActivity.class));});
        LinearLayout.LayoutParams goLp2=new LinearLayout.LayoutParams(-2,dp(34));goLp2.rightMargin=dp(6);
        craftRow.addView(craftGo,goLp2);
        overviewCraftToggle=miniSwitch(new CraftSettings(this).enabled());
        overviewCraftToggle.setOnCheckedChangeListener((v,on)->{
            if(syncing)return;
            new CraftSettings(this).setEnabled(on);
            if(MonitorService.instance!=null&&MonitorService.instance.isMonitoring())MonitorService.instance.stopMonitor("模块开关已更改，请重新开始");
            lastQueueSig="";updateStatus();
        });
        craftRow.addView(overviewCraftToggle);

        // Queue priority policy chips (3 clean options)
        AppTheme.label(queueCard,"双模块执行顺序");
        queuePolicyRow=row(queueCard);
        TaskQueue.Policy[] allPol={TaskQueue.Policy.CRAFT_FIRST,TaskQueue.Policy.FRUIT_FIRST,TaskQueue.Policy.ALTERNATE};
        for(int i=0;i<3;i++){
            final TaskQueue.Policy p=allPol[i];
            Button chip=AppTheme.button(this,p.label,false);
            chip.setTextSize(11);chip.setMinimumHeight(dp(34));chip.setPadding(dp(4),0,dp(4),0);
            LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(0,dp(34),1);
            clp.setMargins(dp(2),dp(2),dp(2),dp(6));
            queuePolicyRow.addView(chip,clp);
            policyChips[i]=chip;
            chip.setOnClickListener(v->{
                TaskQueue.setPolicy(this,p);
                lastQueueSig="";updateQueueCard();
                notice("队列策略已切换为："+p.label);
            });
        }

        // Live queue preview box
        LinearLayout queueBox=AppTheme.column(this);
        queueBox.setPadding(dp(11),dp(9),dp(11),dp(9));
        queueBox.setBackground(AppTheme.shape(this,AppTheme.BG,AppTheme.LINE,12));
        queueCard.addView(queueBox,new LinearLayout.LayoutParams(-1,-2));
        queueCurrentText=AppTheme.text(this,"",13,AppTheme.GREEN,true);
        queueBox.addView(queueCurrentText);
        queueBodyText=AppTheme.text(this,"",12,AppTheme.INK,false);
        queueBodyText.setLineSpacing(dp(3),1);
        queueBodyText.setPadding(0,dp(4),0,0);
        queueBox.addView(queueBodyText);

        // Urgent manual queue insertion buttons (visible when running)
        queueUrgentRow=row(queueCard);
        rowButton(queueUrgentRow,"立即插队扫大果",false,()->{
            MonitorService svc=MonitorService.instance;
            if(svc!=null&&svc.isMonitoring())svc.enqueueUrgent(TaskQueue.TaskType.FRUIT);
            else launchFruitTestScan();
        });
        rowButton(queueUrgentRow,"立即插队去加工",false,()->{
            MonitorService svc=MonitorService.instance;
            if(svc!=null&&svc.isMonitoring())svc.enqueueUrgent(TaskQueue.TaskType.CRAFT);
            else startActivity(new Intent(this,CraftActivity.class));
        });

        // 3. Simple Sync Card (Tablet -> Server -> Phone)
        LinearLayout syncCard=AppTheme.card(body,"手机远程查看 · 极简同步","一个易记同步口令连接平板与手机，支持 http:// 局域网与 https:// 服务器。");
        overviewSyncInfo=text(syncCard,"",12,AppTheme.MUTED,false);
        LinearLayout syncBtns=row(syncCard);
        rowButton(syncBtns,"配置同步",true,()->CloudUi.show(this,this::updateStatus));
        rowButton(syncBtns,"复制配对口令",false,()->{
            if(CloudUi.copyPairLink(this))notice("✓ 已复制配对口令，去手机端粘贴即可连接！");
            else{notice("请先配置服务器地址和同步口令");CloudUi.show(this,this::updateStatus);}
        });

        // 4. Compact Large Fruit Dashboard
        LinearLayout readings=AppTheme.card(body,"大果监测读数一览","线性估重 = 重量 ÷ 成熟度% · 切换查看不影响后台巡检。");
        displayPlants=AppTheme.picker(readings,Collections.singletonList("暂无监测植株"));
        displayPlants.setContentDescription("选择要查看监测读数的植株");
        displayPlants.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> p){}
            public void onItemSelected(AdapterView<?> p,View v,int n,long id){
                if(buildingSelectors||n<0||n>=watchRules.size())return;
                displayId=watchRules.get(n).id;
                lastOverviewReadingSig="";
                updateOverviewReadings();
            }
        });
        overviewReadingsHost=AppTheme.column(this);
        LinearLayout.LayoutParams hostLp=new LinearLayout.LayoutParams(-1,-2);hostLp.topMargin=dp(6);
        readings.addView(overviewReadingsHost,hostLp);
        LinearLayout fruitBtns=row(readings);
        rowButton(fruitBtns,"试扫一次农场（3秒）",true,this::launchFruitTestScan);
        rowButton(fruitBtns,"管理监测植株 →",false,()->showPage(1));
    }

    private void buildPlantPage(){
        LinearLayout body=scrollPage(1);

        // Card 1: Clean Fruit Monitor Controls
        LinearLayout ctrl=AppTheme.card(body,"大果监测设置","线性成长估重 = 当前重量 ÷ 成熟度%。纯只读巡检，绝不触碰菜篮或解锁按钮。");
        v2EnabledSwitch=toggle(ctrl,"启用大果监测模块",fruitSettings.enabled());
        v2EnabledSwitch.setOnCheckedChangeListener((v,on)->{
            if(syncing)return;
            fruitSettings.setEnabled(on);
            if(MonitorService.instance!=null&&MonitorService.instance.isMonitoring())MonitorService.instance.stopMonitor("大果监测开关已更改，请重新开始");
            lastQueueSig="";updateStatus();
        });
        v2AlertMatureSwitch=toggle(ctrl,"成熟大果也弹窗提醒（默认仅提醒生长中）",fruitSettings.alertMatureToo());
        v2AlertMatureSwitch.setOnCheckedChangeListener((v,on)->{if(!syncing)fruitSettings.setAlertMatureToo(on);});

        AppTheme.label(ctrl,"巡检间隔（秒 · 推荐 2~5 分钟更省电）");
        LinearLayout intervalRow=row(ctrl);
        v2IntervalEdit=new EditText(this);v2IntervalEdit.setSingleLine(true);v2IntervalEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        v2IntervalEdit.setText(String.valueOf(fruitSettings.scanIntervalSec()));AppTheme.editor(v2IntervalEdit);
        LinearLayout.LayoutParams intLp=new LinearLayout.LayoutParams(0,dp(42),1);intLp.rightMargin=dp(8);
        intervalRow.addView(v2IntervalEdit,intLp);
        Button saveInt=AppTheme.button(this,"保存",false);saveInt.setOnClickListener(v->saveV2Interval(true));
        intervalRow.addView(saveInt,new LinearLayout.LayoutParams(dp(78),dp(42)));

        // Quick battery-friendly scan interval presets
        LinearLayout presetRow=row(ctrl);
        int[] presetSecs={60,120,300,600};
        String[] presetLabels={"60秒","2分钟","5分省电","10分钟"};
        for(int i=0;i<presetSecs.length;i++){
            final int sec=presetSecs[i];
            Button pb=AppTheme.button(this,presetLabels[i],false);
            pb.setTextSize(11);pb.setMinimumHeight(dp(32));pb.setPadding(dp(4),0,dp(4),0);
            LinearLayout.LayoutParams plp=new LinearLayout.LayoutParams(0,dp(32),1);
            plp.setMargins(dp(2),dp(6),dp(2),dp(2));
            presetRow.addView(pb,plp);
            pb.setOnClickListener(v->{
                v2IntervalEdit.setText(String.valueOf(sec));
                fruitSettings.setScanIntervalSec(sec);
                notice("巡检间隔已设为 "+sec+" 秒");
            });
        }

        v2EcoSwitch=toggle(ctrl,"挂机省电模式（低线程 + 间隙释模 + 全熟降频）",PowerPolicy.ecoMode(this));
        v2EcoSwitch.setOnCheckedChangeListener((v,on)->{if(!syncing){PowerPolicy.setEcoMode(this,on);notice(on?"已开启省电模式（推荐挂机开启）":"已关闭省电模式");}});
        v2DimSwitch=toggle(ctrl,"挂机自动最低亮度省电（停止即恢复原亮度）",PowerPolicy.dimScreen(this));
        v2DimSwitch.setOnCheckedChangeListener((v,on)->{if(!syncing){PowerPolicy.setDimScreen(this,on);notice(on?"挂机切回游戏时将自动调至最低亮度":"已关闭挂机自动暗屏");}});

        v2LastSummary=text(ctrl,"",12,AppTheme.MUTED,false);
        LinearLayout v2Actions=row(ctrl);
        rowButton(v2Actions,"试扫一次农场（3秒）",true,this::launchFruitTestScan);
        rowButton(v2Actions,"悬浮标定界面（3秒）",false,()->launchFruitCalibration(null));

        // Card 2: Watchlist (Multi/Variable per-plant card vs Fixed single-fruit shared card)
        LinearLayout rulesCard=AppTheme.card(body,"监测植株列表（每株一卡 / 固定单果）","• 多果/可变果数（星球花、珍宝糖、西瓜等）：即便单株只有1果仍占独立卡片。\n• 固定单果（蜜露甜瓜、星梦伞、皇后菠萝、向日葵等）：同类全部共用一张卡片折叠。");
        v2RuleList=AppTheme.column(this);
        rulesCard.addView(v2RuleList,new LinearLayout.LayoutParams(-1,-2));
        button(rulesCard,"＋ 添加监测植株",true,()->openRuleDialog(null));

        // Card 3: Collapsible Global Panel Calibration (auto-collapsed when ready!)
        LinearLayout calCard=AppTheme.card(body,null,null);
        v2CalHeader=AppTheme.text(this,"",14,AppTheme.GREEN,true);
        v2CalHeader.setPadding(0,dp(4),0,dp(4));
        calCard.addView(v2CalHeader,new LinearLayout.LayoutParams(-1,-2));
        v2CalBody=AppTheme.column(this);
        v2CalBody.setVisibility(calExpanded?View.VISIBLE:View.GONE);
        calCard.addView(v2CalBody,new LinearLayout.LayoutParams(-1,-2));
        v2CalHeader.setOnClickListener(v->{
            calExpanded=!calExpanded;
            v2CalBody.setVisibility(calExpanded?View.VISIBLE:View.GONE);
            updateCalHeader();
        });

        v2CalStatus=text(v2CalBody,"",12,AppTheme.MUTED,false);
        DeviceProfile dpProf=DeviceProfile.current();
        if(dpProf!=null&&!dpProf.defaultFruitRegions().isEmpty()){
            Button loadDef=AppTheme.button(this,"一键恢复 "+dpProf.label+" 默认标定（"+dpProf.width+"×"+dpProf.height+"）",false);
            loadDef.setTextColor(AppTheme.GREEN);
            LinearLayout.LayoutParams lpDef=new LinearLayout.LayoutParams(-1,dp(40));lpDef.topMargin=dp(6);lpDef.bottomMargin=dp(4);
            v2CalBody.addView(loadDef,lpDef);
            loadDef.setOnClickListener(v->{
                try{fruitSettings.applyDeviceProfile(dpProf);lastStepListSig="";renderV2Steps();updateStatus();notice("已恢复 "+dpProf.label+" 默认标定");}
                catch(Exception e){notice("载入失败："+e.getMessage());}
            });
        }
        v2StepList=AppTheme.column(this);v2CalBody.addView(v2StepList,new LinearLayout.LayoutParams(-1,-2));
        Button clearCal=AppTheme.button(this,"清空界面标定",false);clearCal.setTextColor(AppTheme.RED);
        LinearLayout.LayoutParams clrLp=new LinearLayout.LayoutParams(-1,dp(38));clrLp.topMargin=dp(8);v2CalBody.addView(clearCal,clrLp);
        clearCal.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("清空大果界面标定？").setMessage("仅清空界面方框位置，监测植株列表保留。").setNegativeButton("取消",null).setPositiveButton("清空",(d,w)->{fruitSettings.clearRegions();lastStepListSig="";calExpanded=true;v2CalBody.setVisibility(View.VISIBLE);renderV2Steps();updateStatus();}).show());

        // Card 4: Collapsible legacy fixed-box mode
        LinearLayout legacyCard=AppTheme.card(body,null,null);
        legacyToggleHeader=AppTheme.text(this,"▸ 高级兼容：旧版单株固定框位模式",13,AppTheme.MUTED,true);
        legacyToggleHeader.setPadding(0,dp(3),0,dp(3));
        legacyCard.addView(legacyToggleHeader,new LinearLayout.LayoutParams(-1,-2));
        legacyBody=AppTheme.column(this);legacyBody.setVisibility(View.GONE);legacyCard.addView(legacyBody,new LinearLayout.LayoutParams(-1,-2));
        legacyToggleHeader.setOnClickListener(v->{legacyExpanded=!legacyExpanded;legacyBody.setVisibility(legacyExpanded?View.VISIBLE:View.GONE);legacyToggleHeader.setText((legacyExpanded?"▾ ":"▸ ")+"高级兼容：旧版单株固定框位模式");});

        plants=AppTheme.picker(legacyBody,Collections.singletonList("暂无植株"));
        plantSummary=text(legacyBody,"",12,AppTheme.MUTED,false);
        plants.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){if(buildingSelectors||!initialized||n<0||n>=profiles.size()||profiles.get(n).id.equals(store.plant.id))return;switchPlant(profiles.get(n));}});
        plantHost=AppTheme.column(this);legacyBody.addView(plantHost,new LinearLayout.LayoutParams(-1,-2));
        buildLegacyPlantForm();updateLegacySelectors();renderV2RuleList();renderV2Steps();updateCalHeader();
    }

    private void updateCalHeader(){
        if(v2CalHeader==null)return;
        String arrow=calExpanded?"▾ ":"▸ ";
        boolean ready=fruitSettings.ready();
        v2CalHeader.setText(arrow+"全局界面标定："+(ready?"已就绪（点击展开）":"待标定（需框 2 个区域）"));
        v2CalHeader.setTextColor(ready?AppTheme.GREEN:AppTheme.RED);
    }

    private Switch miniSwitch(boolean checked){
        Switch s=new Switch(this);s.setChecked(checked);
        int[][] states={new int[]{android.R.attr.state_checked},new int[]{}};
        s.setThumbTintList(new android.content.res.ColorStateList(states,new int[]{AppTheme.GREEN,0xffa9bbb0}));
        s.setTrackTintList(new android.content.res.ColorStateList(states,new int[]{0xffa9cfb7,0xffdce5df}));
        return s;
    }

    private void updateQueueCard(){
        if(queueCurrentText==null)return;
        TaskQueue.Policy pol=TaskQueue.getPolicy(this);
        TaskQueue.Policy[] allPol={TaskQueue.Policy.CRAFT_FIRST,TaskQueue.Policy.FRUIT_FIRST,TaskQueue.Policy.ALTERNATE};
        for(int i=0;i<3;i++){
            boolean active=allPol[i]==pol;
            policyChips[i].setTextColor(active?AppTheme.ON_GREEN:AppTheme.INK);
            policyChips[i].setBackground(AppTheme.shape(this,active?AppTheme.GREEN:AppTheme.WHITE,active?0:AppTheme.LINE,10));
        }

        MonitorService svc=MonitorService.instance;
        boolean running=svc!=null&&svc.isMonitoring();
        long fruitRem=svc!=null?svc.fruitRemainingMs():0;
        long craftRem=svc!=null?svc.craftRemainingMs():Math.max(0,new CraftSettings(this).nextDueAt()-System.currentTimeMillis());
        TaskQueue.QueueSnapshot snap=TaskQueue.snapshot(this,running,fruitRem,craftRem);

        String sig=snap.policy+"|"+snap.currentTask+"|"+snap.items.toString()+"|"+snap.recent.size()+"|"+running;
        if(sig.equals(lastQueueSig))return;
        lastQueueSig=sig;

        queueCurrentText.setText("▶ "+snap.currentTask);
        StringBuilder sb=new StringBuilder();
        if(snap.items.isEmpty()){
            sb.append("请打开上方「大果监测」或「自动加工」开关，任务会自动排入队列。");
        }else{
            for(int i=0;i<snap.items.size();i++){
                if(i>0)sb.append('\n');
                sb.append(snap.items.get(i));
            }
        }
        if(!snap.recent.isEmpty()){
            sb.append("\n\n最近完成：");
            int lim=Math.min(3,snap.recent.size());
            for(int i=0;i<lim;i++)sb.append("\n· ").append(snap.recent.get(i));
        }
        queueBodyText.setText(sb.toString());
    }

    private void saveV2Interval(boolean announce){
        if(v2IntervalEdit==null)return;
        try{
            int sec=Integer.parseInt(v2IntervalEdit.getText().toString().trim());
            if(sec<10||sec>3600)throw new IllegalArgumentException("巡检间隔需在 10～3600 秒之间");
            fruitSettings.setScanIntervalSec(sec);
            if(announce)notice("已保存巡检间隔："+sec+" 秒");
        }catch(Exception e){if(announce)notice(e.getMessage()==null?"请输入 10～3600 的整数秒":e.getMessage());}
    }

    private void launchFruitTestScan(){
        saveV2Interval(false);
        MonitorService svc=MonitorService.instance;
        if(svc==null||!svc.isConnected()){notice("请先到「设置」开启无障碍服务");showPage(3);return;}
        if(!fruitSettings.ready()){notice("请先完成「植株管理」界面标定");showPage(1);return;}
        if(fruitSettings.enabledRules().isEmpty()){notice("请至少启用一种要监测的植株");showPage(1);return;}
        svc.runFruitTestScan(3000);
        notice("请在 3 秒内切回游戏「植株管理」页面，即将只读试扫一次");
    }

    private void launchFruitCalibration(String stepKey){
        MonitorService svc=MonitorService.instance;
        if(svc==null||!svc.isConnected()){notice("请先到「设置」开启无障碍服务");showPage(3);return;}
        svc.requestFruitCalibration(3000,stepKey);
        notice("请在 3 秒内切回游戏「植株管理」页面，悬浮标定条将自动出现");
    }

    private void renderV2RuleList(){
        if(v2RuleList==null)return;
        watchRules=fruitSettings.rules();
        StringBuilder sig=new StringBuilder();
        for(FruitWatchRule r:watchRules)sig.append(r.id).append('|').append(r.name).append('|').append(r.cardType).append('|').append(r.thresholdKg).append('|').append(r.enabled).append(';');
        if(sig.toString().equals(lastRuleListSig))return;
        lastRuleListSig=sig.toString();
        v2RuleList.removeAllViews();

        if(watchRules.isEmpty()){text(v2RuleList,"尚未添加监测植株，点下方「＋ 添加监测植株」。",13,AppTheme.MUTED,false);return;}
        for(FruitWatchRule r:watchRules){
            LinearLayout card=AppTheme.column(this);
            card.setPadding(dp(10),dp(8),dp(10),dp(8));
            card.setBackground(AppTheme.shape(this,r.enabled?AppTheme.SOFT:AppTheme.BG,r.enabled?AppTheme.GREEN:AppTheme.LINE,12));
            LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(-1,-2);clp.topMargin=dp(6);
            v2RuleList.addView(card,clp);

            LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(top,new LinearLayout.LayoutParams(-1,-2));

            TextView badge=AppTheme.text(this,r.isSingleFruit()?"固定单果":"每株一卡",10,r.isSingleFruit()?AppTheme.readingColor(0xff1565c0):AppTheme.GREEN,true);
            badge.setPadding(dp(6),dp(3),dp(6),dp(3));
            badge.setBackground(AppTheme.shape(this,AppTheme.WHITE,r.isSingleFruit()?0xff93c5fd:AppTheme.LINE,6));
            LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(-2,-2);blp.rightMargin=dp(8);
            top.addView(badge,blp);

            LinearLayout info=AppTheme.column(this);top.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            info.addView(AppTheme.text(this,r.name,15,AppTheme.INK,true));
            info.addView(AppTheme.text(this,String.format(Locale.CHINA,"≥ %.1fkg · %s",r.thresholdKg,r.cardRuleLabel()),11,AppTheme.MUTED,false));

            Button editBtn=AppTheme.button(this,"改",false);editBtn.setTextSize(11);editBtn.setMinimumHeight(dp(30));editBtn.setPadding(dp(8),0,dp(8),0);
            editBtn.setOnClickListener(v->openRuleDialog(r));
            LinearLayout.LayoutParams eLp=new LinearLayout.LayoutParams(-2,dp(30));eLp.rightMargin=dp(4);
            top.addView(editBtn,eLp);

            Button delBtn=AppTheme.button(this,"删",false);delBtn.setTextSize(11);delBtn.setMinimumHeight(dp(30));delBtn.setPadding(dp(8),0,dp(8),0);
            delBtn.setTextColor(AppTheme.RED);delBtn.setOnClickListener(v->confirmDeleteRule(r));
            LinearLayout.LayoutParams dLp=new LinearLayout.LayoutParams(-2,dp(30));dLp.rightMargin=dp(4);
            top.addView(delBtn,dLp);

            Switch sw=miniSwitch(r.enabled);
            sw.setOnCheckedChangeListener((v,on)->{
                try{
                    fruitSettings.saveRule(r.withEnabled(on));
                    lastRuleListSig="";lastOverviewRuleSig="";lastQueueSig="";
                    if(MonitorService.instance!=null&&MonitorService.instance.isMonitoring())MonitorService.instance.stopMonitor("监测植株已更改");
                    renderV2RuleList();updateStatus();
                }catch(Exception ignored){}
            });
            top.addView(sw);
        }
    }

    private void renderV2Steps(){
        if(v2StepList==null)return;
        Map<String,Rect> map=fruitSettings.regions();
        StringBuilder sig=new StringBuilder();
        for(FruitStep s:FruitStep.ALL){Rect r=map.get(s.key);sig.append(s.key).append('=').append(r==null?"0":r.flattenToString()).append(';');}
        if(sig.toString().equals(lastStepListSig))return;
        lastStepListSig=sig.toString();
        v2StepList.removeAllViews();

        for(FruitStep s:FruitStep.ALL){
            Rect r=map.get(s.key);boolean done=r!=null;
            LinearLayout rowView=new LinearLayout(this);rowView.setGravity(Gravity.CENTER_VERTICAL);rowView.setPadding(dp(10),dp(7),dp(10),dp(7));
            rowView.setBackground(AppTheme.shape(this,AppTheme.BG,done?AppTheme.LINE:0xffef9a9a,10));
            LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(-1,-2);rlp.topMargin=dp(5);
            v2StepList.addView(rowView,rlp);

            LinearLayout info=AppTheme.column(this);rowView.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            info.addView(AppTheme.text(this,s.title,13,AppTheme.INK,true));
            String coord=done?(s.kind==FruitStep.Kind.BOX?("区域 "+r.left+","+r.top+" → "+r.right+","+r.bottom):("坐标 ("+r.centerX()+", "+r.centerY()+")")):(s.required?"必填 · 未标定":"可选 · 未标定");
            info.addView(AppTheme.text(this,coord,11,done?AppTheme.GREEN:(s.required?AppTheme.RED:AppTheme.MUTED),false));

            Button pick=AppTheme.button(this,done?"重标":"标定",!done&&s.required);
            pick.setTextSize(11);pick.setMinimumHeight(dp(30));pick.setPadding(dp(10),0,dp(10),0);
            pick.setOnClickListener(v->launchFruitCalibration(s.key));
            rowView.addView(pick,new LinearLayout.LayoutParams(dp(60),dp(30)));
        }
    }

    private void openRuleDialog(FruitWatchRule existing){
        ScrollView sv=new ScrollView(this);
        LinearLayout form=AppTheme.column(this);form.setPadding(dp(18),dp(14),dp(18),dp(8));sv.addView(form);

        EditText nameEdit=new EditText(this);nameEdit.setSingleLine(true);nameEdit.setHint("如：星球花、西瓜、星梦伞、皇后菠萝");
        if(existing!=null)nameEdit.setText(existing.name);AppTheme.editor(nameEdit);
        EditText kgEdit=new EditText(this);kgEdit.setSingleLine(true);kgEdit.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        kgEdit.setText(existing!=null?String.valueOf(existing.thresholdKg):"100");AppTheme.editor(kgEdit);

        LinearLayout chipHolder=null;
        if(existing==null){
            AppTheme.label(form,"快捷选择常见植株（已预设单果/多果规则）");
            HorizontalScrollView hsv=new HorizontalScrollView(this);chipHolder=new LinearLayout(this);hsv.addView(chipHolder);
            LinearLayout.LayoutParams hLp=new LinearLayout.LayoutParams(-1,-2);hLp.bottomMargin=dp(8);form.addView(hsv,hLp);
        }
        AppTheme.label(form,"植株名称");form.addView(nameEdit,new LinearLayout.LayoutParams(-1,dp(44)));
        AppTheme.label(form,"卡片展示规则");
        Spinner typePicker=AppTheme.picker(form,Arrays.asList(
            "多果 / 可变果数 · 每株独立一卡（如星球花、西瓜等，即便单株仅1果）",
            "固定单果 · 同类共用一张卡片折叠（仅限固定单果品种）"
        ));
        typePicker.setSelection(existing!=null&&existing.isSingleFruit()?1:0);
        if(chipHolder!=null){
            for(FruitWatchRule tpl:FruitWatchRule.COMMON_TEMPLATES){
                Button chip=AppTheme.button(this,tpl.name+(tpl.isSingleFruit()?"·单":"·多"),false);
                chip.setTextSize(11);chip.setMinimumHeight(dp(30));chip.setPadding(dp(8),0,dp(8),0);
                LinearLayout.LayoutParams cLp=new LinearLayout.LayoutParams(-2,dp(30));cLp.rightMargin=dp(6);
                chipHolder.addView(chip,cLp);
                chip.setOnClickListener(v->{nameEdit.setText(tpl.name);typePicker.setSelection(tpl.isSingleFruit()?1:0);kgEdit.setText(String.valueOf(tpl.thresholdKg));});
            }
        }
        AppTheme.label(form,"大果提醒阈值（线性最终估重 ≥ 此公斤数时提醒）");form.addView(kgEdit,new LinearLayout.LayoutParams(-1,dp(44)));
        TextView err=AppTheme.text(this,"",12,AppTheme.RED,false);form.addView(err);

        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(existing==null?"添加监测植株":"编辑监测植株").setView(sv).setNegativeButton("取消",null).setPositiveButton("保存",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                String nm=nameEdit.getText().toString().trim();
                double kg=Double.parseDouble(kgEdit.getText().toString().trim());
                String ct=typePicker.getSelectedItemPosition()==1?FruitWatchRule.CARD_SINGLE:FruitWatchRule.CARD_MULTI;
                FruitWatchRule saved=new FruitWatchRule(existing==null?null:existing.id,nm,ct,kg,existing==null||existing.enabled);
                fruitSettings.saveRule(saved);
                lastRuleListSig="";lastOverviewRuleSig="";lastOverviewReadingSig="";lastQueueSig="";
                dialog.dismiss();renderV2RuleList();updateStatus();
                notice("已保存「"+saved.name+"」");
            }catch(Exception e){err.setText(e.getMessage()==null?"请填写有效名称和公斤阈值":e.getMessage());}
        }));
        dialog.show();
    }

    private void confirmDeleteRule(FruitWatchRule rule){
        new AlertDialog.Builder(this).setTitle("删除「"+rule.name+"」？").setMessage("从大果监测列表中移除该植株。").setNegativeButton("取消",null).setPositiveButton("删除",(d,w)->{
            try{fruitSettings.deleteRule(rule.id);lastRuleListSig="";lastOverviewRuleSig="";lastOverviewReadingSig="";lastQueueSig="";renderV2RuleList();updateStatus();}
            catch(Exception e){notice("删除失败："+e.getMessage());}
        }).show();
    }

    private void updateOverviewSelectorsAndReadings(){
        if(displayPlants==null)return;
        watchRules=fruitSettings.rules();
        StringBuilder sig=new StringBuilder();
        for(FruitWatchRule r:watchRules)sig.append(r.id).append('|').append(r.name).append('|').append(r.cardType).append('|').append(r.enabled).append(';');
        if(!sig.toString().equals(lastOverviewRuleSig)){
            lastOverviewRuleSig=sig.toString();
            buildingSelectors=true;
            List<CharSequence> names=new ArrayList<>();int idx=0;boolean found=false;
            for(int i=0;i<watchRules.size();i++){
                FruitWatchRule r=watchRules.get(i);
                names.add(LogText.format(r.name+"  ·  "+r.cardRuleLabel()+(r.enabled?"":" (未启)")));
                if(r.id.equals(displayId)){idx=i;found=true;}
            }
            if(!found&&!watchRules.isEmpty()){displayId=watchRules.get(0).id;idx=0;}
            if(names.isEmpty())names.add("暂无监测植株");
            AppTheme.options(displayPlants,names);displayPlants.setEnabled(!watchRules.isEmpty());displayPlants.setSelection(idx);
            buildingSelectors=false;lastOverviewReadingSig="";
        }
        updateOverviewReadings();
    }

    private void updateOverviewReadings(){
        if(overviewReadingsHost==null)return;
        FruitWatchRule rule=fruitSettings.findRule(displayId);
        List<FruitWatchRule.FruitReading> list=rule==null?Collections.emptyList():fruitSettings.readingsForRule(rule.id);
        String sig=(rule==null?"none":rule.id)+"|"+fruitSettings.lastScanAt()+"|"+list.size();
        if(sig.equals(lastOverviewReadingSig))return;
        lastOverviewReadingSig=sig;
        overviewReadingsHost.removeAllViews();

        if(rule==null){addReadingRow("在「大果」页添加监测植株后，结果会显示在这里。",AppTheme.MUTED,false);return;}
        if(list.isEmpty()){addReadingRow(rule.name+"（"+rule.cardRuleLabel()+" · 阈值 "+String.format(Locale.CHINA,"%.0f",rule.thresholdKg)+"kg）：尚未扫描。",AppTheme.MUTED,false);return;}
        int cards=FruitWatchRule.FruitReading.distinctCardCount(list);
        boolean showMulti=rule.isMultiFruit()||cards>1;
        String meta=showMulti?("共 "+cards+" 株 · "+list.size()+" 颗（每株独立卡片）"):("固定单果折叠 · 共 "+list.size()+" 颗");
        addReadingRow(meta+" · 阈值 ≥ "+String.format(Locale.CHINA,"%.0f",rule.thresholdKg)+"kg",AppTheme.MUTED,false);
        for(FruitWatchRule.FruitReading rd:list){
            int color=rd.aboveThreshold?AppTheme.RED:(rd.isGrowing()?AppTheme.GREEN:AppTheme.INK);
            addReadingRow(rd.detailLine(),color,rd.aboveThreshold);
        }
    }

    private void addReadingRow(String content,int color,boolean highlight){
        TextView tv=AppTheme.text(this,content,13,color,highlight);
        tv.setPadding(dp(10),dp(7),dp(10),dp(7));
        tv.setBackground(AppTheme.shape(this,highlight?AppTheme.SOFT:AppTheme.BG,highlight?AppTheme.GREEN:0,10));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(4);
        overviewReadingsHost.addView(tv,lp);
    }

    // --- Legacy fixed-box UI ---
    private void updateLegacySelectors(){
        if(plants==null)return;buildingSelectors=true;List<CharSequence> names=new ArrayList<>();int edit=0;
        for(int i=0;i<profiles.size();i++){PlantProfile p=profiles.get(i);names.add(LogText.format(p.name+" · "+p.capacity+"果位"));if(p.id.equals(store.plant.id))edit=i;}
        if(names.isEmpty())names.add("尚未添加植株");AppTheme.options(plants,names);plants.setSelection(edit);plants.setEnabled(!profiles.isEmpty());buildingSelectors=false;
    }
    private void switchPlant(PlantProfile target){
        MonitorService svc=MonitorService.instance;if(svc!=null&&svc.calibrationBusy()){notice("请先关闭标定页");updateLegacySelectors();return;}
        if(!save(false)){updateLegacySelectors();return;}ui.edit().putString("editing_plant",target.id).apply();store=new SettingsStore(this,target);buildLegacyPlantForm();
    }
    private void reloadCatalog(){profiles=PlantCatalog.get(this).list();store=new SettingsStore(this);buildLegacyPlantForm();updateLegacySelectors();updateStatus();}
    private void buildLegacyPlantForm(){
        if(plantHost==null)return;initialized=false;syncing=true;slots.clear();mode=null;plantEnabled=null;autoHarvest=null;continueCalibration=null;calibrationStatus=null;plantHost.removeAllViews();
        if(profiles.isEmpty()){button(plantHost,"＋ 新增旧版固定框植株",false,()->PlantUi.edit(this,null,this::reloadCatalog));plantSummary.setText("支持 1～4 个固定果位");syncing=false;initialized=true;return;}
        plantSummary.setText("仅在关闭上方动态大果监测时生效");
        plantEnabled=toggle(plantHost,"启用这株旧版固定框植物",store.enabled());
        AppTheme.label(plantHost,"检测方式");mode=AppTheme.picker(plantHost,Arrays.asList("重量巡检","成熟节点"));mode.setSelection(store.nodes()?1:0);
        LinearLayout slotRow=row(plantHost);
        for(String slot:store.plant.slots()){CheckBox box=new CheckBox(this);AppTheme.check(box);box.setText(slot);box.setChecked(store.selected().contains(slot));slotRow.addView(box,new LinearLayout.LayoutParams(0,dp(40),1));slots.put(slot,box);box.setOnCheckedChangeListener((v,checked)->{if(initialized&&!syncing)save(false);});}
        weightFields=AppTheme.column(this);plantHost.addView(weightFields);threshold=number(weightFields,"提醒阈值（kg）",store.p.getString("threshold","100"));
        weightInterval=AppTheme.column(this);plantHost.addView(weightInterval);weightSeconds=number(weightInterval,"重量巡检间隔（秒）",String.valueOf(store.p.getInt("weight_seconds",60)));
        nodeFields=AppTheme.column(this);plantHost.addView(nodeFields);nodeSeconds=number(nodeFields,"节点巡检间隔（秒）",String.valueOf(store.p.getInt("node_seconds",10)));
        autoHarvest=toggle(plantHost,"自动摘取勾选的成熟果实",store.harvestEnabled());
        calibrationStatus=text(plantHost,"",12,AppTheme.GREEN,true);
        LinearLayout calBtns=row(plantHost);
        rowButton(calBtns,"截图标定(5秒)",false,()->{if(!save(false))return;MonitorService service=MonitorService.instance;if(service==null){notice("先连接检测服务");return;}service.requestCalibration(5000);notice("请在 5 秒内切回游戏");});
        continueCalibration=rowButton(calBtns,"继续标定",false,()->{if(!PendingCalibration.exists(this)){notice("先获取截图");return;}startActivity(new Intent(this,CalibrationActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));});
        LinearLayout manage=row(plantHost);
        rowButton(manage,"＋ 新增",false,()->{if(save(false))PlantUi.edit(this,null,this::reloadCatalog);});
        rowButton(manage,"重标",false,()->{if(save(false))PlantUi.reset(this,store.plant,this::reloadCatalog);});
        Button del=rowButton(manage,"删除",false,()->PlantUi.delete(this,store.plant,this::reloadCatalog));del.setTextColor(AppTheme.RED);
        plantEnabled.setOnCheckedChangeListener((v,checked)->{if(initialized&&!syncing)save(false);});
        autoHarvest.setOnCheckedChangeListener((v,checked)->{if(initialized&&!syncing)save(false);});
        final int[] previous={store.nodes()?1:0};mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){modeVisibility();if(initialized&&!syncing&&n!=previous[0]){previous[0]=n;save(false);}}});
        modeVisibility();syncing=false;plantHost.post(()->{initialized=true;updateLegacyPlantStatus();});
    }

    private Switch toggle(LinearLayout parent,String label,boolean checked){Switch s=miniSwitch(checked);s.setText(label);s.setTextSize(14);s.setTextColor(AppTheme.INK);s.setPadding(0,dp(8),0,dp(6));parent.addView(s,new LinearLayout.LayoutParams(-1,dp(44)));return s;}
    private EditText number(LinearLayout parent,String label,String value){AppTheme.label(parent,label);EditText e=new EditText(this);e.setSingleLine(true);e.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);e.setText(value);AppTheme.editor(e);parent.addView(e,new LinearLayout.LayoutParams(-1,dp(44)));e.setOnFocusChangeListener((v,focus)->{if(!focus&&initialized&&!syncing)save(false);});return e;}
    private void modeVisibility(){if(mode==null)return;boolean nodes=mode.getSelectedItemPosition()==1;weightFields.setVisibility(nodes?View.GONE:View.VISIBLE);weightInterval.setVisibility(nodes?View.GONE:View.VISIBLE);nodeFields.setVisibility(nodes?View.VISIBLE:View.GONE);if(autoHarvest!=null){autoHarvest.setEnabled(!nodes);autoHarvest.setAlpha(nodes?.45f:1);}}
    private boolean save(boolean announce){
        saveV2Interval(false);
        if(mode==null||!legacyExpanded)return true;
        try{
            if(!store.current())throw new IllegalArgumentException("植株设置已改变");
            double kg=Double.parseDouble(threshold.getText().toString());int w=Integer.parseInt(weightSeconds.getText().toString()),n=Integer.parseInt(nodeSeconds.getText().toString());
            if(!Double.isFinite(kg)||kg<=0||w<5||w>3600||n<2||n>60)throw new IllegalArgumentException("参数超出有效范围");
            Set<String> chosen=new HashSet<>();for(Map.Entry<String,CheckBox> e:slots.entrySet())if(e.getValue().isChecked())chosen.add(e.getKey());
            boolean nodes=mode.getSelectedItemPosition()==1,harvest=autoHarvest.isChecked()&&!nodes;syncing=true;if(nodes)autoHarvest.setChecked(false);syncing=false;modeVisibility();
            boolean changed=kg!=store.threshold()||w!=store.p.getInt("weight_seconds",60)||n!=store.p.getInt("node_seconds",10)||nodes!=store.nodes()||!chosen.equals(store.selected())||harvest!=store.p.getBoolean("auto_harvest",false)||plantEnabled.isChecked()!=store.enabled();
            if(changed){if(MonitorService.instance!=null)MonitorService.instance.stopMonitor("设置已更新");store.p.edit().putBoolean("enabled",plantEnabled.isChecked()).putBoolean("nodes",nodes).putBoolean("auto_harvest",harvest).putStringSet("slots",chosen).putString("threshold",threshold.getText().toString()).putInt("weight_seconds",w).putInt("node_seconds",n).apply();}
            if(announce)notice("设置已保存");updateLegacyPlantStatus();return true;
        }catch(Exception e){syncing=false;notice(e.getMessage()==null?"请填写有效数字":e.getMessage());return false;}
    }

    private void buildRecords(){
        LinearLayout body=scrollPage(2);LinearLayout card=AppTheme.card(body,"运行记录","日常展示扫描、制作与提醒；排错可切换完整诊断。");
        Spinner level=AppTheme.picker(card,Arrays.asList("日常记录 · INFO","诊断详情 · 完整日志"));level.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){details=n==1;lastRecords="";updateRecords();}});
        recordHeading=text(card,"最近动态",12,AppTheme.MUTED,true);records=text(card,"暂无记录",13,AppTheme.INK,false);records.setTextIsSelectable(true);records.setLineSpacing(dp(4),1);
        LinearLayout exports=row(body);rowButton(exports,"导出检测数据",false,()->export(22));rowButton(exports,"导出完整诊断",false,()->export(23));
    }

    private void buildSettings(){
        LinearLayout body=scrollPage(3);

        // 1. Accessibility & Overlay
        LinearLayout connection=AppTheme.card(body,"1. 无障碍服务与浮窗","平板挂机需要开启无障碍权限，并保持游戏在前台亮屏。");
        overlayStatus=text(connection,"",12,AppTheme.MUTED,false);
        LinearLayout connBtns=row(connection);
        rowButton(connBtns,"开启无障碍",true,()->startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        rowButton(connBtns,"允许通知",false,()->{if(Build.VERSION.SDK_INT>=33)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},12);else notice("当前系统无需单独申请");});
        button(connection,"重置浮窗位置",false,()->{MonitorService service=MonitorService.instance;if(service==null||!service.isConnected()){notice("先连接无障碍服务");return;}service.resetOverlayPositions();notice("已重置浮窗位置");});

        // 2. Simple Cloud Sync & Device Role
        LinearLayout cloud=AppTheme.card(body,"2. 平板上传 · 手机接收（极简口令）","平板自动上传大果读数、自动加工进度与任务队列；手机切为「手机接收端」粘贴配对口令即可实时查看与收提醒。");
        cloudStatus=text(cloud,CloudUi.summary(this),12,AppTheme.MUTED,false);
        LinearLayout syncBtns=row(cloud);
        rowButton(syncBtns,"配置同步口令",true,()->CloudUi.show(this,this::updateStatus));
        rowButton(syncBtns,"复制配对口令",false,()->{if(CloudUi.copyPairLink(this))notice("✓ 已复制配对口令");else CloudUi.show(this,this::updateStatus);});
        button(cloud,"切换为手机接收端（不占无障碍）",false,()->{if(save(false))CloudUi.viewer(this);});

        // 3. Appearance, Statistics & Help
        LinearLayout misc=AppTheme.card(body,"3. 外观、统计与帮助",null);
        LinearLayout miscRow=row(misc);
        rowButton(miscRow,"外观 · "+ThemeSettings.label(this),false,()->{if(save(false))appearanceDialog=ThemeSettings.show(this);});
        rowButton(miscRow,"采摘统计",false,()->{if(save(false))startActivity(new Intent(this,StatisticsActivity.class));});
        LinearLayout miscRow2=row(misc);
        rowButton(miscRow2,"使用指南",false,()->{if(guideDialog==null||!guideDialog.isShowing())guideDialog=UserGuide.show(this);});
        rowButton(miscRow2,"切换设备角色",false,()->{if(save(false))roleDialog=DeviceRoleUi.choose(this);});
        diagnostics=text(misc,"",11,AppTheme.MUTED,false);

        // 4. Collapsible Optional Mail Alerts
        LinearLayout mailCard=AppTheme.card(body,null,null);
        mailToggleHeader=AppTheme.text(this,"▸ 可选：邮件提醒设置",13,AppTheme.MUTED,true);
        mailToggleHeader.setPadding(0,dp(3),0,dp(3));
        mailCard.addView(mailToggleHeader,new LinearLayout.LayoutParams(-1,-2));
        mailBody=AppTheme.column(this);mailBody.setVisibility(View.GONE);mailCard.addView(mailBody,new LinearLayout.LayoutParams(-1,-2));
        mailToggleHeader.setOnClickListener(v->{mailExpanded=!mailExpanded;mailBody.setVisibility(mailExpanded?View.VISIBLE:View.GONE);mailToggleHeader.setText((mailExpanded?"▾ ":"▸ ")+"可选：邮件提醒设置");});
        mailStatus=text(mailBody,"",12,AppTheme.MUTED,false);
        button(mailBody,"配置邮件",false,()->MailUi.show(this,this::updateStatus));
        LinearLayout tests=row(mailBody);
        rowButton(tests,"测试邮件",false,()->MailDispatcher.enqueue(this,"大果监测邮件测试","这是一封测试邮件。",true));
        rowButton(tests,"测试本机通知",false,()->{if(MonitorService.instance!=null)MonitorService.instance.testAlert();else notice("请先连接无障碍服务");});

        text(body,"奇迹农场工具箱 "+RuntimeDiagnostics.versionName(this)+"\n大果监测 · 自动加工 · 任务队列 · 极简同步",11,AppTheme.MUTED,false);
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

    private void start(){
        CraftSettings craft=new CraftSettings(this);
        boolean anyFruit=fruitSettings.enabled();
        if(!anyFruit){for(PlantProfile p:profiles)if(new SettingsStore(this,p).enabled()){anyFruit=true;break;}}
        if(!anyFruit&&!craft.enabled()){notice("请先开启「大果监测」或「自动加工」至少一个模块");return;}
        if(!save(false))return;
        MonitorService service=MonitorService.instance;
        if(service==null||!service.isConnected()){notice("请先到「设置」开启无障碍服务");showPage(3);return;}
        service.requestDelayedStart(5000);notice("请在 5 秒内切回游戏，将按任务队列开始挂机");
    }

    private void updateLegacyPlantStatus(){
        if(calibrationStatus==null)return;MonitorService svc=MonitorService.instance;
        if(continueCalibration!=null)continueCalibration.setEnabled(PendingCalibration.exists(this)&&(svc==null||!svc.calibrationCapturing()));
        calibrationStatus.setText(store.ready()?"位置已就绪":"标定待补齐");
    }

    private void updateRecords(){if(records==null)return;if(!lastRecords.isEmpty()&&scrolls[2].getScrollY()>dp(48))return;String source=details?RuntimeDiagnostics.summary(this)+"\n\n"+LogTime.readable(ui.getString("status_history","")):LogTime.readable(ui.getString("info_history",ui.getString("status_history","")));if(source.equals(lastRecords))return;lastRecords=source;recordHeading.setText(details?"完整诊断 · 可长按复制":"最近动态");LogText.set(records,details?source:UiLog.history(source,false,100));if(records.getText().length()==0)records.setText("挂机开始后，这里会显示大果扫描、加工、队列与提醒记录。");}

    private void updateStatus(){
        if(permissions==null)return;
        MonitorService service=MonitorService.instance;
        boolean connected=service!=null&&service.isConnected(),running=connected&&service.isMonitoring();
        permissions.setText(connected?(running?"挂机中":"已连接"):"未连接");
        String raw=ui.getString("status","准备就绪");
        String current=service==null?raw:service.displayStatus(raw);
        String stateText=UiLog.state(current);
        status.setTextSize(stateText.length()>22?16:20);status.setText(stateText);

        CraftSettings craft=new CraftSettings(this);
        int enabledV2=fruitSettings.enabledRules().size();
        String fruitTag=fruitSettings.enabled()?("开启("+enabledV2+"种)"):"关闭";
        String craftTag=craft.enabled()?craft.activePreset().displayName():"关闭";
        summary.setText("大果 "+fruitTag+" · 加工 "+craftTag+" · 队列："+TaskQueue.getPolicy(this).label);

        if(page==0){
            syncing=true;
            if(overviewFruitToggle!=null)overviewFruitToggle.setChecked(fruitSettings.enabled());
            if(overviewCraftToggle!=null)overviewCraftToggle.setChecked(craft.enabled());
            syncing=false;
            if(overviewFruitSub!=null){
                overviewFruitSub.setText((fruitSettings.ready()?"标定就绪":"待标定")+" · 已选 "+enabledV2+" 种 · "+fruitSettings.lastSummary());
            }
            if(overviewCraftSub!=null){
                overviewCraftSub.setText(craft.countdownText(System.currentTimeMillis()));
            }
            if(overviewSyncInfo!=null)overviewSyncInfo.setText(CloudUi.summary(this));
            updateQueueCard();
            updateOverviewSelectorsAndReadings();
        }
        if(page==1){
            syncing=true;
            if(v2EnabledSwitch!=null)v2EnabledSwitch.setChecked(fruitSettings.enabled());
            if(v2AlertMatureSwitch!=null)v2AlertMatureSwitch.setChecked(fruitSettings.alertMatureToo());
            if(v2EcoSwitch!=null)v2EcoSwitch.setChecked(PowerPolicy.ecoMode(this));
            if(v2DimSwitch!=null)v2DimSwitch.setChecked(PowerPolicy.dimScreen(this));
            syncing=false;
            if(v2LastSummary!=null)v2LastSummary.setText("最近："+fruitSettings.lastSummary());
            if(v2CalStatus!=null){v2CalStatus.setText(fruitSettings.calibrationSummary());v2CalStatus.setTextColor(fruitSettings.ready()?AppTheme.GREEN:AppTheme.RED);}
            updateCalHeader();renderV2RuleList();renderV2Steps();updateLegacyPlantStatus();
        }
        if(page==2)updateRecords();
        if(page==3){
            if(cloudStatus!=null)cloudStatus.setText(CloudUi.summary(this));
            overlayStatus.setText(connected?"✓ 无障碍已连接 · 切回游戏即显示浮条":"⚠ 无障碍未连接 · 点上方「开启无障碍」");
            if(mailStatus!=null)mailStatus.setText(MailUi.summary(this));
            diagnostics.setText("完整诊断日志位于「记录 → 诊断详情」。");
        }
    }

    private void export(int request){Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(request==22?"application/json":"text/plain").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,request==22?"奇迹农场检测记录.jsonl":"奇迹农场运行诊断.txt");startActivityForResult(intent,request);}
    @Override protected void onSaveInstanceState(Bundle saved){if(root==null){super.onSaveInstanceState(saved);return;}rememberScroll();saved.putInt("ui_page",page);for(int i=0;i<4;i++)saved.putInt("ui_scroll_"+i,scrollY[i]);saved.putString("ui_display_plant",displayId);super.onSaveInstanceState(saved);}
    @Override protected void onResume(){super.onResume();if(redirecting)return;foreground=true;if(MonitorService.instance!=null)MonitorService.instance.settingsPageChanged(true);lastRuleListSig="";lastStepListSig="";lastOverviewRuleSig="";lastOverviewReadingSig="";lastQueueSig="";handler.removeCallbacks(refresh);handler.post(refresh);}
    @Override protected void onPause(){if(root!=null){rememberScroll();persistNavigation();foreground=false;if(MonitorService.instance!=null)MonitorService.instance.settingsPageChanged(false);}handler.removeCallbacks(refresh);super.onPause();}
    @Override protected void onDestroy(){if(appearanceDialog!=null)appearanceDialog.dismiss();if(guideDialog!=null)guideDialog.dismiss();if(roleDialog!=null)roleDialog.dismiss();handler.removeCallbacksAndMessages(null);super.onDestroy();}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if((request==22||request==23)&&result==RESULT_OK&&data!=null)new Thread(()->{try(OutputStream out=getContentResolver().openOutputStream(data.getData())){if(out==null)throw new IOException("无法打开导出目标");if(request==23)RuntimeDiagnostics.export(this,out);else try(InputStream in=openFileInput("observations.jsonl")){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);}handler.post(()->notice("记录已导出"));}catch(Exception e){handler.post(()->notice("暂无记录或导出未完成"));}},"export-records").start();}
}

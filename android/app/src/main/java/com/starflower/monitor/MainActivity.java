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
 * Four persistent pages:
 *  0 概览 (Overview: Master status + Dynamic Large Fruit Monitor + Auto Craft Workshop)
 *  1 植株 (Large Fruit Monitor config: Multi-fruit & Single-fruit watch rules + global panel calibration + collapsible legacy mode)
 *  2 记录 (Activity logs & export)
 *  3 设置 (Connection, overlays, mail, cloud sync, appearance)
 */
public final class MainActivity extends ThemeActivity {
    public static volatile boolean foreground=false;
    private static final String[] TABS={"概览","植株","记录","设置"};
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

    // Overview views
    private Switch overviewFruitToggle,overviewCraftToggle;
    private TextView status,summary,permissions,overviewFruitInfo,overviewCraftInfo;
    private Spinner displayPlants;
    private LinearLayout overviewReadingsHost;
    private String lastOverviewRuleSig="",lastOverviewReadingSig="";

    // Plant page (v2 dynamic Large Fruit Monitor) views
    private Switch v2EnabledSwitch,v2AlertMatureSwitch;
    private EditText v2IntervalEdit;
    private TextView v2LastSummary,v2CalStatus,legacyToggleHeader;
    private LinearLayout v2RuleList,v2StepList,legacyBody;
    private String lastRuleListSig="",lastStepListSig="";
    private boolean legacyExpanded=false;

    // Legacy fixed-box views (inside collapsible section)
    private EditText threshold,weightSeconds,nodeSeconds;
    private Spinner mode,plants;
    private Switch autoHarvest,plantEnabled;
    private TextView calibrationStatus,plantSummary;
    private Button continueCalibration;
    private LinearLayout plantHost,weightFields,nodeFields,weightInterval;

    // Records & Settings views
    private TextView overlayStatus,diagnostics,mailStatus,cloudStatus,records,recordHeading,feedback;
    private AlertDialog roleDialog,guideDialog,appearanceDialog;
    private LinearLayout root;

    private String displayId="",lastRecords="";
    private int page=0;
    private boolean initialized=false,syncing=false,buildingSelectors=false,details=false,redirecting=false;
    private final Runnable refresh=new Runnable(){public void run(){updateStatus();handler.postDelayed(this,1000);}};

    private int dp(float n){return AppTheme.dp(this,n);}
    private TextView text(LinearLayout p,String value,int size,int color,boolean bold){TextView t=AppTheme.text(this,value,size,color,bold);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(6);lp.bottomMargin=dp(3);p.addView(t,lp);return t;}
    private Button button(LinearLayout p,String label,boolean primary,Runnable action){Button b=AppTheme.button(this,label,primary);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(44));lp.topMargin=dp(8);p.addView(b,lp);b.setOnClickListener(v->action.run());return b;}
    private LinearLayout row(LinearLayout p){LinearLayout r=new LinearLayout(this);r.setGravity(Gravity.CENTER_VERTICAL);p.addView(r,new LinearLayout.LayoutParams(-1,-2));return r;}
    private Button rowButton(LinearLayout p,String label,boolean primary,Runnable action){Button b=AppTheme.button(this,label,primary);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(42),1);lp.setMargins(dp(3),dp(8),dp(3),dp(2));p.addView(b,lp);b.setOnClickListener(v->action.run());return b;}
    private LinearLayout scrollPage(int index){ScrollView s=new ScrollView(this);s.setFillViewport(false);s.setClipToPadding(false);s.setPadding(0,dp(6),0,dp(12));scrolls[index]=s;LinearLayout body=AppTheme.column(this);s.addView(body);pages[index]=s;return body;}
    private void notice(String message){if(message==null||message.isEmpty())return;if(feedback!=null)feedback.setText(message);Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);ui=getSharedPreferences("monitor",MODE_PRIVATE);DeviceRole.migrate(this);
        if(DeviceRole.viewer(this)){redirecting=true;startActivity(new Intent(this,ViewerActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));finish();return;}
        profiles=PlantCatalog.get(this).list();store=new SettingsStore(this);
        fruitSettings=new FruitMonitorSettings(this);
        watchRules=fruitSettings.rules();
        page=saved==null?ui.getInt("ui_page",0):saved.getInt("ui_page",0);page=Math.max(0,Math.min(3,page));
        for(int i=0;i<4;i++)scrollY[i]=Math.max(0,saved==null?ui.getInt("ui_scroll_"+i,0):saved.getInt("ui_scroll_"+i,0));
        displayId=saved==null?(watchRules.isEmpty()?"":watchRules.get(0).id):saved.getString("ui_display_plant","");
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        root=AppTheme.column(this);root.setBackgroundColor(AppTheme.BG);root.setPadding(dp(16),0,dp(16),0);root.setFocusableInTouchMode(true);setContentView(root);
        root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());root.setPadding(dp(16)+safe.left,safe.top,dp(16)+safe.right,safe.bottom);return insets;});

        LinearLayout header=row(root);header.setPadding(dp(4),dp(14),dp(4),dp(10));
        TextView mark=AppTheme.text(this,"✦",27,AppTheme.ON_GREEN,true);mark.setGravity(Gravity.CENTER);mark.setBackground(AppTheme.shape(this,AppTheme.GREEN,0,14));header.addView(mark,new LinearLayout.LayoutParams(dp(44),dp(44)));
        LinearLayout brand=AppTheme.column(this);LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(0,-2,1);bp.leftMargin=dp(12);header.addView(brand,bp);brand.addView(AppTheme.text(this,"奇迹农场工具箱",21,AppTheme.INK,true));TextView sub=AppTheme.text(this,"大果监测 · 自动加工 · 本地自动化",12,AppTheme.MUTED,false);sub.setPadding(0,dp(4),0,0);brand.addView(sub);
        permissions=AppTheme.text(this,"待连接",12,AppTheme.GREEN,true);permissions.setPadding(dp(10),dp(8),dp(10),dp(8));permissions.setBackground(AppTheme.shape(this,AppTheme.SOFT,0,14));header.addView(permissions);

        LinearLayout roleBar=row(root);TextView roleLabel=AppTheme.text(this,"当前设备 · 监测上传端",12,AppTheme.GREEN,true);roleBar.addView(roleLabel,new LinearLayout.LayoutParams(0,-2,1));
        Button stats=AppTheme.button(this,"统计",false);LinearLayout.LayoutParams statsLp=new LinearLayout.LayoutParams(dp(64),dp(36));statsLp.rightMargin=dp(6);roleBar.addView(stats,statsLp);stats.setOnClickListener(v->{if(save(false))startActivity(new Intent(this,StatisticsActivity.class));});
        Button role=AppTheme.button(this,"切换角色",false);roleBar.addView(role,new LinearLayout.LayoutParams(dp(94),dp(36)));role.setOnClickListener(v->{if(save(false))roleDialog=DeviceRoleUi.choose(this);});

        LinearLayout nav=row(root);for(int i=0;i<4;i++){final int target=i;tabs[i]=rowButton(nav,TABS[i],i==page,()->showPage(target));}
        FrameLayout frame=new FrameLayout(this);LinearLayout.LayoutParams fp=new LinearLayout.LayoutParams(-1,0,1);fp.topMargin=dp(8);root.addView(frame,fp);
        buildOverview();buildPlantPage();buildRecords();buildSettings();
        int maxWidth=Math.min(dp(900),getResources().getDisplayMetrics().widthPixels-dp(32));
        for(int i=0;i<4;i++){FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(maxWidth,-1,Gravity.CENTER_HORIZONTAL);frame.addView(pages[i],lp);pages[i].setVisibility(i==page?View.VISIBLE:View.GONE);}
        frame.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int width=Math.min(dp(900),r-l);if(width<=0)return;
            for(View child:pages){FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)child.getLayoutParams();if(lp.width!=width){lp.width=width;child.setLayoutParams(lp);}}
            int right=(r-l-width+1)/2;if(roleBar.getPaddingRight()!=right)roleBar.setPadding(0,0,right,0);
        });
        DeviceProfile devProf=DeviceProfile.current();
        feedback=AppTheme.text(this,RuntimeDiagnostics.versionName(this)+(devProf!=null?" · "+devProf.label+" 专版":" · 模块化农场自动化助手"),11,AppTheme.MUTED,false);feedback.setSingleLine(true);feedback.setEllipsize(android.text.TextUtils.TruncateAt.END);feedback.setPadding(dp(4),dp(5),dp(4),dp(7));root.addView(feedback,new LinearLayout.LayoutParams(-1,dp(26)));
        applyTabStyles();restoreScroll(page);updateStatus();
        if(!DeviceRole.chosen(this))root.post(()->roleDialog=DeviceRoleUi.choose(this));
    }

    private void buildOverview(){
        LinearLayout body=scrollPage(0);
        LinearLayout hero=AppTheme.card(body,null,null);
        GradientDrawable gradient=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff205f49,0xff34795c});gradient.setCornerRadius(dp(22));hero.setBackground(gradient);
        text(hero,"自动化模块中心",13,0xffcbe4d3,false);
        status=text(hero,"准备就绪",22,0xffffffff,true);status.setMinLines(2);status.setMaxLines(4);
        summary=text(hero,"",13,0xffd9eddf,false);
        LinearLayout actions=row(hero);
        rowButton(actions,"开始运行",false,this::start);
        Button stop=rowButton(actions,"停止",false,()->{if(MonitorService.instance!=null)MonitorService.instance.stopMonitor("已停止");});
        stop.setTextColor(AppTheme.RED);

        // Card 1: Upgraded Dynamic Large Fruit Monitor
        LinearLayout readings=AppTheme.card(body,"主模块 · 大果监测（植株管理）","线性成长估重 = 当前重量 ÷ 成熟度%。自动识别「多果/可变果数每株一卡」与「固定单果共用一卡折叠」，只读不采摘。");
        overviewFruitToggle=toggle(readings,"启用大果监测模块",fruitSettings.enabled());
        overviewFruitToggle.setOnCheckedChangeListener((v,on)->{
            if(syncing)return;
            fruitSettings.setEnabled(on);
            if(MonitorService.instance!=null&&MonitorService.instance.isMonitoring())MonitorService.instance.stopMonitor("大果监测开关已更改，请重新开始");
            updateStatus();
        });
        overviewFruitInfo=text(readings,"",12,AppTheme.MUTED,false);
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
        LinearLayout.LayoutParams hostLp=new LinearLayout.LayoutParams(-1,-2);
        hostLp.topMargin=dp(6);
        readings.addView(overviewReadingsHost,hostLp);
        LinearLayout fruitBtns=row(readings);
        rowButton(fruitBtns,"配置监测植株 →",true,()->showPage(1));
        rowButton(fruitBtns,"试扫一次（3秒）",false,this::launchFruitTestScan);

        // Card 2: Auto Tool Crafting Workshop
        LinearLayout craftCard=AppTheme.card(body,"扩展模块 · 自动加工工坊","独立加工管理界面：支持 21 种灌溉器、活动喷枪（自选原料）及雷击/流星魔杖与 6 重防误点校验，可与大果监测并行协同。");
        overviewCraftToggle=toggle(craftCard,"启用自动加工模块",new CraftSettings(this).enabled());
        overviewCraftToggle.setOnCheckedChangeListener((v,on)->{if(syncing)return;new CraftSettings(this).setEnabled(on);if(MonitorService.instance!=null&&MonitorService.instance.isMonitoring())MonitorService.instance.stopMonitor("模块开关已更改，请重新开始");updateStatus();});
        overviewCraftInfo=text(craftCard,"",13,AppTheme.MUTED,false);
        LinearLayout craftBtns=row(craftCard);
        rowButton(craftBtns,"打开加工工坊 →",true,()->{if(save(false))startActivity(new Intent(this,CraftActivity.class));});
        rowButton(craftBtns,"脚本悬浮标定",false,()->{MonitorService svc=MonitorService.instance;if(svc==null||!svc.isConnected()){notice("请先到设置页连接检测服务");showPage(3);return;}svc.requestCraftCalibration(3000,null);notice("请在 3 秒内切回游戏，悬浮标定条将自动出现");});
    }

    private void buildPlantPage(){
        LinearLayout body=scrollPage(1);

        // Card 1: Dynamic Large Fruit Monitor Console
        LinearLayout ctrl=AppTheme.card(body,"大果监测设置（动态识别）","读取「植株管理」中每颗果实的成熟度与重量；线性估重 = 重量 ÷ 成熟度%。纯只读巡检，绝不触碰菜篮或解锁按钮。");
        v2EnabledSwitch=toggle(ctrl,"启用大果监测模块",fruitSettings.enabled());
        v2EnabledSwitch.setOnCheckedChangeListener((v,on)->{
            if(syncing)return;
            fruitSettings.setEnabled(on);
            if(MonitorService.instance!=null&&MonitorService.instance.isMonitoring())MonitorService.instance.stopMonitor("大果监测开关已更改，请重新开始");
            updateStatus();
        });
        v2AlertMatureSwitch=toggle(ctrl,"成熟大果也弹窗提醒（默认仅提醒生长中大果）",fruitSettings.alertMatureToo());
        v2AlertMatureSwitch.setOnCheckedChangeListener((v,on)->{
            if(syncing)return;
            fruitSettings.setAlertMatureToo(on);
        });

        AppTheme.label(ctrl,"巡检间隔（秒）");
        LinearLayout intervalRow=row(ctrl);
        v2IntervalEdit=new EditText(this);
        v2IntervalEdit.setSingleLine(true);
        v2IntervalEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        v2IntervalEdit.setText(String.valueOf(fruitSettings.scanIntervalSec()));
        AppTheme.editor(v2IntervalEdit);
        LinearLayout.LayoutParams intLp=new LinearLayout.LayoutParams(0,dp(44),1);
        intLp.rightMargin=dp(8);
        intervalRow.addView(v2IntervalEdit,intLp);
        Button saveInt=AppTheme.button(this,"保存",false);
        saveInt.setOnClickListener(v->saveV2Interval(true));
        intervalRow.addView(saveInt,new LinearLayout.LayoutParams(dp(84),dp(44)));

        v2LastSummary=text(ctrl,"",12,AppTheme.MUTED,false);
        LinearLayout v2Actions=row(ctrl);
        rowButton(v2Actions,"试扫一次农场（3秒）",true,this::launchFruitTestScan);
        rowButton(v2Actions,"悬浮标定界面（3秒）",false,()->launchFruitCalibration(null));

        // Card 2: Watchlist with Multi-Fruit (fixed & variable count) vs Fixed Single-Fruit Card Rules
        LinearLayout rulesCard=AppTheme.card(body,"监测植株列表（区分每株一卡 / 固定单果）","• 多果/可变果数植株（星球花、珍宝糖、西瓜等）：无论每株当下结 3、2、1 还是 0 个果，每株都独立占一张卡片，自动逐株遍历。\n• 固定单果植株（蜜露甜瓜、星梦伞、皇后菠萝、向日葵等）：只有天生固定单果品种才会同类共用一张卡片折叠（自动跨多行读取全部果实；若误选也会自动识别多卡兜底）。");
        v2RuleList=AppTheme.column(this);
        rulesCard.addView(v2RuleList,new LinearLayout.LayoutParams(-1,-2));
        button(rulesCard,"＋ 添加监测植株",true,()->openRuleDialog(null));

        // Card 3: Global 植株管理 panel calibration (calibrated ONCE for all plants!)
        LinearLayout calCard=AppTheme.card(body,"「植株管理」全局界面标定","全农场只需标定一次 2 个必填方框（植株列表区域 + 果实属性卡片），无需为每种植物单独画框。");
        v2CalStatus=text(calCard,"",13,AppTheme.GREEN,true);
        DeviceProfile dpProf=DeviceProfile.current();
        if(dpProf!=null&&!dpProf.defaultFruitRegions().isEmpty()){
            Button loadDef=AppTheme.button(this,"一键载入 "+dpProf.label+" 默认标定（"+dpProf.width+"×"+dpProf.height+"）",false);
            loadDef.setTextColor(AppTheme.GREEN);
            LinearLayout.LayoutParams lpDef=new LinearLayout.LayoutParams(-1,dp(42));
            lpDef.topMargin=dp(6);lpDef.bottomMargin=dp(4);
            calCard.addView(loadDef,lpDef);
            loadDef.setOnClickListener(v->{
                try{
                    fruitSettings.applyDeviceProfile(dpProf);
                    lastStepListSig="";
                    renderV2Steps();
                    updateStatus();
                    notice("已恢复 "+dpProf.label+" 大果监测默认标定");
                }catch(Exception e){notice("载入失败："+e.getMessage());}
            });
        }
        v2StepList=AppTheme.column(this);
        calCard.addView(v2StepList,new LinearLayout.LayoutParams(-1,-2));
        Button clearCal=AppTheme.button(this,"清空大果界面标定",false);
        clearCal.setTextColor(AppTheme.RED);
        LinearLayout.LayoutParams clrLp=new LinearLayout.LayoutParams(-1,dp(40));
        clrLp.topMargin=dp(8);
        calCard.addView(clearCal,clrLp);
        clearCal.setOnClickListener(v->new AlertDialog.Builder(this)
            .setTitle("清空大果界面标定？")
            .setMessage("清除植株列表与属性卡片的标定位置（监测植株列表与阈值保留）。")
            .setNegativeButton("取消",null)
            .setPositiveButton("清空",(d,w)->{
                fruitSettings.clearRegions();
                lastStepListSig="";
                renderV2Steps();
                updateStatus();
                notice("已清空大果界面标定");
            }).show());

        // Card 4: Collapsible legacy fixed-box mode (for backward compatibility with auto-harvest / maturity nodes)
        LinearLayout legacyCard=AppTheme.card(body,null,null);
        legacyToggleHeader=AppTheme.text(this,"▸ 高级兼容：旧版单株固定框位模式（支持自动采摘/节点追踪）",13,AppTheme.MUTED,true);
        legacyToggleHeader.setPadding(0,dp(4),0,dp(4));
        legacyCard.addView(legacyToggleHeader,new LinearLayout.LayoutParams(-1,-2));
        legacyBody=AppTheme.column(this);
        legacyBody.setVisibility(View.GONE);
        legacyCard.addView(legacyBody,new LinearLayout.LayoutParams(-1,-2));
        legacyToggleHeader.setOnClickListener(v->{
            legacyExpanded=!legacyExpanded;
            legacyBody.setVisibility(legacyExpanded?View.VISIBLE:View.GONE);
            legacyToggleHeader.setText((legacyExpanded?"▾ ":"▸ ")+"高级兼容：旧版单株固定框位模式（支持自动采摘/节点追踪）");
        });

        plants=AppTheme.picker(legacyBody,Collections.singletonList("暂无植株"));
        plants.setContentDescription("选择旧版固定框位植株");
        plantSummary=text(legacyBody,"",12,AppTheme.MUTED,false);
        plants.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){if(buildingSelectors||!initialized||n<0||n>=profiles.size()||profiles.get(n).id.equals(store.plant.id))return;switchPlant(profiles.get(n));}});
        plantHost=AppTheme.column(this);
        legacyBody.addView(plantHost,new LinearLayout.LayoutParams(-1,-2));
        buildLegacyPlantForm();
        updateLegacySelectors();
        renderV2RuleList();
        renderV2Steps();
    }

    private void saveV2Interval(boolean announce){
        if(v2IntervalEdit==null)return;
        try{
            int sec=Integer.parseInt(v2IntervalEdit.getText().toString().trim());
            if(sec<10||sec>3600)throw new IllegalArgumentException("巡检间隔需在 10～3600 秒之间");
            fruitSettings.setScanIntervalSec(sec);
            if(announce)notice("已保存巡检间隔："+sec+" 秒");
        }catch(Exception e){
            if(announce)notice(e.getMessage()==null?"请输入 10～3600 的整数秒":e.getMessage());
        }
    }

    private void launchFruitTestScan(){
        saveV2Interval(false);
        MonitorService svc=MonitorService.instance;
        if(svc==null||!svc.isConnected()){notice("请先到设置页连接检测服务");showPage(3);return;}
        if(!fruitSettings.ready()){notice("请先完成「植株管理」界面标定");showPage(1);return;}
        if(fruitSettings.enabledRules().isEmpty()){notice("请至少启用一种要监测的植株");showPage(1);return;}
        svc.runFruitTestScan(3000);
        notice("请在 3 秒内切回游戏「植株管理」页面，即将只读试扫一次");
    }

    private void launchFruitCalibration(String stepKey){
        MonitorService svc=MonitorService.instance;
        if(svc==null||!svc.isConnected()){notice("请先到设置页连接检测服务");showPage(3);return;}
        svc.requestFruitCalibration(3000,stepKey);
        notice("请在 3 秒内切回游戏「植株管理」页面，大果悬浮标定条将自动出现");
    }

    private void renderV2RuleList(){
        if(v2RuleList==null)return;
        watchRules=fruitSettings.rules();
        StringBuilder sig=new StringBuilder();
        for(FruitWatchRule r:watchRules)sig.append(r.id).append('|').append(r.name).append('|').append(r.cardType).append('|').append(r.thresholdKg).append('|').append(r.enabled).append(';');
        if(sig.toString().equals(lastRuleListSig))return;
        lastRuleListSig=sig.toString();
        v2RuleList.removeAllViews();

        if(watchRules.isEmpty()){
            text(v2RuleList,"尚未添加监测植株，点击下方「＋ 添加监测植株」。",13,AppTheme.MUTED,false);
            return;
        }
        for(FruitWatchRule r:watchRules){
            LinearLayout card=AppTheme.column(this);
            card.setPadding(dp(11),dp(9),dp(11),dp(9));
            card.setBackground(AppTheme.shape(this,r.enabled?AppTheme.SOFT:AppTheme.BG,r.enabled?AppTheme.GREEN:AppTheme.LINE,12));
            LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(-1,-2);
            clp.topMargin=dp(6);
            v2RuleList.addView(card,clp);

            LinearLayout top=new LinearLayout(this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(top,new LinearLayout.LayoutParams(-1,-2));

            TextView badge=AppTheme.text(this,r.isSingleFruit()?"固定单果":"每株一卡",10,
                r.isSingleFruit()?AppTheme.readingColor(0xff1565c0):AppTheme.GREEN,true);
            badge.setPadding(dp(6),dp(3),dp(6),dp(3));
            badge.setBackground(AppTheme.shape(this,AppTheme.WHITE,r.isSingleFruit()?0xff93c5fd:AppTheme.LINE,6));
            LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(-2,-2);
            blp.rightMargin=dp(8);
            top.addView(badge,blp);

            LinearLayout info=AppTheme.column(this);
            top.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            info.addView(AppTheme.text(this,r.name,15,AppTheme.INK,true));
            info.addView(AppTheme.text(this,String.format(Locale.CHINA,"达标阈值 ≥ %.1f 公斤 · %s",r.thresholdKg,r.cardRuleLabel()),11,AppTheme.MUTED,false));

            Switch sw=new Switch(this);
            sw.setChecked(r.enabled);
            int[][] states={new int[]{android.R.attr.state_checked},new int[]{}};
            sw.setThumbTintList(new android.content.res.ColorStateList(states,new int[]{AppTheme.GREEN,0xffa9bbb0}));
            sw.setTrackTintList(new android.content.res.ColorStateList(states,new int[]{0xffa9cfb7,0xffdce5df}));
            sw.setOnCheckedChangeListener((v,on)->{
                try{
                    fruitSettings.saveRule(r.withEnabled(on));
                    lastRuleListSig="";lastOverviewRuleSig="";
                    if(MonitorService.instance!=null&&MonitorService.instance.isMonitoring())MonitorService.instance.stopMonitor("监测植株列表已更改");
                    renderV2RuleList();
                    updateStatus();
                }catch(Exception ignored){}
            });
            top.addView(sw);

            LinearLayout btns=new LinearLayout(this);
            btns.setGravity(Gravity.END);
            LinearLayout.LayoutParams btnRowLp=new LinearLayout.LayoutParams(-1,-2);
            btnRowLp.topMargin=dp(4);
            card.addView(btns,btnRowLp);

            Button editBtn=AppTheme.button(this,"编辑",false);
            editBtn.setTextSize(11);editBtn.setMinimumHeight(dp(30));editBtn.setPadding(dp(10),0,dp(10),0);
            editBtn.setOnClickListener(v->openRuleDialog(r));
            LinearLayout.LayoutParams eLp=new LinearLayout.LayoutParams(-2,dp(30));eLp.rightMargin=dp(6);
            btns.addView(editBtn,eLp);

            Button delBtn=AppTheme.button(this,"删除",false);
            delBtn.setTextSize(11);delBtn.setMinimumHeight(dp(30));delBtn.setPadding(dp(10),0,dp(10),0);
            delBtn.setTextColor(AppTheme.RED);
            delBtn.setOnClickListener(v->confirmDeleteRule(r));
            btns.addView(delBtn,new LinearLayout.LayoutParams(-2,dp(30)));
        }
    }

    private void renderV2Steps(){
        if(v2StepList==null)return;
        Map<String,Rect> map=fruitSettings.regions();
        StringBuilder sig=new StringBuilder();
        for(FruitStep s:FruitStep.ALL){
            Rect r=map.get(s.key);
            sig.append(s.key).append('=').append(r==null?"0":r.flattenToString()).append(';');
        }
        if(sig.toString().equals(lastStepListSig))return;
        lastStepListSig=sig.toString();
        v2StepList.removeAllViews();

        for(FruitStep s:FruitStep.ALL){
            Rect r=map.get(s.key);
            boolean done=r!=null;
            LinearLayout rowView=new LinearLayout(this);
            rowView.setGravity(Gravity.CENTER_VERTICAL);
            rowView.setPadding(dp(10),dp(8),dp(10),dp(8));
            rowView.setBackground(AppTheme.shape(this,AppTheme.BG,done?AppTheme.LINE:0xffef9a9a,10));
            LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(-1,-2);
            rlp.topMargin=dp(5);
            v2StepList.addView(rowView,rlp);

            LinearLayout info=AppTheme.column(this);
            rowView.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            info.addView(AppTheme.text(this,s.title,13,AppTheme.INK,true));
            String coord=done?(s.kind==FruitStep.Kind.BOX?("区域 "+r.left+","+r.top+" → "+r.right+","+r.bottom):("坐标 ("+r.centerX()+", "+r.centerY()+")")):(s.required?"必填 · 尚未标定":"可选 · 未标定");
            info.addView(AppTheme.text(this,coord,11,done?AppTheme.GREEN:(s.required?AppTheme.RED:AppTheme.MUTED),false));

            Button pick=AppTheme.button(this,done?"重标":"标定",!done&&s.required);
            pick.setTextSize(11);pick.setMinimumHeight(dp(32));pick.setPadding(dp(10),0,dp(10),0);
            pick.setOnClickListener(v->launchFruitCalibration(s.key));
            rowView.addView(pick,new LinearLayout.LayoutParams(dp(64),dp(32)));
        }
    }

    private void openRuleDialog(FruitWatchRule existing){
        ScrollView sv=new ScrollView(this);
        LinearLayout form=AppTheme.column(this);
        form.setPadding(dp(18),dp(14),dp(18),dp(8));
        sv.addView(form);

        EditText nameEdit=new EditText(this);
        nameEdit.setSingleLine(true);
        nameEdit.setHint("如：星球花、珍宝糖、星梦伞、皇后菠萝");
        if(existing!=null)nameEdit.setText(existing.name);
        AppTheme.editor(nameEdit);

        EditText kgEdit=new EditText(this);
        kgEdit.setSingleLine(true);
        kgEdit.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        kgEdit.setText(existing!=null?String.valueOf(existing.thresholdKg):"100");
        AppTheme.editor(kgEdit);

        LinearLayout chipHolder=null;
        if(existing==null){
            AppTheme.label(form,"快捷填充常见奇迹农场植株（已预设单果/多果规则）");
            HorizontalScrollView hsv=new HorizontalScrollView(this);
            chipHolder=new LinearLayout(this);
            hsv.addView(chipHolder);
            LinearLayout.LayoutParams hLp=new LinearLayout.LayoutParams(-1,-2);
            hLp.bottomMargin=dp(8);
            form.addView(hsv,hLp);
        }
        AppTheme.label(form,"植株名称（与「植株管理」中名称一致）");
        form.addView(nameEdit,new LinearLayout.LayoutParams(-1,dp(46)));
        AppTheme.label(form,"卡片展示规则");
        Spinner typePicker=AppTheme.picker(form,Arrays.asList(
            "多果 / 可变果数 · 每株独立一卡（如星球花、西瓜等，即便单株仅1果）",
            "固定单果 · 同类共用一张卡片折叠（仅限固定单果品种）"
        ));
        typePicker.setSelection(existing!=null&&existing.isSingleFruit()?1:0);
        if(chipHolder!=null){
            for(FruitWatchRule tpl:FruitWatchRule.COMMON_TEMPLATES){
                Button chip=AppTheme.button(this,tpl.name+(tpl.isSingleFruit()?"·单":"·多"),false);
                chip.setTextSize(11);chip.setMinimumHeight(dp(32));chip.setPadding(dp(8),0,dp(8),0);
                LinearLayout.LayoutParams cLp=new LinearLayout.LayoutParams(-2,dp(32));
                cLp.rightMargin=dp(6);
                chipHolder.addView(chip,cLp);
                chip.setOnClickListener(v->{
                    nameEdit.setText(tpl.name);
                    typePicker.setSelection(tpl.isSingleFruit()?1:0);
                    kgEdit.setText(String.valueOf(tpl.thresholdKg));
                });
            }
        }
        AppTheme.label(form,"大果提醒阈值（线性最终估重 ≥ 此公斤数时提醒）");
        form.addView(kgEdit,new LinearLayout.LayoutParams(-1,dp(46)));
        TextView err=AppTheme.text(this,"",12,AppTheme.RED,false);
        form.addView(err);

        AlertDialog dialog=new AlertDialog.Builder(this)
            .setTitle(existing==null?"添加监测植株":"编辑监测植株")
            .setView(sv)
            .setNegativeButton("取消",null)
            .setPositiveButton("保存",null)
            .create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                String nm=nameEdit.getText().toString().trim();
                double kg=Double.parseDouble(kgEdit.getText().toString().trim());
                String ct=typePicker.getSelectedItemPosition()==1?FruitWatchRule.CARD_SINGLE:FruitWatchRule.CARD_MULTI;
                FruitWatchRule saved=new FruitWatchRule(
                    existing==null?null:existing.id,nm,ct,kg,existing==null||existing.enabled);
                fruitSettings.saveRule(saved);
                lastRuleListSig="";lastOverviewRuleSig="";lastOverviewReadingSig="";
                dialog.dismiss();
                renderV2RuleList();
                updateStatus();
                notice("已保存「"+saved.name+"」（"+saved.cardRuleLabel()+"）");
            }catch(Exception e){
                err.setText(e.getMessage()==null?"请填写有效名称和公斤阈值":e.getMessage());
            }
        }));
        dialog.show();
    }

    private void confirmDeleteRule(FruitWatchRule rule){
        new AlertDialog.Builder(this)
            .setTitle("删除「"+rule.name+"」？")
            .setMessage("从大果监测列表中移除该植株（不影响游戏数据与历史日志）。")
            .setNegativeButton("取消",null)
            .setPositiveButton("删除",(d,w)->{
                try{
                    fruitSettings.deleteRule(rule.id);
                    lastRuleListSig="";lastOverviewRuleSig="";lastOverviewReadingSig="";
                    renderV2RuleList();
                    updateStatus();
                    notice("已移除 "+rule.name);
                }catch(Exception e){notice("删除失败："+e.getMessage());}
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
            List<CharSequence> names=new ArrayList<>();
            int idx=0;boolean found=false;
            for(int i=0;i<watchRules.size();i++){
                FruitWatchRule r=watchRules.get(i);
                names.add(LogText.format(r.name+"  ·  "+r.cardRuleLabel()+(r.enabled?"":" (未启)")));
                if(r.id.equals(displayId)){idx=i;found=true;}
            }
            if(!found&&!watchRules.isEmpty()){displayId=watchRules.get(0).id;idx=0;}
            if(names.isEmpty())names.add("暂无监测植株");
            AppTheme.options(displayPlants,names);
            displayPlants.setEnabled(!watchRules.isEmpty());
            displayPlants.setSelection(idx);
            buildingSelectors=false;
            lastOverviewReadingSig="";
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

        if(rule==null){
            addReadingRow("在「植株」页添加要监测的植株后，扫描结果会显示在这里。",AppTheme.MUTED,false);
            return;
        }
        if(list.isEmpty()){
            addReadingRow(rule.name+"（"+rule.cardRuleLabel()+" · 阈值 "+String.format(Locale.CHINA,"%.0f",rule.thresholdKg)+"kg）：尚未扫描，点下方「试扫一次」或在游戏内点浮条开始。",AppTheme.MUTED,false);
            return;
        }
        int cards=FruitWatchRule.FruitReading.distinctCardCount(list);
        boolean showMultiCards=rule.isMultiFruit()||cards>1;
        String countMeta=showMultiCards
            ?("共 "+cards+" 株 · "+list.size()+" 颗（每株独立卡片）")
            :("固定单果折叠 · 共 "+list.size()+" 颗");
        addReadingRow(countMeta+" · 阈值 ≥ "+String.format(Locale.CHINA,"%.0f",rule.thresholdKg)+"kg",AppTheme.MUTED,false);
        for(FruitWatchRule.FruitReading rd:list){
            int color=rd.aboveThreshold?AppTheme.RED:(rd.isGrowing()?AppTheme.GREEN:AppTheme.INK);
            addReadingRow(rd.detailLine(),color,rd.aboveThreshold);
        }
    }

    private void addReadingRow(String content,int color,boolean highlight){
        TextView tv=AppTheme.text(this,content,13,color,highlight);
        tv.setPadding(dp(10),dp(8),dp(10),dp(8));
        tv.setBackground(AppTheme.shape(this,highlight?AppTheme.SOFT:AppTheme.BG,highlight?AppTheme.GREEN:0,10));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(4);
        overviewReadingsHost.addView(tv,lp);
    }

    // --- Legacy fixed-box PlantCatalog UI (collapsed inside Plant page) ---
    private void updateLegacySelectors(){
        if(plants==null)return;
        buildingSelectors=true;List<CharSequence> names=new ArrayList<>();int edit=0;
        for(int i=0;i<profiles.size();i++){PlantProfile p=profiles.get(i);names.add(LogText.format(p.name+"  ·  "+p.capacity+" 个果位"));if(p.id.equals(store.plant.id))edit=i;}
        if(names.isEmpty())names.add("尚未添加植株");
        AppTheme.options(plants,names);plants.setSelection(edit);plants.setEnabled(!profiles.isEmpty());
        buildingSelectors=false;
    }
    private void switchPlant(PlantProfile target){
        MonitorService svc=MonitorService.instance;
        if(svc!=null&&svc.calibrationBusy()){notice("请先完成或关闭标定页");updateLegacySelectors();return;}
        if(!save(false)){updateLegacySelectors();return;}
        ui.edit().putString("editing_plant",target.id).apply();store=new SettingsStore(this,target);buildLegacyPlantForm();
    }
    private void reloadCatalog(){
        profiles=PlantCatalog.get(this).list();store=new SettingsStore(this);buildLegacyPlantForm();updateLegacySelectors();updateStatus();
    }
    private void buildLegacyPlantForm(){
        if(plantHost==null)return;
        initialized=false;syncing=true;slots.clear();mode=null;plantEnabled=null;autoHarvest=null;continueCalibration=null;calibrationStatus=null;
        plantHost.removeAllViews();
        if(profiles.isEmpty()){
            button(plantHost,"＋ 新增旧版固定框植株",false,()->PlantUi.edit(this,null,this::reloadCatalog));
            plantSummary.setText("支持 1～4 个固定果位");syncing=false;initialized=true;return;
        }
        plantSummary.setText("仅在上方关闭动态识别模式时生效");
        plantEnabled=toggle(plantHost,"启用这株旧版固定框植物",store.enabled());
        AppTheme.label(plantHost,"检测方式");mode=AppTheme.picker(plantHost,Arrays.asList("重量巡检 · 生长期间达标提醒","成熟节点 · 9%、19%…99%提醒"));mode.setSelection(store.nodes()?1:0);
        AppTheme.label(plantHost,"监测果位  ·  从左到右");LinearLayout slotRow=row(plantHost);
        for(String slot:store.plant.slots()){CheckBox box=new CheckBox(this);AppTheme.check(box);box.setText(slot);box.setChecked(store.selected().contains(slot));slotRow.addView(box,new LinearLayout.LayoutParams(0,dp(42),1));slots.put(slot,box);box.setOnCheckedChangeListener((v,checked)->{if(initialized&&!syncing)save(false);});}
        weightFields=AppTheme.column(this);plantHost.addView(weightFields);threshold=number(weightFields,"提醒阈值（kg）",store.p.getString("threshold","100"));
        weightInterval=AppTheme.column(this);plantHost.addView(weightInterval);weightSeconds=number(weightInterval,"重量巡检间隔（秒）",String.valueOf(store.p.getInt("weight_seconds",60)));
        nodeFields=AppTheme.column(this);plantHost.addView(nodeFields);nodeSeconds=number(nodeFields,"节点巡检间隔（秒）",String.valueOf(store.p.getInt("node_seconds",10)));
        autoHarvest=toggle(plantHost,"自动摘取勾选的成熟果实",store.harvestEnabled());
        calibrationStatus=text(plantHost,"",12,AppTheme.GREEN,true);
        LinearLayout calBtns=row(plantHost);
        rowButton(calBtns,"截图标定(5秒)",false,()->{if(!save(false))return;MonitorService service=MonitorService.instance;if(service==null){notice("请先到设置页连接检测服务");return;}service.requestCalibration(5000);notice("请在 5 秒内切回游戏");});
        continueCalibration=rowButton(calBtns,"继续标定",false,()->{if(!PendingCalibration.exists(this)){notice("先获取一次游戏截图");return;}startActivity(new Intent(this,CalibrationActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));});
        LinearLayout manage=row(plantHost);
        rowButton(manage,"＋ 新增",false,()->{if(save(false))PlantUi.edit(this,null,this::reloadCatalog);});
        rowButton(manage,"重标",false,()->{if(save(false))PlantUi.reset(this,store.plant,this::reloadCatalog);});
        Button del=rowButton(manage,"删除",false,()->PlantUi.delete(this,store.plant,this::reloadCatalog));del.setTextColor(AppTheme.RED);
        plantEnabled.setOnCheckedChangeListener((v,checked)->{if(initialized&&!syncing)save(false);});
        autoHarvest.setOnCheckedChangeListener((v,checked)->{if(initialized&&!syncing)save(false);});
        final int[] previous={store.nodes()?1:0};
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){modeVisibility();if(initialized&&!syncing&&n!=previous[0]){previous[0]=n;save(false);}}});
        modeVisibility();syncing=false;plantHost.post(()->{initialized=true;updateLegacyPlantStatus();});
    }

    private Switch toggle(LinearLayout parent,String label,boolean checked){Switch s=new Switch(this);s.setText(label);s.setTextSize(14);s.setTextColor(AppTheme.INK);s.setChecked(checked);int[][] states={new int[]{android.R.attr.state_checked},new int[]{}};s.setThumbTintList(new android.content.res.ColorStateList(states,new int[]{AppTheme.GREEN,0xffa9bbb0}));s.setTrackTintList(new android.content.res.ColorStateList(states,new int[]{0xffa9cfb7,0xffdce5df}));s.setPadding(0,dp(10),0,dp(8));parent.addView(s,new LinearLayout.LayoutParams(-1,dp(48)));return s;}
    private EditText number(LinearLayout parent,String label,String value){AppTheme.label(parent,label);EditText e=new EditText(this);e.setSingleLine(true);e.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);e.setText(value);AppTheme.editor(e);parent.addView(e,new LinearLayout.LayoutParams(-1,dp(46)));e.setOnFocusChangeListener((v,focus)->{if(!focus&&initialized&&!syncing)save(false);});return e;}
    private void modeVisibility(){if(mode==null)return;boolean nodes=mode.getSelectedItemPosition()==1;weightFields.setVisibility(nodes?View.GONE:View.VISIBLE);weightInterval.setVisibility(nodes?View.GONE:View.VISIBLE);nodeFields.setVisibility(nodes?View.VISIBLE:View.GONE);if(autoHarvest!=null){autoHarvest.setEnabled(!nodes);autoHarvest.setAlpha(nodes?.45f:1);}}
    private boolean save(boolean announce){
        saveV2Interval(false);
        if(mode==null||!legacyExpanded)return true;
        try{
            if(!store.current())throw new IllegalArgumentException("植株设置已改变，请重新选择植株");
            double kg=Double.parseDouble(threshold.getText().toString());int w=Integer.parseInt(weightSeconds.getText().toString()),n=Integer.parseInt(nodeSeconds.getText().toString());
            if(!Double.isFinite(kg)||kg<=0||w<5||w>3600||n<2||n>60)throw new IllegalArgumentException("阈值须大于0；重量间隔5～3600秒，节点间隔2～60秒");
            Set<String> chosen=new HashSet<>();for(Map.Entry<String,CheckBox> e:slots.entrySet())if(e.getValue().isChecked())chosen.add(e.getKey());
            boolean nodes=mode.getSelectedItemPosition()==1,harvest=autoHarvest.isChecked()&&!nodes;syncing=true;if(nodes)autoHarvest.setChecked(false);syncing=false;modeVisibility();
            boolean changed=kg!=store.threshold()||w!=store.p.getInt("weight_seconds",60)||n!=store.p.getInt("node_seconds",10)||nodes!=store.nodes()||!chosen.equals(store.selected())||harvest!=store.p.getBoolean("auto_harvest",false)||plantEnabled.isChecked()!=store.enabled();
            if(changed){if(MonitorService.instance!=null)MonitorService.instance.stopMonitor("设置已更新，请回游戏点浮条开始");store.p.edit().putBoolean("enabled",plantEnabled.isChecked()).putBoolean("nodes",nodes).putBoolean("auto_harvest",harvest).putStringSet("slots",chosen).putString("threshold",threshold.getText().toString()).putInt("weight_seconds",w).putInt("node_seconds",n).apply();}
            if(announce)notice("设置已保存");updateLegacyPlantStatus();return true;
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
        LinearLayout tests=row(mail);rowButton(tests,"测试邮件",false,()->MailDispatcher.enqueue(this,"大果监测邮件提醒测试","这是一封配置测试邮件，不代表游戏果实当前状态。",true));rowButton(tests,"测试本机提醒",false,()->{if(MonitorService.instance!=null)MonitorService.instance.testAlert();else notice("请先连接检测服务");});
        LinearLayout cloud=AppTheme.card(body,"远程查看","平板上传最新读数，手机 APP 或浏览器查看。");cloudStatus=text(cloud,CloudUi.summary(this),13,AppTheme.MUTED,false);button(cloud,"配置服务器同步",false,()->CloudUi.show(this,this::updateStatus));button(cloud,"切换到远程查看端",false,()->{if(save(false))CloudUi.viewer(this);});
        LinearLayout guide=AppTheme.card(body,"使用与帮助",null);button(guide,"查看使用指南",false,()->{if(guideDialog==null||!guideDialog.isShowing())guideDialog=UserGuide.show(this);});
        button(guide,"打开应用系统设置",false,()->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName()))));
        diagnostics=text(guide,"",12,AppTheme.MUTED,false);text(body,"奇迹农场工具箱 "+RuntimeDiagnostics.versionName(this)+"\n大果监测 · 自动加工工坊 · 本地识别",12,AppTheme.MUTED,false);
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
        if(!anyFruit){
            for(PlantProfile p:profiles)if(new SettingsStore(this,p).enabled()){anyFruit=true;break;}
        }
        if(!anyFruit&&!craft.enabled()){notice("请先开启「大果监测」或「自动加工工坊」模块");return;}
        if(!save(false))return;
        MonitorService service=MonitorService.instance;
        if(service==null||!service.isConnected()){notice("请先连接检测服务");showPage(3);return;}
        service.requestDelayedStart(5000);notice("请在 5 秒内切回游戏");
    }

    private void updateLegacyPlantStatus(){
        if(calibrationStatus==null)return;
        MonitorService svc=MonitorService.instance;
        if(continueCalibration!=null)continueCalibration.setEnabled(PendingCalibration.exists(this)&&(svc==null||!svc.calibrationCapturing()));
        calibrationStatus.setText(store.ready()?"位置已就绪":store.nodes()&&!store.regions().containsKey("weight_values")?"节点追踪需补标属性重量数字区域":"标定待补齐");
    }

    private void updateRecords(){if(records==null)return;if(!lastRecords.isEmpty()&&scrolls[2].getScrollY()>dp(48))return;String source=details?RuntimeDiagnostics.summary(this)+"\n\n"+LogTime.readable(ui.getString("status_history","")):LogTime.readable(ui.getString("info_history",ui.getString("status_history","")));if(source.equals(lastRecords))return;lastRecords=source;recordHeading.setText(details?"完整诊断 · 可长按复制":"最近动态");LogText.set(records,details?source:UiLog.history(source,false,100));if(records.getText().length()==0)records.setText("运行开始后，这里会显示大果扫描、制作、提醒与异常。");}

    private void updateStatus(){
        if(permissions==null)return;
        MonitorService service=MonitorService.instance;
        boolean connected=service!=null&&service.isConnected(),running=connected&&service.isMonitoring();
        permissions.setText(connected?(running?"运行中":"已连接"):"未连接");
        if(page==3&&cloudStatus!=null)cloudStatus.setText(CloudUi.summary(this));
        String raw=ui.getString("status","准备就绪");
        String current=service==null?raw:service.displayStatus(raw);
        String stateText=UiLog.state(current);
        status.setTextSize(stateText.length()>22?16:22);status.setText(stateText);

        CraftSettings craft=new CraftSettings(this);
        int enabledV2=fruitSettings.enabledRules().size();
        String fruitTag=fruitSettings.enabled()?("开启("+enabledV2+"种)"):"关闭";
        String craftTag=craft.enabled()?craft.activePreset().displayName():"关闭";
        summary.setText("大果监测 "+fruitTag+" · 加工 "+craftTag+" · "+(running?"运行中":connected?"回游戏即可开始":"先连服务"));

        if(page==0){
            syncing=true;
            if(overviewFruitToggle!=null)overviewFruitToggle.setChecked(fruitSettings.enabled());
            if(overviewCraftToggle!=null)overviewCraftToggle.setChecked(craft.enabled());
            syncing=false;
            if(overviewFruitInfo!=null){
                overviewFruitInfo.setText("最近："+fruitSettings.lastSummary()+"\n标定："+fruitSettings.calibrationSummary());
            }
            if(overviewCraftInfo!=null)overviewCraftInfo.setText(craft.countdownText(System.currentTimeMillis())+"\n标定："+craft.calibrationSummary());
            updateOverviewSelectorsAndReadings();
        }
        if(page==1){
            syncing=true;
            if(v2EnabledSwitch!=null)v2EnabledSwitch.setChecked(fruitSettings.enabled());
            if(v2AlertMatureSwitch!=null)v2AlertMatureSwitch.setChecked(fruitSettings.alertMatureToo());
            syncing=false;
            if(v2LastSummary!=null)v2LastSummary.setText("最近："+fruitSettings.lastSummary());
            if(v2CalStatus!=null){
                v2CalStatus.setText(fruitSettings.calibrationSummary());
                v2CalStatus.setTextColor(fruitSettings.ready()?AppTheme.GREEN:AppTheme.RED);
            }
            renderV2RuleList();
            renderV2Steps();
            updateLegacyPlantStatus();
        }
        if(page==2)updateRecords();
        if(page==3){overlayStatus.setText(connected?"服务已连接 · 浮条与日志切回游戏后显示":"服务未连接 · 点击下方按钮开启检测服务");mailStatus.setText(MailUi.summary(this));diagnostics.setText("完整运行诊断可在“记录 → 诊断详情”查看。");}
    }

    private void export(int request){Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(request==22?"application/json":"text/plain").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,request==22?"奇迹农场检测记录.jsonl":"奇迹农场运行诊断.txt");startActivityForResult(intent,request);}
    @Override protected void onSaveInstanceState(Bundle saved){if(root==null){super.onSaveInstanceState(saved);return;}rememberScroll();saved.putInt("ui_page",page);for(int i=0;i<4;i++)saved.putInt("ui_scroll_"+i,scrollY[i]);saved.putString("ui_display_plant",displayId);super.onSaveInstanceState(saved);}
    @Override protected void onResume(){super.onResume();if(redirecting)return;foreground=true;if(MonitorService.instance!=null)MonitorService.instance.settingsPageChanged(true);lastRuleListSig="";lastStepListSig="";lastOverviewRuleSig="";lastOverviewReadingSig="";handler.removeCallbacks(refresh);handler.post(refresh);}
    @Override protected void onPause(){if(root!=null){rememberScroll();persistNavigation();foreground=false;if(MonitorService.instance!=null)MonitorService.instance.settingsPageChanged(false);}handler.removeCallbacks(refresh);super.onPause();}
    @Override protected void onDestroy(){if(appearanceDialog!=null)appearanceDialog.dismiss();if(guideDialog!=null)guideDialog.dismiss();if(roleDialog!=null)roleDialog.dismiss();handler.removeCallbacksAndMessages(null);super.onDestroy();}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if((request==22||request==23)&&result==RESULT_OK&&data!=null)new Thread(()->{try(OutputStream out=getContentResolver().openOutputStream(data.getData())){if(out==null)throw new IOException("无法打开导出目标");if(request==23)RuntimeDiagnostics.export(this,out);else try(InputStream in=openFileInput("observations.jsonl")){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);}handler.post(()->notice("记录已导出"));}catch(Exception e){handler.post(()->notice("暂无记录或导出未完成"));}},"export-records").start();}
}

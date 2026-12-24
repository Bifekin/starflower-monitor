package com.starflower.monitor;

import android.app.*;
import android.content.*;
import android.graphics.Rect;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;

/**
 * Dedicated standalone workbench UI for the Auto Tool Crafting module.
 * Kept completely separate from MainActivity (Fruit Monitor) for clean, clutter-free operation.
 */
public final class CraftActivity extends ThemeActivity {
    private final Handler handler=new Handler(Looper.getMainLooper());
    private CraftSettings settings;

    private TextView serviceBadge,targetTitle,targetMeta,runtimeStatus,advancedHeader,calibrationStatus;
    private Button resetToCraftQuick;
    private Switch enabledSwitch,coexistSwitch,collectFirstSwitch;
    private LinearLayout categoryRow,specRow,catalogList,advancedBody,stepList;
    private boolean syncing=false,advancedOpen=false,destroyed=false;
    private String selectedCategory=CraftCatalog.CAT_ALL,selectedSpec="all";
    private String lastListSig="",lastStepSig="";
    private final Runnable ticker=new Runnable(){public void run(){if(!destroyed){refreshLive();handler.postDelayed(this,1000);}}};

    private int dp(float n){return AppTheme.dp(this,n);}
    private TextView text(LinearLayout p,String v,int size,int color,boolean bold){
        TextView t=AppTheme.text(this,v,size,color,bold);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(5);lp.bottomMargin=dp(3);
        p.addView(t,lp);
        return t;
    }
    private LinearLayout row(LinearLayout p){
        LinearLayout r=new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        p.addView(r,new LinearLayout.LayoutParams(-1,-2));
        return r;
    }
    private Button rowButton(LinearLayout p,String label,boolean primary,Runnable action){
        Button b=AppTheme.button(this,label,primary);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(42),1);
        lp.setMargins(dp(3),dp(8),dp(3),dp(2));
        p.addView(b,lp);
        b.setOnClickListener(v->action.run());
        return b;
    }
    private Switch toggle(LinearLayout parent,String label,boolean checked){
        Switch s=new Switch(this);
        s.setText(label);s.setTextSize(14);s.setTextColor(AppTheme.INK);s.setChecked(checked);
        int[][] states={new int[]{android.R.attr.state_checked},new int[]{}};
        s.setThumbTintList(new android.content.res.ColorStateList(states,new int[]{AppTheme.GREEN,0xffa9bbb0}));
        s.setTrackTintList(new android.content.res.ColorStateList(states,new int[]{0xffa9cfb7,0xffdce5df}));
        s.setPadding(0,dp(8),0,dp(6));
        parent.addView(s,new LinearLayout.LayoutParams(-1,dp(46)));
        return s;
    }
    private void toast(String msg){if(msg!=null&&!msg.isEmpty())Toast.makeText(this,msg,Toast.LENGTH_SHORT).show();}

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        settings=new CraftSettings(this);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        LinearLayout root=AppTheme.column(this);
        root.setBackgroundColor(AppTheme.BG);
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v,i)->{
            android.graphics.Insets s=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            root.setPadding(dp(16)+s.left,s.top,dp(16)+s.right,s.bottom);
            return i;
        });

        // Header bar
        LinearLayout header=row(root);
        header.setPadding(0,dp(10),0,dp(10));
        Button back=AppTheme.button(this,"返回",false);
        header.addView(back,new LinearLayout.LayoutParams(dp(68),dp(40)));
        back.setOnClickListener(v->finish());

        LinearLayout titleCol=AppTheme.column(this);
        LinearLayout.LayoutParams titleLp=new LinearLayout.LayoutParams(0,-2,1);
        titleLp.leftMargin=dp(12);
        header.addView(titleCol,titleLp);
        titleCol.addView(AppTheme.text(this,"自动加工工坊",21,AppTheme.INK,true));
        DeviceProfile dpProfile=DeviceProfile.current();
        String subTitle=dpProfile!=null?("适配专版："+dpProfile.label+" ("+dpProfile.width+"×"+dpProfile.height+") · 6 重安全校验"):"独立加工模块 · 6 重防误点安全校验";
        titleCol.addView(AppTheme.text(this,subTitle,12,AppTheme.MUTED,false));

        serviceBadge=AppTheme.text(this,"未连接",12,AppTheme.GREEN,true);
        serviceBadge.setPadding(dp(10),dp(7),dp(10),dp(7));
        serviceBadge.setBackground(AppTheme.shape(this,AppTheme.SOFT,0,12));
        header.addView(serviceBadge);

        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(false);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout body=AppTheme.column(this);
        scroll.addView(body,new android.widget.FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_HORIZONTAL));
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            android.widget.FrameLayout.LayoutParams lp=(android.widget.FrameLayout.LayoutParams)body.getLayoutParams();
            int w=Math.min(dp(860),r-l);
            if(w>0&&lp.width!=w){lp.width=w;body.setLayoutParams(lp);}
        });

        // Card 1: Clean main control console
        LinearLayout console=AppTheme.card(body,null,null);
        LinearLayout targetBox=AppTheme.column(this);
        targetBox.setPadding(dp(14),dp(12),dp(14),dp(12));
        targetBox.setBackground(AppTheme.shape(this,AppTheme.SOFT,0,14));
        console.addView(targetBox,new LinearLayout.LayoutParams(-1,-2));
        targetTitle=AppTheme.text(this,"",17,AppTheme.GREEN,true);
        targetBox.addView(targetTitle);
        targetMeta=AppTheme.text(this,"",12,AppTheme.INK,false);
        targetMeta.setPadding(0,dp(4),0,0);
        targetBox.addView(targetMeta);
        runtimeStatus=AppTheme.text(this,"",12,AppTheme.MUTED,false);
        runtimeStatus.setPadding(0,dp(4),0,0);
        targetBox.addView(runtimeStatus);

        resetToCraftQuick=AppTheme.button(this,"重置为立即制作（跳过待领取）",false);
        resetToCraftQuick.setTextSize(12);
        resetToCraftQuick.setMinimumHeight(dp(34));
        LinearLayout.LayoutParams resetLp=new LinearLayout.LayoutParams(-1,dp(34));
        resetLp.topMargin=dp(8);
        targetBox.addView(resetToCraftQuick,resetLp);
        resetToCraftQuick.setOnClickListener(v->{
            settings.resetTimer(false);
            settings.setStatus("已重置：下次启动立即执行制作");
            toast("已重置为立即制作");
            refreshLive();
        });

        enabledSwitch=toggle(console,"启用自动加工模块",settings.enabled());
        coexistSwitch=toggle(console,"与大果监测并行协同（到期自动插队）",settings.coexistWithFruit());
        enabledSwitch.setOnCheckedChangeListener((v,on)->{
            if(syncing)return;
            settings.setEnabled(on);
            stopIfRunning("自动加工模块开关已更新");
            refreshAll();
        });
        coexistSwitch.setOnCheckedChangeListener((v,on)->{
            if(syncing)return;
            settings.setCoexistWithFruit(on);
            stopIfRunning("协同策略已更新");
            refreshAll();
        });

        LinearLayout mainBtns=row(console);
        rowButton(mainBtns,"开始运行",true,this::startCraft);
        Button stopBtn=rowButton(mainBtns,"停止",false,()->{
            MonitorService svc=MonitorService.instance;
            if(svc!=null)svc.stopMonitor("已停止");
            refreshLive();
        });
        stopBtn.setTextColor(AppTheme.RED);
        rowButton(mainBtns,"悬浮标定",false,()->launchCalibration(null));

        // Card 2: Built-in tool picker (21 irrigation + Event Spray Gun 3-material picker + Lightning/Meteor Wands)
        LinearLayout catalogCard=AppTheme.card(body,"选择要加工的工具","已内置 21 种灌溉器 + 活动喷枪（支持自选催熟/营养/超能原料）+ 雷击/流星魔杖，自动适配顶部 3 槽位活动道具出现与消失。");
        categoryRow=row(catalogCard);
        LinearLayout.LayoutParams catLp=(LinearLayout.LayoutParams)categoryRow.getLayoutParams();
        catLp.topMargin=dp(8);catLp.bottomMargin=dp(4);
        specRow=row(catalogCard);
        LinearLayout.LayoutParams specLp=(LinearLayout.LayoutParams)specRow.getLayoutParams();
        specLp.bottomMargin=dp(8);

        catalogList=AppTheme.column(this);
        catalogCard.addView(catalogList,new LinearLayout.LayoutParams(-1,-2));

        LinearLayout toolActions=row(catalogCard);
        rowButton(toolActions,"＋ 添加自定义工具",false,()->openPresetDialog(null));
        rowButton(toolActions,"编辑当前参数",false,()->openPresetDialog(settings.activePreset()));

        // Card 3: Collapsible advanced settings, test runs & 12-step calibration checklist
        LinearLayout advCard=AppTheme.card(body,null,null);
        advancedHeader=AppTheme.text(this,"▸ 高级设置、标定步骤与单次测试",15,AppTheme.INK,true);
        advancedHeader.setPadding(0,dp(4),0,dp(4));
        advCard.addView(advancedHeader,new LinearLayout.LayoutParams(-1,-2));
        advancedBody=AppTheme.column(this);
        advancedBody.setVisibility(View.GONE);
        advCard.addView(advancedBody,new LinearLayout.LayoutParams(-1,-2));
        advancedHeader.setOnClickListener(v->{
            advancedOpen=!advancedOpen;
            advancedBody.setVisibility(advancedOpen?View.VISIBLE:View.GONE);
            refreshAdvancedHeader();
        });

        collectFirstSwitch=toggle(advancedBody,"首次启动先去领取已有成品",settings.startWithCollect());
        collectFirstSwitch.setOnCheckedChangeListener((v,on)->{
            if(syncing)return;
            settings.setStartWithCollect(on);
            if(settings.nextDueAt()==0)settings.saveRuntimeState(on?CraftSettings.PHASE_COLLECT:CraftSettings.PHASE_CRAFT,0,settings.completedRounds());
            refreshLive();
        });

        LinearLayout testRow=row(advancedBody);
        rowButton(testRow,"试跑一次制作（3秒）",false,()->launchTest(false));
        rowButton(testRow,"试跑一次领取（3秒）",false,()->launchTest(true));
        LinearLayout timerRow=row(advancedBody);
        rowButton(timerRow,"重置为立即制作",false,()->{
            settings.resetTimer(false);
            settings.setStatus("已重置：下次启动立即执行制作");
            toast("已重置为立即制作");
            refreshLive();
        });
        rowButton(timerRow,"设为立即领取",false,()->{
            settings.resetTimer(true);
            settings.setStatus("已设为立即领取");
            toast("已设为立即领取");
            refreshLive();
        });

        calibrationStatus=text(advancedBody,"",13,AppTheme.GREEN,true);
        if(dpProfile!=null){
            Button loadProfile=AppTheme.button(this,"一键载入 "+dpProfile.label+" 默认标定（"+dpProfile.width+"×"+dpProfile.height+"）",false);
            loadProfile.setTextColor(AppTheme.GREEN);
            LinearLayout.LayoutParams lpProf=new LinearLayout.LayoutParams(-1,dp(42));
            lpProf.topMargin=dp(6);lpProf.bottomMargin=dp(6);
            advancedBody.addView(loadProfile,lpProf);
            loadProfile.setOnClickListener(v->{
                try{
                    settings.applyDeviceProfile(dpProfile);
                    lastStepSig="";
                    refreshAll();
                    toast("已恢复 "+dpProfile.label+" 默认标定");
                }catch(Exception e){toast("载入失败："+e.getMessage());}
            });
        }
        stepList=AppTheme.column(this);
        advancedBody.addView(stepList,new LinearLayout.LayoutParams(-1,-2));
        Button clearCal=AppTheme.button(this,"清空全部脚本标定",false);
        clearCal.setTextColor(AppTheme.RED);
        LinearLayout.LayoutParams clearLp=new LinearLayout.LayoutParams(-1,dp(42));
        clearLp.topMargin=dp(10);
        advancedBody.addView(clearCal,clearLp);
        clearCal.setOnClickListener(v->confirmClearCalibration());

        text(body,"安全防线：每步点击前均做 OCR 界面核验；放料后同步校验「确定提交」变黄及「材料」数量齐全，缺料或弹窗异常时立即退出并暂停，绝不误触仓库、背包或出售界面。",12,AppTheme.MUTED,false).setPadding(dp(4),0,dp(4),dp(24));

        buildFilterChips();
        refreshAll();
    }

    private void buildFilterChips(){
        categoryRow.removeAllViews();
        String[][] cats={
            {CraftCatalog.CAT_ALL,"全部"},
            {CraftCatalog.CAT_SPECIAL,"特殊"},
            {CraftCatalog.CAT_RIPEN,"催熟"},
            {CraftCatalog.CAT_NUTRI,"营养"},
            {CraftCatalog.CAT_SUPER,"超能"},
            {CraftCatalog.CAT_CUSTOM,"自定"}
        };
        for(String[] c:cats){
            boolean active=c[0].equals(selectedCategory);
            Button chip=AppTheme.button(this,c[1],active);
            chip.setTextSize(11);chip.setMinimumHeight(dp(34));chip.setPadding(dp(2),0,dp(2),0);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(34),1);
            lp.setMargins(dp(2),0,dp(2),0);
            categoryRow.addView(chip,lp);
            chip.setOnClickListener(v->{selectedCategory=c[0];lastListSig="";buildFilterChips();renderCatalog();});
        }

        specRow.removeAllViews();
        if(CraftCatalog.CAT_CUSTOM.equals(selectedCategory)||CraftCatalog.CAT_SPECIAL.equals(selectedCategory)){specRow.setVisibility(View.GONE);return;}
        specRow.setVisibility(View.VISIBLE);
        String[][] specs={{"all","全部规格"},{"3小时","3小时"},{"9小时","9小时"},{"1小时","1小时"}};
        for(String[] s:specs){
            boolean active=s[0].equals(selectedSpec);
            Button chip=AppTheme.button(this,s[1],active);
            chip.setTextSize(11);chip.setMinimumHeight(dp(30));chip.setPadding(dp(4),0,dp(4),0);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(30),1);
            lp.setMargins(dp(2),0,dp(2),0);
            specRow.addView(chip,lp);
            chip.setOnClickListener(v->{selectedSpec=s[0];lastListSig="";buildFilterChips();renderCatalog();});
        }
    }

    private void refreshAll(){
        refreshLive();
        renderCatalog();
        renderSteps();
    }

    private void refreshLive(){
        if(destroyed||serviceBadge==null)return;
        MonitorService svc=MonitorService.instance;
        boolean connected=svc!=null&&svc.isConnected(),running=connected&&svc.isMonitoring();
        serviceBadge.setText(connected?(running?"运行中":"已连接"):"未连接");
        serviceBadge.setTextColor(connected?AppTheme.GREEN:AppTheme.RED);

        syncing=true;
        if(enabledSwitch.isChecked()!=settings.enabled())enabledSwitch.setChecked(settings.enabled());
        if(coexistSwitch.isChecked()!=settings.coexistWithFruit())coexistSwitch.setChecked(settings.coexistWithFruit());
        if(collectFirstSwitch.isChecked()!=settings.startWithCollect())collectFirstSwitch.setChecked(settings.startWithCollect());
        syncing=false;

        CraftPreset active=settings.activePreset();
        CraftCatalog.Entry entry=CraftCatalog.find(active.id);
        targetTitle.setText("当前目标："+active.displayName());
        targetMeta.setText("制作等待："+active.durationLabel()+(entry!=null?" · 材料："+entry.materialHint:" · 自定义方案")+(active.repeatCount==0?" · 循环":" · 共"+active.repeatCount+"轮"));
        runtimeStatus.setText("状态："+settings.countdownText(System.currentTimeMillis())+"\n最近："+settings.lastStatus()+"（已完成 "+settings.completedRounds()+" 轮）");
        if(resetToCraftQuick!=null){
            resetToCraftQuick.setVisibility(CraftSettings.PHASE_COLLECT.equals(settings.phase())?View.VISIBLE:View.GONE);
        }

        calibrationStatus.setText(settings.calibrationSummary());
        calibrationStatus.setTextColor(settings.ready()?AppTheme.GREEN:AppTheme.RED);
        refreshAdvancedHeader();
        renderSteps();
    }

    private void refreshAdvancedHeader(){
        String arrow=advancedOpen?"▾ ":"▸ ";
        String readyTag=settings.ready()?"标定已就绪":"待补齐标定";
        advancedHeader.setText(arrow+"高级设置、标定与测试（"+readyTag+"）");
    }

    private void renderCatalog(){
        CraftPreset active=settings.activePreset();
        List<CraftPreset> customs=settings.customPresets();
        String sig=selectedCategory+"|"+selectedSpec+"|"+active.id+"|"+customs.size();
        if(sig.equals(lastListSig))return;
        lastListSig=sig;
        catalogList.removeAllViews();

        if(CraftCatalog.CAT_CUSTOM.equals(selectedCategory)){
            if(customs.isEmpty()){
                text(catalogList,"暂无自定义工具。如需添加季节活动道具或特殊方案，点下方「＋ 添加自定义工具」。",13,AppTheme.MUTED,false);
                return;
            }
            for(CraftPreset p:customs){
                addToolRow(p.displayName(),p.variantTag.isEmpty()?"自定":p.variantTag,"等待 "+p.durationLabel()+" · "+(CraftPreset.MODE_OCR.equals(p.locateMode)?"OCR":"坐标"),
                    p.id.equals(active.id),()->{
                        settings.selectPreset(p.id);
                        stopIfRunning("已切换加工工具："+p.displayName());
                        toast("已选中 "+p.displayName());
                        lastListSig="";refreshAll();
                    },()->confirmDeletePreset(p));
            }
            return;
        }

        int shown=0;
        boolean showSpecial=(CraftCatalog.CAT_ALL.equals(selectedCategory)&&"all".equals(selectedSpec))||CraftCatalog.CAT_SPECIAL.equals(selectedCategory);
        if(showSpecial){
            addEventSpraySelectorCard(active);
            shown++;
            for(CraftCatalog.Entry w:CraftCatalog.WANDS){
                shown++;
                boolean isSelected=w.id.equals(active.id);
                String meta="耗时 "+w.craftDurationLabel()+" · "+w.materialHint;
                addToolRow(w.name,"魔杖",meta,isSelected,()->{
                    settings.selectCatalogEntry(w);
                    stopIfRunning("已切换加工工具："+w.displayName());
                    toast("已切换为 "+w.displayName()+"（耗时 "+w.craftDurationLabel()+"）");
                    lastListSig="";refreshAll();
                },null);
            }
        }
        if(!CraftCatalog.CAT_SPECIAL.equals(selectedCategory)){
            for(CraftCatalog.Entry e:CraftCatalog.ALL){
                if(CraftCatalog.CAT_SPECIAL.equals(e.category))continue;
                if(!CraftCatalog.CAT_ALL.equals(selectedCategory)&&!e.category.equals(selectedCategory))continue;
                if(!"all".equals(selectedSpec)&&!e.variantTag.equals(selectedSpec))continue;
                shown++;
                boolean isSelected=e.id.equals(active.id);
                String meta="耗时 "+e.craftDurationLabel()+" · "+e.materialHint;
                addToolRow(e.name,e.variantTag,meta,isSelected,()->{
                    settings.selectCatalogEntry(e);
                    stopIfRunning("已切换加工工具："+e.displayName());
                    toast("已切换为 "+e.displayName()+"（耗时 "+e.craftDurationLabel()+"）");
                    lastListSig="";refreshAll();
                },null);
            }
        }
        if(shown==0)text(catalogList,"该筛选条件下暂无工具，请切换分类或规格。",13,AppTheme.MUTED,false);
    }

    /** Dedicated interactive card for seasonal Event Spray Gun (<xx>喷枪) with inline 催熟 / 营养 / 超能 raw-material selector. */
    private void addEventSpraySelectorCard(CraftPreset active){
        CraftCatalog.Entry activeEvent=CraftCatalog.isEventSprayId(active.id)?CraftCatalog.find(active.id):null;
        boolean selected=activeEvent!=null;

        LinearLayout card=AppTheme.column(this);
        card.setPadding(dp(11),dp(10),dp(11),dp(10));
        card.setBackground(AppTheme.shape(this,selected?AppTheme.SOFT:AppTheme.BG,selected?AppTheme.GREEN:AppTheme.LINE,12));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(6);
        catalogList.addView(card,lp);

        LinearLayout top=new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(top,new LinearLayout.LayoutParams(-1,-2));

        TextView badge=AppTheme.text(this,"活动",11,AppTheme.readingColor(0xffb45309),true);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(6),dp(4),dp(6),dp(4));
        badge.setBackground(AppTheme.shape(this,AppTheme.WHITE,AppTheme.LINE,8));
        top.addView(badge,new LinearLayout.LayoutParams(dp(48),-2));

        LinearLayout titleCol=AppTheme.column(this);
        LinearLayout.LayoutParams tlp=new LinearLayout.LayoutParams(0,-2,1);
        tlp.leftMargin=dp(10);tlp.rightMargin=dp(6);
        top.addView(titleCol,tlp);
        titleCol.addView(AppTheme.text(this,"活动喷枪（自动识别 <xx>喷枪）",14,selected?AppTheme.GREEN:AppTheme.INK,true));
        String subText=selected
            ?("当前原料："+activeEvent.variantTag+" · 耗时 2小时 · "+activeEvent.materialHint)
            :"耗时 2小时 · 自动识别顶部前 3 槽「活动」喷枪（不限名称/图标），未开放时自动安全暂停";
        TextView sub=AppTheme.text(this,subText,11,AppTheme.MUTED,false);
        sub.setPadding(0,dp(2),0,0);
        titleCol.addView(sub);

        TextView state=AppTheme.text(this,selected?"✓ 当前":"选原料",12,selected?AppTheme.GREEN:AppTheme.MUTED,selected);
        top.addView(state);

        LinearLayout matRow=row(card);
        LinearLayout.LayoutParams mlp=(LinearLayout.LayoutParams)matRow.getLayoutParams();
        mlp.topMargin=dp(8);mlp.bottomMargin=0;
        for(CraftCatalog.Entry ev:CraftCatalog.EVENT_SPRAYS){
            boolean matActive=ev.id.equals(active.id);
            Button btn=AppTheme.button(this,ev.variantTag,matActive);
            btn.setTextSize(12);btn.setMinimumHeight(dp(34));btn.setPadding(dp(4),0,dp(4),0);
            LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,dp(34),1);
            blp.setMargins(dp(3),0,dp(3),0);
            matRow.addView(btn,blp);
            btn.setOnClickListener(v->{
                settings.selectCatalogEntry(ev);
                stopIfRunning("已切换活动喷枪原料："+ev.variantTag);
                toast("已切换为 活动喷枪（"+ev.variantTag+"）");
                lastListSig="";refreshAll();
            });
        }
    }

    private void addToolRow(String name,String badgeText,String meta,boolean selected,Runnable onSelect,Runnable onDelete){
        LinearLayout item=new LinearLayout(this);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(dp(10),dp(9),dp(10),dp(9));
        item.setBackground(AppTheme.shape(this,selected?AppTheme.SOFT:AppTheme.BG,selected?AppTheme.GREEN:0,12));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(6);
        catalogList.addView(item,lp);
        item.setOnClickListener(v->onSelect.run());

        int badgeColor="9小时".equals(badgeText)?AppTheme.readingColor(0xff713e9d):"3小时".equals(badgeText)?AppTheme.readingColor(0xff1565c0):"魔杖".equals(badgeText)?AppTheme.readingColor(0xffb45309):AppTheme.GREEN;
        TextView pill=AppTheme.text(this,badgeText,11,badgeColor,true);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(6),dp(4),dp(6),dp(4));
        pill.setBackground(AppTheme.shape(this,AppTheme.WHITE,AppTheme.LINE,8));
        item.addView(pill,new LinearLayout.LayoutParams(dp(48),-2));

        LinearLayout col=AppTheme.column(this);
        LinearLayout.LayoutParams colLp=new LinearLayout.LayoutParams(0,-2,1);
        colLp.leftMargin=dp(10);colLp.rightMargin=dp(6);
        item.addView(col,colLp);
        col.addView(AppTheme.text(this,name,14,selected?AppTheme.GREEN:AppTheme.INK,true));
        TextView sub=AppTheme.text(this,meta,11,AppTheme.MUTED,false);
        sub.setPadding(0,dp(2),0,0);
        col.addView(sub);

        if(onDelete!=null){
            Button del=AppTheme.button(this,"删",false);
            del.setTextColor(AppTheme.RED);del.setTextSize(11);del.setMinimumHeight(dp(32));del.setPadding(dp(6),0,dp(6),0);
            LinearLayout.LayoutParams dlp=new LinearLayout.LayoutParams(dp(36),dp(32));dlp.rightMargin=dp(4);
            item.addView(del,dlp);
            del.setOnClickListener(v->onDelete.run());
        }

        TextView action=AppTheme.text(this,selected?"✓ 当前":"选择",12,selected?AppTheme.GREEN:AppTheme.MUTED,selected);
        action.setPadding(dp(6),dp(4),dp(6),dp(4));
        item.addView(action);
    }

    private void renderSteps(){
        CraftPreset active=settings.activePreset();
        String sig=active.locateMode+"|"+settings.p.getString("regions","{}");
        if(sig.equals(lastStepSig))return;
        lastStepSig=sig;
        stepList.removeAllViews();
        Map<String,Rect> regions=settings.regions();
        for(CraftStep step:CraftStep.ALL){
            boolean done=regions.containsKey(step.key);
            boolean req=CraftStep.requiredFor(step,active);
            LinearLayout item=new LinearLayout(this);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(8),dp(6),dp(8),dp(6));
            item.setBackground(AppTheme.shape(this,AppTheme.BG,0,10));
            LinearLayout.LayoutParams rowLp=new LinearLayout.LayoutParams(-1,-2);
            rowLp.topMargin=dp(5);
            stepList.addView(item,rowLp);

            LinearLayout info=AppTheme.column(this);
            item.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            info.addView(AppTheme.text(this,(done?"✓ ":req?"● ":"○ ")+step.title,13,done?AppTheme.GREEN:req?AppTheme.INK:AppTheme.MUTED,true));
            Rect r=regions.get(step.key);
            String detail=done?(step.kind==CraftStep.Kind.BOX?"已框选 "+r.width()+"×"+r.height():"已选点 ("+r.centerX()+", "+r.centerY()+")"):(req?"必填 · ":"可选 · ")+step.guide;
            TextView sub=AppTheme.text(this,detail,11,AppTheme.MUTED,false);
            sub.setPadding(0,dp(2),0,0);
            info.addView(sub);

            Button pickOne=AppTheme.button(this,done?"重标":"标定",false);
            pickOne.setTextSize(11);pickOne.setMinimumHeight(dp(32));pickOne.setPadding(dp(6),0,dp(6),0);
            pickOne.setOnClickListener(v->launchCalibration(step.key));
            item.addView(pickOne,new LinearLayout.LayoutParams(dp(54),dp(32)));
        }
    }

    private void startCraft(){
        if(!settings.enabled()){settings.setEnabled(true);refreshLive();}
        if(!settings.ready()){toast("请先完成标定："+settings.calibrationSummary());return;}
        MonitorService svc=MonitorService.instance;
        if(svc==null||!svc.isConnected()){toast("请先到首页「设置」开启无障碍服务");return;}
        svc.requestDelayedStart(4000);
        toast("请在 4 秒内切回游戏，自动加工即将启动");
    }

    private void launchCalibration(String stepKey){
        MonitorService svc=MonitorService.instance;
        if(svc==null||!svc.isConnected()){toast("请先到首页「设置」开启无障碍服务");return;}
        svc.requestCraftCalibration(3000,stepKey);
        toast("请在 3 秒内切回游戏，悬浮标定条将自动出现");
    }

    private void launchTest(boolean collectOnly){
        MonitorService svc=MonitorService.instance;
        if(svc==null||!svc.isConnected()){toast("请先到首页「设置」开启无障碍服务");return;}
        if(!settings.ready()){toast("请先完成脚本必填标定");return;}
        svc.runCraftTest(collectOnly,3000);
        toast("请在 3 秒内切回游戏，即将执行单次"+(collectOnly?"领取":"制作")+"测试");
    }

    private void stopIfRunning(String reason){
        MonitorService svc=MonitorService.instance;
        if(svc!=null&&svc.isMonitoring())svc.stopMonitor(reason);
    }

    private void confirmDeletePreset(CraftPreset target){
        new AlertDialog.Builder(this)
            .setTitle("删除自定义工具？")
            .setMessage("删除「"+target.displayName()+"」？")
            .setNegativeButton("取消",null)
            .setPositiveButton("删除",(d,w)->{
                try{settings.deletePreset(target.id);lastListSig="";refreshAll();toast("已删除");}
                catch(Exception e){toast(e.getMessage());}
            }).show();
    }

    private void confirmClearCalibration(){
        new AlertDialog.Builder(this)
            .setTitle("清空脚本标定？")
            .setMessage("将清除自动加工的全部点击点与列表区域标定，工具选择保留。")
            .setNegativeButton("取消",null)
            .setPositiveButton("清空",(d,w)->{
                stopIfRunning("脚本标定已清空");
                settings.clearRegions();
                lastStepSig="";refreshAll();
                toast("已清空脚本标定");
            }).show();
    }

    private void openPresetDialog(CraftPreset original){
        LinearLayout form=AppTheme.column(this);
        form.setPadding(dp(18),dp(10),dp(18),dp(12));
        ScrollView scroll=new ScrollView(this);
        scroll.addView(form);

        EditText nameEdit=field(form,"工具名称",original==null?"":original.name,"例如：初级催熟灌溉器",InputType.TYPE_CLASS_TEXT);
        EditText variantEdit=field(form,"图标右上角规格标签（如 3小时 / 9小时 / 1小时，无则留空）",original==null?"3小时":original.variantTag,"例如：3小时",InputType.TYPE_CLASS_TEXT);
        EditText kwEdit=field(form,"OCR 关键词（留空则按名称查找）",original==null?"":original.ocrKeyword,"可选，逗号分隔",InputType.TYPE_CLASS_TEXT);
        EditText durEdit=field(form,"制作等待时长（分钟，建议比游戏耗时 +1 分钟）",String.valueOf(original==null?31:original.durationMinutes),"31",InputType.TYPE_CLASS_NUMBER);
        LinearLayout quickDur=row(form);
        for(int mins:new int[]{31,61,121}){
            rowButton(quickDur,mins==31?"30分+1":mins==61?"1时+1":"2时+1",false,()->durEdit.setText(String.valueOf(mins)));
        }
        AppTheme.label(form,"定位方式");
        Spinner modeSpin=AppTheme.picker(form,Arrays.asList("OCR 自动找工具名+规格并点「准备」（推荐）","纯坐标 + 固定下拉次数"));
        modeSpin.setSelection(original!=null&&CraftPreset.MODE_COORD.equals(original.locateMode)?1:0);
        EditText maxSwipeEdit=field(form,"最大下拉次数（默认 14，确保直达列表底部）",String.valueOf(original==null?14:original.maxSwipes),"14",InputType.TYPE_CLASS_NUMBER);
        EditText fixedSwipeEdit=field(form,"纯坐标固定下拉次数",String.valueOf(original==null?3:original.fixedSwipes),"3",InputType.TYPE_CLASS_NUMBER);
        EditText repeatEdit=field(form,"循环次数（0 表示无限循环）",String.valueOf(original==null?0:original.repeatCount),"0",InputType.TYPE_CLASS_NUMBER);
        EditText stepDelayEdit=field(form,"步间等待（毫秒，默认 1000）",String.valueOf(original==null?1000:original.stepDelayMs),"1000",InputType.TYPE_CLASS_NUMBER);
        EditText travelDelayEdit=field(form,"弹射飞行等待（毫秒，默认 3600）",String.valueOf(original==null?3600:original.travelDelayMs),"3600",InputType.TYPE_CLASS_NUMBER);
        CheckBox reenterBox=new CheckBox(this);
        AppTheme.check(reenterBox);
        reenterBox.setText("领取后重新「回家复位 → 弹射 → 加工商店」再制作（防大风偏移）");
        reenterBox.setChecked(original==null||original.reenterAfterCollect);
        form.addView(reenterBox);
        TextView error=text(form,"",12,AppTheme.RED,false);

        AlertDialog dialog=new AlertDialog.Builder(this)
            .setTitle(original==null?"添加自定义工具":"编辑工具参数")
            .setView(scroll)
            .setNegativeButton("取消",null)
            .setPositiveButton("保存",null)
            .create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                CraftPreset next=new CraftPreset(
                    original==null?CraftPreset.newId():original.id,
                    nameEdit.getText().toString(),
                    variantEdit.getText().toString(),
                    kwEdit.getText().toString(),
                    Integer.parseInt(durEdit.getText().toString().trim()),
                    modeSpin.getSelectedItemPosition()==1?CraftPreset.MODE_COORD:CraftPreset.MODE_OCR,
                    Integer.parseInt(maxSwipeEdit.getText().toString().trim()),
                    Integer.parseInt(fixedSwipeEdit.getText().toString().trim()),
                    Integer.parseInt(repeatEdit.getText().toString().trim()),
                    Integer.parseInt(stepDelayEdit.getText().toString().trim()),
                    Integer.parseInt(travelDelayEdit.getText().toString().trim()),
                    reenterBox.isChecked()
                );
                settings.savePreset(next);
                stopIfRunning("工具方案已更新");
                dialog.dismiss();
                lastListSig="";refreshAll();
                toast("已保存「"+next.displayName()+"」");
            }catch(NumberFormatException nfe){error.setText("请填写有效的整数");}
            catch(Exception ex){error.setText(ex.getMessage()==null?"保存失败":ex.getMessage());}
        }));
        dialog.show();
    }

    private EditText field(LinearLayout parent,String label,String value,String hint,int inputType){
        AppTheme.label(parent,label);
        EditText e=new EditText(this);
        e.setSingleLine(true);e.setInputType(inputType);e.setText(value);e.setHint(hint);
        AppTheme.editor(e);
        parent.addView(e,new LinearLayout.LayoutParams(-1,dp(46)));
        return e;
    }

    @Override protected void onResume(){
        super.onResume();
        MainActivity.foreground=true;
        if(MonitorService.instance!=null)MonitorService.instance.settingsPageChanged(true);
        lastListSig="";lastStepSig="";
        refreshAll();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    @Override protected void onPause(){
        handler.removeCallbacks(ticker);
        MainActivity.foreground=false;
        if(MonitorService.instance!=null)MonitorService.instance.settingsPageChanged(false);
        super.onPause();
    }

    @Override protected void onDestroy(){
        destroyed=true;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}

package com.starflower.monitor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import java.util.*;
import org.json.JSONObject;

/**
 * Hardened stateful runner for Auto Tool Crafting with 6 OCR/color safety gates:
 * Gate 1: Verify "加工商店" appears after quick-eject before tapping (retries reset once if wind pushed player)
 * Gate 2: Verify "制作台 / 准备 / 耗时" appears before scrolling/clicking list
 * Gate 3: Row-aware OCR lookup (name + icon variant tag + skip seasonal 活动 rows) + auto duration read
 * Gate 4: Verify "一键放入" & "确定提交" before tapping; after put-all, verify yellow button AND no a<b in 材料 strip
 * Gate 5: Verify "制作物品 / 制作" confirmation modal (and forbid 仓库/出售/卖出) before tapping confirm
 * Gate 6: Verify confirmation modal closed after tapping confirm (catches insufficient coins / lag)
 */
public final class CraftRunner {
    public static final class Outcome {
        public final boolean finishedAll;
        public final boolean shouldReenterManagement;
        public final long nextDueWallMs;
        public Outcome(boolean finishedAll,boolean shouldReenterManagement,long nextDueWallMs){
            this.finishedAll=finishedAll;
            this.shouldReenterManagement=shouldReenterManagement;
            this.nextDueWallMs=nextDueWallMs;
        }
    }

    private final Context context;
    public CraftRunner(Context context){this.context=context.getApplicationContext();}

    public Outcome runScheduled(AutomationHost host,long token,boolean fruitCoexisting) throws Exception {
        CraftSettings cfg=new CraftSettings(context);
        if(!cfg.ready())throw new IllegalStateException("自动加工尚未完成标定："+cfg.calibrationSummary());
        CraftPreset preset=cfg.activePreset();
        Map<String,Rect> regions=cfg.regions();
        String pkg=cfg.game();
        verifyResolution(host,cfg,token,pkg);

        if(fruitCoexisting){
            exitPlantManagementIfOpen(host,token,pkg);
        }

        boolean didCollect=false;
        if(CraftSettings.PHASE_COLLECT.equals(cfg.phase())){
            runCollectPhase(host,cfg,preset,regions,token,pkg);
            didCollect=true;
            int done=cfg.completedRounds()+1;
            cfg.saveRuntimeState(CraftSettings.PHASE_CRAFT,0,done);
            CloudSync.craftAlert(context,"craft_done",preset.displayName(),
                "已领取 · "+preset.displayName(),
                "第 "+done+" 轮「"+preset.displayName()+"」已领取"+(preset.repeatCount>0&&done>=preset.repeatCount?"（全部完成）":"，准备续做下一轮"));
            Journal.append(context,new JSONObject()
                .put("module","craft").put("event","collect").put("tool",preset.displayName()).put("round",done));
            if(preset.repeatCount>0&&done>=preset.repeatCount){
                String msg="已完成设定的 "+done+" 轮「"+preset.displayName()+"」制作并领取，自动脚本已暂停";
                cfg.setStatus(msg);
                cfg.setEnabled(false);
                host.status("自动工具 · "+msg);
                host.notifyUser("自动加工已完成",msg);
                CloudSync.notifyUpdated(context);
                leaveShopIfNeeded(host,regions,preset,fruitCoexisting,token,pkg);
                return new Outcome(true,fruitCoexisting,0);
            }
        }

        boolean enterShop=!didCollect||preset.reenterAfterCollect;
        int actualMinutes=runCraftPhase(host,cfg,preset,regions,enterShop,token,pkg);
        long waitMs=actualMinutes*60_000L;
        long due=System.currentTimeMillis()+waitMs;
        cfg.saveRuntimeState(CraftSettings.PHASE_COLLECT,due,cfg.completedRounds());
        String clock=LogTime.at(due).substring(11);
        String msg="已开始制作「"+preset.displayName()+"」，预计 "+clock+" 领取（等 "+actualMinutes+" 分钟）";
        cfg.setStatus(msg);
        host.status("自动工具 · "+msg);
        CloudSync.notifyUpdated(context);
        Journal.append(context,new JSONObject()
            .put("module","craft").put("event","craft_started")
            .put("tool",preset.displayName()).put("duration_min",actualMinutes).put("next_collect_at",due));

        leaveShopIfNeeded(host,regions,preset,fruitCoexisting,token,pkg);
        return new Outcome(false,fruitCoexisting,due);
    }

    /** One-shot test run for user verification (collect only or craft only). */
    public void runTest(AutomationHost host,long token,boolean collectOnly) throws Exception {
        CraftSettings cfg=new CraftSettings(context);
        if(!cfg.ready())throw new IllegalStateException("自动加工尚未完成标定："+cfg.calibrationSummary());
        CraftPreset preset=cfg.activePreset();
        Map<String,Rect> regions=cfg.regions();
        String pkg=cfg.game();
        verifyResolution(host,cfg,token,pkg);
        if(collectOnly){
            runCollectPhase(host,cfg,preset,regions,token,pkg);
            cfg.setStatus("单次领取测试完成");
            host.status("自动工具 · 单次领取测试完成");
        }else{
            int actualMinutes=runCraftPhase(host,cfg,preset,regions,true,token,pkg);
            long due=System.currentTimeMillis()+actualMinutes*60_000L;
            cfg.saveRuntimeState(CraftSettings.PHASE_COLLECT,due,cfg.completedRounds());
            cfg.setStatus("单次制作测试成功（"+preset.displayName()+"），预计 "+LogTime.at(due).substring(11)+" 可领");
            host.status("自动工具 · 单次制作测试成功（"+preset.displayName()+"）");
        }
    }

    private void verifyResolution(AutomationHost host,CraftSettings cfg,long token,String pkg) throws Exception {
        host.checkActive(token,pkg);
        Bitmap frame=host.capture(token);
        try{
            if(frame.getWidth()!=cfg.width()||frame.getHeight()!=cfg.height()){
                throw new IllegalArgumentException("当前屏幕尺寸与脚本标定不一致（标定 "+cfg.width()+"×"+cfg.height()+"，当前 "+frame.getWidth()+"×"+frame.getHeight()+"），请切回原方向或重新标定");
            }
        }finally{frame.recycle();}
    }

    /**
     * Cleanly exit 植株管理 -> 门牌 -> 农场主界面 before running Craft Shop navigation
     * when 大果监测 and 自动加工 share the ordered Task Queue.
     */
    private void exitPlantManagementIfOpen(AutomationHost host,long token,String pkg) throws Exception {
        Rect backBtn=new FruitMonitorSettings(context).regions().get(FruitStep.MANAGE_EXIT.key);
        for(int step=0;step<2;step++){
            Bitmap frame=host.capture(token);
            boolean onMgmt=false,onSign=false;
            try{
                Rect titleRect=new Rect(0,0,Math.round(frame.getWidth()*0.40f),Math.round(frame.getHeight()*0.14f));
                Bitmap crop=FrameOps.crop(frame,titleRect);
                try{
                    List<PpOcr.Line> lines=host.ocr().lines(crop);
                    onMgmt=ScriptEngine.containsAny(lines,0.55,"植株管理");
                    onSign=ScriptEngine.containsAny(lines,0.55,"门牌");
                }finally{crop.recycle();}
                if(!onMgmt&&!onSign)return;
                Rect tapRect=backBtn!=null?backBtn:new Rect(
                    Math.round(frame.getWidth()*0.025f),Math.round(frame.getHeight()*0.038f),
                    Math.round(frame.getWidth()*0.055f),Math.round(frame.getHeight()*0.080f));
                host.status("任务队列 · 离开"+(onMgmt?"「植株管理」":"「门牌」")+"，切往加工商店…");
                host.tap(tapRect,token,pkg);
                host.sleep(850,token,pkg);
            }finally{
                if(!frame.isRecycled())frame.recycle();
            }
        }
    }

    /** Gate 1: Reset -> Quick Eject -> Verify "加工商店" visible -> Launch to Craft Shop. Retries once against wind. */
    private void navigateToShop(AutomationHost host,CraftPreset preset,Map<String,Rect> regions,long token,String pkg,String stage) throws Exception {
        Rect shopRect=regions.get(CraftStep.SHOP.key);
        for(int attempt=0;attempt<2;attempt++){
            ScriptEngine.tapStep(host,regions.get(CraftStep.RESET.key),"自动工具("+stage+") · ① 点击回家复位",preset.stepDelayMs+300,token,pkg);
            ScriptEngine.tapStep(host,regions.get(CraftStep.EJECT.key),"自动工具("+stage+") · ② 点击快速弹射",preset.stepDelayMs+200,token,pkg);
            if(verifyRegionContains(host,shopRect,160,55,token,"加工","商店")){
                ScriptEngine.tapStep(host,shopRect,"自动工具("+stage+") · ③ 确认「加工商店」并弹射",preset.travelDelayMs,token,pkg);
                return;
            }
            if(attempt==0)host.status("自动工具("+stage+") · 未确认「加工商店」入口，重新复位再试");
        }
        throw new ScriptEngine.SafetyAbortException("未检测到「发射器 → 加工商店」入口（可能存在弹窗遮挡或未回到农场），已安全中止避免误点");
    }

    private void runCollectPhase(AutomationHost host,CraftSettings cfg,CraftPreset preset,Map<String,Rect> regions,long token,String pkg) throws Exception {
        cfg.setStatus("正在前往加工商店领取「"+preset.displayName()+"」");
        navigateToShop(host,preset,regions,token,pkg,"领取");
        ScriptEngine.tapStep(host,regions.get(CraftStep.COLLECT.key),"自动工具(领取) · 点击获取工具",preset.stepDelayMs+400,token,pkg);
        Rect closePopup=regions.get(CraftStep.COLLECT_CONFIRM.key);
        if(closePopup!=null){
            ScriptEngine.tapStep(host,closePopup,"自动工具(领取) · 确认关闭领取弹窗",preset.stepDelayMs,token,pkg);
        }
    }

    private int runCraftPhase(AutomationHost host,CraftSettings cfg,CraftPreset preset,Map<String,Rect> regions,boolean enterShop,long token,String pkg) throws Exception {
        cfg.setStatus("正在制作「"+preset.displayName()+"」");
        if(enterShop){
            navigateToShop(host,preset,regions,token,pkg,"制作");
        }
        ScriptEngine.tapStep(host,regions.get(CraftStep.OPEN_BENCH.key),"自动工具(制作) · ④ 打开制作台",preset.stepDelayMs+350,token,pkg);

        Rect listArea=regions.get(CraftStep.LIST_AREA.key);
        int parsedCraftMins=-1;
        String discoveredTitle="";
        CraftCatalog.Entry catalogEntry=CraftCatalog.find(preset.id);
        boolean isEventSpray=catalogEntry!=null&&catalogEntry.isEventSpray();
        boolean skipEvents=catalogEntry!=null&&!isEventSpray;
        int expectedCraftMins=catalogEntry!=null?catalogEntry.craftMinutes:-1;
        if(CraftPreset.MODE_OCR.equals(preset.locateMode)){
            ScriptEngine.LocateResult loc;
            if(isEventSpray){
                loc=ScriptEngine.ocrFindAndTapEventSpray(
                    host,listArea,catalogEntry.eventSlotIndex,catalogEntry.eventMaterialKey,
                    preset.displayName(),Math.max(700,preset.stepDelayMs),token,pkg
                );
            }else{
                // Gate 2 + Gate 3 inside ocrFindAndTapCard (verifies 制作台, matches name+variant+duration, pre-checks 0/b, clicks row 准备)
                loc=ScriptEngine.ocrFindAndTapCard(
                    host,listArea,preset.effectiveKeyword(),preset.variantTag,skipEvents,expectedCraftMins,
                    DeviceProfile.minMaxSwipes(preset.maxSwipes),Math.max(700,preset.stepDelayMs),token,pkg
                );
            }
            parsedCraftMins=loc.parsedCraftMinutes;
            discoveredTitle=loc.discoveredTitle;
        }else{
            if(!verifyRegionContains(host,listArea,0,0,token,"准备","耗时","制作台")){
                throw new ScriptEngine.SafetyAbortException("未检测到「制作台」界面，已中止坐标操作避免误点");
            }
            Rect toolPoint=regions.get(CraftStep.TOOL_POINT.key);
            if(toolPoint==null)throw new IllegalArgumentException("纯坐标模式尚未标定「⑩ 固定准备按钮位置」");
            ScriptEngine.coordSwipeAndTap(host,listArea,preset.fixedSwipes,toolPoint,Math.max(700,preset.stepDelayMs),token,pkg);
        }

        // Gate 4A: Verify we are genuinely on the 「提交物品」 screen before tapping 一键放入!
        Rect putAllRect=regions.get(CraftStep.PUT_ALL.key);
        Rect submitRect=regions.get(CraftStep.SUBMIT.key);
        if(!verifySubmitScreen(host,putAllRect,submitRect,token)){
            throw new ScriptEngine.SafetyAbortException("未检测到「提交物品 / 一键放入 / 确定提交」界面，已安全中止避免误触其他界面");
        }

        ScriptEngine.tapStep(host,putAllRect,"自动工具(制作) · ⑥ 点击一键放入",preset.stepDelayMs+200,token,pkg);

        // Gate 4B: Dynamically locate 确定提交 (handles 2-row/3-row tray expansion on 2~3 material recipes!),
        // verify it turned yellow AND every material slot in "材料:" strip is filled (no a<b)!
        Rect liveSubmitRect;
        try{
            liveSubmitRect=verifyMaterialsComplete(host,submitRect,preset,token);
        }catch(ScriptEngine.InsufficientMaterialException missing){
            safeExitSubmitScreen(host,regions,token,pkg);
            throw missing;
        }

        ScriptEngine.tapStep(host,liveSubmitRect,"自动工具(制作) · ⑦ 点击确定提交",preset.stepDelayMs+400,token,pkg);

        // Gate 5: Verify the 「制作物品」 confirmation modal actually appeared (never blindly click confirm!)
        Rect confirmRect=regions.get(CraftStep.CONFIRM.key);
        try{
            verifyConfirmModal(host,confirmRect,preset,discoveredTitle,token);
        }catch(ScriptEngine.SafetyAbortException abort){
            if(abort.getMessage()!=null&&abort.getMessage().contains("可能材料未齐仅部分提交")){
                abandonPendingPrep(host,regions,token,pkg);
            }
            throw abort;
        }

        ScriptEngine.tapStep(host,confirmRect,"自动工具(制作) · ⑧ 确认制作",preset.stepDelayMs+500,token,pkg);

        // Gate 6: Verify confirmation modal closed (if still open, e.g., insufficient coins, report safely!)
        if(verifyRegionContains(host,confirmRect,170,55,token,"制作")){
            throw new ScriptEngine.SafetyAbortException("点击确认制作后弹窗未关闭（可能金币不足或网络延迟），请检查游戏画面");
        }

        // Prefer preset duration; if preset is built-in & OCR read exact craft minutes, use parsed + 1 min buffer.
        return parsedCraftMins>0&&CraftCatalog.find(preset.id)!=null?(parsedCraftMins+1):preset.durationMinutes;
    }

    /** UE4 UMG reference DPI scale factor relative to 1920x1080 (works across phones & 3:2/4:3/16:10 tablets). */
    static float uiScale(int width,int height){
        return Math.max(0.5f,Math.min(width/1920f,height/1080f));
    }

    private boolean verifyRegionContains(AutomationHost host,Rect centerOrBox,int padX,int padY,long token,String... phrases) throws Exception {
        Bitmap frame=host.capture(token);
        Bitmap crop=null;
        try{
            float scale=uiScale(frame.getWidth(),frame.getHeight());
            int sx=padX==0?0:Math.round(padX*scale);
            int sy=padY==0?0:Math.round(padY*scale);
            Rect r=sx==0&&sy==0?new Rect(centerOrBox):expand(centerOrBox,sx,sy,frame.getWidth(),frame.getHeight());
            crop=FrameOps.crop(frame,r);
            List<PpOcr.Line> lines=host.ocr().lines(crop);
            return ScriptEngine.containsAny(lines,0.52,phrases);
        }finally{
            if(crop!=null&&!crop.isRecycled())crop.recycle();
            if(frame!=null&&!frame.isRecycled())frame.recycle();
        }
    }

    private boolean verifySubmitScreen(AutomationHost host,Rect putAllRect,Rect submitRect,long token) throws Exception {
        Bitmap frame=host.capture(token);
        Bitmap putCrop=null,subCrop=null;
        try{
            float scale=uiScale(frame.getWidth(),frame.getHeight());
            int sx=Math.max(120,Math.round(180*scale));
            int sy=Math.max(45,Math.round(62*scale));
            putCrop=FrameOps.crop(frame,expand(putAllRect,sx,sy,frame.getWidth(),frame.getHeight()));
            subCrop=FrameOps.crop(frame,expand(submitRect,sx,sy,frame.getWidth(),frame.getHeight()));
            boolean hasPut=ScriptEngine.containsAny(host.ocr().lines(putCrop),0.52,"一键放入","放入");
            boolean hasSub=ScriptEngine.containsAny(host.ocr().lines(subCrop),0.52,"确定提交","提交");
            return hasPut&&hasSub;
        }finally{
            if(putCrop!=null&&!putCrop.isRecycled())putCrop.recycle();
            if(subCrop!=null&&!subCrop.isRecycled())subCrop.recycle();
            if(frame!=null&&!frame.isRecycled())frame.recycle();
        }
    }

    private Rect verifyMaterialsComplete(AutomationHost host,Rect submitRect,CraftPreset preset,long token) throws Exception {
        Bitmap frame=host.capture(token);
        Bitmap colCrop=null,btnCrop=null,stripCrop=null;
        try{
            float scale=uiScale(frame.getWidth(),frame.getHeight());
            // Dynamically track 确定提交 vertically: 2~3 material recipes (e.g. 活动喷枪 / 魔杖) can wrap the
            // item tray to 2+ rows and push 确定提交 downward by 120~260px relative to the 1-row calibrated box!
            Rect liveSubmit=new Rect(submitRect);
            Rect col=new Rect(
                Math.max(0,submitRect.centerX()-Math.round(260*scale)),
                Math.max(0,submitRect.top-Math.round(120*scale)),
                Math.min(frame.getWidth(),submitRect.centerX()+Math.round(260*scale)),
                Math.min(frame.getHeight(),submitRect.bottom+Math.round(420*scale))
            );
            if(col.width()>=80&&col.height()>=60){
                colCrop=FrameOps.crop(frame,col);
                PpOcr.Line subHit=ScriptEngine.bestMatch(host.ocr().lines(colCrop),"确定提交",0.50);
                if(subHit!=null){
                    liveSubmit=new Rect(col.left+subHit.left,col.top+subHit.top,col.left+subHit.right,col.top+subHit.bottom);
                }
            }

            // 4B-1: Check red vs yellow on the live 确定提交 button
            int pad=Math.max(Math.round(36*scale),Math.max(liveSubmit.width(),liveSubmit.height()));
            Rect sample=new Rect(
                Math.max(0,liveSubmit.centerX()-pad),
                Math.max(0,liveSubmit.centerY()-pad/2),
                Math.min(frame.getWidth(),liveSubmit.centerX()+pad),
                Math.min(frame.getHeight(),liveSubmit.centerY()+pad/2)
            );
            btnCrop=FrameOps.crop(frame,sample);
            if(!ScriptEngine.submitButtonReady(FrameOps.pixels(btnCrop))){
                throw new ScriptEngine.InsufficientMaterialException("制作「"+preset.displayName()+"」材料不足（确定提交仍为红色），已安全退出且未消耗物品");
            }

            // 4B-2: Check all a/b fractions in the widened 3-slot "材料:" strip (anchored to top of card)
            // Upscale 2x when small so tiny red 0/2 / 0/1 / 2/3 numerators are read accurately by OCR!
            int anchorTop=Math.min(submitRect.top,liveSubmit.top);
            Rect strip=new Rect(
                Math.max(0,submitRect.centerX()-Math.round(265*scale)),
                Math.max(0,anchorTop-Math.round(480*scale)),
                Math.min(frame.getWidth(),submitRect.centerX()+Math.round(285*scale)),
                Math.max(Math.min(frame.getHeight(),anchorTop-Math.round(215*scale)),Math.max(0,anchorTop-Math.round(480*scale))+20)
            );
            if(strip.width()>=40&&strip.height()>=30){
                stripCrop=FrameOps.crop(frame,strip);
                Bitmap ocrStrip=stripCrop;
                Bitmap upscaled=null;
                try{
                    if(stripCrop.getHeight()<260){
                        upscaled=Bitmap.createScaledBitmap(stripCrop,stripCrop.getWidth()*2,stripCrop.getHeight()*2,true);
                        ocrStrip=upscaled;
                    }
                    String unfilled=ScriptEngine.findUnfilledMaterial(host.ocr().lines(ocrStrip));
                    if(unfilled!=null){
                        throw new ScriptEngine.InsufficientMaterialException("制作「"+preset.displayName()+"」材料未齐（检测到 "+unfilled+"，可能果实已锁定或数量不足），已取消提交并安全暂停");
                    }
                }finally{
                    if(upscaled!=null&&!upscaled.isRecycled())upscaled.recycle();
                }
            }
            return liveSubmit;
        }finally{
            if(colCrop!=null&&!colCrop.isRecycled())colCrop.recycle();
            if(btnCrop!=null&&!btnCrop.isRecycled())btnCrop.recycle();
            if(stripCrop!=null&&!stripCrop.isRecycled())stripCrop.recycle();
            if(frame!=null&&!frame.isRecycled())frame.recycle();
        }
    }

    private void verifyConfirmModal(AutomationHost host,Rect confirmRect,CraftPreset preset,String discoveredTitle,long token) throws Exception {
        Bitmap frame=host.capture(token);
        Bitmap btnCrop=null,modalCrop=null;
        try{
            float scale=uiScale(frame.getWidth(),frame.getHeight());
            btnCrop=FrameOps.crop(frame,expand(confirmRect,Math.round(200*scale),Math.round(60*scale),frame.getWidth(),frame.getHeight()));
            List<PpOcr.Line> btnLines=host.ocr().lines(btnCrop);
            if(ScriptEngine.containsAny(btnLines,0.45,"出售","卖出","丢弃","分解","回收")){
                throw new ScriptEngine.SafetyAbortException("确认区域检测到危险字样（出售/丢弃），已强制中止！");
            }
            if(!ScriptEngine.containsAny(btnLines,0.52,"制作")){
                throw new ScriptEngine.SafetyAbortException("未检测到「制作物品」确认弹窗（可能材料未齐仅部分提交），已安全中止避免误点");
            }
            Rect modalBox=new Rect(
                Math.max(0,confirmRect.centerX()-Math.round(700*scale)),
                Math.max(0,confirmRect.top-Math.round(560*scale)),
                Math.min(frame.getWidth(),confirmRect.centerX()+Math.round(260*scale)),
                Math.min(frame.getHeight(),confirmRect.bottom+Math.round(60*scale))
            );
            if(modalBox.width()>=100&&modalBox.height()>=100){
                modalCrop=FrameOps.crop(frame,modalBox);
                List<PpOcr.Line> modalLines=host.ocr().lines(modalCrop);
                if(ScriptEngine.containsAny(modalLines,0.45,"出售","卖出","确认出售")){
                    throw new ScriptEngine.SafetyAbortException("弹窗检测到出售相关字样，已强制中止！");
                }
                String expectedModalName=(discoveredTitle!=null&&!discoveredTitle.trim().isEmpty())?discoveredTitle.trim():preset.effectiveKeyword();
                boolean validModal=ScriptEngine.containsAny(modalLines,0.52,"制作物品","放弃制作","确定消耗",expectedModalName,preset.effectiveKeyword());
                if(!validModal){
                    throw new ScriptEngine.SafetyAbortException("弹窗内容未确认为「制作物品」界面，已安全中止避免误点");
                }
                // Extra cross-check: if the modal displays a tool name with conflicting tier/category/kind vs expected target, abort!
                for(PpOcr.Line line:modalLines){
                    if(line==null||line.value==null||line.value.confidence<0.55)continue;
                    String txt=line.value.text;
                    if((txt.contains("灌溉器")||txt.contains("喷枪")||txt.contains("魔杖"))&&ScriptEngine.hasConflictingToken(txt,expectedModalName)){
                        throw new ScriptEngine.SafetyAbortException("确认弹窗显示目标「"+txt+"」与设定「"+preset.displayName()+"」不一致，已安全中止避免误做");
                    }
                }
            }
        }finally{
            if(btnCrop!=null&&!btnCrop.isRecycled())btnCrop.recycle();
            if(modalCrop!=null&&!modalCrop.isRecycled())modalCrop.recycle();
            if(frame!=null&&!frame.isRecycled())frame.recycle();
        }
    }

    /**
     * Cleanly leave the 提交物品 screen AND abandon the leftover "准备中" slot so the bench returns to 空置中
     * (never leaving a stuck 鸽王 dialog for the next run, and never consuming or locking any item).
     */
    private void safeExitSubmitScreen(AutomationHost host,Map<String,Rect> regions,long token,String pkg){
        try{
            // Step A: Tap the top-left ← back button next to "提交物品"
            Bitmap frame=host.capture(token);
            Bitmap topLeft=null;
            boolean exitedSubmit=false;
            try{
                float scale=uiScale(frame.getWidth(),frame.getHeight());
                Rect backArea=new Rect(0,0,Math.min(frame.getWidth(),Math.round(frame.getWidth()*0.25f)),Math.min(frame.getHeight(),Math.round(frame.getHeight()*0.16f)));
                topLeft=FrameOps.crop(frame,backArea);
                List<PpOcr.Line> lines=host.ocr().lines(topLeft);
                PpOcr.Line titleHit=ScriptEngine.bestMatch(lines,"提交物品",0.48);
                if(titleHit!=null){
                    int bx=Math.max(24,titleHit.left-Math.round(45*scale));
                    int by=(titleHit.top+titleHit.bottom)/2;
                    host.tap(new Rect(bx-18,by-18,bx+18,by+18),token,pkg);
                    exitedSubmit=true;
                }else if(ScriptEngine.containsAny(lines,0.48,"提交")){
                    float aspect=frame.getWidth()/(float)Math.max(1,frame.getHeight());
                    int bx=Math.round(frame.getWidth()*(aspect<1.8f?0.038f:0.079f));
                    int by=Math.round(frame.getHeight()*(aspect<1.8f?0.057f:0.063f));
                    host.tap(new Rect(bx-18,by-18,bx+18,by+18),token,pkg);
                    exitedSubmit=true;
                }
            }finally{
                if(topLeft!=null&&!topLeft.isRecycled())topLeft.recycle();
                if(frame!=null&&!frame.isRecycled())frame.recycle();
            }
            if(!exitedSubmit){
                host.pressBack();
                return;
            }
            abandonPendingPrep(host,regions,token,pkg);
        }catch(Exception ignored){}
    }

    /** Abandon a leftover "准备中" slot via 鸽王 -> 放弃制作 -> 确定 so partial/empty prep is refunded to 空置中. */
    private void abandonPendingPrep(AutomationHost host,Map<String,Rect> regions,long token,String pkg){
        try{
            Rect openBench=regions.get(CraftStep.OPEN_BENCH.key);
            if(openBench==null)return;
            host.sleep(900,token,pkg);
            host.tap(openBench,token,pkg);
            host.sleep(1050,token,pkg);

            Rect abandonBtn=locateVerifiedButton(host,0.52f,0.38f,0.88f,0.82f,token,"放弃制作","提交物品");
            if(abandonBtn==null)return;
            host.tap(abandonBtn,token,pkg);
            host.sleep(950,token,pkg);

            Rect confirmBtn=locateVerifiedButton(host,0.25f,0.25f,0.75f,0.82f,token,"确定","放弃制作","返还");
            if(confirmBtn==null)return;
            host.tap(confirmBtn,token,pkg);
            host.sleep(1050,token,pkg);

            Bitmap post=host.capture(token);
            Bitmap mid=null;
            try{
                Rect r=new Rect(Math.round(post.getWidth()*0.25f),Math.round(post.getHeight()*0.05f),Math.round(post.getWidth()*0.75f),Math.round(post.getHeight()*0.96f));
                mid=FrameOps.crop(post,r);
                if(ScriptEngine.containsAny(host.ocr().lines(mid),0.50,"道具返还","点击空白区域关闭")){
                    int cx=post.getWidth()/2,cy=Math.round(post.getHeight()*0.88f);
                    host.tap(new Rect(cx-20,cy-20,cx+20,cy+20),token,pkg);
                }
            }finally{
                if(mid!=null&&!mid.isRecycled())mid.recycle();
                if(post!=null&&!post.isRecycled())post.recycle();
            }
        }catch(Exception ignored){}
    }

    /** Crop a fractional region, verify context phrases exist, and return the screen Rect of targetBtnText. */
    private Rect locateVerifiedButton(AutomationHost host,float lFrac,float tFrac,float rFrac,float bFrac,long token,String targetBtnText,String... contextPhrases) throws Exception {
        Bitmap frame=host.capture(token);
        Bitmap crop=null;
        try{
            int left=Math.round(frame.getWidth()*lFrac),top=Math.round(frame.getHeight()*tFrac);
            int right=Math.round(frame.getWidth()*rFrac),bottom=Math.round(frame.getHeight()*bFrac);
            crop=FrameOps.crop(frame,new Rect(left,top,right,bottom));
            List<PpOcr.Line> lines=host.ocr().lines(crop);
            if(contextPhrases!=null&&contextPhrases.length>0&&!ScriptEngine.containsAny(lines,0.50,contextPhrases))return null;
            PpOcr.Line btn=ScriptEngine.bestMatch(lines,targetBtnText,0.52);
            if(btn==null)return null;
            return new Rect(left+btn.left,top+btn.top,left+btn.right,top+btn.bottom);
        }finally{
            if(crop!=null&&!crop.isRecycled())crop.recycle();
            if(frame!=null&&!frame.isRecycled())frame.recycle();
        }
    }

    private static Rect expand(Rect base,int padX,int padY,int maxW,int maxH){
        return new Rect(
            Math.max(0,base.centerX()-padX),
            Math.max(0,base.centerY()-padY),
            Math.min(maxW,base.centerX()+padX),
            Math.min(maxH,base.centerY()+padY)
        );
    }

    private void leaveShopIfNeeded(AutomationHost host,Map<String,Rect> regions,CraftPreset preset,boolean fruitCoexisting,long token,String pkg) throws Exception {
        if(!fruitCoexisting)return;
        Rect exit=regions.get(CraftStep.EXIT_SHOP.key);
        if(exit!=null){
            ScriptEngine.tapStep(host,exit,"自动工具 · 关闭商店，准备切回大果监测",preset.stepDelayMs,token,pkg);
        }else{
            ScriptEngine.tapStep(host,regions.get(CraftStep.RESET.key),"自动工具 · 点击回家复位，准备切回大果监测",preset.stepDelayMs+200,token,pkg);
        }
    }
}

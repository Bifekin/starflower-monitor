package com.starflower.monitor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import java.util.*;
import org.json.JSONObject;

/**
 * Dynamic, zero-per-plant-box Large Fruit Monitor runner for 植株管理（奇迹农场）.
 * Pure READ-ONLY inspection (never taps 菜篮 harvest or 解锁 unlock).
 *
 * Supports both official card display rules:
 *  - 多果植株 (CARD_MULTI): each individual plant occupies one header card (#1, #2, #3...).
 *  - 单果植株 (CARD_SINGLE): all plants of the same species fold under one header card (4-col multi-row grid).
 *
 * Linear growth final weight formula: 最终估重 = 当前重量 ÷ (成熟度% / 100).
 */
public final class FruitMonitorRunner {
    public static final class ScanResult {
        public final List<FruitWatchRule.FruitReading> readings;
        public final int growingCount;
        public final int matureCount;
        public final int alertCount;
        public final boolean skippedUnchanged;
        public final String summary;

        public ScanResult(List<FruitWatchRule.FruitReading> readings,int growingCount,int matureCount,int alertCount,String summary){
            this(readings,growingCount,matureCount,alertCount,false,summary);
        }

        public ScanResult(List<FruitWatchRule.FruitReading> readings,int growingCount,int matureCount,int alertCount,boolean skippedUnchanged,String summary){
            this.readings=Collections.unmodifiableList(readings);
            this.growingCount=growingCount;
            this.matureCount=matureCount;
            this.alertCount=alertCount;
            this.skippedUnchanged=skippedUnchanged;
            this.summary=summary;
        }

        public boolean allMature(){return growingCount==0&&matureCount>0;}
    }

    private final Context context;
    /** Dedup tracker per fruit slot key ("ruleId:cardIdx:fruitIdx") -> last observed maturity% while alerted. */
    private final Map<String,Double> alertedMaturity=new HashMap<>();
    /** Lightweight pixel cache for zero-OCR unchanged-frame skipping on single-screen monitoring. */
    private int[] lastInPlacePixels;
    private int lastInPlaceW,lastInPlaceH;
    private String lastInPlaceSig="";
    private ScanResult lastInPlaceResult;

    public FruitMonitorRunner(Context context){
        this.context=context.getApplicationContext();
    }

    public void resetAlerts(){
        alertedMaturity.clear();
        lastInPlacePixels=null;
        lastInPlaceSig="";
        lastInPlaceResult=null;
    }

    public ScanResult runScan(AutomationHost host,long token,boolean oneShotTest) throws Exception {
        FruitMonitorSettings cfg=new FruitMonitorSettings(context);
        if(!cfg.ready())throw new IllegalStateException("大果监测界面尚未标定："+cfg.calibrationSummary());
        List<FruitWatchRule> enabledRules=cfg.enabledRules();
        if(enabledRules.isEmpty())throw new IllegalStateException("请先在大果监测中至少启用一种要监测的植株");

        Map<String,Rect> regions=cfg.regions();
        Rect listRect=regions.get(FruitStep.LIST_AREA.key);
        Rect attrRect=regions.get(FruitStep.ATTR_AREA.key);
        String pkg=cfg.game();
        int expectedW=cfg.width(),expectedH=cfg.height();

        host.status("大果监测 · 正在核验植株管理界面…");
        Bitmap frame=captureVerifiedPage(host,cfg,regions,expectedW,expectedH,token,pkg);
        List<FruitWatchRule.FruitReading> readings=new ArrayList<>();
        Map<String,Integer> multiCardCounts=new HashMap<>();
        Set<String> singleDone=new HashSet<>();
        Set<String> autoUpgradedMulti=new HashSet<>();
        int growingCount=0,matureCount=0,alertCount=0;
        boolean alertMatureToo=cfg.alertMatureToo();
        boolean ecoMode=PowerPolicy.ecoMode(context);
        boolean inPlaceFastPath=false;
        int[] initialListPx=null;
        String singleRuleSig=(enabledRules.size()==1&&enabledRules.get(0).isSingleFruit())
            ?(enabledRules.get(0).id+"|"+enabledRules.get(0).name+"|"+enabledRules.get(0).thresholdKg):"";

        try{
            // Eco zero-OCR fast-skip: if monitoring 1 single-fruit species in place and list_panel pixels haven't changed
            // (ignoring neon-green pet toasts), skip ALL ONNX neural-net inference to save battery!
            if(!oneShotTest&&ecoMode&&!singleRuleSig.isEmpty()
                &&singleRuleSig.equals(lastInPlaceSig)&&lastInPlacePixels!=null&&lastInPlaceResult!=null
                &&lastInPlaceW==listRect.width()&&lastInPlaceH==listRect.height()){
                initialListPx=cropPixels(frame,listRect);
                double mad=PowerPolicy.listDiffIgnoringToasts(lastInPlacePixels,initialListPx,lastInPlaceW,lastInPlaceH);
                if(mad<PowerPolicy.UNCHANGED_FRAME_MAD){
                    host.status("大果监测 · 画面无变化，省电跳过 OCR（沿用 "+lastInPlaceResult.readings.size()+" 颗读数）");
                    return new ScanResult(
                        lastInPlaceResult.readings,lastInPlaceResult.growingCount,
                        lastInPlaceResult.matureCount,0,true,lastInPlaceResult.summary);
                }
            }

            // Check fast-path: if monitoring ONLY 1 single-fruit species and its header is already visible on screen,
            // scan it directly in place without unnecessary top-scroll!
            if(!singleRuleSig.isEmpty()){
                FrameScan init=scanListFrame(host.ocr(),frame,listRect);
                initialListPx=init.pixels;
                for(FarmVision.HeaderRow h:init.headers){
                    if(FarmVision.plantNameMatches(h.name,enabledRules.get(0).name)){
                        inPlaceFastPath=true;
                        break;
                    }
                }
            }

            if(!inPlaceFastPath){
                // Scroll smoothly to top of 植株管理 list so multi-fruit copies (#1..#K) are numbered deterministically.
                host.status("大果监测 · 回到植株列表顶部…");
                frame=scrollToTop(host,frame,listRect,token,pkg);
            }

            int processedUntilY=-1;
            int maxPages=18;
            for(int page=0;page<maxPages;page++){
                host.checkActive(token,pkg);
                FrameScan scan=scanListFrame(host.ocr(),frame,listRect);

                // Walk visible headers top-to-bottom. Because expanding/collapsing or sub-scrolling mutates frame,
                // restart header discovery cleanly after processing any matched header!
                while(true){
                    FarmVision.HeaderRow nextMatch=null;
                    FruitWatchRule matchedRule=null;
                    for(FarmVision.HeaderRow h:scan.headers){
                        FruitWatchRule r=findMatchingRule(h.name,enabledRules,singleDone);
                        if(r==null)continue;
                        // Fixed single-fruit species appear once in the list and are tracked via singleDone:
                        // never let watermark drift from repeating unwatched rows (e.g. 4x 星光羽翼树) skip them!
                        boolean isUnscannedSingle=r.isSingleFruit()&&!autoUpgradedMulti.contains(r.id)&&!singleDone.contains(r.id);
                        if(!isUnscannedSingle&&h.centerY<=processedUntilY+14)continue;
                        nextMatch=h;matchedRule=r;
                        break;
                    }
                    if(nextMatch==null){
                        break;
                    }

                    processedUntilY=Math.max(processedUntilY,nextMatch.centerY);
                    boolean effectiveMulti=matchedRule.isMultiFruit()||autoUpgradedMulti.contains(matchedRule.id);
                    int cardIndex=effectiveMulti
                        ?multiCardCounts.merge(matchedRule.id,1,Integer::sum)
                        :1;
                    if(!effectiveMulti)multiCardCounts.put(matchedRule.id,1);
                    String cardLabel=effectiveMulti
                        ?(matchedRule.name+" #"+cardIndex)
                        :(matchedRule.name+"（固定单果共用卡）");
                    host.status("大果监测 · 扫描 "+cardLabel+"…");

                    boolean wasExpanded=nextMatch.isExpanded();
                    int headerTopLocal=nextMatch.top;
                    int headerBotLocal=nextMatch.bottom;
                    int headerCyLocal=nextMatch.centerY;

                    if(!wasExpanded){
                        Rect toggleTap=toScreenRect(listRect,nextMatch.toggleLeft,nextMatch.toggleTop,nextMatch.toggleRight,nextMatch.toggleBottom);
                        host.tap(toggleTap,token,pkg);
                        host.sleep(550,token,pkg);
                        frame.recycle();frame=null;
                        frame=captureChecked(host,expectedW,expectedH,token,pkg);
                        scan=scanListFrame(host.ocr(),frame,listRect);
                        FarmVision.HeaderRow refreshed=locateHeaderNear(scan.headers,matchedRule.name,headerCyLocal,listRect.height());
                        if(refreshed!=null){
                            headerTopLocal=refreshed.top;
                            headerBotLocal=refreshed.bottom;
                            headerCyLocal=refreshed.centerY;
                            processedUntilY=Math.max(processedUntilY,headerCyLocal);
                        }
                    }

                    // Inner loop: read ALL fruit rows belonging to this header:
                    //  - Fixed single-fruit collapsed cards: 4-col multi-row grid (e.g. 1..20+ fruits)
                    //  - Multi-fruit / variable-count cards (e.g. 西瓜 with 3, 2, 1, 0, or >4 fruits): 1 independent card per plant!
                    int groupWatermarkY=headerBotLocal;
                    int fruitIdx=0;
                    int lastRowTileCount=0;
                    boolean scrolledInsideGroup=false;
                    boolean justSubScrolled=false;
                    List<FruitWatchRule.FruitReading> lastRowReadings=Collections.emptyList();
                    FarmVision.HeaderRow seenNextHeader=null;
                    int maxGroupScrolls=effectiveMulti?4:14;

                    for(int gScroll=0;gScroll<=maxGroupScrolls;gScroll++){
                        FarmVision.HeaderRow nextHeader=findFirstHeaderBelow(scan.headers,headerTopLocal+Math.max(24,Math.round(listRect.width()*0.055f)));
                        seenNextHeader=nextHeader;
                        int bandTop=Math.max(0,groupWatermarkY-6);
                        int bandBot=nextHeader!=null?Math.max(bandTop,nextHeader.top-4):listRect.height();

                        List<FarmVision.FruitRow> rows=FarmVision.detectFruitRows(scan.pixels,scan.w,scan.h,bandTop,bandBot);
                        boolean sawBottomClipped=false;

                        for(FarmVision.FruitRow row:rows){
                            if(row.centerY<=groupWatermarkY+10)continue;
                            if(row.bottomClipped){
                                sawBottomClipped=true;
                                break;
                            }
                            List<FruitWatchRule.FruitReading> rowBatch=new ArrayList<>();
                            int batchBaseIdx=fruitIdx;
                            for(FarmVision.TileSlot tile:row.occupiedTiles){
                                host.checkActive(token,pkg);
                                FruitWatchRule.FruitReading reading=readSingleFruit(
                                    host,frame,scan,listRect,attrRect,matchedRule,
                                    effectiveMulti?FruitWatchRule.CARD_MULTI:FruitWatchRule.CARD_SINGLE,
                                    cardIndex,batchBaseIdx+1,tile,
                                    expectedW,expectedH,alertMatureToo,token,pkg);
                                if(reading!=null){
                                    batchBaseIdx++;
                                    rowBatch.add(reading);
                                }
                            }
                            // Secondary safety guard against periodic identical-icon scroll overlap:
                            // if the very first row right after a sub-scroll matches the exact weight/maturity sequence
                            // of the previous bottom row (>=2 fruits), skip it as a boundary overlap!
                            if(justSubScrolled&&isDuplicateBoundaryRow(lastRowReadings,rowBatch)){
                                justSubScrolled=false;
                                groupWatermarkY=Math.max(groupWatermarkY,row.bottom);
                                continue;
                            }
                            justSubScrolled=false;
                            for(FruitWatchRule.FruitReading rd:rowBatch){
                                fruitIdx++;
                                readings.add(rd);
                                if(rd.isGrowing())growingCount++;
                                else if(rd.isMature())matureCount++;
                                if(rd.alerted)alertCount++;
                            }
                            if(!rowBatch.isEmpty()){
                                lastRowReadings=rowBatch;
                                lastRowTileCount=rowBatch.size();
                            }
                            groupWatermarkY=Math.max(groupWatermarkY,row.bottom);
                        }

                        if(!shouldContinueGroupScroll(effectiveMulti,nextHeader!=null,fruitIdx,sawBottomClipped,lastRowTileCount)){
                            break;
                        }
                        if(gScroll>=maxGroupScrolls)break;

                        // Swipe UP inside listRect to reveal remaining rows of this group
                        int[] beforePixels=scan.pixels;
                        float innerSwipeFrac=0.50f;
                        Bitmap nextFrame=swipeListUp(host,listRect,innerSwipeFrac,token,pkg,expectedW,expectedH);
                        FrameScan nextScan=scanListFrame(host.ocr(),nextFrame,listRect);
                        int maxExpectedShift=Math.round(listRect.height()*innerSwipeFrac*1.45f);
                        int shift=FarmVision.measureVerticalScrollShift(beforePixels,nextScan.pixels,scan.w,scan.h,maxExpectedShift);
                        frame.recycle();
                        frame=nextFrame;
                        scan=nextScan;
                        if(shift<15){
                            break;
                        }
                        scrolledInsideGroup=true;
                        justSubScrolled=true;
                        groupWatermarkY=Math.max(0,groupWatermarkY-shift);
                        headerTopLocal-=shift;
                        headerCyLocal-=shift;
                        processedUntilY=Math.max(-1,processedUntilY-shift);
                    }

                    // Auto-safeguard for variable-count multi-fruit species (e.g. 西瓜):
                    // If user tagged a rule as 固定单果, yet we detect another header of the EXACT same plant name
                    // immediately below (in 植株管理, only multi/variable species ever have >1 card of the same species!),
                    // automatically upgrade it to per-plant multi-card mode so no sibling plants are ever missed!
                    if(!effectiveMulti){
                        boolean hasSiblingCard=seenNextHeader!=null&&FarmVision.plantNameMatches(seenNextHeader.name,matchedRule.name);
                        if(hasSiblingCard){
                            autoUpgradedMulti.add(matchedRule.id);
                            for(int ri=0;ri<readings.size();ri++){
                                FruitWatchRule.FruitReading prevRd=readings.get(ri);
                                if(matchedRule.id.equals(prevRd.ruleId)&&FruitWatchRule.CARD_SINGLE.equals(prevRd.cardType)){
                                    readings.set(ri,prevRd.withCardType(FruitWatchRule.CARD_MULTI));
                                }
                            }
                            host.status("大果监测 · 检测到多张同名「"+matchedRule.name+"」株卡，自动按每株一卡继续扫描");
                        }else{
                            singleDone.add(matchedRule.id);
                        }
                    }

                    // Tidy collapse: if header started collapsed and is still on screen (didn't scroll off during huge group),
                    // collapse it back so the remaining list stays compact!
                    boolean allSingleComplete=allRulesAreSingle(enabledRules,autoUpgradedMulti)&&singleDone.size()>=enabledRules.size();
                    if(!wasExpanded&&!scrolledInsideGroup&&!allSingleComplete){
                        FarmVision.HeaderRow toCollapse=locateHeaderNear(scan.headers,matchedRule.name,headerCyLocal,listRect.height());
                        if(toCollapse!=null&&toCollapse.isExpanded()){
                            Rect toggleTap=toScreenRect(listRect,toCollapse.toggleLeft,toCollapse.toggleTop,toCollapse.toggleRight,toCollapse.toggleBottom);
                            host.tap(toggleTap,token,pkg);
                            host.sleep(450,token,pkg);
                            frame.recycle();frame=null;
                            frame=captureChecked(host,expectedW,expectedH,token,pkg);
                            scan=scanListFrame(host.ocr(),frame,listRect);
                            FarmVision.HeaderRow afterCollapse=locateHeaderNear(scan.headers,matchedRule.name,headerCyLocal,listRect.height());
                            if(afterCollapse!=null)processedUntilY=Math.max(processedUntilY,afterCollapse.centerY);
                        }
                    }

                    if(allSingleComplete)break;
                }

                // Early exit if every enabled rule is genuinely fixed single-fruit and all have been scanned!
                if(allRulesAreSingle(enabledRules,autoUpgradedMulti)&&singleDone.size()>=enabledRules.size())break;
                if(inPlaceFastPath&&autoUpgradedMulti.isEmpty())break;

                // Scroll outer list down to next page
                int[] beforePixels=scan.pixels;
                float outerSwipeFrac=0.56f;
                Bitmap nextFrame=swipeListUp(host,listRect,outerSwipeFrac,token,pkg,expectedW,expectedH);
                FrameScan nextScan=scanListFrame(host.ocr(),nextFrame,listRect);
                int maxOuterShift=Math.round(listRect.height()*outerSwipeFrac*1.45f);
                int shift=FarmVision.measureVerticalScrollShift(beforePixels,nextScan.pixels,scan.w,scan.h,maxOuterShift);
                frame.recycle();
                frame=nextFrame;
                if(shift<15)break; // Reached bottom of farm list
                processedUntilY=Math.max(-1,processedUntilY-shift);
            }
        }finally{
            if(frame!=null&&!frame.isRecycled())frame.recycle();
        }

        long now=System.currentTimeMillis();
        String summary=buildSummary(readings,growingCount,matureCount,alertCount,oneShotTest);
        cfg.saveScanResults(readings,now,summary);
        CloudSync.notifyUpdated(context);
        Journal.append(context,new JSONObject()
            .put("module","fruit_v2")
            .put("event",oneShotTest?"test_scan":"scan")
            .put("total_fruits",readings.size())
            .put("growing",growingCount)
            .put("mature",matureCount)
            .put("alerts",alertCount)
            .put("summary",summary));
        host.status("大果监测 · "+summary);
        ScanResult finalResult=new ScanResult(readings,growingCount,matureCount,alertCount,false,summary);
        if(inPlaceFastPath&&!singleRuleSig.isEmpty()&&initialListPx!=null&&growingCount==0&&matureCount>0){
            lastInPlacePixels=initialListPx;
            lastInPlaceW=listRect.width();
            lastInPlaceH=listRect.height();
            lastInPlaceSig=singleRuleSig;
            lastInPlaceResult=finalResult;
        }else{
            lastInPlacePixels=null;
            lastInPlaceSig="";
            lastInPlaceResult=null;
        }
        return finalResult;
    }

    private FruitWatchRule.FruitReading readSingleFruit(
        AutomationHost host,Bitmap currentFrame,FrameScan currentScan,
        Rect listRect,Rect attrRect,FruitWatchRule rule,String effectiveCardType,int cardIndex,int fruitIndex,
        FarmVision.TileSlot tile,int expectedW,int expectedH,boolean alertMatureToo,
        long token,String pkg
    ) throws Exception {
        long observedAt=System.currentTimeMillis();
        FarmVision.TileLabel label;
        try{
            label=host.ocr().tileLabel(currentScan.pixels,currentScan.w,currentScan.h,tile);
        }catch(Exception unread){
            // Ignore phantom non-card artifacts (e.g. pet skill toast drifting over empty trailing columns);
            // real fruit cards in 植株管理 always show either XX% or XXX.X公斤 at their bottom edge.
            return null;
        }

        double percent=label.percent;
        double currentKg=Double.NaN;
        double estKg=Double.NaN;

        if(label.isMature()){
            // Mature fruit already shows exact weight directly on tile — zero taps required!
            currentKg=label.ripeKg;
            estKg=label.ripeKg;
        }else if(label.isGrowing()&&percent>0){
            // Growing fruit (<100%): tap tile safely inside listRect to open middle attribute card and read 重量!
            Rect tileScreen=toScreenRect(listRect,tile.left,tile.top,tile.right,tile.bottom);
            host.tap(tileScreen,token,pkg);
            host.sleep(600,token,pkg);
            Bitmap attrFrame=captureChecked(host,expectedW,expectedH,token,pkg);
            try{
                // If selection border didn't register on 1st tap (e.g. slight lag), tap once more.
                if(!FrameOps.selectedCard(attrFrame,tileScreen)){
                    attrFrame.recycle();
                    host.tap(tileScreen,token,pkg);
                    host.sleep(650,token,pkg);
                    attrFrame=captureChecked(host,expectedW,expectedH,token,pkg);
                }
                // Re-read tile percent on the SAME frame as weight so linear math uses synchronized (kg, percent)
                int[] freshListPx=cropPixels(attrFrame,listRect);
                try{
                    FarmVision.TileLabel freshLabel=host.ocr().tileLabel(freshListPx,listRect.width(),listRect.height(),tile);
                    if(freshLabel.isMature()){
                        percent=100;
                        currentKg=freshLabel.ripeKg;
                        estKg=freshLabel.ripeKg;
                    }else if(freshLabel.isGrowing()&&freshLabel.percent>0){
                        percent=freshLabel.percent;
                    }
                }catch(Exception ignored){}

                if(percent<100){
                    currentKg=readAttrWeightWithScroll(host,attrFrame,attrRect,expectedW,expectedH,token,pkg);
                    estKg=Rules.linearFinalWeight(currentKg,percent);
                }
            }finally{
                if(!attrFrame.isRecycled())attrFrame.recycle();
            }
        }

        boolean shouldAlert=false;
        String slotKey=rule.id+":"+cardIndex+":"+fruitIndex;
        if(Double.isFinite(estKg)&&Double.isFinite(percent)){
            Double prevMat=alertedMaturity.get(slotKey);
            if(prevMat!=null&&percent<prevMat){
                // Maturity dropped -> new fruit spawned in this slot; re-arm alert!
                alertedMaturity.remove(slotKey);
            }
            boolean eligible=(percent<100)||(alertMatureToo&&percent>=100);
            if(eligible&&estKg>=rule.thresholdKg&&!alertedMaturity.containsKey(slotKey)){
                alertedMaturity.put(slotKey,percent);
                shouldAlert=true;
            }
        }

        FruitWatchRule.FruitReading reading=new FruitWatchRule.FruitReading(
            rule.id,rule.name,effectiveCardType,cardIndex,fruitIndex,
            percent,currentKg,estKg,rule.thresholdKg,shouldAlert,observedAt);

        if(shouldAlert){
            String title="大果达标 · "+rule.name+" "+reading.slotLabel();
            String body=String.format(Locale.CHINA,"当前 %.1fkg / %.0f%% → 线性估重 %.2fkg（阈值 %.1fkg）",
                currentKg,percent,estKg,rule.thresholdKg);
            host.notifyUser(title,body);
            CloudSync.largeFruitV2(context,rule,reading.slotLabel(),currentKg,percent,estKg);
            Journal.append(context,new JSONObject()
                .put("module","fruit_v2").put("event","large_fruit_alert")
                .put("plant",rule.name).put("card_type",effectiveCardType)
                .put("card_index",cardIndex).put("fruit_index",fruitIndex)
                .put("maturity_percent",percent).put("weight_kg",currentKg)
                .put("linear_est_kg",estKg).put("threshold_kg",rule.thresholdKg));
            MailSettings mail=new MailSettings(context);
            if(mail.enabled()&&MailSecret.exists(context)){
                MailDispatcher.enqueue(context,"[大果提醒] "+title,body+"\n公式：线性估重 = 重量 ÷ 成熟度%",false);
            }
        }
        return reading;
    }

    /**
     * Read 重量 (kg) from the middle attribute card.
     * If many mutations push the 重量 row below the visible card fold, smoothly scrolls inside attrRect once and retries.
     */
    private double readAttrWeightWithScroll(
        AutomationHost host,Bitmap initialFrame,Rect attrRect,int expectedW,int expectedH,long token,String pkg
    ) throws Exception {
        try{
            return parseAttrFromFrame(host.ocr(),initialFrame,attrRect);
        }catch(Exception firstFail){
            // Scroll UP inside lower half of attrRect (never touches left harvest/lock buttons!)
            float cx=attrRect.exactCenterX();
            float y1=attrRect.top+attrRect.height()*0.84f;
            float y2=attrRect.top+attrRect.height()*0.46f;
            host.swipe(cx,y1,cx,y2,420,token,pkg);
            host.sleep(450,token,pkg);
            Bitmap scrolled=captureChecked(host,expectedW,expectedH,token,pkg);
            try{
                return parseAttrFromFrame(host.ocr(),scrolled,attrRect);
            }finally{
                scrolled.recycle();
            }
        }
    }

    private double parseAttrFromFrame(OcrEngine ocr,Bitmap frame,Rect attrRect) throws Exception {
        Bitmap crop=FrameOps.crop(frame,attrRect);
        try{
            List<PpOcr.Line> lines=ocr.lines(crop);
            return FarmVision.parseAttrWeightKg(lines,crop.getWidth(),crop.getHeight());
        }finally{
            crop.recycle();
        }
    }

    private Bitmap captureVerifiedPage(
        AutomationHost host,FruitMonitorSettings cfg,Map<String,Rect> regions,
        int expectedW,int expectedH,long token,String pkg
    ) throws Exception {
        Bitmap frame=captureChecked(host,expectedW,expectedH,token,pkg);
        try{
            if(verifyOnPlantManagement(host.ocr(),frame,regions.get(FruitStep.LIST_AREA.key))){
                Bitmap out=frame;frame=null;return out;
            }
            // Step 2: Already on 门牌 page? Locate 「植株管理」 via full right-panel OCR (or calibrated entry) and enter.
            Rect manageEntry=findMenpaiManageEntry(host.ocr(),frame,regions.get(FruitStep.MANAGE_ENTRY.key));
            if(manageEntry!=null){
                host.status("大果监测 · 在门牌页检测到「植株管理」，正在进入…");
                host.tap(manageEntry,token,pkg);
                host.sleep(1000,token,pkg);
                frame.recycle();frame=null;
                frame=captureChecked(host,expectedW,expectedH,token,pkg);
                if(verifyOnPlantManagement(host.ocr(),frame,regions.get(FruitStep.LIST_AREA.key))){
                    Bitmap out=frame;frame=null;return out;
                }
            }
            // Step 2.5: If accidentally left inside 「发射器」 overlay, cleanly tap top-left ← back to farm main screen.
            if(isLauncherOverlay(host.ocr(),frame)){
                host.status("大果监测 · 检测到「发射器」界面，自动退出回到农场…");
                tapTopLeftBack(host,regions,expectedW,expectedH,token,pkg);
                frame.recycle();frame=null;
                frame=captureChecked(host,expectedW,expectedH,token,pkg);
            }
            // Step 3: Standing in the farm (e.g. right after CraftRunner finished & returned via 回家, or fresh start)?
            // Automatically walk from deterministic 回家 launchpad -> wooden 门牌 -> open 「植株管理」!
            if(!isBlockedOverlayPage(host.ocr(),frame)){
                frame.recycle();frame=null;
                Bitmap entered=tryEnterManagementFromFarm(host,regions,expectedW,expectedH,token,pkg);
                if(entered!=null)return entered;
            }
            throw new ManagementWatch.Unavailable("当前不在「植株管理」界面，请先回到奇迹农场或打开门牌 → 植株管理");
        }finally{
            if(frame!=null&&!frame.isRecycled())frame.recycle();
        }
    }

    /** Detect 「植株管理」 entry card on the 门牌 right panel (never clips text even if MANAGE_ENTRY is off-center). */
    private Rect findMenpaiManageEntry(OcrEngine ocr,Bitmap frame,Rect fallbackEntry) throws Exception {
        int w=frame.getWidth(),h=frame.getHeight();
        int left=Math.round(w*0.55f),top=Math.round(h*0.08f),right=Math.round(w*0.99f),bottom=Math.round(h*0.90f);
        Rect panel=new Rect(left,top,right,bottom);
        Bitmap crop=FrameOps.crop(frame,panel);
        try{
            List<PpOcr.Line> lines=ocr.lines(crop);
            PpOcr.Line hit=ScriptEngine.bestMatch(lines,"植株管理",0.50);
            if(hit!=null){
                // Tap centered on the 「植株管理」 text inside the blue entry card
                return new Rect(left+hit.left,top+hit.top,left+hit.right,top+hit.bottom);
            }
            boolean onMenpai=ScriptEngine.containsAny(lines,0.50,"门牌","奇迹之书","农场记录");
            if(onMenpai&&fallbackEntry!=null)return new Rect(fallbackEntry);
        }finally{
            crop.recycle();
        }
        return null;
    }

    /** Detect if the Quick-Eject 「发射器」 overlay is open so we can exit it cleanly via top-left ←. */
    private boolean isLauncherOverlay(OcrEngine ocr,Bitmap frame){
        try{
            Rect topLeft=new Rect(0,0,Math.round(frame.getWidth()*0.32f),Math.round(frame.getHeight()*0.14f));
            Bitmap crop=FrameOps.crop(frame,topLeft);
            try{
                return ScriptEngine.containsAny(ocr.lines(crop),0.52,"发射器");
            }finally{crop.recycle();}
        }catch(Exception ignored){
            return false;
        }
    }

    private void tapTopLeftBack(AutomationHost host,Map<String,Rect> fruitRegions,int w,int h,long token,String pkg) throws Exception {
        Rect back=fruitRegions.get(FruitStep.MANAGE_EXIT.key);
        if(back==null){
            int bx=Math.round(w*0.038f),by=Math.round(h*0.057f);
            back=new Rect(bx-24,by-24,bx+24,by+24);
        }
        host.tap(back,token,pkg);
        host.sleep(900,token,pkg);
    }

    /** Guard against auto-walking if an unrelated modal/warehouse/craft submit page is currently open. */
    private boolean isBlockedOverlayPage(OcrEngine ocr,Bitmap frame){
        try{
            Rect topLeft=new Rect(0,0,Math.round(frame.getWidth()*0.36f),Math.round(frame.getHeight()*0.15f));
            Bitmap crop=FrameOps.crop(frame,topLeft);
            try{
                List<PpOcr.Line> lines=ocr.lines(crop);
                return ScriptEngine.containsAny(lines,0.52,"仓库","提交物品","制作台","出售","商店");
            }finally{crop.recycle();}
        }catch(Exception ignored){
            return false;
        }
    }

    /**
     * Closed-loop Farm -> 门牌 -> 植株管理 entry for hands-free dual-module TaskQueue handoff:
     *  ① Tap 回家复位 (deterministic launchpad spawn facing forward)
     *  ② Hold virtual joystick forward-right (~1.2s) right up to the wooden 门牌 (signpost acts as natural backstop)
     *  ③ Tap magnifying-glass interact button -> OCR-verify 「植株管理」 on 门牌 -> enter!
     *  (If wind/drift accidentally triggers 「发射器」, exits 「发射器」 cleanly before retrying.)
     */
    private Bitmap tryEnterManagementFromFarm(
        AutomationHost host,Map<String,Rect> fruitRegions,
        int expectedW,int expectedH,long token,String pkg
    ) throws Exception {
        CraftSettings craftCfg=new CraftSettings(context);
        Map<String,Rect> craftRegs=(craftCfg.width()==expectedW&&craftCfg.height()==expectedH)?craftCfg.regions():Collections.emptyMap();
        Rect resetRect=craftRegs.get(CraftStep.RESET.key);
        if(resetRect==null){
            int rx=Math.round(expectedW*0.955f),ry=Math.round(expectedH*0.918f);
            resetRect=new Rect(rx-28,ry-28,rx+28,ry+28);
        }
        Rect interactRect=craftRegs.get(CraftStep.EJECT.key);
        if(interactRect==null){
            int ix=Math.round(expectedW*0.763f),iy=Math.round(expectedH*0.682f);
            interactRect=new Rect(ix-30,iy-30,ix+30,iy+30);
        }
        float joyX1=expectedW*0.175f,joyY1=expectedH*0.766f;
        float joyX2=expectedW*0.245f,joyY2=expectedH*0.725f;

        for(int attempt=0;attempt<2;attempt++){
            host.status("大果监测 · 正在从农场自动前往门牌（第"+(attempt+1)+"/2次）…");
            host.tap(resetRect,token,pkg);
            host.sleep(1050,token,pkg);
            // Walk forward-right cleanly into the wooden 门牌 pocket (1060ms ramp + 140ms hold = 1200ms)
            host.swipe(joyX1,joyY1,joyX2,joyY2,1060,token,pkg);
            host.sleep(550,token,pkg);
            host.tap(interactRect,token,pkg);
            host.sleep(1050,token,pkg);

            Bitmap frame=captureChecked(host,expectedW,expectedH,token,pkg);
            try{
                if(verifyOnPlantManagement(host.ocr(),frame,fruitRegions.get(FruitStep.LIST_AREA.key))){
                    Bitmap out=frame;frame=null;return out;
                }
                Rect manageEntry=findMenpaiManageEntry(host.ocr(),frame,fruitRegions.get(FruitStep.MANAGE_ENTRY.key));
                if(manageEntry!=null){
                    host.status("大果监测 · 已打开门牌，正在进入「植株管理」…");
                    host.tap(manageEntry,token,pkg);
                    host.sleep(1050,token,pkg);
                    frame.recycle();frame=null;
                    frame=captureChecked(host,expectedW,expectedH,token,pkg);
                    if(verifyOnPlantManagement(host.ocr(),frame,fruitRegions.get(FruitStep.LIST_AREA.key))){
                        Bitmap out=frame;frame=null;return out;
                    }
                }else if(isLauncherOverlay(host.ocr(),frame)){
                    host.status("大果监测 · 误触发发射器，退出后重试前往门牌…");
                    tapTopLeftBack(host,fruitRegions,expectedW,expectedH,token,pkg);
                }
            }finally{
                if(frame!=null&&!frame.isRecycled())frame.recycle();
            }
        }
        return null;
    }

    private boolean verifyOnPlantManagement(OcrEngine ocr,Bitmap frame,Rect listRect) throws Exception {
        // Check top-left title bar ("植株管理（奇迹农场）")
        Rect titleRect=new Rect(0,0,Math.round(frame.getWidth()*0.42f),Math.round(frame.getHeight()*0.14f));
        Bitmap titleCrop=FrameOps.crop(frame,titleRect);
        try{
            if(FarmVision.isPlantManagementPage(ocr.lines(titleCrop)))return true;
        }finally{titleCrop.recycle();}

        // Fallback: check header chrome directly above listRect ("搜索 / 筛选 / 全部展开")
        int top=Math.max(0,listRect.top-Math.round(listRect.width()*0.11f));
        int bot=Math.min(frame.getHeight(),listRect.top+10);
        if(bot-top>=24){
            Bitmap barCrop=FrameOps.crop(frame,new Rect(listRect.left,top,listRect.right,bot));
            try{
                if(FarmVision.isPlantManagementPage(ocr.lines(barCrop)))return true;
            }finally{barCrop.recycle();}
        }
        return false;
    }

    private Bitmap scrollToTop(AutomationHost host,Bitmap frame,Rect listRect,long token,String pkg) throws Exception {
        int w=frame.getWidth(),h=frame.getHeight();
        int[] prevPx=cropPixels(frame,listRect);
        for(int i=0;i<5;i++){
            float cx=listRect.exactCenterX();
            float y1=listRect.top+listRect.height()*0.22f;
            float y2=listRect.top+listRect.height()*0.82f;
            host.swipe(cx,y1,cx,y2,360,token,pkg);
            host.sleep(420,token,pkg);
            Bitmap next=captureChecked(host,w,h,token,pkg);
            int[] nextPx=cropPixels(next,listRect);
            // Measure downward scroll as upward shift from next -> prev
            int shift=FarmVision.measureVerticalScrollShift(nextPx,prevPx,listRect.width(),listRect.height());
            frame.recycle();
            frame=next;
            prevPx=nextPx;
            if(shift<15)break;
        }
        return frame;
    }

    private Bitmap swipeListUp(AutomationHost host,Rect listRect,float fraction,long token,String pkg,int expectedW,int expectedH) throws Exception {
        float cx=listRect.exactCenterX();
        float startY=listRect.top+listRect.height()*(0.50f+fraction*0.48f);
        float endY=listRect.top+listRect.height()*(0.50f-fraction*0.48f);
        host.swipe(cx,startY,cx,endY,450,token,pkg);
        host.sleep(480,token,pkg);
        return captureChecked(host,expectedW,expectedH,token,pkg);
    }

    private Bitmap captureChecked(AutomationHost host,int expectedW,int expectedH,long token,String pkg) throws Exception {
        host.checkActive(token,pkg);
        Bitmap frame=host.capture(token);
        if(frame.getWidth()!=expectedW||frame.getHeight()!=expectedH){
            int fw=frame.getWidth(),fh=frame.getHeight();
            frame.recycle();
            throw new IllegalArgumentException("屏幕尺寸与大果监测标定不一致（标定 "+expectedW+"×"+expectedH+"，当前 "+fw+"×"+fh+"）");
        }
        return frame;
    }

    private static final class FrameScan {
        final int[] pixels;
        final int w,h;
        final List<FarmVision.HeaderRow> headers;
        FrameScan(int[] pixels,int w,int h,List<FarmVision.HeaderRow> headers){
            this.pixels=pixels;this.w=w;this.h=h;this.headers=headers;
        }
    }

    private FrameScan scanListFrame(OcrEngine ocr,Bitmap frame,Rect listRect) throws Exception {
        Bitmap crop=FrameOps.crop(frame,listRect);
        try{
            int[] px=FrameOps.pixels(crop);
            List<PpOcr.Line> lines=ocr.lines(crop);
            List<FarmVision.HeaderRow> headers=FarmVision.detectHeaders(px,crop.getWidth(),crop.getHeight(),lines);
            return new FrameScan(px,crop.getWidth(),crop.getHeight(),headers);
        }finally{
            crop.recycle();
        }
    }

    private static int[] cropPixels(Bitmap frame,Rect rect){
        Bitmap crop=FrameOps.crop(frame,rect);
        try{return FrameOps.pixels(crop);}finally{crop.recycle();}
    }

    private static FruitWatchRule findMatchingRule(String headerName,List<FruitWatchRule> rules,Set<String> singleDone){
        if(headerName==null||headerName.isEmpty())return null;
        for(FruitWatchRule r:rules){
            if(r.isSingleFruit()&&singleDone.contains(r.id))continue;
            if(FarmVision.plantNameMatches(headerName,r.name))return r;
        }
        return null;
    }

    /**
     * Decide whether the inner group-scroll loop should scroll further down inside an expanded card.
     *  - Always stops when next plant header is already visible below.
     *  - For multi-fruit / variable-count plants (e.g. 西瓜 with 1, 2, 3, 4, or >4 fruits per card):
     *    stops immediately if we read at least 1 row, no row was bottom-clipped, AND the last row had <4 tiles
     *    (a partial row of 1~3 tiles cannot have another row below it; a full 4-tile row scrolls once if nextHeader isn't visible yet).
     *  - For fixed single-fruit collapsed cards: scrolls until nextHeader appears or scroll bottom is reached.
     */
    static boolean shouldContinueGroupScroll(boolean effectiveMulti,boolean nextHeaderVisible,int fruitIdx,boolean sawBottomClipped,int lastRowTileCount){
        if(nextHeaderVisible)return false;
        if(effectiveMulti&&fruitIdx>0&&!sawBottomClipped&&lastRowTileCount<4)return false;
        return true;
    }

    /** True if two multi-fruit rows have identical weight/maturity readings (periodic scroll-boundary overlap guard). */
    static boolean isDuplicateBoundaryRow(List<FruitWatchRule.FruitReading> prev,List<FruitWatchRule.FruitReading> curr){
        if(prev==null||curr==null||prev.size()<2||prev.size()!=curr.size())return false;
        for(int i=0;i<prev.size();i++){
            FruitWatchRule.FruitReading a=prev.get(i),b=curr.get(i);
            if(Double.isFinite(a.maturityPercent)!=Double.isFinite(b.maturityPercent))return false;
            if(Double.isFinite(a.maturityPercent)&&Math.abs(a.maturityPercent-b.maturityPercent)>1.5)return false;
            if(Double.isFinite(a.currentKg)!=Double.isFinite(b.currentKg))return false;
            if(Double.isFinite(a.currentKg)&&Math.abs(a.currentKg-b.currentKg)>0.15)return false;
        }
        return true;
    }

    private static boolean allRulesAreSingle(List<FruitWatchRule> rules,Set<String> autoUpgradedMulti){
        for(FruitWatchRule r:rules){
            if(r.isMultiFruit()||autoUpgradedMulti.contains(r.id))return false;
        }
        return !rules.isEmpty();
    }

    private static FarmVision.HeaderRow locateHeaderNear(List<FarmVision.HeaderRow> headers,String name,int expectedCy,int listH){
        FarmVision.HeaderRow best=null;
        int bestDist=Integer.MAX_VALUE;
        for(FarmVision.HeaderRow h:headers){
            if(!FarmVision.plantNameMatches(h.name,name))continue;
            int d=Math.abs(h.centerY-expectedCy);
            if(d<bestDist&&d<=Math.max(120,listH/3)){bestDist=d;best=h;}
        }
        return best;
    }

    private static FarmVision.HeaderRow findFirstHeaderBelow(List<FarmVision.HeaderRow> headers,int minY){
        for(FarmVision.HeaderRow h:headers){
            if(h.centerY>=minY)return h;
        }
        return null;
    }

    private static Rect toScreenRect(Rect parent,int l,int t,int r,int b){
        return new Rect(parent.left+l,parent.top+t,parent.left+r,parent.top+b);
    }

    private static Rect expandClamped(Rect r,int dx,int dy,int w,int h){
        return new Rect(Math.max(0,r.left-dx),Math.max(0,r.top-dy),Math.min(w,r.right+dx),Math.min(h,r.bottom+dy));
    }

    private static String buildSummary(List<FruitWatchRule.FruitReading> readings,int growing,int mature,int alerts,boolean test){
        if(readings.isEmpty()){
            return (test?"试扫完成：":"巡检完成：")+"未发现已勾选植株的在长或成熟果实";
        }
        StringBuilder sb=new StringBuilder();
        sb.append(test?"试扫完成：共读 ":"已扫 ").append(readings.size()).append(" 颗（");
        sb.append("生长 ").append(growing).append(" · 成熟 ").append(mature).append("）");
        if(alerts>0)sb.append(" · ★ ").append(alerts).append(" 颗大果达标！");
        return sb.toString();
    }
}

package com.starflower.monitor;

import android.graphics.Bitmap;
import android.graphics.Rect;
import java.util.*;
import java.util.regex.*;

/**
 * Reusable step-based automation engine with multi-gate OCR safety checks:
 * - Zero blind clicks: verifies target UI text before interacting
 * - Row-aware Craft Bench card matcher (name + icon variant tag + optional event-badge exclusion)
 * - Auto-parses "耗时 XX分钟 / X小时" from the card row
 * - Detects both full and partial material shortages (red submit button OR a/b < 1 fractions in 材料 strip)
 */
public final class ScriptEngine {
    private ScriptEngine(){}

    private static final Pattern FRACTION=Pattern.compile("(\\d+)\\s*/\\s*(\\d+)");
    private static final Pattern LONE_DENOM=Pattern.compile("^/\\s*(\\d+)$");
    private static final Pattern HOURS_MIN=Pattern.compile("(\\d+)\\s*小时(?:\\s*(\\d+)\\s*分钟?)?");
    private static final Pattern ONLY_MIN=Pattern.compile("(\\d+)\\s*分钟?");
    private static final Pattern DIGITS=Pattern.compile("\\d+");
    private static final String[][] MUTEX_GROUPS={
        {"初级","中级","高级"},
        {"催熟","营养","超能","旋风","冰冻","雷击","流星"},
        {"灌溉器","喷枪","魔杖"}
    };

    public static final class TargetNotFoundException extends IllegalStateException {
        public TargetNotFoundException(String message){super(message);}
    }

    public static final class InsufficientMaterialException extends IllegalStateException {
        public InsufficientMaterialException(String message){super(message);}
    }

    public static final class SafetyAbortException extends IllegalStateException {
        public SafetyAbortException(String message){super(message);}
    }

    /** Result of locating a tool card row inside a crafting bench list. */
    public static final class CardMatch {
        public final PpOcr.Line title;
        public final PpOcr.Line actionButton; // null when clipped near bottom edge
        public final boolean clipped;
        public final int parsedCraftMinutes; // -1 if duration pill was not read
        public CardMatch(PpOcr.Line title,PpOcr.Line actionButton,boolean clipped,int parsedCraftMinutes){
            this.title=title;this.actionButton=actionButton;this.clipped=clipped;this.parsedCraftMinutes=parsedCraftMinutes;
        }
    }

    /**
     * Guard against single-character false positives between sibling tools
     * (e.g. "初级营养灌溉器" vs "高级营养灌溉器", or "3小时" vs "9小时").
     */
    public static boolean hasConflictingToken(String recognized,String target){
        String a=normalize(recognized),b=normalize(target);
        if(a.isEmpty()||b.isEmpty())return false;
        for(String[] group:MUTEX_GROUPS){
            String required=null;
            for(String tok:group){
                if(b.contains(tok)){required=tok;break;}
            }
            if(required==null)continue;
            if(!a.contains(required))return true;
            for(String tok:group){
                if(!tok.equals(required)&&a.contains(tok))return true;
            }
        }
        List<String> targetNums=extractDigits(b);
        if(!targetNums.isEmpty()){
            List<String> candNums=extractDigits(a);
            if(!candNums.equals(targetNums))return true;
        }
        return false;
    }

    private static List<String> extractDigits(String s){
        List<String> out=new ArrayList<>();
        Matcher m=DIGITS.matcher(s);
        while(m.find())out.add(m.group());
        return out;
    }

    /** Pure-Java normalized text matching score in [0, 1] for OCR list item lookup. */
    public static double matchScore(String recognized,String target){
        String a=normalize(recognized),b=normalize(target);
        if(a.isEmpty()||b.isEmpty())return 0;
        if(hasConflictingToken(a,b))return 0;
        if(a.equals(b))return 1.0;
        if(a.contains(b))return 0.96;
        if(b.length()>=2&&b.contains(a)&&a.length()*2>=b.length())return 0.80*(a.length()/(double)b.length());
        int matched=0;
        boolean[] used=new boolean[a.length()];
        for(int i=0;i<b.length();i++){
            char ch=b.charAt(i);
            for(int j=0;j<a.length();j++){
                if(!used[j]&&a.charAt(j)==ch){used[j]=true;matched++;break;}
            }
        }
        double recall=matched/(double)b.length();
        double precision=matched/(double)a.length();
        if(b.length()<=2)return recall>=1.0?0.92:0;
        return recall>=0.75?0.5*recall+0.4*precision:0;
    }

    static String normalize(String text){
        if(text==null)return "";
        return Rules.clean(text).toLowerCase(Locale.ROOT)
            .replace("（","(").replace("）",")").replace("·","").replace("-","").replace("_","");
    }

    /** Parse craft duration pill text like "耗时30分钟", "耗时1小时", "耗时2小时" into minutes; -1 if unreadable. */
    public static int parseDurationMinutes(String text){
        String clean=normalize(text);
        if(clean.isEmpty())return -1;
        Matcher hm=HOURS_MIN.matcher(clean);
        if(hm.find()){
            int h=Integer.parseInt(hm.group(1));
            int m=hm.group(2)==null?0:Integer.parseInt(hm.group(2));
            int total=h*60+m;
            return total>=1&&total<=1440?total:-1;
        }
        Matcher om=ONLY_MIN.matcher(clean);
        if(om.find()){
            int m=Integer.parseInt(om.group(1));
            return m>=1&&m<=1440?m:-1;
        }
        return -1;
    }

    /**
     * Inspect OCR lines from the "材料:" strip on the 提交物品 dialog.
     * Returns an error description like "0/2" if any material slot is unfilled (a < b or missing red numerator "/2"),
     * or null when all recognized fractions satisfy a >= b.
     */
    public static String findUnfilledMaterial(List<PpOcr.Line> lines){
        if(lines==null||lines.isEmpty())return null;
        for(PpOcr.Line line:lines){
            if(line==null||line.value==null||line.value.confidence<0.45)continue;
            String clean=normalize(line.value.text);
            Matcher m=FRACTION.matcher(clean);
            boolean matchedFraction=false;
            while(m.find()){
                matchedFraction=true;
                int have=Integer.parseInt(m.group(1));
                int need=Integer.parseInt(m.group(2));
                if(need>0&&have<need)return have+"/"+need;
            }
            if(!matchedFraction){
                Matcher ld=LONE_DENOM.matcher(clean);
                if(ld.find()){
                    int need=Integer.parseInt(ld.group(1));
                    if(need>0)return "0/"+need;
                }
            }
        }
        return null;
    }

    /** Check whether ANY OCR line contains at least one of the expected phrases. */
    public static boolean containsAny(List<PpOcr.Line> lines,double minConfidence,String... phrases){
        if(lines==null||lines.isEmpty()||phrases==null)return false;
        for(PpOcr.Line line:lines){
            if(line==null||line.value==null||line.value.confidence<minConfidence)continue;
            String clean=normalize(line.value.text);
            for(String p:phrases){
                String np=normalize(p);
                if(!np.isEmpty()&&clean.contains(np))return true;
            }
        }
        return false;
    }

    /** Pick the best OCR line matching any of the comma/slash-separated keywords. */
    public static PpOcr.Line bestMatch(List<PpOcr.Line> lines,String keywordExpr,double minConfidence){
        if(lines==null||lines.isEmpty()||keywordExpr==null||keywordExpr.trim().isEmpty())return null;
        String[] keywords=keywordExpr.split("[,，|/\\n]+");
        PpOcr.Line best=null;
        double bestScore=0;
        for(PpOcr.Line line:lines){
            if(line==null||line.value==null||line.value.confidence<minConfidence)continue;
            for(String raw:keywords){
                String kw=raw.trim();
                if(kw.isEmpty())continue;
                double s=matchScore(line.value.text,kw);
                if(s<0.75)continue;
                double combined=s*0.8+line.value.confidence*0.2;
                if(combined>bestScore){bestScore=combined;best=line;}
            }
        }
        return best;
    }

    /**
     * Row-aware craft card matcher:
     * 1. Matches tool name (e.g. "初级催熟灌溉器" or "冰冻喷枪")
     * 2. Optionally skips rows bearing the seasonal "活动" ribbon when matching permanent catalog tools
     * 3. If variantTag is non-empty (e.g. "3小时" / "10分钟"), verifies the icon top-right badge to the LEFT
     *    of the title on the same horizontal band matches variantTag
     * 4. Parses the right-hand "耗时 XX分钟/X小时" pill on the same band
     * 5. Locates that exact row's "准备" button to the right/below the title, or flags clipped=true if cut off
     */
    public static CardMatch findCraftCard(List<PpOcr.Line> lines,int areaWidth,int areaHeight,String nameExpr,String variantTag,boolean skipEventRows,int expectedCraftMinutes,double minConfidence){
        if(lines==null||lines.isEmpty()||nameExpr==null||nameExpr.trim().isEmpty())return null;
        String[] keywords=nameExpr.split("[,，|/\\n]+");
        String normVariant=normalize(variantTag);

        CardMatch best=null;
        double bestScore=0;
        for(PpOcr.Line title:lines){
            if(title==null||title.value==null||title.value.confidence<minConfidence)continue;
            double nameScore=0;
            for(String raw:keywords){
                String kw=raw.trim();
                if(!kw.isEmpty())nameScore=Math.max(nameScore,matchScore(title.value.text,kw));
            }
            if(nameScore<0.80)continue;

            int titleH=Math.max(16,title.bottom-title.top);
            int titleCy=(title.top+title.bottom)/2;
            int yTol=Math.max(48,titleH*2);

            // Skip seasonal "活动" ribbon rows when searching for permanent tools.
            if(skipEventRows){
                boolean isEventRow=false;
                for(PpOcr.Line tag:lines){
                    if(tag==title||tag==null||tag.value==null||tag.value.confidence<0.55)continue;
                    int tagCx=(tag.left+tag.right)/2,tagCy=(tag.top+tag.bottom)/2;
                    if(tagCx<title.left&&Math.abs(tagCy-titleCy)<=yTol&&normalize(tag.value.text).contains("活动")){
                        isEventRow=true;break;
                    }
                }
                if(isEventRow)continue;
            }

            // Check optional variant badge on the icon top-right (left of title, same horizontal band).
            if(!normVariant.isEmpty()){
                boolean variantMatched=false;
                for(PpOcr.Line badge:lines){
                    if(badge==title||badge==null||badge.value==null||badge.value.confidence<0.55)continue;
                    int badgeCx=(badge.left+badge.right)/2;
                    int badgeCy=(badge.top+badge.bottom)/2;
                    if(badgeCx<title.left+Math.max(24,titleH)&&Math.abs(badgeCy-titleCy)<=yTol){
                        if(matchScore(badge.value.text,normVariant)>=0.80){
                            variantMatched=true;break;
                        }
                    }
                }
                if(!variantMatched)continue;
            }

            // Read the top-right "耗时 ..." pill on the same row.
            int parsedMins=-1;
            for(PpOcr.Line dur:lines){
                if(dur==title||dur==null||dur.value==null||dur.value.confidence<0.55)continue;
                int durCx=(dur.left+dur.right)/2,durCy=(dur.top+dur.bottom)/2;
                if(durCx>title.right&&Math.abs(durCy-titleCy)<=yTol){
                    int mins=parseDurationMinutes(dur.value.text);
                    if(mins>0){parsedMins=mins;break;}
                }
            }
            if(expectedCraftMinutes>0&&parsedMins>0&&parsedMins!=expectedCraftMinutes)continue;

            // Locate this row's yellow "准备" / "加工" button on the right half, slightly below the title.
            PpOcr.Line actionBtn=null;
            int minBtnY=title.top+Math.max(10,titleH/2);
            int maxBtnY=title.bottom+Math.max(185,titleH*5);
            int bestBtnDist=Integer.MAX_VALUE;
            for(PpOcr.Line cand:lines){
                if(cand==null||cand.value==null||cand.value.confidence<0.55)continue;
                String clean=normalize(cand.value.text);
                if(!(clean.contains("准备")||clean.contains("加工")))continue;
                int candCx=(cand.left+cand.right)/2;
                int candCy=(cand.top+cand.bottom)/2;
                if(candCx>title.left&&candCy>=minBtnY&&candCy<=maxBtnY){
                    int dist=candCy-titleCy;
                    if(dist<bestBtnDist){bestBtnDist=dist;actionBtn=cand;}
                }
            }

            boolean clipped=(actionBtn==null)||(actionBtn.bottom>areaHeight-8);
            double score=nameScore*0.8+title.value.confidence*0.2+(clipped?0:0.15);
            if(score>bestScore){
                bestScore=score;
                best=new CardMatch(title,actionBtn,clipped,parsedMins);
            }
        }
        return best;
    }

    /** Backwards-compatible overloads. */
    public static CardMatch findCraftCard(List<PpOcr.Line> lines,int areaWidth,int areaHeight,String nameExpr,String variantTag,boolean skipEventRows,double minConfidence){
        return findCraftCard(lines,areaWidth,areaHeight,nameExpr,variantTag,skipEventRows,-1,minConfidence);
    }

    public static CardMatch findCraftCard(List<PpOcr.Line> lines,int areaWidth,int areaHeight,String nameExpr,String variantTag,double minConfidence){
        return findCraftCard(lines,areaWidth,areaHeight,nameExpr,variantTag,false,-1,minConfidence);
    }

    /**
     * Check whether the "确定提交" button turned yellow (materials ready) or stayed red (materials missing).
     */
    public static boolean submitButtonReady(int[] pixels){
        if(pixels==null||pixels.length==0)return true;
        int red=0,yellow=0,total=pixels.length;
        for(int c:pixels){
            int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
            if(r>180&&g<130&&b<130&&r-g>60)red++;
            else if(r>195&&g>165&&b<145&&r-b>65&&g-b>45)yellow++;
        }
        double redRatio=red/(double)total,yellowRatio=yellow/(double)total;
        return !(redRatio>=0.25&&yellowRatio<0.10);
    }

    /** Tap a calibrated target and wait for UI animation to settle. */
    public static void tapStep(AutomationHost host,Rect target,String label,long delayAfterMs,long token,String pkg) throws Exception {
        host.checkActive(token,pkg);
        host.status(label);
        host.tap(target,token,pkg);
        if(delayAfterMs>0)host.sleep(delayAfterMs,token,pkg);
    }

    /** Swipe vertically inside a calibrated list box. scrollDown=true drags upward to reveal lower items. */
    public static void swipeList(AutomationHost host,Rect area,boolean scrollDown,float xRatio,float distanceRatio,long durationMs,long delayAfterMs,long token,String pkg) throws Exception {
        host.checkActive(token,pkg);
        float rx=Math.max(0.15f,Math.min(0.85f,xRatio));
        float cx=area.left+area.width()*rx;
        float span=Math.max(0.18f,Math.min(0.66f,distanceRatio));
        float mid=area.top+area.height()*0.52f;
        float half=area.height()*span*0.5f;
        float topY=Math.max(area.top+24,mid-half);
        float bottomY=Math.min(area.bottom-24,mid+half);
        float startY=scrollDown?bottomY:topY;
        float endY=scrollDown?topY:bottomY;
        host.swipe(cx,startY,cx,endY,Math.max(350,durationMs),token,pkg);
        if(delayAfterMs>0)host.sleep(delayAfterMs,token,pkg);
    }

    /**
     * Locate target tool in Craft Bench list, confirm bench UI is visible on page 0, nudge clipped cards,
     * and tap that exact row's "准备" button. Returns the parsed craft duration in minutes (-1 if unavailable).
     */
    public static int ocrFindAndTapCard(AutomationHost host,Rect listArea,String keyword,String variantTag,boolean skipEventRows,int maxSwipes,long settleDelayMs,long token,String pkg) throws Exception {
        return ocrFindAndTapCard(host,listArea,keyword,variantTag,skipEventRows,-1,maxSwipes,settleDelayMs,token,pkg);
    }

    public static int ocrFindAndTapCard(AutomationHost host,Rect listArea,String keyword,String variantTag,boolean skipEventRows,int expectedCraftMinutes,int maxSwipes,long settleDelayMs,long token,String pkg) throws Exception {
        int[] prevPixels=null;
        int stagnant=0;
        final float[] swipeXRatios={0.67f,0.62f,0.28f,0.52f};
        String label=variantTag==null||variantTag.isEmpty()?keyword:(keyword+"("+variantTag+")");
        for(int page=0;page<=Math.max(0,maxSwipes);page++){
            host.checkActive(token,pkg);
            Bitmap frame=host.capture(token);
            Bitmap crop=null;
            CardMatch match=null;
            boolean looksLikeBench=false;
            boolean looksLikePendingNpc=false;
            try{
                crop=FrameOps.crop(frame,listArea);
                int[] curPixels=FrameOps.pixels(crop);
                if(prevPixels!=null&&FrameOps.meanAbsDiff(prevPixels,curPixels)<2.0){
                    stagnant++;
                    if(stagnant>=3)break;
                }else stagnant=0;
                prevPixels=curPixels;

                List<PpOcr.Line> lines=host.ocr().lines(crop);
                looksLikeBench=containsAny(lines,0.55,"准备","耗时","制作台","加工");
                looksLikePendingNpc=containsAny(lines,0.55,"放弃制作")&&containsAny(lines,0.55,"提交物品");
                if(page==0&&!looksLikeBench){
                    if(looksLikePendingNpc){
                        throw new SafetyAbortException("加工机正处于「准备中」未提交状态（弹出鸽王对话），请先在游戏内点击「放弃制作」后再启动");
                    }
                    throw new SafetyAbortException("未检测到「制作台」列表界面（可能正在加工中、被风吹偏或弹窗遮挡），已中止操作避免误点");
                }
                match=findCraftCard(lines,crop.getWidth(),crop.getHeight(),keyword,variantTag,skipEventRows,expectedCraftMinutes,0.62);
            }finally{
                if(crop!=null&&!crop.isRecycled())crop.recycle();
                if(frame!=null&&!frame.isRecycled())frame.recycle();
            }

            if(match!=null){
                if(!match.clipped&&match.actionButton!=null){
                    Rect btnRect=new Rect(
                        listArea.left+match.actionButton.left,
                        listArea.top+match.actionButton.top,
                        listArea.left+match.actionButton.right,
                        listArea.top+match.actionButton.bottom
                    );
                    host.status("自动工具 · 已定位「"+label+"」，点击该行「准备」");
                    host.tap(btnRect,token,pkg);
                    if(settleDelayMs>0)host.sleep(settleDelayMs,token,pkg);
                    return match.parsedCraftMinutes;
                }
                if(page<maxSwipes){
                    host.status("自动工具 · 找到「"+label+"」但按钮靠底，微调上移列表");
                    swipeList(host,listArea,true,swipeXRatios[stagnant%swipeXRatios.length],0.26f,500,settleDelayMs,token,pkg);
                    continue;
                }
            }

            if(page<maxSwipes){
                float xRatio=swipeXRatios[stagnant%swipeXRatios.length];
                host.status("自动工具 · 列表暂未见「"+label+"」，平滑下滑（"+(page+1)+"/"+maxSwipes+"）");
                swipeList(host,listArea,true,xRatio,DeviceProfile.swipeDistanceRatio(),580,settleDelayMs,token,pkg);
            }
        }
        throw new TargetNotFoundException("在制作台中未找到「"+label+"」（已下滑 "+maxSwipes+" 次），请检查工具名称、规格标签或增大最大下滑次数");
    }

    /** Pure-coordinate fallback: swipe a fixed number of times inside listArea, then tap fixed toolPoint. */
    public static void coordSwipeAndTap(AutomationHost host,Rect listArea,int fixedSwipes,Rect toolPoint,long settleDelayMs,long token,String pkg) throws Exception {
        for(int i=0;i<fixedSwipes;i++){
            host.status("自动工具 · 按设定平滑下滑列表（"+(i+1)+"/"+fixedSwipes+"）");
            swipeList(host,listArea,true,0.67f,DeviceProfile.swipeDistanceRatio(),580,settleDelayMs,token,pkg);
        }
        tapStep(host,toolPoint,"自动工具 · 点击固定「准备」位置",settleDelayMs,token,pkg);
    }
}

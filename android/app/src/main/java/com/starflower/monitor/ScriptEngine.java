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
        public final String matchedTitle;    // actual OCR title (e.g. "瑞雪喷枪" for seasonal Event Gun)
        public final String cardZeroShortage; // e.g. "0/1" if card itself visibly shows zero material
        public CardMatch(PpOcr.Line title,PpOcr.Line actionButton,boolean clipped,int parsedCraftMinutes){
            this(title,actionButton,clipped,parsedCraftMinutes,title!=null&&title.value!=null?title.value.text:"",null);
        }
        public CardMatch(PpOcr.Line title,PpOcr.Line actionButton,boolean clipped,int parsedCraftMinutes,String matchedTitle,String cardZeroShortage){
            this.title=title;this.actionButton=actionButton;this.clipped=clipped;
            this.parsedCraftMinutes=parsedCraftMinutes;
            this.matchedTitle=matchedTitle==null?"":matchedTitle;
            this.cardZeroShortage=cardZeroShortage;
        }
    }

    /** Result of tapping a located Craft Bench card's "准备" button. */
    public static final class LocateResult {
        public final int parsedCraftMinutes;
        public final String discoveredTitle;
        public LocateResult(int parsedCraftMinutes,String discoveredTitle){
            this.parsedCraftMinutes=parsedCraftMinutes;
            this.discoveredTitle=discoveredTitle==null?"":discoveredTitle;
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

    /**
     * Conservative zero-stock detector for small Craft Bench card rows:
     * only triggers when a material slot clearly shows 0/b (or lone /b where red 0 was dropped),
     * preventing false positives from tiny 10/10 OCR glitches while catching 0/1 / 0/2 / 0/3 before clicking 准备.
     */
    public static String findZeroMaterial(List<PpOcr.Line> lines){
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
                if(need>0&&have==0)return "0/"+need;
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

    /** Detect top-left "活动" diagonal badge using OCR OR bright golden-yellow corner ribbon pixels. */
    public static boolean hasEventBadge(List<PpOcr.Line> lines,int[] cropPixels,int areaWidth,int areaHeight,PpOcr.Line title){
        int titleH=Math.max(16,title.bottom-title.top);
        int titleCy=(title.top+title.bottom)/2;
        int yTol=Math.max(48,titleH*2);
        if(lines!=null){
            for(PpOcr.Line tag:lines){
                if(tag==title||tag==null||tag.value==null||tag.value.confidence<0.48)continue;
                int tagCx=(tag.left+tag.right)/2,tagCy=(tag.top+tag.bottom)/2;
                if(tagCx<title.left&&Math.abs(tagCy-titleCy)<=yTol&&normalize(tag.value.text).contains("活动")){
                    return true;
                }
            }
        }
        if(cropPixels==null||cropPixels.length<areaWidth*areaHeight||areaWidth<80||areaHeight<80)return false;
        // Sample ONLY the tight top-left diagonal corner triangle of the card icon so centered golden
        // artwork (such as 流星魔杖's yellow shooting star) never false-positives as an "活动" ribbon.
        int x0=Math.max(0,Math.round(areaWidth*0.030f));
        int x1=Math.min(areaWidth,Math.min(title.left,Math.round(areaWidth*0.105f)));
        int y0=Math.max(0,title.top-Math.round(titleH*0.30f));
        int y1=Math.min(areaHeight,title.bottom+Math.round(titleH*0.60f));
        if(x1-x0<10||y1-y0<10)return false;
        int gold=0,total=0;
        for(int y=y0;y<y1;y+=2){
            int row=y*areaWidth;
            for(int x=x0;x<x1;x+=2){
                int c=cropPixels[row+x];
                int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                if(r>205&&g>155&&b<120&&(r-b)>95&&(g-b)>55)gold++;
                total++;
            }
        }
        return total>0&&(gold/(double)total)>=0.080;
    }

    /**
     * Classify the 1st material icon on an Event Spray Gun card row by its vivid color signature:
     * - 催熟 (ripen): vivid red rocket, low yellow/green
     * - 营养 (nutri): vivid purple 3-nozzle, near-zero red
     * - 超能 (super): rainbow arch (BOTH vivid red AND vivid yellow/green)
     * Returns "", "ripen", "nutri", or "super".
     */
    public static String classifyIrrigationIcon(int[] cropPixels,int areaWidth,int areaHeight,int x0,int y0,int x1,int y1){
        if(cropPixels==null||cropPixels.length<areaWidth*areaHeight)return "";
        int lx=Math.max(0,x0),rx=Math.min(areaWidth,x1);
        int ty=Math.max(0,y0),by=Math.min(areaHeight,y1);
        if(rx-lx<14||by-ty<14)return "";
        int red=0,purple=0,yelGrn=0,total=0;
        // Sample upper/center 78% of the icon box to focus on artwork and skip bottom fraction text.
        int artBottom=ty+Math.max(12,Math.round((by-ty)*0.78f));
        for(int y=ty;y<artBottom;y+=2){
            int row=y*areaWidth;
            for(int x=lx;x<rx;x+=2){
                int c=cropPixels[row+x];
                int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                if(r>180&&g<100&&b<100&&(r-g)>90)red++;
                else if(r>110&&b>150&&(b-g)>20&&(r-g)>10)purple++;
                else if((r>200&&g>165&&b<105&&(r-b)>95)||(g>145&&(g-r)>20&&(g-b)>20))yelGrn++;
                total++;
            }
        }
        if(total==0)return "";
        double redR=red/(double)total,purpR=purple/(double)total,ygR=yelGrn/(double)total;
        if(purpR>=0.040&&redR<0.025)return CraftCatalog.MAT_NUTRI;
        if(redR>=0.030&&ygR>=0.035)return CraftCatalog.MAT_SUPER;
        if(redR>=0.045&&ygR<0.035&&purpR<0.025)return CraftCatalog.MAT_RIPEN;
        return "";
    }

    private static String detectRowZeroShortage(List<PpOcr.Line> lines,PpOcr.Line title,PpOcr.Line actionBtn,int areaWidth){
        int titleH=Math.max(16,title.bottom-title.top);
        int minX=Math.max(0,title.left-Math.round(titleH*0.5f));
        int maxX=actionBtn!=null?actionBtn.left:Math.round(areaWidth*0.78f);
        int minY=title.bottom+Math.max(4,titleH/4);
        int maxY=actionBtn!=null?(actionBtn.bottom+Math.round(titleH*0.8f)):(title.bottom+Math.max(185,titleH*5));
        List<PpOcr.Line> matLines=new ArrayList<>();
        for(PpOcr.Line cand:lines){
            if(cand==null||cand==title||cand==actionBtn||cand.value==null)continue;
            int cx=(cand.left+cand.right)/2,cy=(cand.top+cand.bottom)/2;
            if(cx>=minX&&cx<=maxX&&cy>=minY&&cy<=maxY)matLines.add(cand);
        }
        return findZeroMaterial(matLines);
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
    public static CardMatch findCraftCard(List<PpOcr.Line> lines,int[] cropPixels,int areaWidth,int areaHeight,String nameExpr,String variantTag,boolean skipEventRows,int expectedCraftMinutes,double minConfidence){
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
            if(skipEventRows&&hasEventBadge(lines,cropPixels,areaWidth,areaHeight,title))continue;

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
            String zeroShortage=clipped?null:detectRowZeroShortage(lines,title,actionBtn,areaWidth);
            double score=nameScore*0.8+title.value.confidence*0.2+(clipped?0:0.15);
            if(score>bestScore){
                bestScore=score;
                best=new CardMatch(title,actionBtn,clipped,parsedMins,title.value.text,zeroShortage);
            }
        }
        return best;
    }

    /** Backwards-compatible overloads. */
    public static CardMatch findCraftCard(List<PpOcr.Line> lines,int areaWidth,int areaHeight,String nameExpr,String variantTag,boolean skipEventRows,int expectedCraftMinutes,double minConfidence){
        return findCraftCard(lines,null,areaWidth,areaHeight,nameExpr,variantTag,skipEventRows,expectedCraftMinutes,minConfidence);
    }

    public static CardMatch findCraftCard(List<PpOcr.Line> lines,int areaWidth,int areaHeight,String nameExpr,String variantTag,boolean skipEventRows,double minConfidence){
        return findCraftCard(lines,null,areaWidth,areaHeight,nameExpr,variantTag,skipEventRows,-1,minConfidence);
    }

    public static CardMatch findCraftCard(List<PpOcr.Line> lines,int areaWidth,int areaHeight,String nameExpr,String variantTag,double minConfidence){
        return findCraftCard(lines,null,areaWidth,areaHeight,nameExpr,variantTag,false,-1,minConfidence);
    }

    /**
     * Locate one of the top-3 seasonal Event Spray Gun rows ("活动" badge + "<xx>喷枪" title above permanent items)
     * matching the user's chosen irrigation material (催熟 / 营养 / 超能).
     * Returns null if NO seasonal Event Spray Gun is present (e.g. early-season absence -> caller safely aborts!).
     */
    public static CardMatch findEventSprayCard(List<PpOcr.Line> lines,int[] cropPixels,int areaWidth,int areaHeight,int targetSlotIndex,String targetMaterialKey,double minConfidence){
        if(lines==null||lines.isEmpty())return null;
        // Find top Y of any permanent anchor item on this page (旋风/冰冻灌溉器, 雷击/流星魔杖, 冰冻/雷击喷枪).
        int firstPermY=Integer.MAX_VALUE;
        for(PpOcr.Line line:lines){
            if(line==null||line.value==null||line.value.confidence<0.55)continue;
            String c=normalize(line.value.text);
            if(c.contains("旋风灌溉器")||c.contains("冰冻灌溉器")||c.contains("雷击魔杖")||c.contains("流星魔杖")
                ||c.contains("冰冻喷枪")||c.contains("雷击喷枪")||c.contains("催熟灌溉器")||c.contains("营养灌溉器")||c.contains("超能灌溉器")){
                if(line.top<firstPermY)firstPermY=line.top;
            }
        }

        List<PpOcr.Line> eventTitles=new ArrayList<>();
        for(PpOcr.Line title:lines){
            if(title==null||title.value==null||title.value.confidence<minConfidence)continue;
            String clean=normalize(title.value.text);
            if(!clean.contains("喷枪"))continue;
            // Permanent spray guns are NEVER seasonal event spray guns!
            if(clean.contains("冰冻喷枪")||clean.contains("雷击喷枪"))continue;
            // Event guns MUST sit above permanent tools on page 0.
            if(title.top>=firstPermY)continue;
            // Must bear the top-left "活动" badge (OCR or golden diagonal ribbon).
            if(!hasEventBadge(lines,cropPixels,areaWidth,areaHeight,title))continue;
            eventTitles.add(title);
        }
        if(eventTitles.isEmpty())return null;

        eventTitles.sort(Comparator.comparingInt(a->a.top));
        // Deduplicate multiple OCR boxes that belong to the same card row.
        List<PpOcr.Line> rows=new ArrayList<>();
        for(PpOcr.Line t:eventTitles){
            int th=Math.max(16,t.bottom-t.top);
            if(!rows.isEmpty()&&Math.abs(t.top-rows.get(rows.size()-1).top)<th*2)continue;
            rows.add(t);
        }

        // Build CardMatch + optional visual 1st-material classification for each detected event row.
        List<CardMatch> cards=new ArrayList<>();
        List<String> visualMats=new ArrayList<>();
        for(PpOcr.Line title:rows){
            int titleH=Math.max(16,title.bottom-title.top);
            int titleCy=(title.top+title.bottom)/2;
            int yTol=Math.max(48,titleH*2);

            int parsedMins=-1;
            for(PpOcr.Line dur:lines){
                if(dur==title||dur==null||dur.value==null||dur.value.confidence<0.55)continue;
                int durCx=(dur.left+dur.right)/2,durCy=(dur.top+dur.bottom)/2;
                if(durCx>title.right&&Math.abs(durCy-titleCy)<=yTol){
                    int mins=parseDurationMinutes(dur.value.text);
                    if(mins>0){parsedMins=mins;break;}
                }
            }

            PpOcr.Line actionBtn=null;
            int minBtnY=title.top+Math.max(10,titleH/2);
            int maxBtnY=title.bottom+Math.max(185,titleH*5);
            int bestBtnDist=Integer.MAX_VALUE;
            for(PpOcr.Line cand:lines){
                if(cand==null||cand.value==null||cand.value.confidence<0.55)continue;
                String clean=normalize(cand.value.text);
                if(!(clean.contains("准备")||clean.contains("加工")))continue;
                int candCx=(cand.left+cand.right)/2,candCy=(cand.top+cand.bottom)/2;
                if(candCx>title.left&&candCy>=minBtnY&&candCy<=maxBtnY){
                    int dist=candCy-titleCy;
                    if(dist<bestBtnDist){bestBtnDist=dist;actionBtn=cand;}
                }
            }

            boolean clipped=(actionBtn==null)||(actionBtn.bottom>areaHeight-8);
            String zeroShortage=clipped?null:detectRowZeroShortage(lines,title,actionBtn,areaWidth);
            cards.add(new CardMatch(title,actionBtn,clipped,parsedMins,title.value.text,zeroShortage));

            int iconX0=Math.max(0,title.left-Math.round(titleH*0.15f));
            int iconX1=Math.min(areaWidth,title.left+Math.round(areaWidth*0.095f));
            int iconY0,iconY1;
            if(actionBtn!=null){
                int bh=Math.max(24,actionBtn.bottom-actionBtn.top);
                iconY0=Math.max(0,actionBtn.top-Math.round(bh*0.10f));
                iconY1=Math.min(areaHeight,actionBtn.bottom+Math.round(bh*0.05f));
            }else{
                iconY0=title.bottom+Math.round(titleH*1.8f);
                iconY1=Math.min(areaHeight,title.bottom+Math.round(titleH*4.2f));
            }
            visualMats.add(classifyIrrigationIcon(cropPixels,areaWidth,areaHeight,iconX0,iconY0,iconX1,iconY1));
        }

        // Prefer unique visual match on 1st material icon (resilient even if a season reorders the 3 recipes!).
        if(targetMaterialKey!=null&&!targetMaterialKey.isEmpty()){
            int visIdx=-1,visCount=0;
            for(int i=0;i<visualMats.size();i++){
                if(targetMaterialKey.equals(visualMats.get(i))){visIdx=i;visCount++;}
            }
            if(visCount==1)return cards.get(visIdx);
        }

        // Canonical top-to-bottom slot order (0=催熟, 1=营养, 2=超能).
        if(targetSlotIndex>=0&&targetSlotIndex<cards.size())return cards.get(targetSlotIndex);
        return null;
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
        return ocrFindAndTapCard(host,listArea,keyword,variantTag,skipEventRows,-1,maxSwipes,settleDelayMs,token,pkg).parsedCraftMinutes;
    }

    public static LocateResult ocrFindAndTapCard(AutomationHost host,Rect listArea,String keyword,String variantTag,boolean skipEventRows,int expectedCraftMinutes,int maxSwipes,long settleDelayMs,long token,String pkg) throws Exception {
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
                match=findCraftCard(lines,curPixels,crop.getWidth(),crop.getHeight(),keyword,variantTag,skipEventRows,expectedCraftMinutes,0.62);
            }finally{
                if(crop!=null&&!crop.isRecycled())crop.recycle();
                if(frame!=null&&!frame.isRecycled())frame.recycle();
            }

            if(match!=null){
                if(!match.clipped&&match.actionButton!=null){
                    if(match.cardZeroShortage!=null){
                        throw new InsufficientMaterialException("制作「"+label+"」材料不足（列表显示 "+match.cardZeroShortage+"），未点击准备且未消耗任何物品");
                    }
                    Rect btnRect=new Rect(
                        listArea.left+match.actionButton.left,
                        listArea.top+match.actionButton.top,
                        listArea.left+match.actionButton.right,
                        listArea.top+match.actionButton.bottom
                    );
                    host.status("自动工具 · 已定位「"+label+"」，点击该行「准备」");
                    host.tap(btnRect,token,pkg);
                    if(settleDelayMs>0)host.sleep(settleDelayMs,token,pkg);
                    return new LocateResult(match.parsedCraftMinutes,match.matchedTitle);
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

    /**
     * Locate & tap one of the top-3 seasonal Event Spray Gun rows ("活动" badge + "<xx>喷枪")
     * using the user's selected irrigation material (催熟 / 营养 / 超能).
     * Immediately aborts on page 0 if no "活动" spray gun is present (early season / event ended),
     * preventing any accidental tap on 旋风灌溉器 / 冰冻灌溉器 / 雷击魔杖.
     */
    public static LocateResult ocrFindAndTapEventSpray(AutomationHost host,Rect listArea,int targetSlotIndex,String materialKey,String displayLabel,long settleDelayMs,long token,String pkg) throws Exception {
        for(int attempt=0;attempt<2;attempt++){
            host.checkActive(token,pkg);
            Bitmap frame=host.capture(token);
            Bitmap crop=null;
            CardMatch match=null;
            boolean looksLikeBench=false;
            boolean looksLikePendingNpc=false;
            boolean anyEventGunVisible=false;
            try{
                crop=FrameOps.crop(frame,listArea);
                int[] curPixels=FrameOps.pixels(crop);
                List<PpOcr.Line> lines=host.ocr().lines(crop);
                looksLikeBench=containsAny(lines,0.55,"准备","耗时","制作台","加工");
                looksLikePendingNpc=containsAny(lines,0.55,"放弃制作")&&containsAny(lines,0.55,"提交物品");
                if(attempt==0&&!looksLikeBench){
                    if(looksLikePendingNpc){
                        throw new SafetyAbortException("加工机正处于「准备中」未提交状态（弹出鸽王对话），请先在游戏内点击「放弃制作」后再启动");
                    }
                    throw new SafetyAbortException("未检测到「制作台」列表界面（可能正在加工中、被风吹偏或弹窗遮挡），已中止操作避免误点");
                }
                match=findEventSprayCard(lines,curPixels,crop.getWidth(),crop.getHeight(),targetSlotIndex,materialKey,0.58);
                if(match==null){
                    anyEventGunVisible=findEventSprayCard(lines,curPixels,crop.getWidth(),crop.getHeight(),0,"",0.58)!=null;
                }else{
                    anyEventGunVisible=true;
                }
            }finally{
                if(crop!=null&&!crop.isRecycled())crop.recycle();
                if(frame!=null&&!frame.isRecycled())frame.recycle();
            }

            if(!anyEventGunVisible){
                throw new SafetyAbortException("当前制作台顶部未检测到带「活动」标志的「xx喷枪」（可能处于赛季初空窗期或本期活动已结束），已安全暂停避免误做其他工具");
            }
            if(match!=null&&!match.clipped&&match.actionButton!=null){
                String shownName=match.matchedTitle.isEmpty()?displayLabel:(match.matchedTitle+"（"+CraftCatalog.eventMaterialLabel(materialKey)+"）");
                if(match.cardZeroShortage!=null){
                    throw new InsufficientMaterialException("制作「"+shownName+"」材料不足（列表显示 "+match.cardZeroShortage+"），未点击准备且未消耗任何物品");
                }
                Rect btnRect=new Rect(
                    listArea.left+match.actionButton.left,
                    listArea.top+match.actionButton.top,
                    listArea.left+match.actionButton.right,
                    listArea.top+match.actionButton.bottom
                );
                host.status("自动工具 · 已识别活动喷枪「"+shownName+"」，点击该行「准备」");
                host.tap(btnRect,token,pkg);
                if(settleDelayMs>0)host.sleep(settleDelayMs,token,pkg);
                return new LocateResult(match.parsedCraftMinutes,match.matchedTitle);
            }
            if(attempt==0){
                host.status("自动工具 · 活动喷枪目标行靠底，微调上移列表");
                swipeList(host,listArea,true,0.67f,0.28f,500,settleDelayMs,token,pkg);
            }
        }
        throw new TargetNotFoundException("检测到活动喷枪但未定位到「"+displayLabel+"」对应的配方行，已安全中止避免误选原料");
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

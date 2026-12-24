package com.starflower.monitor;

import java.util.*;
import java.util.regex.*;

/**
 * Pure-Java vision & geometry engine for 植株管理（奇迹农场）.
 * Zero Android Bitmap dependency so every detector can be unit-tested directly on real screenshots.
 *
 * Handles BOTH card display rules:
 *  - Multi-fruit plants (多果植株): every individual plant has its own header bar (toggle + name).
 *  - Single-fruit plants (单果植株): all fruits of the same species fold under ONE header in a 4-col multi-row grid.
 */
public final class FarmVision {
    private FarmVision(){}

    private static final String[] RARITY_TAGS={"神话","史诗","传说","稀有","普通","臻藏","非凡","至臻","典藏"};
    private static final String[] PET_TOAST_TOKENS={"释放技能","冷却时间","但失败了","减少了","获得了","触发了"};
    private static final Pattern KG_INLINE=Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*(公斤|千克|[kK][gG])");

    /** One detected plant header bar inside the scrollable plant list viewport. */
    public static final class HeaderRow {
        public final int top,bottom,centerY;
        public final int toggleLeft,toggleTop,toggleRight,toggleBottom;
        public final int toggleState; // ToggleVision.EXPANDED or COLLAPSED
        public final String name;
        public final double nameConfidence;

        public HeaderRow(
            int top,int bottom,int centerY,
            int toggleLeft,int toggleTop,int toggleRight,int toggleBottom,
            int toggleState,String name,double nameConfidence
        ){
            this.top=top;this.bottom=bottom;this.centerY=centerY;
            this.toggleLeft=toggleLeft;this.toggleTop=toggleTop;
            this.toggleRight=toggleRight;this.toggleBottom=toggleBottom;
            this.toggleState=toggleState;
            this.name=name==null?"":name;
            this.nameConfidence=nameConfidence;
        }

        public int toggleCenterX(){return (toggleLeft+toggleRight)/2;}
        public int toggleCenterY(){return (toggleTop+toggleBottom)/2;}
        public boolean isExpanded(){return toggleState==ToggleVision.EXPANDED;}
        public boolean isCollapsed(){return toggleState==ToggleVision.COLLAPSED;}
    }

    /** One 4-column fruit tile slot inside an expanded plant's vertical band. */
    public static final class TileSlot {
        public final int rowIndex,colIndex;
        public final int left,top,right,bottom;
        public final boolean occupied;

        public TileSlot(int rowIndex,int colIndex,int left,int top,int right,int bottom,boolean occupied){
            this.rowIndex=rowIndex;this.colIndex=colIndex;
            this.left=left;this.top=top;this.right=right;this.bottom=bottom;
            this.occupied=occupied;
        }

        public int width(){return right-left;}
        public int height(){return bottom-top;}
        public int centerX(){return (left+right)/2;}
        public int centerY(){return (top+bottom)/2;}
    }

    /** One horizontal row of up to 4 fruit tiles. */
    public static final class FruitRow {
        public final int rowIndex;
        public final int top,bottom,centerY;
        public final boolean topClipped,bottomClipped;
        public final List<TileSlot> occupiedTiles;

        public FruitRow(int rowIndex,int top,int bottom,boolean topClipped,boolean bottomClipped,List<TileSlot> occupiedTiles){
            this.rowIndex=rowIndex;this.top=top;this.bottom=bottom;this.centerY=(top+bottom)/2;
            this.topClipped=topClipped;this.bottomClipped=bottomClipped;
            this.occupiedTiles=Collections.unmodifiableList(occupiedTiles);
        }
    }

    /** Parsed tile bottom label: either growing percent (0..99) or mature weight (100% + ripeKg). */
    public static final class TileLabel {
        public final double percent;
        public final double ripeKg; // NaN if growing
        public final String rawText;
        public final double confidence;

        public TileLabel(double percent,double ripeKg,String rawText,double confidence){
            this.percent=percent;this.ripeKg=ripeKg;
            this.rawText=rawText==null?"":rawText;this.confidence=confidence;
        }

        public boolean isMature(){return Double.isFinite(percent)&&percent>=100&&Double.isFinite(ripeKg);}
        public boolean isGrowing(){return Double.isFinite(percent)&&percent>=0&&percent<100;}
    }

    /** Normalize plant name for matching: strip whitespace, punctuation, and game rarity tags. */
    public static String normalizePlantName(String raw){
        if(raw==null)return "";
        String s=Rules.clean(raw)
            .replace("★","").replace("☆","").replace("+","").replace("·","")
            .replace("（","").replace("）","").replace("(","").replace(")","");
        for(String tag:RARITY_TAGS){
            if(s.endsWith(tag)&&s.length()>tag.length()){
                s=s.substring(0,s.length()-tag.length());
            }
        }
        return s.trim();
    }

    public static boolean isRarityOnly(String raw){
        String s=Rules.clean(raw==null?"":raw).replace("★","").replace("☆","").replace("+","");
        for(String tag:RARITY_TAGS)if(s.equals(tag))return true;
        return false;
    }

    public static boolean isPetToastText(String raw){
        if(raw==null||raw.isEmpty())return false;
        String s=Rules.clean(raw);
        for(String tok:PET_TOAST_TOKENS)if(s.contains(tok))return true;
        return false;
    }

    /** Match a detected plant header name against a user's watched plant name. */
    public static boolean plantNameMatches(String detectedName,String targetName){
        String a=normalizePlantName(detectedName),b=normalizePlantName(targetName);
        if(a.isEmpty()||b.isEmpty())return false;
        if(a.equals(b))return true;
        // Allow exact prefix/containment when rarity badge or trailing artifact leaked onto header text
        if(a.startsWith(b)&&a.length()<=b.length()+2)return true;
        if(b.length()>=3&&a.contains(b)&&a.length()<=b.length()+3)return true;
        // Allow 1-character OCR typo for >=3 char names of same length (e.g. 星光羽翼树 vs 星光羽翼村)
        if(a.length()==b.length()&&b.length()>=3){
            int match=0;
            for(int i=0;i<b.length();i++)if(a.charAt(i)==b.charAt(i))match++;
            return match>=b.length()-1;
        }
        return false;
    }

    /**
     * Detect every visible plant header row inside list_panel using:
     *  1. Dark rounded toggle button with mint chevron at right edge (0.89..0.97 * listW)
     *  2. Pure-white header bar background immediately left of toggle button (0.74..0.87 * listW)
     *  3. Matching OCR plant name line on the same y-band (ignoring pet skill toasts & rarity tags)
     */
    public static List<HeaderRow> detectHeaders(int[] pixels,int w,int h,List<PpOcr.Line> ocrLines){
        List<HeaderRow> out=new ArrayList<>();
        if(pixels==null||pixels.length<w*h||w<100||h<60)return out;

        int btnSize=Math.max(16,Math.round(w*0.055f));
        int tx0=Math.max(0,Math.round(w*0.885f));
        int tx1=Math.min(w-1,Math.round(w*0.975f));
        int tSpan=Math.max(1,tx1-tx0+1);

        // Step 1: scan each row in the right toggle column for dark button + mint chevron pixels.
        boolean[] rowHit=new boolean[h];
        for(int y=0;y<h;y++){
            int rowOff=y*w,darkOrMint=0;
            for(int x=tx0;x<=tx1;x++){
                int c=pixels[rowOff+x];
                int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                boolean dark=(r<95&&g<120&&b<105);
                boolean mint=(g>=115&&g-r>=35&&b>=65&&g>=b*0.9);
                if(dark||mint)darkOrMint++;
            }
            rowHit[y]=darkOrMint>=Math.max(8,Math.round(btnSize*0.62f));
        }

        // Step 2: group contiguous y-runs into candidate toggle buttons (bridging 2px noise gaps).
        int y=0;
        while(y<h){
            if(!rowHit[y]){y++;continue;}
            int start=y;
            int gap=0;
            while(y<h){
                if(rowHit[y]){gap=0;y++;}
                else if(gap<2&&y+1<h&&rowHit[y+1]){gap++;y++;}
                else break;
            }
            int end=y-1;
            int runH=end-start+1;
            if(runH<Math.round(btnSize*0.55f)||runH>Math.round(btnSize*1.65f))continue;

            int cy=(start+end)/2;
            // Refine exact horizontal extent of the dark square around cy.
            int bx0=tx1,bx1=tx0;
            for(int sy=Math.max(start,cy-runH/3);sy<=Math.min(end,cy+runH/3);sy++){
                int rowOff=sy*w;
                for(int x=tx0;x<=tx1;x++){
                    int c=pixels[rowOff+x];
                    int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                    if((r<95&&g<120&&b<105)||(g>=115&&g-r>=35&&b>=65&&g>=b*0.9)){
                        if(x<bx0)bx0=x;
                        if(x>bx1)bx1=x;
                    }
                }
            }
            int runW=bx1-bx0+1;
            if(runW<Math.round(btnSize*0.55f)||runW>Math.round(btnSize*1.65f))continue;

            // Step 3: confirm clean white header bar immediately left of toggle button.
            int wx0=Math.round(w*0.74f),wx1=Math.min(bx0-4,Math.round(w*0.87f));
            int wy0=Math.max(0,cy-btnSize/3),wy1=Math.min(h-1,cy+btnSize/3);
            int white=0,total=0;
            for(int sy=wy0;sy<=wy1;sy+=2){
                int rowOff=sy*w;
                for(int sx=wx0;sx<=wx1;sx+=3){
                    int c=pixels[rowOff+sx];
                    int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                    if(r>=225&&g>=225&&b>=225&&Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<=24)white++;
                    total++;
                }
            }
            if(total>0&&white/(double)total<0.62)continue;

            // Step 4: verify mint chevron direction via ToggleVision.
            int cl=Math.max(0,bx0-4),ct=Math.max(0,start-4),cr=Math.min(w,bx1+5),cb=Math.min(h,end+5);
            int[] crop=PpOcr.crop(pixels,w,cl,ct,cr,cb);
            int dir=ToggleVision.direction(crop,cr-cl,cb-ct);
            if(dir==ToggleVision.UNKNOWN)continue;

            int barHalfH=Math.round(w*0.048f);
            int barTop=Math.max(0,cy-barHalfH);
            int barBot=Math.min(h,cy+barHalfH);

            // Step 5: associate OCR plant name on this header's y-band.
            String bestName="";
            double bestConf=0;
            if(ocrLines!=null){
                List<PpOcr.Line> band=new ArrayList<>();
                for(PpOcr.Line line:ocrLines){
                    if(line.value==null||line.value.text==null)continue;
                    int lcy=(line.top+line.bottom)/2;
                    if(Math.abs(lcy-cy)>Math.round(w*0.048f))continue;
                    if(line.left<Math.round(w*0.06f)||line.left>Math.round(w*0.55f))continue;
                    if(isPetToastText(line.value.text))continue;
                    if(isRarityOnly(line.value.text))continue;
                    String cleaned=normalizePlantName(line.value.text);
                    if(cleaned.isEmpty())continue;
                    band.add(line);
                }
                band.sort(Comparator.comparingInt(a->a.left));
                if(!band.isEmpty()){
                    PpOcr.Line leftmost=band.get(0);
                    bestName=normalizePlantName(leftmost.value.text);
                    bestConf=leftmost.value.confidence;
                }
            }
            out.add(new HeaderRow(barTop,barBot,cy,bx0,start,bx1+1,end+1,dir,bestName,bestConf));
        }
        return out;
    }

    /**
     * Detect occupied fruit tile rows inside vertical band [bandTop, bandBottom] of list_panel.
     * Works even when the plant's own header has scrolled off-screen above (e.g. large single-fruit collapsed groups).
     */
    public static List<FruitRow> detectFruitRows(int[] pixels,int w,int h,int bandTop,int bandBottom){
        List<FruitRow> rows=new ArrayList<>();
        int top=Math.max(0,bandTop),bot=Math.min(h,bandBottom);
        if(pixels==null||pixels.length<w*h||w<100||bot-top<Math.round(w*0.10f))return rows;

        int fullTileH=Math.round(w*0.236f);
        int col0Left=Math.round(w*0.045f);
        int col0Right=Math.round(w*0.215f);
        int col0Span=Math.max(1,col0Right-col0Left+1);

        // Scan Column 0 vertically to locate horizontal fruit tile bands (tiles fill left-to-right from col 0).
        boolean[] tileLine=new boolean[bot-top];
        for(int y=top;y<bot;y++){
            int rowOff=y*w,nonBg=0,checked=0;
            for(int x=col0Left;x<=col0Right;x+=2){
                if(!isPanelBackgroundPixel(pixels[rowOff+x]))nonBg++;
                checked++;
            }
            tileLine[y-top]=checked>0&&nonBg/(double)checked>=0.24;
        }

        int i=0,n=tileLine.length;
        int rowIdx=0;
        int minRowH=Math.max(40,Math.round(w*0.115f));
        int maxSingleRowH=Math.round(w*0.275f);
        int rowPitch=Math.round(w*0.249f);
        while(i<n){
            if(!tileLine[i]){i++;continue;}
            int s=i,gap=0;
            while(i<n){
                if(tileLine[i]){gap=0;i++;}
                else if(gap<6&&i+1<n&&hasTrueWithin(tileLine,i+1,Math.min(n-1,i+6))){gap++;i++;}
                else break;
            }
            int e=i-1;
            // Trim trailing false gap pixels
            while(e>s&&!tileLine[e])e--;
            int ry0=top+s,ry1=top+e+1;
            int runH=ry1-ry0;
            if(runH<minRowH)continue;

            // If two adjacent rows merged across a narrow gap (e.g. yellow selection border bridges gap),
            // split cleanly along rowPitch boundaries!
            if(runH>maxSingleRowH){
                int cur=ry0;
                while(cur+minRowH<=ry1){
                    int segBot=Math.min(ry1,cur+fullTileH);
                    addFruitRowIfValid(rows,pixels,w,h,rowIdx++,cur,segBot,fullTileH);
                    cur+=rowPitch;
                }
            }else{
                addFruitRowIfValid(rows,pixels,w,h,rowIdx++,ry0,ry1,fullTileH);
            }
        }
        return rows;
    }

    private static boolean hasTrueWithin(boolean[] arr,int from,int to){
        for(int k=from;k<=to;k++)if(arr[k])return true;
        return false;
    }

    private static void addFruitRowIfValid(List<FruitRow> rows,int[] pixels,int w,int h,int rowIdx,int ry0,int ry1,int fullTileH){
        boolean topClipped=(ry0<=4)&&((ry1-ry0)<Math.round(fullTileH*0.86f));
        boolean bottomClipped=(ry1>=h-7);
        List<TileSlot> occupied=new ArrayList<>();
        int tileW=Math.round(w*0.228f);
        for(int c=0;c<4;c++){
            int cl=Math.max(0,Math.round((0.020f+c*0.2465f)*w));
            int cr=Math.min(w,cl+tileW);
            boolean occ=isTileOccupied(pixels,w,h,cl,ry0,cr,ry1);
            if(occ){
                occupied.add(new TileSlot(rowIdx,c,cl,ry0,cr,ry1,true));
            }
        }
        if(!occupied.isEmpty()){
            rows.add(new FruitRow(rowIdx,ry0,ry1,topClipped,bottomClipped,occupied));
        }
    }

    /** Check if a pixel matches the frosted light-gray list background ~(230,237,236) or pure white outer padding. */
    static boolean isPanelBackgroundPixel(int color){
        int r=(color>>16)&255,g=(color>>8)&255,b=color&255;
        int max=Math.max(r,Math.max(g,b)),min=Math.min(r,Math.min(g,b));
        if(max-min>24)return false;
        int avg=(r+g+b)/3;
        return avg>=218&&avg<=248;
    }

    /**
     * True if the tile interior contains real fruit card artwork + bottom rarity ribbon
     * rather than empty frosted panel background (even if a neon-green pet skill toast floats across empty slots).
     */
    public static boolean isTileOccupied(int[] pixels,int w,int h,int left,int top,int right,int bottom){
        int tw=right-left,th=bottom-top;
        if(tw<24||th<24)return false;
        int x0=Math.max(0,left+Math.round(tw*0.14f));
        int x1=Math.min(w-1,right-Math.round(tw*0.14f));
        int y0=Math.max(0,top+Math.round(th*0.14f));
        int y1=Math.min(h-1,bottom-Math.round(th*0.08f));
        int nonBg=0,total=0;
        for(int y=y0;y<=y1;y+=3){
            int rowOff=y*w;
            for(int x=x0;x<=x1;x+=3){
                int c=pixels[rowOff+x];
                if(isPetToastPixel(c))continue;
                if(!isPanelBackgroundPixel(c))nonBg++;
                total++;
            }
        }
        if(total==0||nonBg/(double)total<0.35)return false;
        // Every real fruit card in 植株管理 has a continuous bottom colored rarity bar across the tile width
        // (whereas floating pet toasts over empty slots leave the bottom card bar frosted background).
        int barY0=Math.max(top,bottom-Math.max(8,Math.round(th*0.09f)));
        int barY1=Math.min(h-1,bottom-2);
        int barHit=0,barTotal=0;
        for(int y=barY0;y<=barY1;y+=2){
            int rowOff=y*w;
            for(int x=x0;x<=x1;x+=3){
                int c=pixels[rowOff+x];
                if(isPetToastPixel(c))continue;
                if(!isPanelBackgroundPixel(c))barHit++;
                barTotal++;
            }
        }
        return barTotal>0&&barHit/(double)barTotal>=0.52;
    }

    /** Compute the bottom label crop box [l,t,r,b] inside a fruit tile for OCR (covers XX% or XXX.X公斤). */
    public static int[] tileLabelBox(TileSlot tile,int listW,int listH){
        int fullH=Math.round(listW*0.236f);
        int labelH=Math.max(24,Math.round(fullH*0.265f));
        int l=Math.max(0,tile.left+Math.round(tile.width()*0.04f));
        int r=Math.min(listW,tile.right-Math.round(tile.width()*0.04f));
        int b=Math.min(listH,tile.bottom);
        int t=Math.max(tile.top,b-labelH);
        return new int[]{l,t,r,b};
    }

    /** Read maturity (%) or mature weight (公斤) from a fruit tile's bottom label strip. */
    public static TileLabel readTileLabel(PpOcr ocr,int[] listPixels,int listW,int listH,TileSlot tile) throws Exception {
        int[] box=tileLabelBox(tile,listW,listH);
        int bw=box[2]-box[0],bh=box[3]-box[1];
        if(bw<16||bh<12)throw new IllegalArgumentException("果实卡片标签区域过小");
        int[] crop=PpOcr.crop(listPixels,listW,box[0],box[1],box[2],box[3]);
        PpOcr.Text text;
        try{
            text=ocr.maturityLabel(crop,bw,bh);
        }catch(IllegalArgumentException first){
            // Retry with a slightly taller bottom slice if the font sat higher or lower
            int t2=Math.max(tile.top,box[3]-Math.round(bh*1.30f));
            int bh2=box[3]-t2;
            int[] crop2=PpOcr.crop(listPixels,listW,box[0],t2,box[2],box[3]);
            text=ocr.maturityLabel(crop2,bw,bh2);
        }
        if(text.confidence<0.65)throw new IllegalArgumentException("卡片标签置信度低："+text.text);
        double percent=Rules.maturity(text.text);
        double ripeKg=Double.NaN;
        if(percent>=100){
            ripeKg=Rules.weight(text.text);
        }
        return new TileLabel(percent,ripeKg,text.text,text.confidence);
    }

    /**
     * Parse the fruit weight (in kg) from OCR lines inside the middle attribute card (attr_panel).
     * Prefers the numeric "XX.X公斤" aligned with the "重量" label row; falls back to unique kg line in lower half.
     */
    public static double parseAttrWeightKg(List<PpOcr.Line> attrLines,int attrW,int attrH){
        if(attrLines==null||attrLines.isEmpty())throw new IllegalArgumentException("属性卡片未识别到文字");
        int lowerTop=Math.round(attrH*0.38f);
        List<PpOcr.Line> lower=new ArrayList<>();
        PpOcr.Line weightLabel=null;
        for(PpOcr.Line line:attrLines){
            if(line.value==null||line.value.text==null||line.value.confidence<0.65)continue;
            int cy=(line.top+line.bottom)/2;
            if(cy<lowerTop)continue;
            if(isPetToastText(line.value.text))continue;
            lower.add(line);
            String clean=Rules.clean(line.value.text);
            if(clean.contains("重量")){
                // Check if weight value is on the same combined OCR line (e.g. "重量104.6公斤")
                Matcher m=KG_INLINE.matcher(clean);
                if(m.find()){
                    return Double.parseDouble(m.group(1));
                }
                weightLabel=line;
            }
        }
        if(weightLabel!=null){
            int wcy=(weightLabel.top+weightLabel.bottom)/2;
            int tol=Math.max(18,Math.round(attrH*0.055f));
            PpOcr.Line best=null;
            double bestDist=Double.MAX_VALUE;
            for(PpOcr.Line line:lower){
                if(line==weightLabel)continue;
                int lcy=(line.top+line.bottom)/2;
                int dist=Math.abs(lcy-wcy);
                if(dist>tol)continue;
                String clean=Rules.clean(line.value.text);
                Matcher m=KG_INLINE.matcher(clean);
                if(m.find()&&dist<bestDist){
                    bestDist=dist;best=line;
                }
            }
            if(best!=null){
                Matcher m=KG_INLINE.matcher(Rules.clean(best.value.text));
                if(m.find())return Double.parseDouble(m.group(1));
            }
        }
        // Fallback: unique kilogram line in lower half of attribute card
        PpOcr.Line kgLine=WeightLocator.kilogramLine(lower);
        return Rules.kilograms(kgLine.value.text);
    }

    /** Check whether the middle attribute card is currently showing the expected plant title (best-effort sanity check). */
    public static boolean attrPanelMatchesPlant(List<PpOcr.Line> attrLines,int attrH,String expectedPlantName){
        if(attrLines==null||attrLines.isEmpty())return false;
        int headerBot=Math.round(attrH*0.22f);
        for(PpOcr.Line line:attrLines){
            if(line.value==null||line.value.text==null)continue;
            int cy=(line.top+line.bottom)/2;
            if(cy>headerBot)continue;
            if(isPetToastText(line.value.text))continue;
            if(plantNameMatches(line.value.text,expectedPlantName))return true;
        }
        return false;
    }

    public static int measureVerticalScrollShift(int[] before,int[] after,int w,int h){
        return measureVerticalScrollShift(before,after,w,h,Math.round(h*0.86f));
    }

    /**
     * Measure exact upward scroll displacement (in pixels) between two consecutive captures of list_panel.
     * After scrolling UP (revealing lower content), pixel at before[y + shift] moves to after[y].
     * Uses dense horizontal sampling (dx~5px) to distinguish per-fruit digits & mutation badges on identical-icon grids,
     * plus mild overlap regularization to prevent periodic row-pitch aliasing.
     */
    public static int measureVerticalScrollShift(int[] before,int[] after,int w,int h,int maxShiftCap){
        if(before==null||after==null||before.length<w*h||after.length<w*h||w<60||h<80)return 0;

        // Avoid left edge where pet skill toasts occasionally intrude; focus on right 82% of list panel.
        int x0=Math.round(w*0.16f),x1=Math.round(w*0.96f);
        int dx=Math.max(3,(x1-x0)/140);
        int dy=2;
        int yStart=Math.round(h*0.03f),yEnd=Math.round(h*0.97f);

        // Quick zero-shift check
        double mad0=shiftMad(before,after,w,x0,x1,dx,yStart,yEnd,dy,0);
        if(mad0<4.0)return 0;

        int geomLimit=(yEnd-yStart)-Math.max(60,Math.round(h*0.16f));
        int maxShift=Math.min(Math.min(Math.round(h*0.86f),maxShiftCap),geomLimit);
        if(maxShift<=12)return 0;

        // Coarse search (step 6 px) with mild overlap regularization favoring larger overlap on periodic ties
        int bestS=0;
        double bestScore=mad0;
        double bestMad=mad0;
        for(int s=6;s<=maxShift;s+=6){
            double mad=shiftMad(before,after,w,x0,x1,dx,yStart,yEnd,dy,s);
            double score=mad+2.2*(s/(double)h);
            if(score<bestScore){bestScore=score;bestMad=mad;bestS=s;}
        }
        // Fine search around bestS (±8 px, step 1 px)
        int fineLo=Math.max(0,bestS-8),fineHi=Math.min(maxShift,bestS+8);
        for(int s=fineLo;s<=fineHi;s++){
            double mad=shiftMad(before,after,w,x0,x1,dx,yStart,yEnd,dy,s);
            double score=mad+2.2*(s/(double)h);
            if(score<bestScore){bestScore=score;bestMad=mad;bestS=s;}
        }
        // Reject spurious shift if correlation is poor (e.g. completely different screen)
        if(bestMad>22.0&&bestMad>mad0*0.65)return 0;
        return bestS;
    }

    private static double shiftMad(int[] before,int[] after,int w,int x0,int x1,int dx,int yStart,int yEnd,int dy,int shift){
        long sum=0;
        int count=0;
        int limitY=yEnd-shift;
        if(limitY<=yStart+20)return 255.0;
        for(int y=yStart;y<limitY;y+=dy){
            int offA=y*w;
            int offB=(y+shift)*w;
            for(int x=x0;x<=x1;x+=dx){
                int ca=after[offA+x],cb=before[offB+x];
                if(isPetToastPixel(ca)||isPetToastPixel(cb))continue;
                int diff=Math.abs(((ca>>16)&255)-((cb>>16)&255))
                       +Math.abs(((ca>>8)&255)-((cb>>8)&255))
                       +Math.abs((ca&255)-(cb&255));
                sum+=diff;
                count++;
            }
        }
        return count<50?255.0:(sum/(3.0*count));
    }

    /** Vivid lime-green pet skill toast outline (e.g. R~90..150, G>195, B<110) — distinct from mint chevrons (B>=65, lower R). */
    private static boolean isPetToastPixel(int c){
        int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
        return g>=195&&g-b>=95&&r>=65&&g-r>=45;
    }

    /** Verify screen is on 植株管理 based on OCR lines from top header or panel chrome. */
    public static boolean isPlantManagementPage(List<PpOcr.Line> lines){
        if(lines==null||lines.isEmpty())return false;
        for(PpOcr.Line l:lines){
            if(l.value==null||l.value.text==null||l.value.confidence<0.6)continue;
            String s=Rules.clean(l.value.text);
            if(s.contains("植株管理")||s.contains("可种植株")||s.contains("全部展开"))return true;
        }
        return false;
    }
}

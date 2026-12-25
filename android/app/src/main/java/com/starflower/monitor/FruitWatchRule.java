package com.starflower.monitor;

import java.util.*;
import org.json.*;

/**
 * Watch rule & scan result DTOs for the dynamic Large Fruit Monitor module.
 * Explicitly models the game's plant card display rules in 植株管理:
 *  - CARD_MULTI  (多果 / 可变果数植株): EVERY individual plant occupies ONE separate card header
 *                (includes fixed multi-fruit like 星球花/珍宝糖 AND variable-count like 西瓜 which may yield 3, 2, 1, or 0 fruits per plant — still 1 card per plant even when only 1 fruit!).
 *  - CARD_SINGLE (固定单果植株): ONLY inherently fixed single-fruit species (like 皇后菠萝/蜜露甜瓜/星梦伞/向日葵) fold all plants' fruits into ONE shared card header.
 */
public final class FruitWatchRule {
    public static final String CARD_MULTI="multi";
    public static final String CARD_SINGLE="single";

    public final String id;
    public final String name;
    public final String cardType;
    public final double thresholdKg;
    public final boolean enabled;

    public FruitWatchRule(String id,String name,String cardType,double thresholdKg,boolean enabled){
        if(name==null||name.trim().isEmpty())throw new IllegalArgumentException("植株名称不能为空");
        if(!Double.isFinite(thresholdKg)||thresholdKg<=0)throw new IllegalArgumentException("提醒阈值须大于 0 公斤");
        this.id=(id==null||id.trim().isEmpty())?"fw_"+UUID.randomUUID().toString().replace("-","").substring(0,12):id.trim();
        this.name=name.trim();
        this.cardType=CARD_SINGLE.equals(cardType)?CARD_SINGLE:CARD_MULTI;
        this.thresholdKg=thresholdKg;
        this.enabled=enabled;
    }

    public boolean isSingleFruit(){return CARD_SINGLE.equals(cardType);}
    public boolean isMultiFruit(){return CARD_MULTI.equals(cardType);}

    public String cardRuleLabel(){
        return isSingleFruit()?"固定单果 · 共用一卡":"多果/可变 · 每株一卡";
    }

    public FruitWatchRule withEnabled(boolean value){
        return new FruitWatchRule(id,name,cardType,thresholdKg,value);
    }

    public JSONObject toJson() throws JSONException {
        return new JSONObject()
            .put("id",id)
            .put("name",name)
            .put("card_type",cardType)
            .put("threshold_kg",thresholdKg)
            .put("enabled",enabled);
    }

    public static FruitWatchRule fromJson(JSONObject o){
        return new FruitWatchRule(
            o.optString("id",""),
            o.optString("name","星球花"),
            o.optString("card_type",CARD_MULTI),
            o.optDouble("threshold_kg",100.0),
            o.optBoolean("enabled",true)
        );
    }

    /** Built-in Miracle Farm plant templates pre-tagged with exact card display rules. */
    public static final List<FruitWatchRule> COMMON_TEMPLATES=Collections.unmodifiableList(Arrays.asList(
        new FruitWatchRule("tpl_starflower","星球花",CARD_MULTI,100,true),
        new FruitWatchRule("tpl_treasure_candy","珍宝糖",CARD_MULTI,100,true),
        new FruitWatchRule("tpl_watermelon","西瓜",CARD_MULTI,100,false),
        new FruitWatchRule("tpl_starlight_jelly","星光水母",CARD_MULTI,100,false),
        new FruitWatchRule("tpl_starlight_wing","星光羽翼树",CARD_MULTI,100,false),
        new FruitWatchRule("tpl_pegasus_pavilion","星梦飞马亭",CARD_MULTI,100,false),
        new FruitWatchRule("tpl_balloon_bush","热气球丛",CARD_MULTI,80,false),
        new FruitWatchRule("tpl_queen_pineapple","皇后菠萝",CARD_SINGLE,100,true),
        new FruitWatchRule("tpl_honeydew","蜜露甜瓜",CARD_SINGLE,40,true),
        new FruitWatchRule("tpl_star_umbrella","星梦伞",CARD_SINGLE,100,true),
        new FruitWatchRule("tpl_sunflower","向日葵",CARD_SINGLE,300,false),
        new FruitWatchRule("tpl_kirin_melon","麒麟瓜",CARD_SINGLE,100,false),
        new FruitWatchRule("tpl_lahm_pot","拉姆盆栽",CARD_SINGLE,40,false),
        new FruitWatchRule("tpl_lotus_porcelain","莲纹青花树",CARD_SINGLE,40,false),
        new FruitWatchRule("tpl_mushroom_tutu","小香菇秃秃",CARD_SINGLE,40,false),
        new FruitWatchRule("tpl_anniversary_cake","三周年蛋糕",CARD_SINGLE,40,false)
    ));

    /** Starter watchlist for fresh installs covering both multi-fruit and single-fruit rules. */
    public static List<FruitWatchRule> defaultWatchlist(){
        return new ArrayList<>(Arrays.asList(
            new FruitWatchRule("fw_starflower","星球花",CARD_MULTI,100,true),
            new FruitWatchRule("fw_treasure_candy","珍宝糖",CARD_MULTI,100,true),
            new FruitWatchRule("fw_queen_pineapple","皇后菠萝",CARD_SINGLE,100,true),
            new FruitWatchRule("fw_honeydew","蜜露甜瓜",CARD_SINGLE,40,true),
            new FruitWatchRule("fw_star_umbrella","星梦伞",CARD_SINGLE,100,true)
        ));
    }

    /** One scanned fruit slot reading with linear growth projection. */
    public static final class FruitReading {
        public final String ruleId;
        public final String plantName;
        public final String cardType;
        public final int cardIndex;    // 1..K for multi-fruit cards; always 1 for single-fruit collapsed card
        public final int fruitIndex;   // 1..N within that card (supports >4 fruits across multiple rows)
        public final double maturityPercent;
        public final double currentKg;
        public final double estimatedFinalKg;
        public final double thresholdKg;
        public final boolean aboveThreshold;
        public final boolean alerted;
        public final long observedAt;

        public FruitReading(
            String ruleId,String plantName,String cardType,int cardIndex,int fruitIndex,
            double maturityPercent,double currentKg,double estimatedFinalKg,double thresholdKg,
            boolean alerted,long observedAt
        ){
            this.ruleId=ruleId;
            this.plantName=plantName;
            this.cardType=cardType;
            this.cardIndex=cardIndex;
            this.fruitIndex=fruitIndex;
            this.maturityPercent=maturityPercent;
            this.currentKg=currentKg;
            this.estimatedFinalKg=estimatedFinalKg;
            this.thresholdKg=thresholdKg;
            this.aboveThreshold=Double.isFinite(estimatedFinalKg)&&estimatedFinalKg>=thresholdKg;
            this.alerted=alerted;
            this.observedAt=observedAt;
        }

        public boolean isGrowing(){return Double.isFinite(maturityPercent)&&maturityPercent>=0&&maturityPercent<100;}
        public boolean isMature(){return Double.isFinite(maturityPercent)&&maturityPercent>=100;}

        public FruitReading withCardType(String newCardType){
            return new FruitReading(ruleId,plantName,newCardType,cardIndex,fruitIndex,maturityPercent,currentKg,estimatedFinalKg,thresholdKg,alerted,observedAt);
        }

        public static int distinctCardCount(List<FruitReading> list){
            if(list==null||list.isEmpty())return 0;
            Set<Integer> cards=new HashSet<>();
            for(FruitReading r:list)cards.add(r.cardIndex);
            return cards.size();
        }

        public String slotLabel(){
            if(CARD_MULTI.equals(cardType)){
                return "第"+cardIndex+"株 · 果"+fruitIndex;
            }
            return "果实 #"+fruitIndex;
        }

        public String detailLine(){
            String clock=LogTime.at(observedAt).substring(11);
            if(isMature()&&Double.isFinite(currentKg)){
                return String.format(Locale.CHINA,"%s   %.1fkg · 已成熟%s · %s",
                    slotLabel(),currentKg,aboveThreshold?" ★大果":"",clock);
            }
            if(isGrowing()){
                if(maturityPercent<=0||!Double.isFinite(currentKg)||!Double.isFinite(estimatedFinalKg)){
                    return String.format(Locale.CHINA,"%s   %.0f%% · 待生长估重 · %s",
                        slotLabel(),Math.max(0,maturityPercent),clock);
                }
                return String.format(Locale.CHINA,"%s   %.1fkg / %.0f%% → 估 %.1fkg%s · %s",
                    slotLabel(),currentKg,maturityPercent,estimatedFinalKg,aboveThreshold?" ★达标":"",clock);
            }
            return slotLabel()+"   未读清 · "+clock;
        }

        public String compactLine(){
            String tag=CARD_MULTI.equals(cardType)?(cardIndex+"-"+fruitIndex):("#"+fruitIndex);
            if(isMature()&&Double.isFinite(currentKg)){
                return String.format(Locale.CHINA,"%s  %.1fkg · 成熟%s",tag,currentKg,aboveThreshold?" ★":"");
            }
            if(isGrowing()&&Double.isFinite(currentKg)&&Double.isFinite(estimatedFinalKg)){
                return String.format(Locale.CHINA,"%s  %.1fkg/%.0f%% → %.1fkg%s",
                    tag,currentKg,maturityPercent,estimatedFinalKg,aboveThreshold?" ★":"");
            }
            if(isGrowing()){
                return String.format(Locale.CHINA,"%s  %.0f%% · 生长中",tag,Math.max(0,maturityPercent));
            }
            return tag+"  未读清";
        }

        public JSONObject toJson() throws JSONException {
            return new JSONObject()
                .put("rule_id",ruleId)
                .put("plant",plantName)
                .put("card_type",cardType)
                .put("card_index",cardIndex)
                .put("fruit_index",fruitIndex)
                .put("maturity",Double.isFinite(maturityPercent)?maturityPercent:-1)
                .put("current_kg",Double.isFinite(currentKg)?currentKg:-1)
                .put("est_kg",Double.isFinite(estimatedFinalKg)?estimatedFinalKg:-1)
                .put("threshold_kg",thresholdKg)
                .put("alerted",alerted)
                .put("observed_at",observedAt);
        }

        public static FruitReading fromJson(JSONObject o){
            double mat=o.optDouble("maturity",-1);
            double cur=o.optDouble("current_kg",-1);
            double est=o.optDouble("est_kg",-1);
            return new FruitReading(
                o.optString("rule_id",""),
                o.optString("plant",""),
                o.optString("card_type",CARD_MULTI),
                o.optInt("card_index",1),
                o.optInt("fruit_index",1),
                mat>=0?mat:Double.NaN,
                cur>=0?cur:Double.NaN,
                est>=0?est:Double.NaN,
                o.optDouble("threshold_kg",100.0),
                o.optBoolean("alerted",false),
                o.optLong("observed_at",0)
            );
        }
    }
}

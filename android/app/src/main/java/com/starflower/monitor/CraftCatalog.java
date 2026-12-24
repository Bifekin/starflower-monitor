package com.starflower.monitor;

import java.util.*;

/**
 * Built-in catalog of supported Miracle Farm Craft Bench tools:
 * - 21 permanent irrigation tools: 催熟 (7) + 营养 (7) + 超能 (7), spanning 1小时 / 3小时 / 9小时
 * - 3 seasonal Event Spray Gun recipes (活动喷枪 · 催熟/营养/超能原料, auto-detected at top with 「活动」 + <xx>喷枪)
 * - 2 permanent mutation wands: 雷击魔杖（闪电法杖） & 流星魔杖（流星法杖）
 */
public final class CraftCatalog {
    public static final String CAT_ALL="all";
    public static final String CAT_RIPEN="ripen";
    public static final String CAT_NUTRI="nutri";
    public static final String CAT_SUPER="super";
    public static final String CAT_SPECIAL="special";
    public static final String CAT_CUSTOM="custom";

    public static final String MAT_RIPEN="ripen";
    public static final String MAT_NUTRI="nutri";
    public static final String MAT_SUPER="super";

    public static final class Entry {
        public final String id,category,name,variantTag,ocrKeyword,rarity,materialHint;
        public final int craftMinutes;
        /** >= 0 for the 3 top seasonal Event Spray Gun slots (0=催熟, 1=营养, 2=超能); -1 for permanent items. */
        public final int eventSlotIndex;
        /** Raw irrigation material key for Event Spray Gun ("ripen"/"nutri"/"super"), empty otherwise. */
        public final String eventMaterialKey;

        Entry(String id,String category,String name,String variantTag,int craftMinutes,String rarity,String materialHint){
            this(id,category,name,variantTag,name,craftMinutes,rarity,materialHint,-1,"");
        }

        Entry(String id,String category,String name,String variantTag,String ocrKeyword,int craftMinutes,String rarity,String materialHint,int eventSlotIndex,String eventMaterialKey){
            this.id=id;this.category=category;this.name=name;this.variantTag=variantTag;
            this.ocrKeyword=ocrKeyword==null||ocrKeyword.isEmpty()?name:ocrKeyword;
            this.craftMinutes=craftMinutes;this.rarity=rarity;this.materialHint=materialHint;
            this.eventSlotIndex=eventSlotIndex;
            this.eventMaterialKey=eventMaterialKey==null?"":eventMaterialKey;
        }

        public boolean isEventSpray(){return eventSlotIndex>=0;}

        public String displayName(){return variantTag.isEmpty()?name:(name+"("+variantTag+")");}

        public String craftDurationLabel(){
            if(craftMinutes%60==0)return (craftMinutes/60)+"小时";
            return craftMinutes+"分钟";
        }

        public CraftPreset toPreset(){
            // +1 minute safety buffer so collect never arrives a few seconds early.
            int maxSwipes=isEventSpray()?2:(CAT_SPECIAL.equals(category)?6:14);
            return new CraftPreset(id,name,variantTag,ocrKeyword,craftMinutes+1,CraftPreset.MODE_OCR,maxSwipes,3,0,1000,3600,true);
        }
    }

    public static final List<Entry> EVENT_SPRAYS=Collections.unmodifiableList(Arrays.asList(
        new Entry("event_spray_ripen",CAT_SPECIAL,"活动喷枪","催熟原料","喷枪",120,"史诗","1小时中级催熟×3 + 活动果×2 + 活动道具×1 · 1500万",0,MAT_RIPEN),
        new Entry("event_spray_nutri",CAT_SPECIAL,"活动喷枪","营养原料","喷枪",120,"史诗","1小时中级营养×3 + 活动果×2 + 活动道具×1 · 1500万",1,MAT_NUTRI),
        new Entry("event_spray_super",CAT_SPECIAL,"活动喷枪","超能原料","喷枪",120,"史诗","1小时中级超能×3 + 活动果×2 + 活动道具×1 · 1500万",2,MAT_SUPER)
    ));

    public static final List<Entry> WANDS=Collections.unmodifiableList(Arrays.asList(
        new Entry("wand_lightning",CAT_SPECIAL,"雷击魔杖（闪电法杖）","","雷击魔杖",120,"史诗","1小时中级催熟×5 + 闪电果×2 · 1500万",-1,""),
        new Entry("wand_meteor",CAT_SPECIAL,"流星魔杖（流星法杖）","","流星魔杖",120,"史诗","1小时中级营养×5 + 流星果×2 · 1500万",-1,"")
    ));

    public static final List<Entry> ALL=buildAll();

    private static List<Entry> buildAll(){
        List<Entry> list=new ArrayList<>();
        // --- 特殊：活动喷枪 (3 原料配方) + 魔杖 (2) ---
        list.addAll(EVENT_SPRAYS);
        list.addAll(WANDS);

        // --- 催熟灌溉 (7) ---
        list.add(new Entry("ripen_mid_1h",CAT_RIPEN,"中级催熟灌溉器","1小时",60,"臻藏","1小时初级催熟×10 · 100万"));
        list.add(new Entry("ripen_early_3h",CAT_RIPEN,"初级催熟灌溉器","3小时",30,"非凡","1小时初级催熟×3 · 2万"));
        list.add(new Entry("ripen_mid_3h",CAT_RIPEN,"中级催熟灌溉器","3小时",60,"臻藏","1小时中级催熟×3 · 100万"));
        list.add(new Entry("ripen_high_3h",CAT_RIPEN,"高级催熟灌溉器","3小时",120,"史诗","1小时高级催熟×3 · 1500万"));
        list.add(new Entry("ripen_early_9h",CAT_RIPEN,"初级催熟灌溉器","9小时",30,"非凡","3小时初级催熟×3 · 2万"));
        list.add(new Entry("ripen_mid_9h",CAT_RIPEN,"中级催熟灌溉器","9小时",60,"臻藏","3小时中级催熟×3 · 100万"));
        list.add(new Entry("ripen_high_9h",CAT_RIPEN,"高级催熟灌溉器","9小时",120,"史诗","3小时高级催熟×3 · 1500万"));

        // --- 营养灌溉 (7) ---
        list.add(new Entry("nutri_mid_1h",CAT_NUTRI,"中级营养灌溉器","1小时",60,"臻藏","1小时初级营养×10 · 100万"));
        list.add(new Entry("nutri_early_3h",CAT_NUTRI,"初级营养灌溉器","3小时",30,"非凡","1小时初级营养×3 · 2万"));
        list.add(new Entry("nutri_mid_3h",CAT_NUTRI,"中级营养灌溉器","3小时",60,"臻藏","1小时中级营养×3 · 100万"));
        list.add(new Entry("nutri_high_3h",CAT_NUTRI,"高级营养灌溉器","3小时",120,"史诗","1小时高级营养×3 · 1500万"));
        list.add(new Entry("nutri_early_9h",CAT_NUTRI,"初级营养灌溉器","9小时",30,"非凡","3小时初级营养×3 · 2万"));
        list.add(new Entry("nutri_mid_9h",CAT_NUTRI,"中级营养灌溉器","9小时",60,"臻藏","3小时中级营养×3 · 100万"));
        list.add(new Entry("nutri_high_9h",CAT_NUTRI,"高级营养灌溉器","9小时",120,"史诗","3小时高级营养×3 · 1500万"));

        // --- 超能灌溉 (7) ---
        list.add(new Entry("super_mid_1h",CAT_SUPER,"中级超能灌溉器","1小时",60,"臻藏","1小时初级超能×10 · 100万"));
        list.add(new Entry("super_early_3h",CAT_SUPER,"初级超能灌溉器","3小时",30,"非凡","1小时初级超能×3 · 2万"));
        list.add(new Entry("super_mid_3h",CAT_SUPER,"中级超能灌溉器","3小时",60,"臻藏","1小时中级超能×3 · 100万"));
        list.add(new Entry("super_high_3h",CAT_SUPER,"高级超能灌溉器","3小时",120,"史诗","1小时高级超能×3 · 1500万"));
        list.add(new Entry("super_early_9h",CAT_SUPER,"初级超能灌溉器","9小时",30,"非凡","3小时初级超能×3 · 2万"));
        list.add(new Entry("super_mid_9h",CAT_SUPER,"中级超能灌溉器","9小时",60,"臻藏","3小时中级超能×3 · 100万"));
        list.add(new Entry("super_high_9h",CAT_SUPER,"高级超能灌溉器","9小时",120,"史诗","3小时高级超能×3 · 1500万"));
        return Collections.unmodifiableList(list);
    }

    private CraftCatalog(){}

    public static Entry find(String id){
        if(id==null)return null;
        for(Entry e:ALL)if(e.id.equals(id))return e;
        return null;
    }

    public static boolean isEventSprayId(String id){
        Entry e=find(id);
        return e!=null&&e.isEventSpray();
    }

    public static String eventMaterialLabel(String matKey){
        if(MAT_RIPEN.equals(matKey))return "催熟原料";
        if(MAT_NUTRI.equals(matKey))return "营养原料";
        if(MAT_SUPER.equals(matKey))return "超能原料";
        return "";
    }

    public static String categoryLabel(String cat){
        if(CAT_RIPEN.equals(cat))return "催熟";
        if(CAT_NUTRI.equals(cat))return "营养";
        if(CAT_SUPER.equals(cat))return "超能";
        if(CAT_SPECIAL.equals(cat))return "特殊";
        if(CAT_CUSTOM.equals(cat))return "自定";
        return "全部";
    }
}

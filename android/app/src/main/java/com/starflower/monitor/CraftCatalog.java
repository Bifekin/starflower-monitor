package com.starflower.monitor;

import java.util.*;

/**
 * Built-in catalog of all 21 permanent irrigation tools in Miracle Farm Craft Bench:
 * 催熟灌溉 (7) + 营养灌溉 (7) + 超能灌溉 (7), spanning 1小时 / 3小时 / 9小时 specs.
 * Seasonal 3-slot "活动" items and scarce mutation spray/wand items are intentionally excluded from
 * default selection; users can still add any custom item manually when needed.
 */
public final class CraftCatalog {
    public static final String CAT_ALL="all";
    public static final String CAT_RIPEN="ripen";
    public static final String CAT_NUTRI="nutri";
    public static final String CAT_SUPER="super";
    public static final String CAT_CUSTOM="custom";

    public static final class Entry {
        public final String id,category,name,variantTag,rarity,materialHint;
        public final int craftMinutes;

        Entry(String id,String category,String name,String variantTag,int craftMinutes,String rarity,String materialHint){
            this.id=id;this.category=category;this.name=name;this.variantTag=variantTag;
            this.craftMinutes=craftMinutes;this.rarity=rarity;this.materialHint=materialHint;
        }

        public String displayName(){return variantTag.isEmpty()?name:(name+"("+variantTag+")");}

        public String craftDurationLabel(){
            if(craftMinutes%60==0)return (craftMinutes/60)+"小时";
            return craftMinutes+"分钟";
        }

        public CraftPreset toPreset(){
            // +1 minute safety buffer so collect never arrives a few seconds early.
            return new CraftPreset(id,name,variantTag,"",craftMinutes+1,CraftPreset.MODE_OCR,14,3,0,1000,3600,true);
        }
    }

    public static final List<Entry> ALL=Collections.unmodifiableList(Arrays.asList(
        // --- 催熟灌溉 (7) ---
        new Entry("ripen_mid_1h",CAT_RIPEN,"中级催熟灌溉器","1小时",60,"臻藏","1小时初级催熟×10 · 100万"),
        new Entry("ripen_early_3h",CAT_RIPEN,"初级催熟灌溉器","3小时",30,"非凡","1小时初级催熟×3 · 2万"),
        new Entry("ripen_mid_3h",CAT_RIPEN,"中级催熟灌溉器","3小时",60,"臻藏","1小时中级催熟×3 · 100万"),
        new Entry("ripen_high_3h",CAT_RIPEN,"高级催熟灌溉器","3小时",120,"史诗","1小时高级催熟×3 · 1500万"),
        new Entry("ripen_early_9h",CAT_RIPEN,"初级催熟灌溉器","9小时",30,"非凡","3小时初级催熟×3 · 2万"),
        new Entry("ripen_mid_9h",CAT_RIPEN,"中级催熟灌溉器","9小时",60,"臻藏","3小时中级催熟×3 · 100万"),
        new Entry("ripen_high_9h",CAT_RIPEN,"高级催熟灌溉器","9小时",120,"史诗","3小时高级催熟×3 · 1500万"),

        // --- 营养灌溉 (7) ---
        new Entry("nutri_mid_1h",CAT_NUTRI,"中级营养灌溉器","1小时",60,"臻藏","1小时初级营养×10 · 100万"),
        new Entry("nutri_early_3h",CAT_NUTRI,"初级营养灌溉器","3小时",30,"非凡","1小时初级营养×3 · 2万"),
        new Entry("nutri_mid_3h",CAT_NUTRI,"中级营养灌溉器","3小时",60,"臻藏","1小时中级营养×3 · 100万"),
        new Entry("nutri_high_3h",CAT_NUTRI,"高级营养灌溉器","3小时",120,"史诗","1小时高级营养×3 · 1500万"),
        new Entry("nutri_early_9h",CAT_NUTRI,"初级营养灌溉器","9小时",30,"非凡","3小时初级营养×3 · 2万"),
        new Entry("nutri_mid_9h",CAT_NUTRI,"中级营养灌溉器","9小时",60,"臻藏","3小时中级营养×3 · 100万"),
        new Entry("nutri_high_9h",CAT_NUTRI,"高级营养灌溉器","9小时",120,"史诗","3小时高级营养×3 · 1500万"),

        // --- 超能灌溉 (7) ---
        new Entry("super_mid_1h",CAT_SUPER,"中级超能灌溉器","1小时",60,"臻藏","1小时初级超能×10 · 100万"),
        new Entry("super_early_3h",CAT_SUPER,"初级超能灌溉器","3小时",30,"非凡","1小时初级超能×3 · 2万"),
        new Entry("super_mid_3h",CAT_SUPER,"中级超能灌溉器","3小时",60,"臻藏","1小时中级超能×3 · 100万"),
        new Entry("super_high_3h",CAT_SUPER,"高级超能灌溉器","3小时",120,"史诗","1小时高级超能×3 · 1500万"),
        new Entry("super_early_9h",CAT_SUPER,"初级超能灌溉器","9小时",30,"非凡","3小时初级超能×3 · 2万"),
        new Entry("super_mid_9h",CAT_SUPER,"中级超能灌溉器","9小时",60,"臻藏","3小时中级超能×3 · 100万"),
        new Entry("super_high_9h",CAT_SUPER,"高级超能灌溉器","9小时",120,"史诗","3小时高级超能×3 · 1500万")
    ));

    private CraftCatalog(){}

    public static Entry find(String id){
        if(id==null)return null;
        for(Entry e:ALL)if(e.id.equals(id))return e;
        return null;
    }

    public static String categoryLabel(String cat){
        if(CAT_RIPEN.equals(cat))return "催熟";
        if(CAT_NUTRI.equals(cat))return "营养";
        if(CAT_SUPER.equals(cat))return "超能";
        if(CAT_CUSTOM.equals(cat))return "自定义";
        return "全部";
    }
}

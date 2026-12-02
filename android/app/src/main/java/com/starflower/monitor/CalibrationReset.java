package com.starflower.monitor;

import android.content.SharedPreferences;
import java.util.*;

/** Remove only this plant's evidence; keep app logs, mail settings and outage state. */
final class CalibrationReset {
    static void apply(SharedPreferences raw,SharedPreferences.Editor edit,PlantProfile p,boolean deleting){
        long epoch=raw.getLong(p.storageKey("calibration_epoch"),0)+1;
        Set<String> slots=p.slots(raw.getStringSet(p.storageKey("slots"),p.id.equals("umbrella")?Collections.singleton("A"):Collections.emptySet()));
        for(String key:raw.getAll().keySet())if(p.owns(key)){
            String local=p.id.equals("star")?key:key.substring(("plant_"+p.id+"_").length());
            if(deleting||Arrays.asList("regions","width","height","game","harvest_review","harvest_inflight","last_vacancy_refresh","calibration_hint").contains(local)||local.startsWith("pending_")||local.startsWith("live_")||local.startsWith("reading_"))edit.remove(key);
        }
        // Keep the epoch even after deletion, so an already open old calibration cannot revive it.
        edit.putLong(p.storageKey("calibration_epoch"),epoch);
        if(!deleting)edit.putBoolean(p.storageKey("enabled"),false).putStringSet(p.storageKey("slots"),slots).putString(p.storageKey("calibration_hint"),"请重新标定"+p.name+"，完成后勾选启用巡检");
    }
}

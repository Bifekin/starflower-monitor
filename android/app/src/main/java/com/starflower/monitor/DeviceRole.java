package com.starflower.monitor;

import android.content.*;

/** Device-local role; monitoring definitions and both credentials remain independent. */
final class DeviceRole {
    static boolean viewer(Context c){return c.getSharedPreferences("device_role",Context.MODE_PRIVATE).getBoolean("viewer",false);}
    static boolean chosen(Context c){return c.getSharedPreferences("device_role",Context.MODE_PRIVATE).contains("viewer");}
    static void migrate(Context c){
        if(chosen(c))return;
        SharedPreferences old=c.getSharedPreferences("monitor",Context.MODE_PRIVATE);
        boolean legacy=old.contains("regions")||old.contains("plant_catalog_v1")||c.getSharedPreferences("cloud_sync",Context.MODE_PRIVATE).contains("url");
        for(String key:old.getAll().keySet())if(key.startsWith("plant_")&&key.endsWith("_regions"))legacy=true;
        if(legacy)
            c.getSharedPreferences("device_role",Context.MODE_PRIVATE).edit().putBoolean("viewer",false).apply();
    }
    static void select(Context c,boolean viewer){
        if(!c.getSharedPreferences("device_role",Context.MODE_PRIVATE).edit().putBoolean("viewer",viewer).commit())throw new IllegalStateException("设备角色未能保存，请重试");
        if(MonitorService.instance!=null)MonitorService.instance.deviceRoleChanged();
        CloudSync.configure(c);
        ViewerAlertService.roleChanged(c);
    }
}

package com.starflower.monitor;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import org.json.*;

/**
 * Explicit ordered Task Queue coordinating 大果监测 (Fruit Monitor) and 自动加工 (Auto Tool Crafting).
 *
 * When both modules are enabled, executes tasks cleanly in strict user-selected order:
 *  - CRAFT_FIRST (加工优先, default): due craft runs first to protect exact tool craft timers, then fruit scan.
 *  - FRUIT_FIRST (大果优先): due fruit scan completes first, then craft.
 *  - ALTERNATE   (严格交替): alternates fruit scan <-> craft whenever both are due.
 *
 * Also supports one-tap manual priority override ("立即插队扫大果" / "立即插队去加工")
 * and publishes live queue status (currentTask, pending items, recent completed tasks)
 * to Tablet Overview, Floating Overlay, and Phone Remote Viewer.
 */
public final class TaskQueue {
    public enum Policy {
        CRAFT_FIRST("craft_first","加工优先"),
        FRUIT_FIRST("fruit_first","大果优先"),
        ALTERNATE("alternate","严格交替");

        public final String id,label;
        Policy(String id,String label){this.id=id;this.label=label;}
        public static Policy fromId(String id){
            for(Policy p:values())if(p.id.equals(id))return p;
            return CRAFT_FIRST;
        }
    }

    public enum TaskType { NONE, FRUIT, CRAFT }

    public static final class Decision {
        public final ModuleSchedule.Action action;
        public final long waitUntilElapsed;
        public final String subject;
        public Decision(ModuleSchedule.Action action,long waitUntilElapsed,String subject){
            this.action=action;this.waitUntilElapsed=waitUntilElapsed;this.subject=subject;
        }
    }

    public static final class QueueSnapshot {
        public final String policy;
        public final String policyLabel;
        public final String currentTask;
        public final List<String> items;
        public final List<String> recent;

        public QueueSnapshot(String policy,String policyLabel,String currentTask,List<String> items,List<String> recent){
            this.policy=policy;this.policyLabel=policyLabel;
            this.currentTask=currentTask;
            this.items=Collections.unmodifiableList(items);
            this.recent=Collections.unmodifiableList(recent);
        }

        public JSONObject toJson() throws JSONException {
            return new JSONObject()
                .put("policy",policy)
                .put("policyLabel",policyLabel)
                .put("currentTask",currentTask)
                .put("items",new JSONArray(items))
                .put("recent",new JSONArray(recent));
        }
    }

    private TaskQueue(){}

    /**
     * Pure-Java queue scheduler deciding which task runs next.
     * Supports priority policy (CRAFT_FIRST / FRUIT_FIRST / ALTERNATE) and optional manual urgent override.
     */
    public static Decision decide(
        Policy policy,TaskType lastCompleted,TaskType urgentOverride,
        boolean fruitEnabled,long fruitDueElapsed,String fruitSubject,boolean managementWaiting,long managementRemainingMs,
        boolean craftEnabled,long craftDueWallMs,String craftSubject,
        long nowElapsed,long nowWallMs
    ){
        if(!fruitEnabled&&!craftEnabled)return new Decision(ModuleSchedule.Action.NONE,nowElapsed,"无已启用模块");

        // Handle explicit manual queue insertion ("立即插队")
        if(urgentOverride==TaskType.CRAFT&&craftEnabled){
            return new Decision(ModuleSchedule.Action.RUN_CRAFT,nowElapsed,craftSubject);
        }
        if(urgentOverride==TaskType.FRUIT&&fruitEnabled){
            return new Decision(ModuleSchedule.Action.RUN_FRUIT,nowElapsed,fruitSubject);
        }

        long craftRemain=craftEnabled?Math.max(0,craftDueWallMs-nowWallMs):Long.MAX_VALUE;
        long craftDueElapsed=craftEnabled?(craftRemain==0?nowElapsed:nowElapsed+Math.min(craftRemain,Long.MAX_VALUE-nowElapsed)):Long.MAX_VALUE;
        boolean craftDue=craftEnabled&&craftRemain==0;

        long effectiveFruitDue=fruitEnabled?(managementWaiting?(nowElapsed+Math.max(0,managementRemainingMs)):fruitDueElapsed):Long.MAX_VALUE;
        String effectiveFruitSubject=managementWaiting?"管理界面检查":fruitSubject;
        boolean fruitDue=fruitEnabled&&(managementWaiting?(managementRemainingMs<=0):(fruitDueElapsed<=nowElapsed));

        if(craftDue&&fruitDue){
            Policy p=policy==null?Policy.CRAFT_FIRST:policy;
            if(p==Policy.FRUIT_FIRST){
                return new Decision(ModuleSchedule.Action.RUN_FRUIT,nowElapsed,effectiveFruitSubject);
            }
            if(p==Policy.ALTERNATE){
                if(lastCompleted==TaskType.CRAFT){
                    return new Decision(ModuleSchedule.Action.RUN_FRUIT,nowElapsed,effectiveFruitSubject);
                }
                return new Decision(ModuleSchedule.Action.RUN_CRAFT,nowElapsed,craftSubject);
            }
            return new Decision(ModuleSchedule.Action.RUN_CRAFT,nowElapsed,craftSubject);
        }
        if(craftDue)return new Decision(ModuleSchedule.Action.RUN_CRAFT,nowElapsed,craftSubject);
        if(fruitDue)return new Decision(ModuleSchedule.Action.RUN_FRUIT,nowElapsed,effectiveFruitSubject);

        // Neither due right now -> wait for whichever comes first
        if(fruitEnabled&&craftEnabled){
            if(craftDueElapsed<=effectiveFruitDue){
                return new Decision(ModuleSchedule.Action.WAIT,craftDueElapsed,craftSubject);
            }
            return new Decision(ModuleSchedule.Action.WAIT,effectiveFruitDue,effectiveFruitSubject);
        }
        if(fruitEnabled){
            return new Decision(ModuleSchedule.Action.WAIT,effectiveFruitDue,effectiveFruitSubject);
        }
        // Craft-only: wake up at most every 2 min (low-power) or right at due time
        return new Decision(ModuleSchedule.Action.WAIT,nowElapsed+Math.min(craftRemain,PowerPolicy.CRAFT_IDLE_WAKE_CAP_MS),craftSubject);
    }

    /** Build ordered human-readable queue preview for UI & Phone Viewer. */
    public static List<String> previewItems(
        Policy policy,
        boolean fruitOn,int fruitCount,long fruitRemainMs,
        boolean craftOn,String craftName,String craftPhase,long craftRemainMs,
        boolean syncOn
    ){
        List<String> list=new ArrayList<>();
        String craftEntry=craftOn?("自动加工 · "+craftName+"（"+(CraftSettings.PHASE_COLLECT.equals(craftPhase)?"领取":"制作")+" · "+formatRemain(craftRemainMs)+"）"):null;
        String fruitEntry=fruitOn?("大果监测 · "+fruitCount+" 种植株（"+formatRemain(fruitRemainMs)+"）"):null;

        if(craftOn&&fruitOn){
            boolean craftBeforeFruit;
            if(craftRemainMs<=0&&fruitRemainMs<=0){
                craftBeforeFruit=(policy!=Policy.FRUIT_FIRST);
            }else if(craftRemainMs<=0){
                craftBeforeFruit=true;
            }else if(fruitRemainMs<=0){
                craftBeforeFruit=false;
            }else{
                craftBeforeFruit=craftRemainMs<=fruitRemainMs;
            }
            if(craftBeforeFruit){
                list.add("① "+craftEntry);
                list.add("② "+fruitEntry);
            }else{
                list.add("① "+fruitEntry);
                list.add("② "+craftEntry);
            }
        }else if(craftOn){
            list.add("① "+craftEntry);
        }else if(fruitOn){
            list.add("① "+fruitEntry);
        }
        if(syncOn){
            list.add((list.isEmpty()?"① ":"③ ")+"云端同步 · 完成后自动推送手机端");
        }
        return list;
    }

    public static String formatRemain(long ms){
        if(ms<=1000)return "即将执行";
        long sec=(ms+999)/1000;
        if(sec<60)return sec+"秒后";
        long min=sec/60,rem=sec%60;
        if(min<60)return min+"分"+(rem>0?rem+"秒":"")+"后";
        long hr=min/60,remMin=min%60;
        return hr+"小时"+(remMin>0?remMin+"分":"")+"后";
    }

    // --- Durable Preferences Store ---
    private static SharedPreferences prefs(Context c){
        return c.getApplicationContext().getSharedPreferences("task_queue",Context.MODE_PRIVATE);
    }

    public static Policy getPolicy(Context c){
        return Policy.fromId(prefs(c).getString("policy",Policy.CRAFT_FIRST.id));
    }

    public static void setPolicy(Context c,Policy policy){
        prefs(c).edit().putString("policy",(policy==null?Policy.CRAFT_FIRST:policy).id).apply();
    }

    public static void setCurrentTask(Context c,String taskDesc){
        prefs(c).edit().putString("current_task",taskDesc==null?"待命":taskDesc).apply();
    }

    public static void recordCompleted(Context c,String entry){
        if(entry==null||entry.isEmpty())return;
        String stamped=LogTime.at(System.currentTimeMillis()).substring(11)+"  "+entry;
        SharedPreferences p=prefs(c);
        List<String> list=loadStringList(p,"recent_v1");
        list.add(0,stamped);
        while(list.size()>8)list.remove(list.size()-1);
        p.edit().putString("recent_v1",new JSONArray(list).toString()).apply();
    }

    public static QueueSnapshot snapshot(Context c,boolean running,long fruitRemainMs,long craftRemainMs){
        Policy pol=getPolicy(c);
        SharedPreferences p=prefs(c);
        FruitMonitorSettings fruit=new FruitMonitorSettings(c);
        CraftSettings craft=new CraftSettings(c);
        CloudSettings cloud=new CloudSettings(c);

        boolean fruitOn=fruit.enabled();
        boolean craftOn=craft.enabled();
        List<String> items=previewItems(
            pol,
            fruitOn,fruit.enabledRules().size(),running?Math.max(0,fruitRemainMs):0,
            craftOn,craft.activePreset().displayName(),craft.phase(),running?Math.max(0,craftRemainMs):Math.max(0,craft.nextDueAt()-System.currentTimeMillis()),
            cloud.enabled()
        );
        String cur=running?p.getString("current_task","队列运行中"):((fruitOn||craftOn)?"已就绪 · 点「开始挂机」按队列运行":"尚未开启模块");
        List<String> recent=loadStringList(p,"recent_v1");
        return new QueueSnapshot(pol.id,pol.label,cur,items,recent);
    }

    private static List<String> loadStringList(SharedPreferences p,String key){
        List<String> out=new ArrayList<>();
        String raw=p.getString(key,"[]");
        try{
            JSONArray a=new JSONArray(raw);
            for(int i=0;i<a.length();i++)out.add(a.getString(i));
        }catch(Exception ignored){}
        return out;
    }
}

package com.starflower.monitor;

/**
 * Pure scheduling decision between the Fruit Monitor module and Auto Tool Crafting module.
 * Ensures Craft can run standalone or cooperatively preempt Fruit Monitor at clean cycle boundaries.
 */
public final class ModuleSchedule {
    public enum Action { NONE, RUN_CRAFT, RUN_FRUIT, WAIT }

    public static final class Decision {
        public final Action action;
        public final long waitUntilElapsed;
        public final String subject;
        public Decision(Action action,long waitUntilElapsed,String subject){
            this.action=action;this.waitUntilElapsed=waitUntilElapsed;this.subject=subject;
        }
    }

    private ModuleSchedule(){}

    /**
     * Decide the next action using monotonic elapsed time for fruit and wall-clock due time for craft.
     * Craft gets priority when due so long-cycle tool timers stay accurate without interrupting mid-harvest.
     */
    public static Decision decide(
            boolean fruitEnabled,long fruitDueElapsed,String fruitSubject,boolean managementWaiting,long managementRemainingMs,
            boolean craftEnabled,long craftDueWallMs,String craftSubject,
            long nowElapsed,long nowWallMs){
        if(!fruitEnabled&&!craftEnabled)return new Decision(Action.NONE,nowElapsed,"无已启用模块");

        long craftRemainingMs=craftEnabled?Math.max(0,craftDueWallMs-nowWallMs):Long.MAX_VALUE;
        long craftDueElapsed=craftEnabled?(craftRemainingMs==0?nowElapsed:nowElapsed+Math.min(craftRemainingMs,Long.MAX_VALUE-nowElapsed)):Long.MAX_VALUE;

        if(craftEnabled&&craftRemainingMs==0){
            return new Decision(Action.RUN_CRAFT,nowElapsed,craftSubject);
        }

        if(fruitEnabled){
            long effectiveFruitDue=managementWaiting?(nowElapsed+Math.max(0,managementRemainingMs)):fruitDueElapsed;
            String effectiveFruitSubject=managementWaiting?"管理界面检查":fruitSubject;
            if(!managementWaiting&&fruitDueElapsed<=nowElapsed){
                return new Decision(Action.RUN_FRUIT,nowElapsed,fruitSubject);
            }
            if(managementWaiting&&managementRemainingMs<=0){
                return new Decision(Action.RUN_FRUIT,nowElapsed,"管理界面检查");
            }
            if(craftEnabled&&craftDueElapsed<effectiveFruitDue){
                return new Decision(Action.WAIT,craftDueElapsed,craftSubject);
            }
            return new Decision(Action.WAIT,effectiveFruitDue,effectiveFruitSubject);
        }

        // Craft-only mode: wake up at most every 30s to keep countdown text fresh, or exactly at due time.
        long cappedWake=nowElapsed+Math.min(craftRemainingMs,30_000L);
        return new Decision(Action.WAIT,cappedWake,craftSubject);
    }
}

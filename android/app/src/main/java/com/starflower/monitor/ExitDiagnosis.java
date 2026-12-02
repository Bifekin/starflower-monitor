package com.starflower.monitor;

/** Identify only the explicit vendor force-stop evidence, not a generic service shutdown. */
public final class ExitDiagnosis {
    private ExitDiagnosis(){}
    public static boolean vivoForcedStop(String description){return description!=null&&description.contains("[FORCE STOP]")&&description.contains("com.vivo.abe");}
}

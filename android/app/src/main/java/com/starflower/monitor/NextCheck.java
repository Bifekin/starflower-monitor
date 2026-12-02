package com.starflower.monitor;

/** Display-only schedule text. Never append this string to persistent logs. */
public final class NextCheck {
    private NextCheck(){}
    public static String text(long wallNow,long elapsedNow,long due,String subject){return "等待下一轮 · "+subject+"\n下次："+LogTime.at(wallNow+Math.max(0,due-elapsedNow)).substring(11);}
}

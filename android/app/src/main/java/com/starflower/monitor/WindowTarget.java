package com.starflower.monitor;

import java.util.*;

/** Accessibility overlays must not replace the application underneath as the target. */
public final class WindowTarget {
    public static final class Candidate {
        public final String pkg;
        public final boolean application,focused,active;
        public Candidate(String p,boolean app,boolean focus,boolean selected) {pkg=p==null?"":p;application=app;focused=focus;active=selected;}
    }
    public static String choose(List<Candidate> windows,String fallback) {
        String top="",active="";
        for(Candidate w:windows) {
            if(!w.application||w.pkg.isEmpty())continue;
            if(w.focused)return w.pkg;
            if(top.isEmpty())top=w.pkg;
            if(active.isEmpty()&&w.active)active=w.pkg;
        }
        return !active.isEmpty()?active:!top.isEmpty()?top:fallback==null?"":fallback;
    }
}

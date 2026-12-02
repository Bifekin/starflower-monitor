package com.starflower.monitor;

import android.app.*;
import android.content.*;
import android.content.res.*;

/** Appearance is local to this installation; monitoring and history settings are untouched. */
final class ThemeSettings {
    static final String[] LABELS={"跟随系统","日间模式","夜间模式"};
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("appearance",Context.MODE_PRIVATE);}
    static int mode(Context c){return ThemePalette.mode(prefs(c).getInt("mode",0));}
    static boolean night(Context c){
        boolean systemNight=(Resources.getSystem().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
        return ThemePalette.night(mode(c),systemNight);
    }
    static String label(Context c){return LABELS[mode(c)];}
    static void refresh(Context c){AppTheme.appearance(night(c));}
    static AlertDialog show(Activity a){
        return new AlertDialog.Builder(a).setTitle("外观 · 夜间模式")
            .setSingleChoiceItems(LABELS,mode(a),(dialog,which)->{
                int previous=mode(a);dialog.dismiss();
                if(previous==which)return;
                prefs(a).edit().putInt("mode",which).apply();
                a.recreate();
            }).setNegativeButton("取消",null).show();
    }
}

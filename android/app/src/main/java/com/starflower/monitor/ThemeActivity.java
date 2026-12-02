package com.starflower.monitor;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;

/** Use the same night configuration for platform dialogs, keyboards and custom views. */
public abstract class ThemeActivity extends Activity {
    private boolean night;
    private int mode;
    @Override protected void attachBaseContext(Context base){
        night=ThemeSettings.night(base);mode=ThemeSettings.mode(base);
        // Leave follow-system resources unmodified so Android can recreate a visible
        // page immediately when the system changes its night configuration.
        if(mode==0){super.attachBaseContext(base);return;}
        Configuration config=new Configuration(base.getResources().getConfiguration());
        config.uiMode=(config.uiMode&~Configuration.UI_MODE_NIGHT_MASK)|(night?Configuration.UI_MODE_NIGHT_YES:Configuration.UI_MODE_NIGHT_NO);
        super.attachBaseContext(base.createConfigurationContext(config));
    }
    @Override public void onCreate(Bundle saved){
        AppTheme.appearance(night);
        setTheme(night?R.style.FarmThemeDark:R.style.FarmThemeLight);
        super.onCreate(saved);
    }
    @Override protected void onResume(){
        super.onResume();
        // An activity underneath another page must also adopt changes on return.
        if(night!=ThemeSettings.night(this)||mode!=ThemeSettings.mode(this))recreate();
    }
}

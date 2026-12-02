package com.starflower.monitor;

import android.content.SharedPreferences;
import java.util.*;

/** Preserve legacy Starflower keys and share only app status/overlay settings. */
final class ProfilePreferences implements SharedPreferences {
    private final SharedPreferences raw;private final PlantProfile plant;
    ProfilePreferences(SharedPreferences raw,PlantProfile plant){this.raw=raw;this.plant=plant;}
    private String key(String k){return plant.storageKey(k);}
    public Map<String,?> getAll(){return raw.getAll();}
    public String getString(String k,String d){return raw.getString(key(k),d);}
    public Set<String> getStringSet(String k,Set<String> d){Set<String> s=raw.getStringSet(key(k),d);return s==null?null:new HashSet<>(s);}
    public int getInt(String k,int d){return raw.getInt(key(k),d);}public long getLong(String k,long d){return raw.getLong(key(k),d);}
    public float getFloat(String k,float d){return raw.getFloat(key(k),d);}public boolean getBoolean(String k,boolean d){return raw.getBoolean(key(k),d);}
    public boolean contains(String k){return raw.contains(key(k));}
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l){raw.registerOnSharedPreferenceChangeListener(l);}
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l){raw.unregisterOnSharedPreferenceChangeListener(l);}
    public Editor edit(){final Editor e=raw.edit();return new Editor(){
        public Editor putString(String k,String v){e.putString(key(k),v);return this;}
        public Editor putStringSet(String k,Set<String> v){e.putStringSet(key(k),v==null?null:new HashSet<>(v));return this;}
        public Editor putInt(String k,int v){e.putInt(key(k),v);return this;}public Editor putLong(String k,long v){e.putLong(key(k),v);return this;}
        public Editor putFloat(String k,float v){e.putFloat(key(k),v);return this;}public Editor putBoolean(String k,boolean v){e.putBoolean(key(k),v);return this;}
        public Editor remove(String k){e.remove(key(k));return this;}
        public Editor clear(){for(String k:raw.getAll().keySet())if(plant.owns(k))e.remove(k);return this;}
        public boolean commit(){return e.commit();}public void apply(){e.apply();}
    };}
}

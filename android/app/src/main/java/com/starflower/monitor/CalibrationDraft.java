package com.starflower.monitor;

import android.content.Context;
import android.graphics.*;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Only explicitly changed fields capture pixels. Accepted fields keep their own provenance. */
public final class CalibrationDraft {
    private final Context context;
    private final SettingsStore profile;
    private final String pkg,captureId;
    private final int width,height;
    private boolean legacy=false;
    private final Set<String> changed=new HashSet<>();
    private final Map<String,String> frames=new HashMap<>();
    public final Map<String,Rect> regions=new HashMap<>();
    public CalibrationDraft(Context c,String game,int w,int h) {
        context=c;profile=new SettingsStore(c);pkg=game;width=w;height=h;captureId=PendingCalibration.captureId(c);
        try(InputStream in=new AtomicFile(file("regions.json")).openRead();ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)out.write(b,0,n);
            JSONObject json=new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8));
            if(!pkg.equals(json.getString("game"))||width!=json.getInt("width")||height!=json.getInt("height"))throw new IOException("截图尺寸改变");
            JSONObject fields=json.getJSONObject("regions"),sources=json.optJSONObject("frames");
            legacy=!json.has("changed");JSONArray dirty=json.optJSONArray("changed");
            if(dirty!=null)for(int i=0;i<dirty.length();i++)changed.add(dirty.getString(i));
            for(String key:profile.keys())if(fields.has(key)) {
                JSONArray a=fields.getJSONArray(key);Rect r=new Rect(a.getInt(0),a.getInt(1),a.getInt(2),a.getInt(3));
                if(r.left>=0&&r.top>=0&&r.right<=w&&r.bottom<=h&&r.width()>8&&r.height()>8)regions.put(key,r);
                if(sources!=null&&sources.has(key))frames.put(key,sources.getString(key));
            }
        }catch(Exception ignored){clear();}
    }
    private File file(String suffix) {return new File(context.getFilesDir(),"calibration-draft-"+(profile.plant.id.equals("star")?"":profile.plant.id+"-")+suffix);}
    public void importSaved(SettingsStore saved){
        Map<String,Rect> accepted=pkg.equals(saved.game())&&width==saved.width()&&height==saved.height()?saved.regions():Collections.emptyMap();
        if(legacy){changed.addAll(CalibrationPlan.legacyChanges(regions,accepted));legacy=false;}
        CalibrationPlan.mergeAccepted(regions,changed,accepted);
        if(saved.plant.id.equals("umbrella")&&saved.p.getLong("calibration_epoch",0)==0){
            SettingsStore base=new SettingsStore(context,PlantProfile.STAR);
            if(pkg.equals(base.game())&&width==base.width()&&height==base.height()){
                Map<String,Rect> common=new HashMap<>();Map<String,Rect> original=base.regions();
                for(String key:new String[]{"weight_values","basket","manage_exit","manage_entry"})if(original.containsKey(key))common.put(key,original.get(key));
                CalibrationPlan.mergeAccepted(regions,changed,common);
            }
        }
        try{persist();}catch(IOException ignored){}
    }
    public List<String> validationKeys(){return CalibrationPlan.ocrKeys(regions,changed);}
    public boolean changed(String key){return changed.contains(key);}
    public boolean capturedHere(String key){return captureId.equals(frames.get(key));}
    private void persist() throws IOException {
        AtomicFile target=new AtomicFile(file("regions.json"));FileOutputStream out=null;
        try {
            JSONObject fields=new JSONObject(),sources=new JSONObject();
            for(Map.Entry<String,Rect> e:regions.entrySet()){Rect r=e.getValue();fields.put(e.getKey(),new JSONArray(new int[]{r.left,r.top,r.right,r.bottom}));}
            for(Map.Entry<String,String> e:frames.entrySet())sources.put(e.getKey(),e.getValue());
            byte[] bytes=new JSONObject().put("game",pkg).put("width",width).put("height",height).put("regions",fields).put("changed",new JSONArray(changed)).put("frames",sources).toString().getBytes(StandardCharsets.UTF_8);
            out=target.startWrite();out.write(bytes);target.finishWrite(out);out=null;
        }catch(Exception e){if(out!=null)target.failWrite(out);throw new IOException("标定进度保存失败",e);}
    }
    public void put(String key,Rect rect,Bitmap frame) throws IOException {
        Rect pixels=key.equals("plant")?FrameOps.textContext(rect,width,height):rect;
        Bitmap crop=FrameOps.crop(frame,pixels);AtomicFile target=new AtomicFile(file(key+".png"));FileOutputStream out=null;
        try {
            out=target.startWrite();if(!crop.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("标定区域保存失败");
            target.finishWrite(out);out=null;regions.put(key,new Rect(rect));changed.add(key);frames.put(key,captureId);persist();
        }finally{if(out!=null)target.failWrite(out);crop.recycle();}
    }
    public Bitmap crop(String key) throws IOException {
        Bitmap result=BitmapFactory.decodeFile(file(key+".png").getPath());
        if(result==null)throw new IOException("请在对应页面重新框选："+key);return result;
    }
    public void remove(String key) throws IOException {
        regions.remove(key);changed.add(key);frames.remove(key);persist();new AtomicFile(file(key+".png")).delete();
    }
    public void clear() {
        regions.clear();changed.clear();frames.clear();new AtomicFile(file("regions.json")).delete();
        for(String key:profile.keys())new AtomicFile(file(key+".png")).delete();
        for(String key:new String[]{"header","weight_labels"})new AtomicFile(file(key+".png")).delete();
    }
}

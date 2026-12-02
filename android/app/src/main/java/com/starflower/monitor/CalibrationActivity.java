package com.starflower.monitor;

import android.app.*;
import android.os.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

public final class CalibrationActivity extends ThemeActivity {
    private Bitmap frame;
    private SettingsStore settings;
    private CalibrationDraft draft;
    private Map<String,Rect> regions;
    private String gamePackage;
    private boolean savedCalibration=false,registered=false;
    private Spinner field;
    private TextView status;
    private FrameView canvas;
    private LinearLayout actions;
    private boolean validating=false;
    private int index=0;
    private int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);settings=new SettingsStore(this);
        try{frame=PendingCalibration.load(this);gamePackage=PendingCalibration.packageName(this);}
        catch(OutOfMemoryError e){settings.status("标定截图内存不足，请重新截图后再试");RuntimeDiagnostics.record(this,"标定页面内存不足","完整截图加载失败");finish();return;}
        catch(IOException e){settings.status(e.getMessage());finish();return;}
        if(MonitorService.instance!=null&&!MonitorService.instance.calibrationOpened()){settings.status("正在截图，请稍候再打开标定页");finish();return;}
        registered=true;
        try{draft=new CalibrationDraft(this,gamePackage,frame.getWidth(),frame.getHeight());draft.importSaved(settings);regions=draft.regions;}
        catch(OutOfMemoryError e){settings.status("标定进度加载内存不足，请重新打开标定页");finish();return;}
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(8),dp(4),dp(8),dp(4));root.setBackgroundColor(AppTheme.BG);setContentView(root);
        root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());root.setPadding(dp(8)+safe.left,dp(4)+safe.top,dp(8)+safe.right,dp(4)+safe.bottom);return insets;});
        TextView help=new TextView(this);help.setText("标定："+settings.plant.name+"。只框植物名称；果位框整张卡片或完整空位；重量框属性数字列，包含公斤并留出上下移动范围。退出和入口可分页面标。旧项目不重新识别。");help.setTextSize(13);root.addView(help);
        field=AppTheme.picker(root,java.util.Arrays.asList(settings.labels()));
        HorizontalScrollView actionScroll=new HorizontalScrollView(this);root.addView(actionScroll);
        actions=new LinearLayout(this);actionScroll.addView(actions);
        Button delete=AppTheme.button(this,"删除此框",false);actions.addView(delete);delete.setOnClickListener(v->{try{draft.remove(settings.keys()[index]);canvas.invalidate();update();}catch(IOException e){status.setText(e.getMessage());}});
        Button next=AppTheme.button(this,"下一项",false);actions.addView(next);next.setOnClickListener(v->field.setSelection((index+1)%settings.keys().length));
        Button more=AppTheme.button(this,"保留进度，返回游戏",false);actions.addView(more);more.setOnClickListener(v->{finish();moveTaskToBack(true);});
        Button save=AppTheme.button(this,"保存并返回",true);actions.addView(save);save.setOnClickListener(v->save());
        status=new TextView(this);root.addView(status);canvas=new FrameView();root.addView(canvas,new LinearLayout.LayoutParams(-1,0,1));
        field.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(android.widget.AdapterView<?> p){}public void onItemSelected(android.widget.AdapterView<?> p,View v,int position,long id){index=position;canvas.resetGesture();canvas.invalidate();update();}});
        int first=0;while(first<settings.keys().length-1&&regions.containsKey(settings.keys()[first]))first++;field.setSelection(first);update();
    }
    private void update(){int needed=settings.requiredRegions(),count=0;for(int i=0;i<needed;i++)if(regions.containsKey(settings.keys()[i]))count++;status.setText("已完成 "+count+" / "+needed+"；当前："+settings.labels()[index]+(regions.containsKey(settings.keys()[index])?"（已保存位置，可移动或删除）":"（尚未框选）"));}
    private void save(){
        if(validating)return;
        try{
            for(int i=0;i<settings.requiredRegions();i++)if(!regions.containsKey(settings.keys()[i]))throw new IllegalArgumentException("还需标定："+settings.labels()[i]);
            for(int i=1;i<=settings.plant.capacity;i++)for(int j=i+1;j<=settings.plant.capacity;j++)if(Rect.intersects(regions.get(settings.keys()[i]),regions.get(settings.keys()[j])))throw new IllegalArgumentException("各果位卡片区域不能重叠，请分别框选");
            Rect name=regions.get("plant"),arrow=regions.get("toggle");
            if(arrow.centerX()<=name.right||Math.abs(arrow.centerY()-name.centerY())>name.height()*2)throw new IllegalArgumentException("展开按钮应在植物名称同一行的右侧");
            {
                Rect values=regions.get("weight_values");
                for(String key:settings.keys())if((key.equals("plant")||key.startsWith("fruit_"))&&regions.containsKey(key)&&Rect.intersects(values,regions.get(key)))throw new IllegalArgumentException("请框属性右侧数字列，不能与植物名称或果实卡片重叠");
            }
            if(regions.containsKey("basket"))HarvestTarget.position(regions,frame.getWidth(),frame.getHeight());
            for(String key:new String[]{"manage_exit","manage_entry"})if(regions.containsKey(key))HarvestTarget.navigation(regions,key,frame.getWidth(),frame.getHeight());
        }catch(Exception e){status.setText(e.getMessage());return;}
        final List<String> validationKeys=draft.validationKeys();
        if(validationKeys.isEmpty()){saveConfirmed();return;}
        validating=true;field.setEnabled(false);
        for(int i=0;i<actions.getChildCount();i++)actions.getChildAt(i).setEnabled(false);
        status.setText("正在核对本次修改的名称或卡片，旧项目保持不变…");
        // Snapshot the draft crops before leaving the UI thread; a reopened activity can edit its draft.
        final Map<String,Bitmap> samples=new HashMap<>();
        try{for(String key:validationKeys)samples.put(key,draft.crop(key));}
        catch(OutOfMemoryError e){for(Bitmap b:samples.values())b.recycle();validationFinished("标定区域加载内存不足，请检查是否有框选中了整张屏幕");return;}
        catch(Exception e){for(Bitmap b:samples.values())b.recycle();validationFinished(e.getMessage());return;}
        MonitorService.CalibrationWork check=reader->{
            Bitmap marker=null;
            try{
                try(InputStream in=getAssets().open("planet-marker.png")){marker=BitmapFactory.decodeStream(in);}
                if(samples.containsKey("plant"))try{reader.requiredText(samples.get("plant"),settings.plant.name,.7);}
                catch(IllegalArgumentException e){throw new IllegalArgumentException("①名称核对失败："+e.getMessage()+"；请在展开当前植物的管理页修改此项",e);}
                for(String key:validationKeys)if(key.startsWith("fruit_")){
                    int present=reader.presence(samples.get(key),marker);
                    if(present<0)throw new IllegalArgumentException("果实"+key.substring(6).toUpperCase(Locale.ROOT)+"未认清：请在管理页框整张卡片或完整空位");
                }
            }finally{for(Bitmap b:samples.values())b.recycle();if(marker!=null)marker.recycle();}
        };
        MonitorService service=MonitorService.instance;
        if(service!=null&&service.isConnected())service.validateCalibration(check,error->{for(Bitmap b:samples.values())if(!b.isRecycled())b.recycle();validationFinished(error);});
        else new Thread(()->{
            String error=null;
            try(OcrEngine reader=new OcrEngine(getApplicationContext())){check.run(reader);}
            catch(OutOfMemoryError e){error="标定核对内存不足，请关闭标定页后重试";}
            catch(Exception e){error=e.getMessage()==null?"识别校验失败，请重试":e.getMessage();}
            finally{for(Bitmap b:samples.values())if(!b.isRecycled())b.recycle();}
            final String result=error;runOnUiThread(()->validationFinished(result));
        },"calibration-check").start();
    }
    private void validationFinished(String error){
        if(isFinishing()||isDestroyed())return;
        validating=false;field.setEnabled(true);
        for(int i=0;i<actions.getChildCount();i++)actions.getChildAt(i).setEnabled(true);
        if(error!=null){status.setText(error);settings.status("标定未保存："+error);return;}
        saveConfirmed();
    }
    private void saveConfirmed(){
        try{
            settings.saveRegions(regions,frame.getWidth(),frame.getHeight(),gamePackage);settings.status("标定已保存；旧项目已保留。回到管理页展开当前植物，再点浮条开始");savedCalibration=true;draft.clear();PendingCalibration.clear(this);finish();moveTaskToBack(true);
        }catch(OutOfMemoryError e){status.setText("保存标定内存不足，已保留进度，请重试");}
        catch(Exception e){status.setText(e.getMessage());}
    }
    @Override protected void onDestroy(){super.onDestroy();if(frame!=null&&!frame.isRecycled())frame.recycle();if(isFinishing()&&registered&&MonitorService.instance!=null)MonitorService.instance.calibrationClosed(savedCalibration);}
    private final class FrameView extends View {
        private final Paint paint=new Paint(3);
        private final ScaleGestureDetector scaler;
        private float zoom=1,offsetX=0,offsetY=0,scale=1,left,top,startX,startY,lastMidX,lastMidY;
        private boolean drawing=false,multiple=false;
        private Rect pending,original;
        private int edit=0;
        private final CornerRect editor=new CornerRect();
        FrameView(){super(CalibrationActivity.this);scaler=new ScaleGestureDetector(getContext(),new ScaleGestureDetector.SimpleOnScaleGestureListener(){public boolean onScale(ScaleGestureDetector d){zoom=Math.max(1,Math.min(5,zoom*d.getScaleFactor()));invalidate();return true;}});}
        @Override protected void onDraw(Canvas c){super.onDraw(c);if(frame==null||frame.isRecycled())return;c.drawColor(0xff202734);scale=Math.min(getWidth()/(float)frame.getWidth(),getHeight()/(float)frame.getHeight())*zoom;left=(getWidth()-frame.getWidth()*scale)/2+offsetX;top=(getHeight()-frame.getHeight()*scale)/2+offsetY;c.save();c.translate(left,top);c.scale(scale,scale);c.drawBitmap(frame,0,0,paint);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(3/scale);for(Map.Entry<String,Rect> e:regions.entrySet()){if(!draft.capturedHere(e.getKey())&&!e.getKey().equals(settings.keys()[index]))continue;if(pending!=null&&e.getKey().equals(settings.keys()[index]))continue;paint.setColor(e.getKey().equals(settings.keys()[index])?0xffffc233:0xff14b5db);c.drawRect(e.getValue(),paint);}if(pending!=null){paint.setColor(0xffffff00);c.drawRect(pending,paint);}Rect selected=pending!=null?pending:regions.get(settings.keys()[index]);paint.setStyle(Paint.Style.FILL);if(selected!=null){paint.setColor(0xffffc233);float radius=dp(5)/scale;c.drawCircle(selected.left,selected.top,radius,paint);c.drawCircle(selected.right,selected.top,radius,paint);c.drawCircle(selected.left,selected.bottom,radius,paint);c.drawCircle(selected.right,selected.bottom,radius,paint);}c.restore();}
        private float px(float x){return Math.max(0,Math.min(frame.getWidth(),(x-left)/scale));}
        private float py(float y){return Math.max(0,Math.min(frame.getHeight(),(y-top)/scale));}
        void resetGesture(){drawing=false;pending=null;original=null;}
        @Override public boolean onTouchEvent(MotionEvent e){
            if(validating)return true;
            scaler.onTouchEvent(e);
            if(e.getPointerCount()>1){float mx=(e.getX(0)+e.getX(1))/2,my=(e.getY(0)+e.getY(1))/2;if(multiple){offsetX+=mx-lastMidX;offsetY+=my-lastMidY;}lastMidX=mx;lastMidY=my;multiple=true;drawing=false;pending=null;invalidate();return true;}
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN){multiple=false;drawing=true;startX=px(e.getX());startY=py(e.getY());Rect selected=regions.get(settings.keys()[index]);original=selected==null?null:new Rect(selected);edit=editor.hit(original,startX,startY,dp(16)/scale);return true;}
            if(multiple)return true;
            if(drawing&&(e.getActionMasked()==MotionEvent.ACTION_MOVE||e.getActionMasked()==MotionEvent.ACTION_UP)){
                float x=px(e.getX()),y=py(e.getY());pending=editor.drag(original,edit,startX,startY,x,y,frame.getWidth(),frame.getHeight());
                if(e.getActionMasked()==MotionEvent.ACTION_UP){drawing=false;if(pending.width()>8&&pending.height()>8){try{draft.put(settings.keys()[index],pending,frame);update();}catch(IOException error){status.setText(error.getMessage());}}pending=null;}invalidate();return true;
            }
            if(e.getActionMasked()==MotionEvent.ACTION_CANCEL){resetGesture();invalidate();}
            return true;
        }
    }
}

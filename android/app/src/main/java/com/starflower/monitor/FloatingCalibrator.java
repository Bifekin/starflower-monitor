package com.starflower.monitor;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.*;

/**
 * In-game floating overlay calibrator supporting BOTH:
 *  - Auto Tool Crafting script steps (CraftStep.ALL)
 *  - Dynamic Large Fruit Monitor panel layout (FruitStep.ALL)
 * Users navigate the game normally while picking tap points or drag boxes directly over the live screen.
 */
public final class FloatingCalibrator {
    public enum Mode { CRAFT, FRUIT }

    public interface Callbacks {
        String foregroundPackage();
        void testStep(boolean isBox,Rect target,Runnable finished);
        void onClosed(Mode mode,boolean changed);
        void onFeedback(String message);
    }

    private static final class StepItem {
        final String key,title,guide;
        final boolean isBox,required;
        StepItem(String key,String title,String guide,boolean isBox,boolean required){
            this.key=key;this.title=title;this.guide=guide;this.isBox=isBox;this.required=required;
        }
    }

    private final Context context;
    private final WindowManager windows;
    private final Callbacks callbacks;
    private final CraftSettings craftSettings;
    private final FruitMonitorSettings fruitSettings;
    private final OverlayWindow barWindow=new OverlayWindow();
    private final OverlayWindow pickWindow=new OverlayWindow();

    private Mode mode=Mode.CRAFT;
    private List<StepItem> items=Collections.emptyList();
    private Map<String,Rect> regions;
    private int stepIndex=0;
    private boolean open=false,picking=false,changed=false,testing=false;
    private String detectedGame;
    private int screenW,screenH;

    private LinearLayout barRoot;
    private TextView stepHeader,stepGuide,stepBadge;
    private Button pickButton,testButton,clearButton;
    private WindowManager.LayoutParams barParams;
    private FrameLayout pickRoot;
    private PickCanvas pickCanvas;
    private TextView pickInfo;
    private Button pickConfirm;

    public FloatingCalibrator(Context context,WindowManager windows,Callbacks callbacks){
        this.context=context;
        this.windows=windows;
        this.callbacks=callbacks;
        this.craftSettings=new CraftSettings(context);
        this.fruitSettings=new FruitMonitorSettings(context);
    }

    public boolean isOpen(){return open;}

    private int dp(float n){return AppTheme.dp(context,n);}

    private Rect displayBounds(){
        Rect b=windows.getCurrentWindowMetrics().getBounds();
        if(b.width()>0&&b.height()>0)return b;
        android.util.DisplayMetrics dm=context.getResources().getDisplayMetrics();
        return new Rect(0,0,dm.widthPixels,dm.heightPixels);
    }

    public void show(String initialStepKey){
        show(Mode.CRAFT,initialStepKey);
    }

    public void showFruit(String initialStepKey){
        show(Mode.FRUIT,initialStepKey);
    }

    public void show(Mode targetMode,String initialStepKey){
        if(open){
            if(mode==targetMode){
                if(initialStepKey!=null){jumpToIndex(initialStepKey);updateBar();}
                return;
            }
            close();
        }
        mode=targetMode;
        items=buildItems(targetMode);
        if(mode==Mode.FRUIT){
            regions=new LinkedHashMap<>(fruitSettings.regions());
            detectedGame=fruitSettings.game();
        }else{
            regions=new LinkedHashMap<>(craftSettings.regions());
            detectedGame=craftSettings.game();
        }
        Rect bounds=displayBounds();
        screenW=bounds.width();screenH=bounds.height();
        if(initialStepKey!=null){
            jumpToIndex(initialStepKey);
        }else{
            stepIndex=firstMissingIndex();
        }
        open=true;picking=false;changed=false;testing=false;
        buildBar();
        updateBar();
    }

    private List<StepItem> buildItems(Mode m){
        List<StepItem> list=new ArrayList<>();
        if(m==Mode.FRUIT){
            for(FruitStep s:FruitStep.ALL){
                list.add(new StepItem(s.key,s.title,s.guide,s.kind==FruitStep.Kind.BOX,s.required));
            }
        }else{
            CraftPreset preset=craftSettings.activePreset();
            for(CraftStep s:CraftStep.ALL){
                list.add(new StepItem(s.key,s.title,s.guide,s.kind==CraftStep.Kind.BOX,CraftStep.requiredFor(s,preset)));
            }
        }
        return list;
    }

    private void jumpToIndex(String key){
        for(int i=0;i<items.size();i++){
            if(items.get(i).key.equals(key)){stepIndex=i;return;}
        }
    }

    private int firstMissingIndex(){
        for(int i=0;i<items.size();i++){
            StepItem step=items.get(i);
            if(step.required&&!regions.containsKey(step.key))return i;
        }
        return 0;
    }

    private StepItem currentStep(){return items.get(stepIndex);}

    private void buildBar(){
        barRoot=AppTheme.column(context);
        barRoot.setPadding(dp(10),dp(8),dp(10),dp(8));
        barRoot.setBackground(AppTheme.shape(context,AppTheme.WHITE,AppTheme.GREEN,16));
        barRoot.setElevation(dp(6));

        LinearLayout top=new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        barRoot.addView(top,new LinearLayout.LayoutParams(-1,-2));

        stepHeader=AppTheme.text(context,"悬浮标定",13,AppTheme.INK,true);
        stepHeader.setSingleLine(true);
        top.addView(stepHeader,new LinearLayout.LayoutParams(0,-2,1));

        stepBadge=AppTheme.text(context,"待标定",11,AppTheme.MUTED,true);
        stepBadge.setPadding(dp(8),dp(3),dp(8),dp(3));
        stepBadge.setBackground(AppTheme.shape(context,AppTheme.SOFT,0,10));
        top.addView(stepBadge);

        stepGuide=AppTheme.text(context,"",12,AppTheme.MUTED,false);
        stepGuide.setMaxLines(2);
        LinearLayout.LayoutParams guideLp=new LinearLayout.LayoutParams(-1,-2);
        guideLp.topMargin=dp(4);guideLp.bottomMargin=dp(6);
        barRoot.addView(stepGuide,guideLp);

        LinearLayout actions=new LinearLayout(context);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        barRoot.addView(actions,new LinearLayout.LayoutParams(-1,-2));

        Button prev=miniButton("上一步",false,()->{stepIndex=(stepIndex-1+items.size())%items.size();updateBar();});
        Button next=miniButton("下一步",false,()->{stepIndex=(stepIndex+1)%items.size();updateBar();});
        pickButton=miniButton("拾取位置",true,this::openPicker);
        testButton=miniButton("试点",false,this::testCurrent);
        clearButton=miniButton("清除",false,this::clearCurrent);
        Button finish=miniButton("完成",false,this::close);
        finish.setTextColor(AppTheme.RED);

        addAction(actions,prev,1);
        addAction(actions,pickButton,1.5f);
        addAction(actions,testButton,0.9f);
        addAction(actions,clearButton,0.9f);
        addAction(actions,next,1);
        addAction(actions,finish,0.9f);

        int barWidth=Math.min(dp(460),Math.max(dp(300),displayBounds().width()-dp(24)));
        barParams=new WindowManager.LayoutParams(
            barWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        );
        barParams.gravity=Gravity.TOP|Gravity.START;
        barParams.x=Math.max(dp(8),(displayBounds().width()-barWidth)/2);
        barParams.y=dp(24);

        View.OnTouchListener drag=new View.OnTouchListener(){
            float sx,sy;int ox,oy;
            public boolean onTouch(View v,MotionEvent e){
                if(e.getActionMasked()==MotionEvent.ACTION_DOWN){sx=e.getRawX();sy=e.getRawY();ox=barParams.x;oy=barParams.y;return true;}
                if(e.getActionMasked()==MotionEvent.ACTION_MOVE){
                    Rect b=displayBounds();
                    barParams.x=Math.max(0,Math.min(b.width()-barRoot.getWidth(),ox+Math.round(e.getRawX()-sx)));
                    barParams.y=Math.max(0,Math.min(b.height()-barRoot.getHeight(),oy+Math.round(e.getRawY()-sy)));
                    try{windows.updateViewLayout(barRoot,barParams);}catch(RuntimeException ignored){}
                    return true;
                }
                return true;
            }
        };
        stepHeader.setOnTouchListener(drag);
        stepGuide.setOnTouchListener(drag);
        barWindow.add(windows,barRoot,barParams);
    }

    private Button miniButton(String text,boolean primary,Runnable onClick){
        Button b=AppTheme.button(context,text,primary);
        b.setTextSize(11);
        b.setMinHeight(dp(34));b.setMinimumHeight(dp(34));
        b.setPadding(dp(4),0,dp(4),0);
        b.setOnClickListener(v->onClick.run());
        return b;
    }

    private void addAction(LinearLayout row,Button button,float weight){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(34),weight);
        lp.setMargins(dp(2),0,dp(2),0);
        row.addView(button,lp);
    }

    private void updateBar(){
        if(!open||barRoot==null)return;
        StepItem step=currentStep();
        boolean done=regions.containsKey(step.key);
        String prefix=mode==Mode.FRUIT?"大果标定 · ":"脚本标定 · ";
        stepHeader.setText(prefix+(stepIndex+1)+"/"+items.size()+"  "+step.title);
        stepGuide.setText(step.guide+(done?"（已标定，可重新拾取或点「试点」验证）":""));
        stepBadge.setText(done?"已标定":step.required?"必填":"可选");
        stepBadge.setTextColor(done?AppTheme.GREEN:step.required?AppTheme.RED:AppTheme.MUTED);
        pickButton.setText(step.isBox?(done?"重框区域":"框选区域"):(done?"重选点位":"拾取点位"));
        pickButton.setEnabled(!testing);
        testButton.setEnabled(done&&!testing);
        clearButton.setEnabled(done&&!testing);
    }

    private void clearCurrent(){
        StepItem step=currentStep();
        regions.remove(step.key);
        changed=true;
        persist();
        updateBar();
        callbacks.onFeedback("已清除 "+step.title);
    }

    private void testCurrent(){
        StepItem step=currentStep();
        Rect target=regions.get(step.key);
        if(target==null||testing)return;
        testing=true;
        updateBar();
        if(barRoot!=null)barRoot.setVisibility(View.INVISIBLE);
        callbacks.testStep(step.isBox,new Rect(target),()->{
            testing=false;
            if(open&&barRoot!=null){
                barRoot.setVisibility(View.VISIBLE);
                updateBar();
            }
        });
    }

    private void openPicker(){
        if(!open||picking||testing)return;
        String pkg=callbacks.foregroundPackage();
        if(pkg==null||pkg.isEmpty()||pkg.equals(context.getPackageName())||pkg.startsWith("com.android.")){
            callbacks.onFeedback("请先切回游戏画面，再点「拾取位置」");
            if(stepGuide!=null)stepGuide.setText("当前不在游戏画面！请先切回游戏，再点「拾取点位/框选区域」。");
            return;
        }
        Rect bounds=displayBounds();
        if(screenW>0&&screenH>0&&(screenW!=bounds.width()||screenH!=bounds.height())){
            screenW=bounds.width();screenH=bounds.height();
        }
        detectedGame=pkg;
        picking=true;
        if(barRoot!=null)barRoot.setVisibility(View.INVISIBLE);

        StepItem step=currentStep();
        pickRoot=new FrameLayout(context);
        pickCanvas=new PickCanvas(context,step,regions.get(step.key));
        pickRoot.addView(pickCanvas,new FrameLayout.LayoutParams(-1,-1));

        LinearLayout controls=new LinearLayout(context);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(12),dp(8),dp(12),dp(8));
        controls.setBackground(AppTheme.shape(context,AppTheme.WHITE,AppTheme.GREEN,14));
        controls.setElevation(dp(8));

        pickInfo=AppTheme.text(context,step.isBox
            ?"在游戏画面上拖出「"+step.title+"」的方框，可拖四角微调"
            :"直接点击或拖动准星对准「"+step.title+"」按钮中心",12,AppTheme.INK,true);
        controls.addView(pickInfo,new LinearLayout.LayoutParams(-1,-2));

        LinearLayout btnRow=new LinearLayout(context);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp=new LinearLayout.LayoutParams(-1,-2);
        rowLp.topMargin=dp(6);
        controls.addView(btnRow,rowLp);

        Button cancel=AppTheme.button(context,"取消",false);
        cancel.setTextSize(12);cancel.setMinimumHeight(dp(36));
        cancel.setOnClickListener(v->closePicker());
        LinearLayout.LayoutParams cLp=new LinearLayout.LayoutParams(0,dp(36),1);
        cLp.rightMargin=dp(6);
        btnRow.addView(cancel,cLp);

        pickConfirm=AppTheme.button(context,step.isBox?"确认此区域":"确认此点位",true);
        pickConfirm.setTextSize(12);pickConfirm.setMinimumHeight(dp(36));
        pickConfirm.setEnabled(pickCanvas.hasSelection());
        pickConfirm.setOnClickListener(v->confirmPick());
        btnRow.addView(pickConfirm,new LinearLayout.LayoutParams(0,dp(36),1.6f));

        FrameLayout.LayoutParams ctrlLp=new FrameLayout.LayoutParams(Math.min(dp(380),bounds.width()-dp(32)),-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        ctrlLp.bottomMargin=dp(24);
        pickRoot.addView(controls,ctrlLp);

        WindowManager.LayoutParams lp=new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                |WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                |WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        );
        lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        pickWindow.add(windows,pickRoot,lp);
    }

    private void confirmPick(){
        if(!picking||pickCanvas==null)return;
        Rect picked=pickCanvas.selectedRect();
        if(picked==null){callbacks.onFeedback("请先在画面上点击或框选位置");return;}
        StepItem step=currentStep();
        regions.put(step.key,picked);
        changed=true;
        persist();
        closePicker();
        callbacks.onFeedback("已保存 "+step.title+"（"+picked.centerX()+","+picked.centerY()+"）");
        stepIndex=nextStepAfter(stepIndex);
        updateBar();
    }

    private int nextStepAfter(int current){
        for(int offset=1;offset<items.size();offset++){
            int idx=(current+offset)%items.size();
            StepItem s=items.get(idx);
            if(s.required&&!regions.containsKey(s.key))return idx;
        }
        return (current+1)%items.size();
    }

    private void closePicker(){
        if(!picking)return;
        picking=false;
        try{pickWindow.remove(windows);}catch(RuntimeException ignored){}
        pickRoot=null;pickCanvas=null;pickInfo=null;pickConfirm=null;
        if(open&&barRoot!=null)barRoot.setVisibility(View.VISIBLE);
    }

    private void persist(){
        Rect b=displayBounds();
        try{
            if(mode==Mode.FRUIT)fruitSettings.saveRegions(regions,b.width(),b.height(),detectedGame);
            else craftSettings.saveRegions(regions,b.width(),b.height(),detectedGame);
        }catch(Exception ignored){}
    }

    public void close(){
        if(!open)return;
        closePicker();
        open=false;testing=false;
        try{barWindow.remove(windows);}catch(RuntimeException ignored){}
        barRoot=null;stepHeader=null;stepGuide=null;stepBadge=null;
        pickButton=null;testButton=null;clearButton=null;
        callbacks.onClosed(mode,changed);
    }

    /** Full-screen translucent interactive canvas recording exact physical screen coordinates via getRawX/Y. */
    private final class PickCanvas extends View {
        private final StepItem step;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final CornerRect cornerEditor=new CornerRect();
        private final int[] loc=new int[2];
        private Rect selection,dragOriginal;
        private float startX,startY;
        private int editMode=0;

        PickCanvas(Context c,StepItem step,Rect existing){
            super(c);
            this.step=step;
            if(existing!=null)this.selection=new Rect(existing);
            textPaint.setTextSize(dp(12));
            textPaint.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        }

        boolean hasSelection(){return selection!=null&&selection.width()>=8&&selection.height()>=8;}
        Rect selectedRect(){return hasSelection()?new Rect(selection):null;}

        private float toLocalX(float screenX){return screenX-loc[0];}
        private float toLocalY(float screenY){return screenY-loc[1];}

        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            getLocationOnScreen(loc);
            c.drawColor(0x48101a16);

            for(int i=0;i<items.size();i++){
                StepItem other=items.get(i);
                if(other==step)continue;
                Rect r=regions.get(other.key);
                if(r==null)continue;
                float lx=toLocalX(r.left),ly=toLocalY(r.top),rx=toLocalX(r.right),ry=toLocalY(r.bottom);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.5f));
                paint.setColor(0xaa14b5db);
                if(other.isBox){
                    c.drawRect(lx,ly,rx,ry,paint);
                }else{
                    c.drawCircle((lx+rx)/2f,(ly+ry)/2f,dp(12),paint);
                }
                textPaint.setColor(0xccffffff);
                c.drawText(""+(i+1),lx,Math.max(dp(16),ly-dp(4)),textPaint);
            }

            if(selection==null)return;
            float lx=toLocalX(selection.left),ly=toLocalY(selection.top),rx=toLocalX(selection.right),ry=toLocalY(selection.bottom);
            float cx=(lx+rx)/2f,cy=(ly+ry)/2f;
            if(!step.isBox){
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x44ffc233);
                c.drawCircle(cx,cy,dp(22),paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2.5f));
                paint.setColor(0xffffc233);
                c.drawCircle(cx,cy,dp(18),paint);
                c.drawLine(cx-dp(28),cy,cx+dp(28),cy,paint);
                c.drawLine(cx,cy-dp(28),cx,cy+dp(28),paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xff27e592);
                c.drawCircle(cx,cy,dp(4),paint);
                drawCoordPill(c,cx,cy-dp(34),"("+selection.centerX()+", "+selection.centerY()+")");
            }else{
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x2827e592);
                c.drawRect(lx,ly,rx,ry,paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2.5f));
                paint.setColor(0xffffc233);
                c.drawRect(lx,ly,rx,ry,paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xffffc233);
                float hr=dp(6);
                c.drawCircle(lx,ly,hr,paint);c.drawCircle(rx,ly,hr,paint);
                c.drawCircle(lx,ry,hr,paint);c.drawCircle(rx,ry,hr,paint);
                drawCoordPill(c,cx,Math.max(dp(24),ly-dp(10)),selection.width()+"×"+selection.height());
            }
        }

        private void drawCoordPill(Canvas c,float cx,float y,String label){
            float tw=textPaint.measureText(label);
            float pad=dp(8),h=dp(22);
            float left=Math.max(dp(8),Math.min(getWidth()-tw-pad*2-dp(8),cx-tw/2f-pad));
            float top=Math.max(dp(8),y-h);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xd8101a16);
            c.drawRoundRect(left,top,left+tw+pad*2,top+h,dp(8),dp(8),paint);
            textPaint.setColor(0xffffffff);
            c.drawText(label,left+pad,top+dp(15),textPaint);
        }

        @Override public boolean onTouchEvent(MotionEvent e){
            Rect bounds=displayBounds();
            int bw=bounds.width(),bh=bounds.height();
            float rx=Math.max(0,Math.min(bw,e.getRawX()));
            float ry=Math.max(0,Math.min(bh,e.getRawY()));
            int action=e.getActionMasked();
            if(!step.isBox){
                if(action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_MOVE||action==MotionEvent.ACTION_UP){
                    int px=Math.round(rx),py=Math.round(ry),half=Math.max(14,dp(12));
                    int l=Math.max(0,Math.min(bw-half*2,px-half));
                    int t=Math.max(0,Math.min(bh-half*2,py-half));
                    selection=new Rect(l,t,Math.min(bw,l+half*2),Math.min(bh,t+half*2));
                    updatePickUi();
                    invalidate();
                }
                return true;
            }
            if(action==MotionEvent.ACTION_DOWN){
                startX=rx;startY=ry;
                dragOriginal=selection==null?null:new Rect(selection);
                editMode=cornerEditor.hit(dragOriginal,startX,startY,dp(22));
                return true;
            }
            if(action==MotionEvent.ACTION_MOVE||action==MotionEvent.ACTION_UP){
                Rect next=cornerEditor.drag(dragOriginal,editMode,startX,startY,rx,ry,bw,bh);
                if(next.width()>=12&&next.height()>=12){
                    selection=next;
                    updatePickUi();
                }
                invalidate();
                return true;
            }
            return true;
        }

        private void updatePickUi(){
            if(pickConfirm!=null)pickConfirm.setEnabled(hasSelection());
            if(pickInfo!=null&&selection!=null){
                pickInfo.setText(step.isBox
                    ?step.title+" · 区域 "+selection.width()+"×"+selection.height()+"（点下方确认保存）"
                    :step.title+" · 坐标 ("+selection.centerX()+", "+selection.centerY()+")（可拖动微调）");
            }
        }
    }
}

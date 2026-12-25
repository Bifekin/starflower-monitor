package com.starflower.monitor;

import android.content.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.*;

/**
 * Floating live dashboard overlay.
 * Supports BOTH the upgraded dynamic Large Fruit Monitor (any number of multi-fruit cards or
 * >4-fruit single-fruit collapsed groups) AND the legacy fixed-slot PlantCatalog monitor.
 */
public final class LiveLog {
    private final Context context;
    private final SettingsStore store;
    private final WindowManager windows;
    private final OverlayWindow overlay=new OverlayWindow();
    private final LinearLayout panel,body,fruitBody;
    private final TextView heading,action,craftBanner,history,capacity;
    private final Button fold;
    private final Spinner plants;
    private final ScrollView fruitScroll;
    private final List<TextView> rowViews=new ArrayList<>();
    private List<PlantProfile> legacyChoices=Collections.emptyList();
    private List<FruitWatchRule> v2Choices=Collections.emptyList();
    private boolean usingV2=false;
    private String lastChoiceSig="",lastRowsSig="",displayId="star",lastHistory="";
    private final WindowManager.LayoutParams position;
    private Rect toolbar;
    private final List<Rect> harvestButtons=new ArrayList<>();
    private String waiting="";
    private boolean collapsed,closed=false,choosing=false;
    private int dp(float n){return AppTheme.dp(context,n);}
    private String key(String axis){return "log_v2_"+axis+"_"+(context.getResources().getDisplayMetrics().widthPixels>context.getResources().getDisplayMetrics().heightPixels?"land":"port");}
    private int expandedWidth(){
        android.text.TextPaint paint=new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);paint.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,12,context.getResources().getDisplayMetrics()));paint.setFontFeatureSettings("tnum");
        float reading=android.text.Layout.getDesiredWidth(LogText.fruitLine("1-1  104.6kg/87% → 120.2kg ★"),paint)+dp(32);
        paint.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,10,context.getResources().getDisplayMetrics()));
        float legend=android.text.Layout.getDesiredWidth(LogText.fruitLegend(4),paint)+dp(16);
        return Math.min(Math.max(dp(256),(int)Math.ceil(Math.max(reading,legend))),context.getResources().getDisplayMetrics().widthPixels-dp(24));
    }
    private int expandedHeight(){return Math.min(dp(320),Math.max(dp(190),context.getResources().getDisplayMetrics().heightPixels-dp(92)));}
    private TextView text(String value,int size,int color,boolean bold){TextView t=AppTheme.text(context,value,size,color,bold);t.setText(LogText.format(value));return t;}
    private static void update(TextView view,String value){LogText.set(view,value);}
    public LiveLog(Context c){this(c,"star");}
    public String displayPlant(){return displayId;}
    public LiveLog(Context c,String displayPlant){
        displayId=displayPlant;
        context=c;store=new SettingsStore(c);windows=(WindowManager)c.getSystemService(Context.WINDOW_SERVICE);collapsed=store.p.getBoolean("log_collapsed",false);
        panel=AppTheme.column(c);panel.setPadding(dp(8),dp(6),dp(8),dp(8));panel.setBackground(AppTheme.shape(c,AppTheme.WHITE,AppTheme.LINE,18));panel.setElevation(dp(4));
        LinearLayout bar=new LinearLayout(c);bar.setGravity(Gravity.CENTER_VERTICAL);panel.addView(bar,new LinearLayout.LayoutParams(-1,dp(32)));
        heading=text("农场动态  ·  可拖动",13,AppTheme.INK,true);bar.addView(heading,new LinearLayout.LayoutParams(0,-1,1));heading.setGravity(Gravity.CENTER_VERTICAL);
        fold=AppTheme.button(c,"收起",false);fold.setTextSize(11);fold.setPadding(dp(7),0,dp(7),0);fold.setMinimumHeight(0);bar.addView(fold,new LinearLayout.LayoutParams(dp(50),dp(30)));
        body=AppTheme.column(c);panel.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        action=text("准备就绪",13,AppTheme.GREEN,true);action.setMaxLines(2);action.setGravity(Gravity.CENTER_VERTICAL);body.addView(action,new LinearLayout.LayoutParams(-1,dp(40)));
        craftBanner=text("",11,AppTheme.readingColor(0xff1565c0),true);craftBanner.setMaxLines(1);craftBanner.setEllipsize(android.text.TextUtils.TruncateAt.END);craftBanner.setPadding(dp(6),dp(3),dp(6),dp(3));craftBanner.setBackground(AppTheme.shape(c,AppTheme.SOFT,0,8));craftBanner.setOnClickListener(v->{try{c.startActivity(new Intent(c,CraftActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));}catch(RuntimeException ignored){}});LinearLayout.LayoutParams craftLp=new LinearLayout.LayoutParams(-1,-2);craftLp.bottomMargin=dp(4);body.addView(craftBanner,craftLp);
        plants=AppTheme.picker(body,Collections.singletonList("选择植株"),true);plants.setContentDescription("选择浮窗显示的植株");View picker=(View)plants.getParent();LinearLayout.LayoutParams pp=(LinearLayout.LayoutParams)picker.getLayoutParams();pp.height=dp(34);pp.topMargin=0;pp.bottomMargin=dp(3);picker.setLayoutParams(pp);
        plants.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){
            if(choosing)return;
            if(usingV2){
                if(n>=0&&n<v2Choices.size()&&!displayId.equals(v2Choices.get(n).id)){
                    displayId=v2Choices.get(n).id;lastRowsSig="";fruitScroll.post(()->fruitScroll.scrollTo(0,0));refreshRows();
                }
            }else if(n>=0&&n<legacyChoices.size()&&!displayId.equals(legacyChoices.get(n).id)){
                displayId=legacyChoices.get(n).id;lastRowsSig="";fruitScroll.post(()->fruitScroll.scrollTo(0,0));refreshRows();
            }
        }});
        capacity=text("",10,AppTheme.MUTED,false);capacity.setGravity(Gravity.CENTER_VERTICAL);capacity.setSingleLine(true);body.addView(capacity,new LinearLayout.LayoutParams(-1,dp(16)));
        fruitScroll=new ScrollView(c);fruitScroll.setFillViewport(false);fruitScroll.setVerticalScrollBarEnabled(true);fruitScroll.setScrollbarFadingEnabled(false);fruitScroll.setBackground(AppTheme.shape(c,AppTheme.WHITE,AppTheme.LINE,12));fruitScroll.setPadding(dp(1),dp(1),dp(1),dp(1));fruitScroll.setClipToPadding(true);fruitScroll.setClipToOutline(true);
        fruitBody=AppTheme.column(c);fruitScroll.addView(fruitBody);
        body.addView(fruitScroll,new LinearLayout.LayoutParams(-1,dp(30)*3+dp(1)*2));
        fruitScroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(r-l!=or-ol)fitFruitRows();});
        TextView label=text("最近动态",11,AppTheme.MUTED,true);label.setGravity(Gravity.CENTER_VERTICAL);body.addView(label,new LinearLayout.LayoutParams(-1,dp(20)));
        ScrollView scroll=new ScrollView(c);scroll.setFillViewport(false);scroll.setVerticalScrollBarEnabled(true);history=text("暂无记录",11,AppTheme.MUTED,false);history.setLineSpacing(dp(3),1);history.setTextIsSelectable(true);scroll.addView(history);body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        position=new WindowManager.LayoutParams(expandedWidth(),expandedHeight(),WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,PixelFormat.TRANSLUCENT);
        position.gravity=Gravity.TOP|Gravity.LEFT;position.x=store.p.getInt(key("x"),dp(8));position.y=store.p.getInt(key("y"),Math.max(0,c.getResources().getDisplayMetrics().heightPixels-expandedHeight()-dp(70)));
        heading.setOnTouchListener(drag(false));fold.setOnTouchListener(drag(true));fold.setOnClickListener(v->{collapsed=!collapsed;store.p.edit().putBoolean("log_collapsed",collapsed).apply();applyFold();panel.post(()->{dock();clamp();});});
        refreshRows();refreshHistory();applyFold();readHarvestButtons();panel.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(b-t!=ob-ot){dock();clamp();}});overlay.add(windows,panel,position);panel.post(this::clamp);
    }
    private View.OnTouchListener drag(boolean clickable){return new View.OnTouchListener(){float x,y;int ox,oy;boolean moved;public boolean onTouch(View v,MotionEvent e){
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN){x=e.getRawX();y=e.getRawY();ox=position.x;oy=position.y;moved=false;return true;}
        if(e.getActionMasked()==MotionEvent.ACTION_MOVE){if(Math.abs(e.getRawX()-x)+Math.abs(e.getRawY()-y)>dp(6))moved=true;if(moved){position.x=ox+Math.round(e.getRawX()-x);position.y=oy+Math.round(e.getRawY()-y);clamp();}return true;}
        if(e.getActionMasked()==MotionEvent.ACTION_UP){if(moved)store.p.edit().putBoolean(key("pinned"),true).putInt(key("x"),position.x).putInt(key("y"),position.y).apply();else if(clickable)v.performClick();return true;}return true;
    }};}
    private void ensureRowCount(int count){
        while(rowViews.size()<count){
            int idx=rowViews.size();
            TextView tv=text("",12,AppTheme.INK,false);
            tv.setPadding(dp(4),dp(3),dp(4),dp(3));
            tv.setGravity(Gravity.CENTER_VERTICAL);
            tv.setMaxLines(1);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if(idx%2==1)tv.setBackgroundColor(AppTheme.BG);
            fruitBody.addView(tv,new LinearLayout.LayoutParams(-1,dp(30)));
            rowViews.add(tv);
        }
        for(int i=0;i<rowViews.size();i++){
            rowViews.get(i).setVisibility(i<count?View.VISIBLE:View.GONE);
        }
    }
    private void fitFruitRows(){
        if(closed)return;android.util.DisplayMetrics screen=context.getResources().getDisplayMetrics();boolean scrolling=fruitScroll.canScrollVertically(-1)||fruitScroll.canScrollVertically(1);
        for(TextView row:rowViews){if(row.getVisibility()!=View.VISIBLE)continue;int width=row.getWidth()-row.getPaddingLeft()-row.getPaddingRight()-(scrolling?fruitScroll.getVerticalScrollbarWidth():0);if(width<=0)continue;
            android.text.TextPaint paint=new android.text.TextPaint(row.getPaint());CharSequence line=row.getText();float size=RowTextFit.choose(width,sp->{paint.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,(float)sp,screen));return android.text.Layout.getDesiredWidth(line,paint);});
            float pixels=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,size,screen);if(Math.abs(row.getTextSize()-pixels)>0.1f)row.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,size);
        }
    }
    private void applyFold(){heading.setVisibility(collapsed?View.GONE:View.VISIBLE);body.setVisibility(collapsed?View.GONE:View.VISIBLE);fold.setText(collapsed?"动态":"收起");LinearLayout.LayoutParams size=(LinearLayout.LayoutParams)fold.getLayoutParams();size.width=collapsed?dp(56):dp(50);fold.setLayoutParams(size);position.width=collapsed?dp(78):expandedWidth();position.height=collapsed?dp(52):expandedHeight();}
    public void anchorAbove(Rect value){toolbar=OverlayPolicy.anchor(toolbar,value);readHarvestButtons();if(toolbar!=null)panel.post(()->{dock();clamp();});}
    private void readHarvestButtons(){harvestButtons.clear();android.util.DisplayMetrics screen=context.getResources().getDisplayMetrics();for(PlantProfile plant:PlantCatalog.get(context).list()){SettingsStore profile=new SettingsStore(context,plant);if(profile.width()!=screen.widthPixels||Math.abs(profile.height()-screen.heightPixels)>dp(64))continue;Rect basket=profile.regions().get("basket");if(basket!=null&&basket.width()>0&&basket.height()>0)harvestButtons.add(basket);}}
    public void calibrationChanged(){readHarvestButtons();panel.post(this::clamp);}
    private void dock(){
        if(!store.p.getBoolean(key("pinned"),false)){
            if(toolbar!=null){position.x=toolbar.left;position.y=Math.max(0,toolbar.top-position.height-dp(10));}
            else{position.x=dp(8);position.y=Math.max(dp(16),context.getResources().getDisplayMetrics().heightPixels-position.height-dp(86));}
        }
    }
    public Rect bounds(){if(closed||panel.getVisibility()!=View.VISIBLE)return null;int[] xy=new int[2];panel.getLocationOnScreen(xy);return new Rect(xy[0],xy[1],xy[0]+panel.getWidth(),xy[1]+panel.getHeight());}
    public boolean attached(){return !closed&&overlay.present();}
    private void refreshHistory(){String raw=LogTime.readable(store.p.getString("info_history",store.p.getString("status_history","")));if(raw.equals(lastHistory))return;lastHistory=raw;String recent=UiLog.history(raw,true,12);update(history,recent.isEmpty()?"巡检、制作、提醒与异常会显示在这里":recent);}
    public void status(String message){if(message.isEmpty())return;update(action,UiLog.state(waiting.isEmpty()?message:waiting));refreshHistory();refreshRows();}
    public void waiting(String value){waiting=value;update(action,UiLog.state(value.isEmpty()?store.p.getString("status","准备就绪"):value));refreshCraftBanner();}
    private void refreshCraftBanner(){
        if(closed||craftBanner==null)return;
        CraftSettings craft=new CraftSettings(context);
        if(!craft.enabled()){craftBanner.setVisibility(View.GONE);return;}
        craftBanner.setVisibility(View.VISIBLE);
        String line="脚本 · "+craft.countdownText(System.currentTimeMillis());
        if(!craftBanner.getText().toString().equals(line))craftBanner.setText(line);
    }
    public void refreshRows(){
        refreshCraftBanner();
        FruitMonitorSettings fruitV2=new FruitMonitorSettings(context);
        boolean v2Active=fruitV2.enabled()||!fruitV2.loadScanResults().isEmpty();
        if(v2Active){
            refreshV2Rows(fruitV2);
        }else{
            refreshLegacyRows();
        }
    }
    private void refreshV2Rows(FruitMonitorSettings fruitV2){
        usingV2=true;
        List<FruitWatchRule> rules=fruitV2.rules();
        StringBuilder sig=new StringBuilder("v2:");
        for(FruitWatchRule r:rules)sig.append(r.id).append('|').append(r.name).append('|').append(r.enabled).append(';');
        if(!sig.toString().equals(lastChoiceSig)){
            lastChoiceSig=sig.toString();
            choosing=true;
            v2Choices=rules;
            List<CharSequence> labels=new ArrayList<>();
            int selected=0;
            boolean found=false;
            for(int i=0;i<v2Choices.size();i++){
                FruitWatchRule r=v2Choices.get(i);
                labels.add(LogText.format(r.name+" · "+(r.isSingleFruit()?"单果":"多果")));
                if(r.id.equals(displayId)){selected=i;found=true;}
            }
            if(!found&&!v2Choices.isEmpty()){displayId=v2Choices.get(0).id;selected=0;}
            if(labels.isEmpty())labels.add("暂无监测植株");
            AppTheme.options(plants,labels);plants.setEnabled(!v2Choices.isEmpty());plants.setSelection(selected);
            choosing=false;
        }
        FruitWatchRule active=fruitV2.findRule(displayId);
        if(active==null){
            capacity.setText("在应用「植株」页添加监测植株");
            ensureRowCount(0);
            return;
        }
        List<FruitWatchRule.FruitReading> list=fruitV2.readingsForRule(active.id);
        int cards=FruitWatchRule.FruitReading.distinctCardCount(list);
        String countPart=(active.isMultiFruit()||cards>1)?("共 "+cards+" 株 "+list.size()+" 颗"):("共 "+list.size()+" 颗");
        capacity.setText(active.cardRuleLabel()+" · "+countPart+" · ≥"+String.format(Locale.CHINA,"%.0f",active.thresholdKg)+"kg");
        StringBuilder rSig=new StringBuilder(active.id).append(':').append(fruitV2.lastScanAt()).append(':').append(list.size());
        if(rSig.toString().equals(lastRowsSig))return;
        lastRowsSig=rSig.toString();
        if(list.isEmpty()){
            ensureRowCount(1);
            rowViews.get(0).setText(active.enabled?"等待下次巡检扫描…":"该植株当前未启用监测");
            rowViews.get(0).setTextColor(AppTheme.MUTED);
        }else{
            ensureRowCount(list.size());
            for(int i=0;i<list.size();i++){
                FruitWatchRule.FruitReading rd=list.get(i);
                TextView tv=rowViews.get(i);
                tv.setText(LogText.fruitLine(rd.compactLine()));
                tv.setTextColor(rd.aboveThreshold?AppTheme.RED:(rd.isGrowing()?AppTheme.GREEN:AppTheme.INK));
            }
        }
        fruitScroll.post(this::fitFruitRows);
    }
    private void refreshLegacyRows(){
        usingV2=false;
        PlantCatalog catalog=PlantCatalog.get(context);
        String sig="legacy:"+catalog.revision();
        if(!sig.equals(lastChoiceSig)){
            lastChoiceSig=sig;
            choosing=true;legacyChoices=catalog.list();if(catalog.find(displayId)==null)displayId=catalog.defaultDisplay();List<CharSequence> labels=new ArrayList<>();int selected=0;
            for(int i=0;i<legacyChoices.size();i++){PlantProfile p=legacyChoices.get(i);labels.add(LogText.format(p.name));if(p.id.equals(displayId))selected=i;}
            if(labels.isEmpty())labels.add("暂无植株");AppTheme.options(plants,labels);plants.setEnabled(!legacyChoices.isEmpty());plants.setSelection(selected);choosing=false;
        }
        PlantProfile plant=catalog.find(displayId);if(plant==null){capacity.setText("在应用中添加第一株植物");ensureRowCount(0);return;}
        capacity.setText(LogText.fruitLegend(plant.capacity));SettingsStore profile=new SettingsStore(context,plant);Set<String> chosen=profile.selected();
        ensureRowCount(plant.capacity);
        for(int i=0;i<plant.capacity;i++){
            String slot=HarvestPolicy.slot(i);String value=slot+"  "+UiLog.metricLine(profile.p.getString("live_"+slot,""),profile.enabled(),chosen.contains(slot)||profile.nodes());
            TextView tv=rowViews.get(i);
            tv.setTextColor(AppTheme.INK);
            if(!tv.getText().toString().equals(value))tv.setText(LogText.fruitLine(value));
        }
        fruitScroll.post(this::fitFruitRows);
    }
    public void visible(boolean value){int wanted=value?View.VISIBLE:View.GONE;if(panel.getVisibility()!=wanted)panel.setVisibility(wanted);}
    public void resetPosition(){store.p.edit().remove(key("x")).remove(key("y")).putBoolean(key("pinned"),false).apply();dock();panel.post(this::clamp);}
    public void orientationChanged(){position.width=collapsed?dp(78):expandedWidth();position.height=collapsed?dp(52):expandedHeight();position.x=store.p.getInt(key("x"),dp(8));position.y=store.p.getInt(key("y"),0);readHarvestButtons();panel.post(()->{dock();clamp();fitFruitRows();});}
    public void clamp(){if(closed)return;android.util.DisplayMetrics screen=context.getResources().getDisplayMetrics();List<Rect> targets=new ArrayList<>(harvestButtons);if(toolbar!=null)targets.add(toolbar);Rect safe=OverlayPolicy.avoidRegions(new Rect(position.x,position.y,position.x+position.width,position.y+position.height),screen.widthPixels,screen.heightPixels,dp(8),targets.toArray(new Rect[0]));position.x=safe.left;position.y=safe.top;try{windows.updateViewLayout(panel,position);}catch(RuntimeException e){store.p.edit().putString("log_error","日志位置更新失败："+e.getMessage()).apply();}}
    public void destroy(){overlay.remove(windows);closed=true;}
}

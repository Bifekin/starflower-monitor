package com.starflower.monitor;

import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Shared native controls, with explicit bounds and a quiet garden palette. */
public final class AppTheme {
    public static int BG,INK,MUTED,GREEN,SOFT,LINE,WHITE,RED,ON_GREEN;
    private static ThemePalette palette;
    static {appearance(false);}
    public static void appearance(boolean night){
        palette=new ThemePalette(night);BG=palette.bg;INK=palette.ink;MUTED=palette.muted;
        GREEN=palette.green;SOFT=palette.soft;LINE=palette.line;WHITE=palette.surface;RED=palette.red;ON_GREEN=palette.onGreen;
    }
    public static boolean night(){return palette.night;}
    public static int readingColor(int lightColor){return palette.reading(lightColor);}
    private AppTheme(){}
    public static int dp(Context c,float n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    public static GradientDrawable shape(Context c,int fill,int stroke,float radius){GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(c,radius));if(stroke!=0)d.setStroke(dp(c,1),stroke);return d;}
    public static TextView text(Context c,String value,int size,int color,boolean bold){TextView t=new TextView(c);t.setText(value);t.setTextSize(size);t.setTextColor(color);t.setFontFeatureSettings("tnum");if(bold)t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));t.setIncludeFontPadding(false);return t;}
    public static Button button(Context c,String title,boolean primary){
        Button b=new Button(c);b.setText(title);b.setTextSize(14);b.setAllCaps(false);b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));b.setTextColor(primary?ON_GREEN:GREEN);b.setMinWidth(0);b.setMinimumWidth(0);b.setMinimumHeight(dp(c,44));b.setPadding(dp(c,12),0,dp(c,12),0);b.setStateListAnimator(null);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2021684f),shape(c,primary?GREEN:WHITE,primary?0:LINE,12),null));return b;
    }
    public static LinearLayout column(Context c){LinearLayout v=new LinearLayout(c);v.setOrientation(LinearLayout.VERTICAL);return v;}
    public static LinearLayout card(LinearLayout parent,String title,String subtitle){
        Context c=parent.getContext();LinearLayout card=column(c);card.setPadding(dp(c,18),dp(c,18),dp(c,18),dp(c,18));card.setBackground(shape(c,WHITE,0,20));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(c,14);parent.addView(card,p);
        if(title!=null){TextView heading=text(c,title,18,INK,true);card.addView(heading);}
        if(subtitle!=null&&!subtitle.isEmpty()){TextView note=text(c,subtitle,13,MUTED,false);note.setLineSpacing(dp(c,3),1);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(c,8);card.addView(note,lp);}return card;
    }
    public static void label(LinearLayout parent,String title){TextView t=text(parent.getContext(),title,13,MUTED,false);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(parent.getContext(),16);p.bottomMargin=dp(parent.getContext(),8);parent.addView(t,p);}
    public static void editor(EditText edit){Context c=edit.getContext();edit.setTextColor(INK);edit.setHintTextColor(MUTED);edit.setTextSize(16);edit.setPadding(dp(c,12),dp(c,10),dp(c,12),dp(c,10));edit.setBackground(shape(c,BG,LINE,12));edit.setMinimumHeight(dp(c,48));edit.setSelectAllOnFocus(true);}
    public static void check(CheckBox box){box.setTextColor(INK);box.setTextSize(14);box.setButtonTintList(ColorStateList.valueOf(GREEN));box.setPadding(dp(box.getContext(),6),0,dp(box.getContext(),6),0);}
    public static Spinner picker(LinearLayout parent,List<? extends CharSequence> values){
        return picker(parent,values,false);
    }
    public static Spinner picker(LinearLayout parent,List<? extends CharSequence> values,boolean compact){
        Context c=parent.getContext();FrameLayout frame=new FrameLayout(c);frame.setBackground(shape(c,WHITE,LINE,12));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(c,48));lp.topMargin=dp(c,8);lp.bottomMargin=dp(c,8);parent.addView(frame,lp);
        PickerSpinner spinner=new PickerSpinner(c,compact);spinner.setBackgroundColor(android.graphics.Color.TRANSPARENT);spinner.setPadding(dp(c,8),0,dp(c,32),0);spinner.setPopupBackgroundDrawable(shape(c,WHITE,LINE,12));options(spinner,values);frame.addView(spinner,new FrameLayout.LayoutParams(-1,-1));
        Chevron arrow=new Chevron(c);arrow.setContentDescription("展开选项");FrameLayout.LayoutParams ap=new FrameLayout.LayoutParams(dp(c,32),-1,Gravity.END|Gravity.CENTER_VERTICAL);frame.addView(arrow,ap);spinner.arrow=arrow;arrow.setOnClickListener(v->spinner.performClick());return spinner;
    }
    /** Draw the chevron geometrically, avoiding the baseline offset of a text glyph. */
    private static final class Chevron extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);boolean expanded;
        Chevron(Context c){super(c);paint.setColor(GREEN);paint.setStrokeWidth(dp(c,1.8f));paint.setStrokeCap(Paint.Cap.ROUND);}
        protected void onDraw(Canvas canvas){super.onDraw(canvas);float x=getWidth()/2f,y=getHeight()/2f,r=dp(getContext(),4),rise=dp(getContext(),2);float direction=expanded?-1:1;canvas.drawLine(x-r,y-direction*rise,x,y+direction*rise,paint);canvas.drawLine(x,y+direction*rise,x+r,y-direction*rise,paint);}
    }
    /** Match the selector width, with short divided rows and a bounded scrolling list. */
    private static final class PickerSpinner extends Spinner {
        private final boolean compact;private ListPopupWindow popup;private Chevron arrow;
        PickerSpinner(Context c,boolean compact){super(c,Spinner.MODE_DROPDOWN);this.compact=compact;}
        private void closeMenu(){if(popup!=null){popup.dismiss();popup=null;}if(arrow!=null){arrow.expanded=false;arrow.setContentDescription("展开选项");arrow.invalidate();}}
        @Override public boolean performClick(){
            if(!compact)return super.performClick();
            if(!isEnabled()||!isAttachedToWindow()||getWidth()<=0||getAdapter()==null||getAdapter().getCount()==0)return false;
            if(popup!=null&&popup.isShowing()){closeMenu();return true;}
            Context c=getContext();List<CharSequence> labels=new ArrayList<>();
            for(int i=0;i<getAdapter().getCount();i++){Object item=getAdapter().getItem(i);labels.add(item instanceof CharSequence?(CharSequence)item:String.valueOf(item));}
            final int selected=getSelectedItemPosition();
            popup=new ListPopupWindow(c);popup.setAnchorView((View)getParent());popup.setModal(true);popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);popup.setVerticalOffset(dp(c,4));popup.setBackgroundDrawable(shape(c,WHITE,LINE,10));
            popup.setWidth(getWidth());
            popup.setHeight(dp(c,Math.min(6,labels.size())*28+Math.max(0,Math.min(6,labels.size())-1)+8));
            popup.setAdapter(new ArrayAdapter<CharSequence>(c,android.R.layout.simple_list_item_1,labels){public View getView(int position,View recycled,ViewGroup parent){
                LinearLayout row=new LinearLayout(c);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(c,10),0,dp(c,8),0);row.setLayoutParams(new AbsListView.LayoutParams(-1,dp(c,28)));row.setBackgroundColor(position==selected?SOFT:WHITE);
                TextView label=text(c,getItem(position).toString(),13,INK,false);label.setText(getItem(position));label.setSingleLine(true);label.setEllipsize(TextUtils.TruncateAt.END);row.addView(label,new LinearLayout.LayoutParams(0,-2,1));
                TextView check=text(c,position==selected?"✓":"",13,GREEN,true);check.setGravity(Gravity.CENTER);row.addView(check,new LinearLayout.LayoutParams(dp(c,20),-1));return row;
            }});
            popup.setOnItemClickListener((parent,view,position,id)->{setSelection(position);closeMenu();});
            popup.setOnDismissListener(()->{if(arrow!=null){arrow.expanded=false;arrow.setContentDescription("展开选项");arrow.invalidate();}});
            popup.show();ListView list=popup.getListView();if(list!=null){list.setDivider(new ColorDrawable(LINE));list.setDividerHeight(dp(c,1));list.setPadding(0,dp(c,4),0,dp(c,4));list.setVerticalScrollBarEnabled(true);list.setScrollbarFadingEnabled(false);list.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);list.setSelection(selected);}
            if(arrow!=null){arrow.expanded=true;arrow.setContentDescription("收起选项");arrow.invalidate();}return true;
        }
        @Override public void setAdapter(SpinnerAdapter adapter){closeMenu();super.setAdapter(adapter);}
        @Override protected void onVisibilityChanged(View changedView,int visibility){super.onVisibilityChanged(changedView,visibility);if(visibility!=View.VISIBLE)closeMenu();}
        @Override protected void onDetachedFromWindow(){closeMenu();super.onDetachedFromWindow();}
    }
    public static void options(Spinner spinner,List<? extends CharSequence> values){
        List<CharSequence> list=new ArrayList<>(values);Context c=spinner.getContext();spinner.setAdapter(new ArrayAdapter<CharSequence>(c,android.R.layout.simple_spinner_dropdown_item,list){
            private View style(View v){if(v instanceof TextView){TextView t=(TextView)v;t.setTextColor(INK);t.setTextSize(14);t.setSingleLine(true);t.setEllipsize(TextUtils.TruncateAt.END);t.setGravity(Gravity.CENTER_VERTICAL);t.setMinHeight(dp(c,44));t.setPadding(dp(c,10),dp(c,6),dp(c,10),dp(c,6));}return v;}
            public View getView(int p,View v,ViewGroup group){return style(super.getView(p,v,group));}
            public View getDropDownView(int p,View v,ViewGroup group){return style(super.getDropDownView(p,v,group));}
        });
    }
}

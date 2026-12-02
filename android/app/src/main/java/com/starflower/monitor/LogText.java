package com.starflower.monitor;

import android.graphics.Typeface;
import android.text.*;
import android.text.style.*;
import android.widget.TextView;
import java.util.regex.*;
import java.util.*;

/** Shared visual emphasis; the underlying log text remains unchanged for copying. */
public final class LogText {
    private static final int WEIGHT=0xff1565c0, MATURITY=0xff176b45, ESTIMATE=0xff713e9d, TIME=0xff576579;
    private static final Pattern ESTIMATED=Pattern.compile("(?:保守估重|保守折算|估算重量|保守重量|估重)\\s*([0-9]+(?:\\.[0-9]+)?\\s*(?:kg|公斤))");
    private static final Pattern KILOGRAMS=Pattern.compile("[0-9]+(?:\\.[0-9]+)?\\s*(?:kg|公斤)");
    private static final Pattern PERCENT=Pattern.compile("[0-9]+(?:\\.[0-9]+)?\\s*[%％]");
    private static final Pattern CLOCK=Pattern.compile("\\b(?:\\d{4}-\\d{2}-\\d{2} )?\\d{2}:\\d{2}:\\d{2}\\b");
    private static volatile Map<String,Integer> colors=Collections.emptyMap();
    private static volatile Pattern plantPattern=Pattern.compile("星球花|星梦伞");
    public static synchronized void plants(List<PlantProfile> plants){
        Map<String,Integer> next=new HashMap<>();next.put("星球花",0xff9a440b);next.put("星梦伞",0xffb12766);
        int[] palette={0xff9a440b,0xffb12766,0xff006b75,0xff5946a1,0xff386523};
        for(PlantProfile p:plants)next.put(p.name,p.id.equals("star")?palette[0]:p.id.equals("umbrella")?palette[1]:palette[Math.floorMod(p.id.hashCode(),palette.length)]);
        List<String> names=new ArrayList<>(next.keySet());names.sort((a,b)->Integer.compare(b.length(),a.length()));
        StringJoiner expression=new StringJoiner("|");for(String name:names)expression.add(Pattern.quote(name));
        colors=Collections.unmodifiableMap(next);plantPattern=Pattern.compile(expression.toString());
    }
    private LogText(){}
    private static void emphasize(SpannableString out,int start,int end,int color,boolean bold){
        out.setSpan(new ForegroundColorSpan(AppTheme.readingColor(color)),start,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if(bold)out.setSpan(new StyleSpan(Typeface.BOLD),start,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    public static CharSequence format(String value){
        SpannableString out=new SpannableString(value);
        Matcher estimate=ESTIMATED.matcher(value);
        while(estimate.find())emphasize(out,estimate.start(1),estimate.end(1),ESTIMATE,true);
        Matcher kg=KILOGRAMS.matcher(value);
        while(kg.find()){
            if(out.getSpans(kg.start(),kg.end(),ForegroundColorSpan.class).length==0)
                emphasize(out,kg.start(),kg.end(),WEIGHT,true);
        }
        Matcher percent=PERCENT.matcher(value);
        while(percent.find())emphasize(out,percent.start(),percent.end(),MATURITY,true);
        Matcher clock=CLOCK.matcher(value);
        while(clock.find())emphasize(out,clock.start(),clock.end(),TIME,false);
        Matcher plant=plantPattern.matcher(value);Map<String,Integer> palette=colors;
        while(plant.find())emphasize(out,plant.start(),plant.end(),palette.getOrDefault(plant.group(),0xff9a440b),true);
        return out;
    }
    public static void set(TextView view,String value){
        if(!view.getText().toString().equals(value))view.setText(format(value));
    }
    public static CharSequence fruitLine(String value){
        SpannableString out=new SpannableString(format(value));int[] estimate=UiLog.estimateRange(value);
        if(estimate!=null){for(ForegroundColorSpan span:out.getSpans(estimate[0],estimate[1],ForegroundColorSpan.class))out.removeSpan(span);emphasize(out,estimate[0],estimate[1],ESTIMATE,true);}
        return out;
    }
    public static CharSequence fruitLegend(int count){
        String value=UiLog.metricLegend(count);SpannableString out=new SpannableString(value);
        String[] labels={"当前重量","成熟度","估重"};int[] colors={WEIGHT,MATURITY,ESTIMATE};
        for(int i=0;i<labels.length;i++){int start=value.indexOf(labels[i]);emphasize(out,start,start+labels[i].length(),colors[i],false);}return out;
    }
}

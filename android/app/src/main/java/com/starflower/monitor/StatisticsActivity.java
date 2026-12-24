package com.starflower.monitor;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.time.*;
import java.time.format.*;
import java.util.*;

/** Local statistics. Opening this page never downloads history. */
public final class StatisticsActivity extends ThemeActivity {
    private final HistoryDb.Filter filter=new HistoryDb.Filter();private final Handler main=new Handler(Looper.getMainLooper());
    private HistoryDb db;private HistoryConfig cfg;private LinearLayout body,histogram,list;private TextView status,summary,paging;private Spinner plants;private Button sync,add,previous,next;private HorizontalScrollView historyScroll;
    private boolean destroyed,building,manualReady,loading;private int page;private AlertDialog dialog;private List<String> plantOptions=Collections.emptyList();
    private static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss",Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    private final SharedPreferences.OnSharedPreferenceChangeListener updates=(p,k)->main.post(()->{if(cfg!=null&&cfg.scope.equals(k))render();});
    private int dp(float n){return AppTheme.dp(this,n);}
    private TextView text(LinearLayout parent,String value,int size,int color,boolean bold){TextView t=AppTheme.text(this,value,size,color,bold);t.setPadding(0,dp(5),0,dp(5));parent.addView(t,new LinearLayout.LayoutParams(-1,-2));return t;}
    private Button button(LinearLayout p,String label,Runnable action){Button b=AppTheme.button(this,label,false);p.addView(b,new LinearLayout.LayoutParams(-1,dp(46)));b.setOnClickListener(v->action.run());return b;}
    private Button action(LinearLayout p,String label,Runnable run){Button b=AppTheme.button(this,label,false);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(44),1);lp.setMargins(dp(2),dp(4),dp(2),dp(4));p.addView(b,lp);b.setOnClickListener(v->run.run());return b;}
    private LinearLayout row(LinearLayout p){LinearLayout r=new LinearLayout(this);r.setGravity(Gravity.CENTER_VERTICAL);p.addView(r,new LinearLayout.LayoutParams(-1,-2));return r;}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);cfg=new HistoryConfig(this);db=HistoryDb.get(this);getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout root=AppTheme.column(this);root.setBackgroundColor(AppTheme.BG);setContentView(root);root.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets s=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());root.setPadding(dp(16)+s.left,s.top,dp(16)+s.right,s.bottom);return i;});
        LinearLayout title=row(root);Button back=AppTheme.button(this,"返回",false);title.addView(back,new LinearLayout.LayoutParams(dp(72),dp(44)));back.setOnClickListener(v->finish());TextView heading=AppTheme.text(this,"果实统计",23,AppTheme.INK,true);heading.setPadding(dp(12),dp(12),0,dp(12));title.addView(heading);
        ScrollView scroll=new ScrollView(this);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));body=AppTheme.column(this);scroll.addView(body);
        LinearLayout stateCard=AppTheme.card(body,"服务器与同步","打开页面只查看本机数据。编辑前先主动同步；点击新增、修改或删除可直接进入同步引导。修改会自动上传，其他设备主动同步后可见。");
        status=text(stateCard,"",13,AppTheme.GREEN,false);sync=button(stateCard,"同步服务器数据",this::download);LinearLayout controls=row(stateCard);add=action(controls,"新增记录",()->edit(null));action(controls,"重试上传",()->{HistorySync.kick(this);Toast.makeText(this,"已开始重试未完成的上传",Toast.LENGTH_SHORT).show();});
        button(stateCard,"查看待处理冲突",this::conflicts);
        LinearLayout analysis=AppTheme.card(body,"重量分布","默认仅统计已确认摘取的实际成熟重量。未摘下、待确认、结果不确定可切换查看，不作为已确认采摘样本。");
        plants=AppTheme.picker(analysis,Collections.singletonList("全部植株"));plants.setContentDescription("筛选统计植株");plants.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){if(building||n!=plants.getSelectedItemPosition())return;String selected=n==0?"":plants.getSelectedItem().toString();if(filter.plant.equals(selected))return;filter.plant=selected;page=0;render();}});
        Spinner period=AppTheme.picker(analysis,Arrays.asList("全部时间","最近7天","最近30天"));period.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int n,long id){filter.since=n==0?0:LocalDate.now(ZONE).minusDays(n==1?6:29).atStartOfDay(ZONE).toInstant().toEpochMilli();page=0;render();}});
        CheckBox confirmed=new CheckBox(this);AppTheme.check(confirmed);confirmed.setText("仅看已确认摘取");confirmed.setChecked(true);analysis.addView(confirmed);confirmed.setOnCheckedChangeListener((v,on)->{filter.confirmed=on;page=0;render();});
        summary=text(analysis,"",15,AppTheme.INK,true);histogram=AppTheme.column(this);analysis.addView(histogram);
        LinearLayout records=AppTheme.card(body,"采摘明细","每条记录一行，每页50条；左右滑动查看更多列，修改、删除固定在右侧。时间为北京时间。果实编号是全局唯一主键，设备编号标识采集来源，长按单元格可复制完整内容。");list=AppTheme.column(this);records.addView(list);paging=text(records,"",12,AppTheme.MUTED,false);LinearLayout nav=row(records);previous=action(nav,"上一页",()->{page=Math.max(0,page-1);render();});next=action(nav,"下一页",()->{page++;render();});
        text(body,"采摘前已保存，采后才确认结果。强锁会复用同一条记录重试；不确定结果需人工核对。后台受系统限制或强制停止时，未上传数据会保留，下次打开APP重试。",12,AppTheme.MUTED,false).setPadding(0,dp(8),0,dp(24));
        getSharedPreferences("history_status",0).registerOnSharedPreferenceChangeListener(updates);HistorySync.kick(this);render();
    }
    private void download(){download(null);}
    private void download(Runnable after){
        if(!cfg.current()){Toast.makeText(this,"连接已切换，请重新打开统计页",Toast.LENGTH_LONG).show();return;}if(loading)return;
        loading=true;sync.setEnabled(false);long started=System.currentTimeMillis();boolean accepted=HistorySync.download(this,()->{if(destroyed)return;loading=false;manualReady=cfg.current()&&Long.parseLong(db.meta(cfg.scope)[2])>=started;render();if(manualReady){Toast.makeText(this,"已下载服务器最新果实数据",Toast.LENGTH_SHORT).show();if(after!=null)after.run();}else if(after!=null)Toast.makeText(this,"同步未完成，暂未执行修改或删除，请查看同步状态后重试",Toast.LENGTH_LONG).show();});if(!accepted){loading=false;Toast.makeText(this,"已有同步正在进行，请完成后再试",Toast.LENGTH_SHORT).show();render();}
    }
    private void requestChange(String action,Runnable next){
        if(!cfg.current()){Toast.makeText(this,"连接已切换，请重新打开统计页",Toast.LENGTH_LONG).show();return;}
        if(loading){Toast.makeText(this,"正在同步服务器数据，完成后再操作",Toast.LENGTH_SHORT).show();return;}
        if(manualReady){next.run();return;}
        dialog=new AlertDialog.Builder(this).setTitle("先同步再"+action).setMessage("本次打开统计页后还没有主动同步服务器数据。先下载最新记录，完成后继续"+action+"，避免覆盖其他设备的更正。").setNegativeButton("取消",null).setPositiveButton("同步后继续",(d,w)->download(next)).create();dialog.show();
    }
    private String date(long at){return DATE.format(Instant.ofEpochMilli(at).atZone(ZONE));}
    private static String kg(double n){return String.format(Locale.CHINA,"%.2f",n);}
    private void render(){
        if(destroyed||summary==null)return;
        try{
            boolean current=cfg.current();String s=cfg.scope;String[] meta=db.meta(s);int pending=db.pending(s,false),conflicts=db.pending(s,true);
            status.setText((current?HistorySync.status(this,s):"连接已切换，请返回后重新打开统计页")+"\n上次主动下载："+("0".equals(meta[2])?"尚未下载":date(Long.parseLong(meta[2])))+"\n待同步 "+pending+" 条"+(conflicts>0?"，其中冲突 "+conflicts+" 条":"")+"\n"+(manualReady?"本次已主动同步，可新增、修改、删除":"编辑前需先主动同步；点击操作按钮可同步后继续"));
            sync.setEnabled(!loading&&current);sync.setText(loading?"正在下载…":"同步服务器数据");
            List<String> names=new ArrayList<>();names.add("全部植株");names.addAll(db.plants(s));if(!filter.plant.isEmpty()&&!names.contains(filter.plant))filter.plant="";building=true;
            if(!names.equals(plantOptions)){AppTheme.options(plants,names);plantOptions=new ArrayList<>(names);}
            int selected=filter.plant.isEmpty()?0:names.indexOf(filter.plant);if(plants.getSelectedItemPosition()!=selected)plants.setSelection(selected);building=false;
            double[] a=db.summary(s,filter);int count=(int)a[0];page=Math.min(page,Math.max(0,(count-1)/50));summary.setText(count==0?"暂无符合筛选条件的记录":count+" 个果实 · 平均 "+kg(a[1])+" kg\n最轻 "+kg(a[2])+" · 最重 "+kg(a[3])+" kg\n总重 "+kg(a[4])+" kg · 标准差 "+kg(Math.sqrt(a[5]))+" kg");
            histogram.removeAllViews();if(count>0){double raw=Math.max(1,(a[3]-a[2])/10),scale=Math.pow(10,Math.floor(Math.log10(raw))),width=Math.ceil(raw/scale)*scale;List<double[]> bins=db.bins(s,filter,width);int largest=1;for(double[] bin:bins)largest=Math.max(largest,(int)bin[1]);
                text(histogram,"重量区间 / 果实数量（左含右不含）",12,AppTheme.MUTED,false);
                for(double[] bin:bins){text(histogram,kg(bin[0])+"～"+kg(bin[0]+width)+" kg · "+(int)bin[1]+" 个",12,AppTheme.INK,false);ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);bar.setMax(largest);bar.setProgress((int)bin[1]);bar.setProgressTintList(android.content.res.ColorStateList.valueOf(AppTheme.GREEN));histogram.addView(bar,new LinearLayout.LayoutParams(-1,dp(8)));}
            }
            renderTable(s,db.page(s,filter,page));
            paging.setText("第 "+(page+1)+" / "+Math.max(1,(count+49)/50)+" 页 · "+count+" 条");previous.setEnabled(page>0);next.setEnabled((page+1)*50<count);
        }catch(Exception e){status.setText("本机统计读取未完成，原数据保留。请退出后重试。");}
    }
    private TextView cell(LinearLayout row,String value,int width,boolean heading,int color){
        TextView t=AppTheme.text(this,value,heading?12:13,color,heading);t.setSingleLine(true);t.setEllipsize(android.text.TextUtils.TruncateAt.END);t.setGravity(Gravity.CENTER_VERTICAL);t.setPadding(dp(8),0,dp(8),0);t.setTooltipText(value);row.addView(t,new LinearLayout.LayoutParams(dp(width),dp(40)));
        if(!heading)t.setOnLongClickListener(v->{android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);clipboard.setPrimaryClip(ClipData.newPlainText("果实统计",value));Toast.makeText(this,"已复制完整内容",Toast.LENGTH_SHORT).show();return true;});return t;
    }
    private void line(LinearLayout parent){View v=new View(this);v.setBackgroundColor(AppTheme.LINE);parent.addView(v,new LinearLayout.LayoutParams(-1,dp(1)));}
    private Button smallAction(LinearLayout row,String label,Runnable run){Button b=AppTheme.button(this,label,false);b.setTextSize(12);b.setPadding(dp(4),0,dp(4),0);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(48),dp(34));lp.setMargins(dp(2),0,dp(2),0);row.addView(b,lp);b.setOnClickListener(v->run.run());return b;}
    private void renderTable(String scope,List<JSONObject> records)throws Exception{
        int x=historyScroll==null?0:historyScroll.getScrollX();list.removeAllViews();
        if(records.isEmpty()){text(list,"暂无符合筛选条件的记录",13,AppTheme.MUTED,false);historyScroll=null;return;}
        LinearLayout table=row(list);table.setGravity(Gravity.TOP);historyScroll=new HorizontalScrollView(this);historyScroll.setHorizontalScrollBarEnabled(true);historyScroll.setFillViewport(false);table.addView(historyScroll,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout data=AppTheme.column(this);historyScroll.addView(data,new android.widget.FrameLayout.LayoutParams(-2,-2));LinearLayout operations=AppTheme.column(this);table.addView(operations,new LinearLayout.LayoutParams(dp(104),-2));
        int[] widths={108,92,164,104,220,116,48,52,108,282,282,220};String[] headings={"植株","重量(kg)","采摘前时间","采摘结果","备注","来源设备","果位","尝试","同步状态","果实编号（主键）","设备编号","植株编号"};
        LinearLayout head=row(data);head.setBackgroundColor(AppTheme.SOFT);for(int i=0;i<headings.length;i++)cell(head,headings[i],widths[i],true,AppTheme.GREEN);line(data);
        LinearLayout opHead=row(operations);opHead.setBackgroundColor(AppTheme.SOFT);cell(opHead,"操作",104,true,AppTheme.GREEN);line(operations);
        Set<String> busyIds=db.busyIds(scope);
        int index=0;for(JSONObject r:records){boolean busy=busyIds.contains(r.getString("recordId"));int background=(index++%2==0)?AppTheme.WHITE:AppTheme.BG;
            LinearLayout values=row(data);values.setBackgroundColor(background);String[] fields={r.getString("plantName"),kg(r.getDouble("weight")),date(r.getLong("recordedAt")),HistoryProtocol.label(r.getString("outcome")),r.optString("note",""),("tablet".equals(r.getString("source"))?r.getString("deviceName"):"手工记录"),r.getString("slot"),""+r.getLong("attempts"),busy?"待同步/待处理":"已同步服务器",r.getString("recordId"),r.getString("deviceId"),r.getString("plantId")};
            for(int i=0;i<fields.length;i++)cell(values,fields[i],widths[i],false,i==1?AppTheme.GREEN:i==8&&busy?AppTheme.RED:AppTheme.INK);line(data);
            LinearLayout buttons=row(operations);buttons.setBackgroundColor(background);buttons.setMinimumHeight(dp(40));smallAction(buttons,"修改",()->edit(r));smallAction(buttons,"删除",()->remove(r));line(operations);
        }
        final HorizontalScrollView restore=historyScroll;restore.post(()->restore.scrollTo(x,0));
    }
    private void edit(JSONObject original){
        requestChange(original==null?"新增":"修改",()->openEditor(original));
    }
    private JSONObject latest(JSONObject previous)throws Exception{if(previous==null)return null;JSONObject current=db.row(cfg.scope,previous.getString("recordId"));if(current==null||current.getBoolean("deleted"))throw new IllegalStateException("该记录已删除或当前服务器中不存在，请同步后查看");return current;}
    private void openEditor(JSONObject previous){
        final JSONObject original;try{original=latest(previous);}catch(Exception e){Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show();return;}
        LinearLayout form=AppTheme.column(this);form.setPadding(dp(18),dp(8),dp(18),dp(12));ScrollView scroll=new ScrollView(this);scroll.addView(form);
        if(original!=null)text(form,"果实编号："+original.optString("recordId")+"\n设备编号："+original.optString("deviceId"),12,AppTheme.MUTED,false).setTextIsSelectable(true);
        EditText name=new EditText(this),weight=new EditText(this),time=new EditText(this);name.setSingleLine(true);name.setHint("植株名称");weight.setSingleLine(true);weight.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);time.setSingleLine(true);time.setHint("2026-10-25 12:30:00");
        AppTheme.editor(name);AppTheme.editor(weight);AppTheme.editor(time);text(form,"植株名称",13,AppTheme.MUTED,false);form.addView(name);text(form,"实际成熟重量（kg）",13,AppTheme.MUTED,false);form.addView(weight);text(form,"采摘前时间（北京时间）",13,AppTheme.MUTED,false);form.addView(time);Spinner result=AppTheme.picker(form,Arrays.asList(HistoryProtocol.LABELS));
        try{if(original!=null){name.setText(original.getString("plantName"));weight.setText(Double.toString(original.getDouble("weight")));time.setText(date(original.getLong("recordedAt")));result.setSelection(Arrays.asList(HistoryProtocol.OUTCOMES).indexOf(original.getString("outcome")));}else {name.setText("星球花");time.setText(date(System.currentTimeMillis()));}}catch(Exception ignored){}
        boolean noteSupport=HistorySync.notesSupported(this,cfg.scope);text(form,"备注（可留空，最多1000字）",13,AppTheme.MUTED,false);EditText remark=new EditText(this);remark.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);remark.setGravity(Gravity.TOP|Gravity.START);remark.setMinLines(3);remark.setMaxLines(6);remark.setHint("填写备注，默认留空");AppTheme.editor(remark);remark.setText(original==null?"":original.optString("note",""));remark.setEnabled(noteSupport);form.addView(remark);if(!noteSupport)text(form,"当前服务器尚未支持备注，请升级服务器后重新同步。",12,AppTheme.RED,false);
        TextView error=text(form,"保存后自动同步到服务器；其他设备主动同步后可见。",12,AppTheme.MUTED,false);
        AlertDialog d=new AlertDialog.Builder(this).setTitle(original==null?"新增果实记录":"修改果实记录").setView(scroll).setNegativeButton("取消",null).setPositiveButton("保存并同步",null).create();dialog=d;d.setOnShowListener(v->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b->{try{
            if(!cfg.current())throw new IllegalStateException("连接已切换，请重新打开统计页");String enteredTime=time.getText().toString().trim();long at=original!=null&&enteredTime.equals(date(original.getLong("recordedAt")))?original.getLong("recordedAt"):LocalDateTime.parse(enteredTime,DATE).atZone(ZONE).toInstant().toEpochMilli();JSONObject values=HistoryProtocol.values(name.getText().toString(),Double.parseDouble(weight.getText().toString().trim()),at,HistoryProtocol.OUTCOMES[result.getSelectedItemPosition()]);if(noteSupport)values.put("note",HistoryProtocol.note(remark.getText().toString()));db.edit(this,cfg.scope,original==null?"create":"update",original,values);d.dismiss();Toast.makeText(this,"已保存本机，正在同步到服务器",Toast.LENGTH_SHORT).show();render();
        }catch(Exception e){error.setText(e instanceof DateTimeException?"时间格式需为 年-月-日 时:分:秒，例如2026-10-25 12:30:00":e instanceof NumberFormatException?"请填写有效的公斤数":e.getMessage());error.setTextColor(AppTheme.RED);}}));d.show();
    }
    private void remove(JSONObject previous){requestChange("删除",()->confirmRemove(previous));}
    private void confirmRemove(JSONObject previous){
        final JSONObject record;try{record=latest(previous);}catch(Exception e){Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show();return;}
        dialog=new AlertDialog.Builder(this).setTitle("删除服务器果实记录？").setMessage(record.optString("plantName")+" · "+kg(record.optDouble("weight"))+" kg\n果实编号："+record.optString("recordId")+"\n删除后其他设备主动同步也会移除这条记录，重量统计随之更新。").setNegativeButton("取消",null).setPositiveButton("删除并同步",(d,w)->{try{if(!cfg.current())throw new IllegalStateException("连接已切换，请重新打开统计页");db.edit(this,cfg.scope,"delete",record,null);Toast.makeText(this,"已在本机删除，正在同步到服务器",Toast.LENGTH_SHORT).show();render();}catch(Exception e){Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show();}}).create();dialog.show();
    }
    private void conflicts(){
        try{List<JSONObject> all=db.conflicts(cfg.scope);if(all.isEmpty()){Toast.makeText(this,"没有待处理冲突",Toast.LENGTH_SHORT).show();return;}
            StringBuilder message=new StringBuilder("以下修改未保存到服务器。先同步查看服务器结果，可重新编辑；也可放弃这些本机修改。\n");for(JSONObject op:all){JSONObject v=op.optJSONObject("values");message.append("\n").append(op.getString("type")).append(" · ").append(v==null?op.getString("recordId"):v.optString("plantName")+" / "+v.optDouble("weight")+" kg");}
            dialog=new AlertDialog.Builder(this).setTitle("待处理修改冲突").setMessage(message).setNegativeButton("保留",null).setPositiveButton("同步并放弃冲突修改",(d,w)->{long start=System.currentTimeMillis();boolean accepted=HistorySync.download(this,()->{if(destroyed)return;if(cfg.current()&&Long.parseLong(db.meta(cfg.scope)[2])>=start){db.discardConflicts(cfg.scope);manualReady=true;Toast.makeText(this,"已同步服务器，冲突修改已放弃",Toast.LENGTH_LONG).show();}render();});if(!accepted)Toast.makeText(this,"已有同步正在进行，请完成后再试",Toast.LENGTH_SHORT).show();}).create();dialog.show();
        }catch(Exception e){Toast.makeText(this,"冲突列表未能读取，请重试",Toast.LENGTH_LONG).show();}
    }
    @Override protected void onDestroy(){destroyed=true;getSharedPreferences("history_status",0).unregisterOnSharedPreferenceChangeListener(updates);if(dialog!=null)dialog.dismiss();main.removeCallbacksAndMessages(null);super.onDestroy();}
}

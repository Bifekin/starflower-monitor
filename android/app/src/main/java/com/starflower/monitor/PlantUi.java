package com.starflower.monitor;

import android.app.*;
import android.os.*;
import android.widget.*;

/** Plant management changes definitions only after the monitoring worker has stopped. */
final class PlantUi {
    private static boolean pending=false;
    private static void mutate(Activity activity,Runnable work,Runnable done){
        if(pending){Toast.makeText(activity,"正在保存，请稍候",Toast.LENGTH_SHORT).show();return;}
        pending=true;
        java.util.function.Consumer<String> finish=error->{
            pending=false;if(activity.isFinishing()||activity.isDestroyed())return;
            if(error==null)done.run();else new AlertDialog.Builder(activity).setTitle("未能保存").setMessage(error).setPositiveButton("关闭",null).show();
        };
        MonitorService service=MonitorService.instance;
        if(service!=null&&service.isConnected())service.editPlants(work,finish);
        else new Thread(()->{
            String error=null;try{work.run();}catch(Exception e){error=e.getMessage()==null?"保存失败，请重试":e.getMessage();}
            final String result=error;new Handler(Looper.getMainLooper()).post(()->finish.accept(result));
        },"plant-settings").start();
    }
    static void edit(Activity activity,PlantProfile original,Runnable done){
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);int pad=Math.round(20*activity.getResources().getDisplayMetrics().density);form.setPadding(pad,pad,pad,0);
        TextView help=new TextView(activity);help.setText("名称应与游戏中显示的植株名称一致。修改名称或果位数量后，该植株会暂停巡检并清除旧标定；其他植株保持原设置。");form.addView(help);
        EditText name=new EditText(activity);name.setSingleLine(true);name.setHint("植株名称");if(original!=null)name.setText(original.name);AppTheme.editor(name);form.addView(name);
        TextView label=new TextView(activity);label.setText("果位数量（包含暂时空缺的果位）");form.addView(label);
        Spinner count=AppTheme.picker(form,java.util.Arrays.asList("1个果位","2个果位","3个果位","4个果位"));count.setSelection(original==null?0:original.capacity-1);
        TextView error=new TextView(activity);error.setTextColor(AppTheme.RED);form.addView(error);
        AlertDialog dialog=new AlertDialog.Builder(activity).setTitle(original==null?"新增植株":"修改植株").setView(form).setNegativeButton("取消",null).setPositiveButton("保存",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                PlantProfile plant=new PlantProfile(original==null?PlantRegistry.newId():original.id,name.getText().toString(),count.getSelectedItemPosition()+1);
                // Validate duplicate names before closing the form.
                PlantCatalog.get(activity).validate(plant,original==null);
                dialog.dismiss();mutate(activity,()->PlantCatalog.get(activity).save(plant,original==null),done);
            }catch(Exception e){error.setText(e.getMessage());}
        }));dialog.show();
    }
    static void delete(Activity activity,PlantProfile plant,Runnable done){
        new AlertDialog.Builder(activity).setTitle("删除“"+plant.name+"”？").setMessage("删除这株植物的巡检设置、标定和当前读数，历史日志保留。需要时可重新新增并标定。").setNegativeButton("取消",null).setPositiveButton("删除",(d,w)->mutate(activity,()->PlantCatalog.get(activity).delete(plant),done)).show();
    }
    static void reset(Activity activity,PlantProfile plant,Runnable done){
        new AlertDialog.Builder(activity).setTitle("重新标定“"+plant.name+"”？").setMessage("清除这株植物的所有位置和当前读数，暂停它的巡检。阈值、间隔、模式和勾选保留；完成新标定后再启用。").setNegativeButton("取消",null).setPositiveButton("清除旧标定",(d,w)->mutate(activity,()->PlantCatalog.get(activity).reset(plant),done)).show();
    }
}

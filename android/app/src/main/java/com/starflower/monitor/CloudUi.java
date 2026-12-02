package com.starflower.monitor;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.text.InputType;
import android.widget.*;

/** Upload is opt-in. The viewer needs neither game login nor accessibility permissions. */
final class CloudUi {
    static void show(Activity activity,Runnable done){
        CloudSettings cfg=new CloudSettings(activity);LinearLayout form=AppTheme.column(activity);int pad=AppTheme.dp(activity,18);form.setPadding(pad,pad,pad,pad);ScrollView scroll=new ScrollView(activity);scroll.addView(form);
        TextView note=AppTheme.text(activity,"开启后，仅把植株读数和监测状态上传到你配置的服务器。节点模式同步成熟度；重量模式同时同步重量和估重。",13,AppTheme.MUTED,false);form.addView(note);
        CheckBox enabled=new CheckBox(activity);enabled.setText("上传到我的服务器");enabled.setChecked(cfg.enabled());AppTheme.check(enabled);form.addView(enabled);
        EditText address=field(form,"HTTPS 服务器地址",cfg.url());address.setHint("https://服务器IP");address.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        EditText name=field(form,"这台平板的名称",cfg.name());
        EditText secret=field(form,"上传码","");secret.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);secret.setHint(cfg.p.contains("token_cipher")?"已保存，留空保留":"填写服务端生成的上传码");
        TextView info=AppTheme.text(activity,summary(activity),12,AppTheme.MUTED,false);form.addView(info);Button test=AppTheme.button(activity,"测试连接",false);form.addView(test);test.setOnClickListener(v->{test.setEnabled(false);info.setText("正在检查 HTTPS 连接…");CloudSync.test(activity,address.getText().toString(),secret.getText().toString().trim(),result->{if(!activity.isFinishing()&&!activity.isDestroyed()){test.setEnabled(true);info.setText(result);}});});
        TextView help=AppTheme.text(activity,"手机安装同一个 APP，选择远程查看端，填写服务器地址和查看码；也可继续使用浏览器。两种码分别保存，切换为查看端会停止本机监测与上传。",12,AppTheme.MUTED,false);help.setPadding(0,pad/2,0,0);form.addView(help);
        AlertDialog dialog=new AlertDialog.Builder(activity).setTitle("远程查看农场").setView(scroll).setNegativeButton("取消",null).setPositiveButton("保存",null).create();dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{try{cfg.save(activity,address.getText().toString(),name.getText().toString(),secret.getText().toString().trim(),enabled.isChecked());dialog.dismiss();done.run();}catch(Exception failed){info.setText(failed.getMessage()==null?"同步设置未能保存":failed.getMessage());}}));dialog.show();
    }
    private static EditText field(LinearLayout form,String label,String value){AppTheme.label(form,label);EditText edit=new EditText(form.getContext());edit.setSingleLine(true);edit.setText(value);AppTheme.editor(edit);form.addView(edit);return edit;}
    static String summary(Context c){return CloudSync.summary(c);}
    static void viewer(Activity activity){DeviceRoleUi.open(activity,true);}
}

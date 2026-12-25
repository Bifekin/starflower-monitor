package com.starflower.monitor;

import android.app.*;
import android.content.*;
import android.text.InputType;
import android.view.Gravity;
import android.widget.*;

/**
 * Simple single-key sync setup dialog for Tablet uploader.
 * One memorable sync key shared between server, tablet, and phone — plus 1-tap copy pairing link.
 */
final class CloudUi {
    static void show(Activity activity,Runnable done){
        CloudSettings cfg=new CloudSettings(activity);
        LinearLayout form=AppTheme.column(activity);
        int pad=AppTheme.dp(activity,18);
        form.setPadding(pad,pad,pad,pad);
        ScrollView scroll=new ScrollView(activity);
        scroll.addView(form);

        TextView note=AppTheme.text(activity,
            "极简同步：只需一个自己好记的「同步口令」（平板和手机填同一个，支持局域网 http:// 或公网 https://），实时上传大果读数、自动加工进度与任务队列。",
            13,AppTheme.MUTED,false);
        form.addView(note);

        CheckBox enabled=new CheckBox(activity);
        enabled.setText("开启平板自动上传到服务器");
        enabled.setChecked(cfg.enabled());
        AppTheme.check(enabled);
        form.addView(enabled);

        EditText address=field(form,"服务器地址（支持 http:// 和 https://）",cfg.url());
        address.setHint("如 http://192.168.5.10:8080");
        address.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);

        EditText name=field(form,"这台平板的名称",cfg.name());

        AppTheme.label(form,"同步口令（4～64位字母/数字，平板与手机共用同一个）");
        LinearLayout keyRow=new LinearLayout(activity);
        keyRow.setGravity(Gravity.CENTER_VERTICAL);
        form.addView(keyRow,new LinearLayout.LayoutParams(-1,-2));
        EditText secret=new EditText(activity);
        secret.setSingleLine(true);
        secret.setText(cfg.syncKey());
        secret.setHint("如 farm8888");
        AppTheme.editor(secret);
        LinearLayout.LayoutParams sLp=new LinearLayout.LayoutParams(0,AppTheme.dp(activity,46),1);
        sLp.rightMargin=AppTheme.dp(activity,6);
        keyRow.addView(secret,sLp);
        Button gen=AppTheme.button(activity,"随机生成",false);
        gen.setTextSize(12);
        keyRow.addView(gen,new LinearLayout.LayoutParams(AppTheme.dp(activity,88),AppTheme.dp(activity,44)));
        gen.setOnClickListener(v->secret.setText(SyncLink.randomKey()));

        TextView info=AppTheme.text(activity,summary(activity),12,AppTheme.MUTED,false);
        LinearLayout.LayoutParams infoLp=new LinearLayout.LayoutParams(-1,-2);
        infoLp.topMargin=AppTheme.dp(activity,8);
        form.addView(info,infoLp);

        LinearLayout btnRow=new LinearLayout(activity);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brLp=new LinearLayout.LayoutParams(-1,-2);
        brLp.topMargin=AppTheme.dp(activity,8);
        form.addView(btnRow,brLp);

        Button test=AppTheme.button(activity,"测试连接",false);
        LinearLayout.LayoutParams tLp=new LinearLayout.LayoutParams(0,AppTheme.dp(activity,42),1);
        tLp.rightMargin=AppTheme.dp(activity,6);
        btnRow.addView(test,tLp);
        test.setOnClickListener(v->{
            test.setEnabled(false);
            info.setText("正在连接服务器校验口令…");
            CloudSync.test(activity,address.getText().toString(),secret.getText().toString().trim(),result->{
                if(!activity.isFinishing()&&!activity.isDestroyed()){
                    test.setEnabled(true);
                    info.setText(result);
                }
            });
        });

        Button copyPair=AppTheme.button(activity,"复制配对口令给手机",true);
        btnRow.addView(copyPair,new LinearLayout.LayoutParams(0,AppTheme.dp(activity,42),1.3f));
        copyPair.setOnClickListener(v->{
            try{
                String link=SyncLink.encode(address.getText().toString(),secret.getText().toString());
                copyToClipboard(activity,link);
                info.setText("✓ 已复制配对口令！发到手机后点「一键粘贴配对」即可接收数据。");
                Toast.makeText(activity,"已复制配对口令",Toast.LENGTH_SHORT).show();
            }catch(Exception e){
                info.setText(e.getMessage()==null?"请先填好服务器地址和同步口令":e.getMessage());
            }
        });

        TextView help=AppTheme.text(activity,
            "电脑/服务器一键启动命令：\npython server/server.py --port 8080 --key "+(secret.getText().toString().trim().isEmpty()?"farm8888":secret.getText().toString().trim())
                +"\n手机安装本软件后切为「手机查看端」，点「一键粘贴配对」即可查看大果、加工进度与队列。",
            11,AppTheme.MUTED,false);
        help.setPadding(0,AppTheme.dp(activity,10),0,0);
        form.addView(help);

        AlertDialog dialog=new AlertDialog.Builder(activity)
            .setTitle("平板上传 · 极简同步设置")
            .setView(scroll)
            .setNegativeButton("取消",null)
            .setPositiveButton("保存",null)
            .create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                cfg.save(activity,address.getText().toString(),name.getText().toString(),secret.getText().toString().trim(),enabled.isChecked());
                dialog.dismiss();
                done.run();
            }catch(Exception failed){
                info.setText(failed.getMessage()==null?"同步设置未能保存":failed.getMessage());
            }
        }));
        dialog.show();
    }

    static boolean copyPairLink(Activity activity){
        CloudSettings cfg=new CloudSettings(activity);
        String link=cfg.pairLink();
        if(link.isEmpty())return false;
        copyToClipboard(activity,link);
        return true;
    }

    private static void copyToClipboard(Context c,String text){
        ClipboardManager cm=(ClipboardManager)c.getSystemService(Context.CLIPBOARD_SERVICE);
        if(cm!=null)cm.setPrimaryClip(ClipData.newPlainText("farm_sync",text));
    }

    private static EditText field(LinearLayout form,String label,String value){
        AppTheme.label(form,label);
        EditText edit=new EditText(form.getContext());
        edit.setSingleLine(true);edit.setText(value);
        AppTheme.editor(edit);
        form.addView(edit);
        return edit;
    }

    static String summary(Context c){return CloudSync.summary(c);}
    static void viewer(Activity activity){DeviceRoleUi.open(activity,true);}
}

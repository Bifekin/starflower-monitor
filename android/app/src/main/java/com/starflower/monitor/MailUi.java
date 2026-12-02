package com.starflower.monitor;

import android.app.*;
import android.content.Context;
import android.text.InputType;
import android.widget.*;

public final class MailUi {
    private MailUi(){}
    private static EditText field(Activity activity,LinearLayout root,String label,String value,int type){
        TextView title=new TextView(activity);title.setText(label);root.addView(title);
        EditText edit=new EditText(activity);edit.setSingleLine(true);edit.setInputType(type);edit.setText(value);AppTheme.editor(edit);root.addView(edit);return edit;
    }
    public static String summary(Context context){MailSettings store=new MailSettings(context);return (store.enabled()?"邮件发送总开关：开启":"邮件发送总开关：关闭（含异常邮件）")+" · 待发 "+MailDispatcher.count(context)+" 封\n管理界面异常邮件："+(!store.enabled()?"总开关关闭，当前不发送":store.managementAlert()?"开启（连续3分钟，同次仅一封）":"未开启")+"\n果实本机通知："+(!store.enabled()||store.local()?"显示无声提醒（需允许系统通知）":"发送邮件时不同时显示")+"\n"+LogTime.readable(store.p.getString("last_status","配置收件邮箱和授权码后，可发送测试邮件"));}
    public static void show(Activity activity,Runnable changed){
        MailSettings settings=new MailSettings(activity);MailConfig current=settings.config();
        ScrollView scroll=new ScrollView(activity);LinearLayout root=new LinearLayout(activity);root.setOrientation(LinearLayout.VERTICAL);int padding=Math.round(18*activity.getResources().getDisplayMetrics().density);root.setPadding(padding,padding,padding,padding);scroll.addView(root);
        CheckBox enabled=new CheckBox(activity);AppTheme.check(enabled);enabled.setText("邮件发送总开关（果实提醒和异常邮件）");enabled.setChecked(settings.enabled());root.addView(enabled);
        TextView scope=new TextView(activity);scope.setText("关闭总开关后，果实邮件和异常邮件均不发送；果实仍默认显示平板本机无声提醒（需允许通知）。手机远程提醒独立，不受此开关影响。");root.addView(scope);
        CheckBox local=new CheckBox(activity);AppTheme.check(local);local.setText("发送果实邮件时，也显示平板本机无声提醒");local.setChecked(settings.local());root.addView(local);
        CheckBox management=new CheckBox(activity);AppTheme.check(management);management.setText("允许异常邮件：连续3分钟未确认植株管理时发一封");management.setChecked(settings.managementAlert());root.addView(management);
        Runnable updateOptions=()->{boolean on=enabled.isChecked();local.setEnabled(on);management.setEnabled(on);local.setAlpha(on?1f:.5f);management.setAlpha(on?1f:.5f);};enabled.setOnCheckedChangeListener((button,checked)->updateOptions.run());updateOptions.run();
        TextView recovery=new TextView(activity);recovery.setText("异常邮件需同时开启邮件总开关、勾选本项，并正确配置邮箱和授权码。总开关关闭时，子项勾选会保留，但不生效。\n管理界面未确认时，先按原节奏检查3分钟，再每隔5、10、15、20分钟递增检查；同次异常仅发一封，恢复后回到正常巡检。");root.addView(recovery);
        int email=InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;
        EditText from=field(activity,root,"发件邮箱",current.from,email);
        EditText recipient=field(activity,root,"收件邮箱（请填写）",current.recipient,email);
        EditText secret=field(activity,root,"SMTP授权码", "",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secret.setHint(MailSecret.exists(activity)?"已加密保存，留空保持原授权码":"填写QQ邮箱生成的SMTP授权码");secret.setSaveEnabled(false);secret.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        TextView note=new TextView(activity);note.setText("邮件内容：果实位置、重量/成熟度和触发时间。保存后按原提醒规则发送，发送过程不影响巡检。QQ邮箱使用授权码，默认465加密连接。");root.addView(note);
        EditText host=field(activity,root,"SMTP服务器",current.host,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        EditText port=field(activity,root,"SMTP端口（465 SSL/TLS；587 STARTTLS）",String.valueOf(current.port),InputType.TYPE_CLASS_NUMBER);
        EditText user=field(activity,root,"SMTP用户名",current.user,email);
        EditText reply=field(activity,root,"回信邮箱",current.reply,email);
        TextView error=new TextView(activity);error.setTextColor(AppTheme.RED);root.addView(error);
        TextView queueNote=new TextView(activity);queueNote.setText("网络失败时保留待发提醒。关闭邮件总开关会暂停队列，不会清空；重新开启后继续发送。待发邮件使用入队时的收件地址，修改邮箱只影响之后的新提醒。");root.addView(queueNote);
        Button retry=new Button(activity);retry.setText("重试待发邮件");root.addView(retry);retry.setOnClickListener(v->{MailDispatcher.retry(activity);error.setText("已请求重试已保存的待发邮件");});
        Button clear=new Button(activity);clear.setText("清空待发邮件");root.addView(clear);clear.setOnClickListener(v->new AlertDialog.Builder(activity).setMessage("清空尚未发送的提醒邮件？").setNegativeButton("取消",null).setPositiveButton("清空",(dialog,which)->{MailDispatcher.clear(activity);error.setText("已请求清空待发邮件");}).show());
        AlertDialog dialog=new AlertDialog.Builder(activity).setTitle("邮件提醒配置").setView(scroll).setNegativeButton("取消",null).setPositiveButton("保存",null).create();
        dialog.setOnShowListener(ignored->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                MailConfig config=new MailConfig(host.getText().toString(),Integer.parseInt(port.getText().toString()),user.getText().toString(),from.getText().toString(),recipient.getText().toString(),reply.getText().toString());config.validate();
                String auth=secret.getText().toString().trim();
                if(enabled.isChecked()&&auth.isEmpty()&&!MailSecret.exists(activity))throw new IllegalArgumentException("请输入SMTP授权码后再开启邮件提醒");
                if(!auth.isEmpty())MailSecret.save(activity,auth);
                settings.save(config,enabled.isChecked(),local.isChecked());settings.p.edit().putBoolean("management_alert",management.isChecked()).apply();secret.setText("");MailDispatcher.kick(activity);dialog.dismiss();changed.run();
            }catch(NumberFormatException invalid){error.setText("请填写有效SMTP端口");}
            catch(IllegalArgumentException invalid){error.setText(invalid.getMessage());}
            catch(Exception unavailable){error.setText("授权码加密保存未完成，请重试");}
        }));dialog.show();
    }
}

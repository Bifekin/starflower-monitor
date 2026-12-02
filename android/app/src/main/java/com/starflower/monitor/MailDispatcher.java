package com.starflower.monitor;

import android.content.*;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Persistent, serial delivery on its own worker; never waits on the OCR thread. */
public final class MailDispatcher {
    private static MailDispatcher instance;
    private final Context context;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService storage=Executors.newSingleThreadExecutor();
    private final File folder;
    private ScheduledFuture<?> pending;
    private MailDispatcher(Context context){this.context=context.getApplicationContext();folder=new File(this.context.getFilesDir(),"mail-outbox");}
    private static synchronized MailDispatcher get(Context context){if(instance==null)instance=new MailDispatcher(context);return instance;}
    public static void kick(Context context){if(new MailSettings(context).enabled())get(context).schedule(0);}
    public static void retry(Context context){MailDispatcher dispatcher=get(context);dispatcher.worker.execute(()->{for(File file:dispatcher.files())try{JSONObject entry=dispatcher.read(file);entry.remove("uncertain");entry.remove("blocked");entry.remove("inflight");dispatcher.write(file,entry);}catch(Exception ignored){}dispatcher.deliver();});}
    public static void enqueue(Context context,String title,String body,boolean test){get(context).add(title,body,test);}
    public static int count(Context context){File[] files=new File(context.getFilesDir(),"mail-outbox").listFiles((dir,name)->name.endsWith(".json"));return files==null?0:files.length;}
    public static void clear(Context context){MailDispatcher dispatcher=get(context);dispatcher.worker.execute(()->{for(File file:dispatcher.files())new AtomicFile(file).delete();dispatcher.state("已清除待发邮件");});}
    private void add(String title,String body,boolean test){
        MailSettings settings=new MailSettings(context);if(!settings.enabled()){state("邮件提醒未开启，请先配置并开启");return;}
        final String recipient;
        try{MailConfig config=settings.config();config.validate();if(!MailSecret.exists(context))throw new IllegalArgumentException("请先填写SMTP授权码");recipient=config.recipient;}
        catch(IllegalArgumentException failure){state(failure.getMessage());return;}
        storage.execute(()->{
            String id=UUID.randomUUID().toString();
            try{
                if(files().length>=200){state("待发邮件达到200封，请先检查邮箱配置并处理待发队列");return;}
                JSONObject entry=new JSONObject().put("id",id).put("title",(test?"[测试] ":"")+title).put("body",body+"\n触发时间："+Journal.now()+"\n来自星球花观察器").put("recipient",recipient).put("created",System.currentTimeMillis());
                write(new File(folder,System.currentTimeMillis()+"-"+id+".json"),entry);state(test?"测试邮件已加入发送队列":"提醒已加入邮件发送队列");schedule(0);
            }catch(Exception failure){state("邮件未加入队列："+safe(failure));}
        });
    }
    private synchronized void schedule(long seconds){if(pending!=null&&!pending.isDone())pending.cancel(false);pending=worker.schedule(this::deliver,seconds,TimeUnit.SECONDS);}
    private synchronized File[] files(){File[] files=folder.listFiles((dir,name)->name.endsWith(".json"));if(files==null)return new File[0];Arrays.sort(files,Comparator.comparing(File::getName));return files;}
    private synchronized JSONObject read(File file) throws Exception {try(InputStream in=new AtomicFile(file).openRead();ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] bytes=new byte[4096];int n;while((n=in.read(bytes))!=-1)out.write(bytes,0,n);return new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8));}}
    private synchronized void write(File file,JSONObject entry) throws IOException {
        if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("邮件队列无法保存");AtomicFile target=new AtomicFile(file);FileOutputStream out=null;
        try{out=target.startWrite();out.write(entry.toString().getBytes(StandardCharsets.UTF_8));target.finishWrite(out);out=null;}finally{if(out!=null)target.failWrite(out);}
    }
    private void deliver(){
        if(!new MailSettings(context).enabled())return;
        boolean retry=false;
        for(File file:files()){
            if(!new MailSettings(context).enabled())return;
            JSONObject entry;
            try{entry=read(file);}catch(Exception corrupt){state("待发邮件文件无法读取，请导出诊断后处理待发队列");continue;}
            if(entry.optBoolean("inflight",false)){mark(file,entry,"uncertain");state("上次发送过程中程序退出，邮件结果待确认；请查看收件箱后在首页重试");continue;}
            if(entry.optBoolean("uncertain",false)||entry.optBoolean("blocked",false))continue;
            try{
                MailConfig config=new MailSettings(context).config().to(entry.getString("recipient"));
                String secret;try{secret=MailSecret.load(context);}catch(Exception unavailable){throw new IllegalArgumentException("授权码无法读取，请在邮件配置中重新填写");}
                entry.put("inflight",true);write(file,entry);
                SmtpClient.send(config,secret,entry.getString("id"),entry.getString("title"),entry.getString("body"));
                new AtomicFile(file).delete();state("邮件已被服务器接收 → "+config.recipient);
                Journal.append(context,new JSONObject().put("event","mail_sent").put("id",entry.getString("id")));
            }catch(SmtpClient.DeliveryUncertain unknown){mark(file,entry,"uncertain");state(unknown.getMessage());}
            catch(SmtpClient.SmtpFailure rejected){
                if(rejected.code>=500){mark(file,entry,"blocked");state(rejected.getMessage()+"；待发已保留，修改配置后点重试");return;}
                ready(file,entry);retry=true;state(rejected.getMessage()+"；待发已保留，60秒后重试");break;
            }catch(IllegalArgumentException invalid){ready(file,entry);state(invalid.getMessage()+"；待发已保留");return;}
            catch(Exception failure){ready(file,entry);retry=true;state("邮件暂未发出："+safe(failure)+"；待发已保留，60秒后重试");break;}
        }
        if(retry)schedule(60);
    }
    private void ready(File file,JSONObject entry){try{entry.remove("inflight");write(file,entry);}catch(Exception ignored){}}
    private void mark(File file,JSONObject entry,String flag){try{entry.remove("inflight");entry.put(flag,true);write(file,entry);}catch(Exception ignored){}}
    private void state(String text){new MailSettings(context).p.edit().putString("last_status",Journal.now()+"  "+text).apply();new SettingsStore(context).status(text);MonitorService service=MonitorService.instance;if(service!=null)service.mailDeliveryStatus(text);}
    private static String safe(Exception failure){
        if(failure instanceof javax.net.ssl.SSLException)return "加密连接或服务器证书验证失败";
        if(failure instanceof java.net.SocketTimeoutException)return "网络连接超时";
        if(failure instanceof java.net.UnknownHostException)return "邮件服务器地址无法解析";
        if(failure instanceof java.net.ConnectException)return "无法连接邮件服务器，请检查网络与端口";
        if(failure instanceof IOException)return "网络或本地邮件队列暂时不可用";
        return "发送未完成，请检查邮箱配置";
    }
}

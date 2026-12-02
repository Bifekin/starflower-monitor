package com.starflower.monitor;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import javax.net.ssl.*;

/** TLS is mandatory; SMTP replies never expose authentication data in error messages. */
public final class SmtpClient {
    private SmtpClient(){}
    public static final class DeliveryUncertain extends IOException {DeliveryUncertain(){super("邮件提交结果待确认，请查看收件箱后在首页重试");}}
    public static final class SmtpFailure extends IOException {public final int code;SmtpFailure(int code,String stage){super((code==535?"邮箱授权码未通过验证":stage+"失败")+"（SMTP "+code+"）");this.code=code;}}
    private static final class Reply {int code;String text;Reply(int code,String text){this.code=code;this.text=text;}}
    private static final class Session {
        final BufferedReader in;final BufferedWriter out;
        Session(InputStream input,OutputStream output){in=new BufferedReader(new InputStreamReader(input,StandardCharsets.US_ASCII));out=new BufferedWriter(new OutputStreamWriter(output,StandardCharsets.US_ASCII));}
        Reply reply() throws IOException {
            StringBuilder all=new StringBuilder();int expected=-1;
            for(int count=0;count<100;count++){
                StringBuilder line=new StringBuilder();int c;
                while((c=in.read())!=-1&&c!='\n'){if(line.length()>=4096)throw new IOException("SMTP响应过长");if(c!='\r')line.append((char)c);}
                if(c==-1)throw new EOFException("邮件服务器连接中断");
                String value=line.toString();if(value.length()<3||!value.substring(0,3).matches("[0-9]{3}"))throw new IOException("SMTP响应格式无效");
                int code=Integer.parseInt(value.substring(0,3));if(expected>=0&&expected!=code)throw new IOException("SMTP响应不完整");expected=code;
                all.append(value).append('\n');
                if(value.length()==3||value.charAt(3)==' ')return new Reply(code,all.toString());
                if(value.charAt(3)!='-')throw new IOException("SMTP响应格式无效");
            }
            throw new IOException("SMTP响应行数过多");
        }
        void expect(int code,String stage) throws IOException {Reply r=reply();if(r.code!=code)throw new SmtpFailure(r.code,stage);}
        Reply command(String text) throws IOException {out.write(text);out.write("\r\n");out.flush();return reply();}
        Reply command(String text,int code,String stage) throws IOException {Reply r=command(text);if(r.code!=code)throw new SmtpFailure(r.code,stage);return r;}
    }
    private static SSLSocket tls(Socket plain,String host,int port) throws IOException {
        SSLSocket socket=(SSLSocket)((SSLSocketFactory)SSLSocketFactory.getDefault()).createSocket(plain,host,port,true);
        try{
            socket.setSoTimeout(15000);SSLParameters parameters=socket.getSSLParameters();parameters.setEndpointIdentificationAlgorithm("HTTPS");socket.setSSLParameters(parameters);
            List<String> protocols=new ArrayList<>();for(String protocol:socket.getSupportedProtocols())if(protocol.equals("TLSv1.3")||protocol.equals("TLSv1.2"))protocols.add(protocol);
            if(protocols.isEmpty())throw new SSLException("系统不支持TLS1.2以上加密");socket.setEnabledProtocols(protocols.toArray(new String[0]));socket.startHandshake();return socket;
        }catch(IOException|RuntimeException failure){try{socket.close();}catch(IOException ignored){}throw failure;}
    }
    public static void send(MailConfig config,String secret,String id,String subject,String body) throws IOException {
        config.validate();if(secret==null||secret.isEmpty())throw new IOException("请先填写邮箱SMTP授权码");
        Socket socket=new Socket();
        try{
            socket.connect(new InetSocketAddress(config.host,config.port),10000);socket.setSoTimeout(15000);
            Session session;
            if(config.port==587){
                session=new Session(socket.getInputStream(),socket.getOutputStream());session.expect(220,"连接邮件服务器");
                Reply hello=session.command("EHLO starflower.local",250,"协商邮件服务");
                if(!hello.text.toUpperCase(Locale.ROOT).contains("STARTTLS"))throw new IOException("服务器不支持STARTTLS，未发送授权码");
                session.command("STARTTLS",220,"启用加密连接");socket=tls(socket,config.host,config.port);
                session=new Session(socket.getInputStream(),socket.getOutputStream());
            }else{
                socket=tls(socket,config.host,config.port);session=new Session(socket.getInputStream(),socket.getOutputStream());session.expect(220,"连接邮件服务器");
            }
            Reply hello=session.command("EHLO starflower.local",250,"协商邮件服务");
            submit(session,config,secret,hello.text,id,subject,body);
        }finally{try{socket.close();}catch(IOException ignored){}}
    }
    /** Shared SMTP transaction; production invokes it only after certificate and hostname verification. */
    static void exchange(InputStream in,OutputStream out,MailConfig config,String secret,String capabilities,String id,String subject,String body) throws IOException {
        config.validate();submit(new Session(in,out),config,secret,capabilities,id,subject,body);
    }
    private static void submit(Session s,MailConfig config,String secret,String capabilities,String id,String subject,String body) throws IOException {
        String auth=capabilities.toUpperCase(Locale.ROOT);
        if(auth.contains("PLAIN")){
            String encoded=Base64.getEncoder().encodeToString(("\0"+config.user+"\0"+secret).getBytes(StandardCharsets.UTF_8));
            Reply response=s.command("AUTH PLAIN "+encoded);if(response.code==334)response=s.command(encoded);if(response.code!=235)throw new SmtpFailure(response.code,"邮箱认证");
        }else if(auth.contains("LOGIN")){
            s.command("AUTH LOGIN",334,"邮箱认证");s.command(Base64.getEncoder().encodeToString(config.user.getBytes(StandardCharsets.UTF_8)),334,"邮箱认证");s.command(Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8)),235,"邮箱认证");
        }else throw new IOException("邮件服务器未提供支持的SMTP认证方式");
        s.command("MAIL FROM:<"+config.from+">",250,"发件邮箱");Reply recipient=s.command("RCPT TO:<"+config.recipient+">");if(recipient.code!=250&&recipient.code!=251)throw new SmtpFailure(recipient.code,"收件邮箱");
        s.command("DATA",354,"提交邮件");
        // Keep Message-ID stable for a queued reminder, including user-requested retries.
        String message=message(config,id,subject,body);
        try{s.out.write(message);s.out.write(".\r\n");s.out.flush();}
        catch(IOException disconnected){throw new DeliveryUncertain();}
        Reply accepted;try{accepted=s.reply();}catch(IOException disconnected){throw new DeliveryUncertain();}
        if(accepted.code!=250)throw new SmtpFailure(accepted.code,"邮件提交");
        try{s.command("QUIT");}catch(IOException ignored){} // 250 after DATA already confirms server acceptance.
    }
    public static String message(MailConfig config,String id,String subject,String body){
        config.validate();
        if(id==null||!id.matches("[A-Za-z0-9-]{1,100}"))throw new IllegalArgumentException("邮件编号无效");
        StringBuilder header=new StringBuilder("From: <"+config.from+">\r\nTo: <"+config.recipient+">\r\n");
        if(!config.reply.isEmpty())header.append("Reply-To: <").append(config.reply).append(">\r\n");
        header.append("Date: ").append(new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z",Locale.US).format(new Date())).append("\r\nMessage-ID: <").append(id).append("@starflower.local>\r\nSubject: ");
        StringBuilder chunk=new StringBuilder();int size=0;boolean first=true;
        for(int offset=0;offset<subject.length();){int cp=subject.codePointAt(offset);String part=new String(Character.toChars(cp));int bytes=part.getBytes(StandardCharsets.UTF_8).length;
            if(size+bytes>30){if(!first)header.append("\r\n ");header.append("=?UTF-8?B?").append(Base64.getEncoder().encodeToString(chunk.toString().getBytes(StandardCharsets.UTF_8))).append("?=");first=false;chunk.setLength(0);size=0;}
            chunk.append(part);size+=bytes;offset+=Character.charCount(cp);
        }
        if(chunk.length()>0){if(!first)header.append("\r\n ");header.append("=?UTF-8?B?").append(Base64.getEncoder().encodeToString(chunk.toString().getBytes(StandardCharsets.UTF_8))).append("?=");}
        header.append("\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n");
        String normalized=body.replace("\r\n","\n").replace('\r','\n').replace("\n","\r\n");
        return header.append(Base64.getMimeEncoder(76,new byte[]{13,10}).encodeToString(normalized.getBytes(StandardCharsets.UTF_8))).append("\r\n").toString();
    }
}

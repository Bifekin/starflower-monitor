package com.starflower.monitor;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.RippleDrawable;
import android.view.*;
import android.widget.*;

final class DeviceRoleUi {
    static AlertDialog choose(Activity a){
        if(a.isFinishing()||a.isDestroyed())return null;
        boolean chosen=DeviceRole.chosen(a);
        LinearLayout body=AppTheme.column(a);body.setPadding(dp(a,20),dp(a,22),dp(a,20),dp(a,12));
        body.addView(AppTheme.text(a,"选择设备用途",22,AppTheme.INK,true));
        TextView note=AppTheme.text(a,"一端监测，一端查看。可随时切换，原有设置会保留。",13,AppTheme.MUTED,false);
        note.setLineSpacing(dp(a,3),1);LinearLayout.LayoutParams np=new LinearLayout.LayoutParams(-1,-2);np.topMargin=dp(a,8);np.bottomMargin=dp(a,18);body.addView(note,np);
        AlertDialog dialog=new AlertDialog.Builder(a).setCancelable(chosen).create();
        option(a,body,dialog,false,chosen&& !DeviceRole.viewer(a));
        option(a,body,dialog,true,chosen&&DeviceRole.viewer(a));
        if(chosen){Button cancel=AppTheme.button(a,"暂不切换",false);LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,dp(a,44));cp.topMargin=dp(a,2);body.addView(cancel,cp);cancel.setOnClickListener(v->dialog.dismiss());}
        ScrollView scroll=new ScrollView(a);scroll.setFillViewport(false);scroll.addView(body);dialog.setView(scroll,0,0,0,0);dialog.setCanceledOnTouchOutside(chosen);dialog.show();
        Window window=dialog.getWindow();if(window!=null){window.setBackgroundDrawable(AppTheme.shape(a,AppTheme.BG,0,24));Rect bounds=new Rect();window.getDecorView().getWindowVisibleDisplayFrame(bounds);int width=bounds.width()>0?bounds.width():a.getResources().getDisplayMetrics().widthPixels;window.setLayout(Math.min(dp(a,420),Math.max(dp(a,240),width-dp(a,32))),-2);}
        return dialog;
    }
    private static int dp(Context c,int n){return AppTheme.dp(c,n);}
    private static void option(Activity a,LinearLayout body,AlertDialog dialog,boolean viewer,boolean current){
        int accent=viewer?AppTheme.readingColor(0xff426f9a):AppTheme.GREEN,tint=viewer?(AppTheme.night()?0xff26394b:0xffedf3fa):AppTheme.SOFT;
        String title=viewer?"远程查看端":"监测上传端",tag=viewer?"适合手机":"适合平板";
        String detail=viewer?"直接查看植株重量与成熟度\n无需运行游戏或开启无障碍":"运行游戏，持续识别果实\n自动采摘并上传最新读数";
        LinearLayout card=new LinearLayout(a);card.setOrientation(LinearLayout.HORIZONTAL);card.setGravity(Gravity.TOP);card.setPadding(dp(a,14),dp(a,16),dp(a,14),dp(a,16));
        card.setBackground(new RippleDrawable(ColorStateList.valueOf(0x18426f9a),AppTheme.shape(a,current?tint:AppTheme.WHITE,current?accent:AppTheme.LINE,16),null));
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);cp.bottomMargin=dp(a,12);body.addView(card,cp);
        View icon=new RoleIcon(a,viewer,accent);icon.setBackground(AppTheme.shape(a,tint,0,12));card.addView(icon,new LinearLayout.LayoutParams(dp(a,44),dp(a,44)));
        LinearLayout content=AppTheme.column(a);LinearLayout.LayoutParams contentParams=new LinearLayout.LayoutParams(0,-2,1);contentParams.leftMargin=dp(a,12);card.addView(content,contentParams);
        LinearLayout heading=new LinearLayout(a);heading.setGravity(Gravity.CENTER_VERTICAL);content.addView(heading);
        heading.addView(AppTheme.text(a,title,17,AppTheme.INK,true),new LinearLayout.LayoutParams(0,-2,1));
        TextView badge=AppTheme.text(a,current?"当前":"切换 ›",11,accent,current);badge.setPadding(dp(a,7),dp(a,5),dp(a,7),dp(a,5));badge.setBackground(AppTheme.shape(a,current?AppTheme.WHITE:tint,0,8));heading.addView(badge);
        TextView hint=AppTheme.text(a,tag,12,accent,true);LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(-1,-2);hp.topMargin=dp(a,6);content.addView(hint,hp);
        TextView description=AppTheme.text(a,detail,13,AppTheme.MUTED,false);description.setLineSpacing(dp(a,4),1);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(a,9);content.addView(description,lp);
        card.setFocusable(true);card.setContentDescription(title+"，"+tag+"，"+detail.replace('\n','，')+(current?"，当前设备角色":"，点击选择"));content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        card.setOnClickListener(v->{dialog.dismiss();open(a,viewer);});
    }
    private static final class RoleIcon extends View {
        private final boolean viewer;private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        RoleIcon(Context c,boolean viewer,int color){super(c);this.viewer=viewer;paint.setColor(color);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.7f);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas canvas){super.onDraw(canvas);canvas.save();canvas.scale(getWidth()/44f,getHeight()/44f);
            canvas.drawRoundRect(viewer?14:9,10,viewer?30:35,34,3,3,paint);
            if(viewer){canvas.drawLine(18,17,26,17,paint);canvas.drawLine(18,22,26,22,paint);canvas.drawLine(18,27,23,27,paint);}
            else{canvas.drawLine(22,28,22,17,paint);canvas.drawLine(18,21,22,17,paint);canvas.drawLine(22,17,26,21,paint);}
            canvas.restore();
        }
    }
    static void open(Activity a,boolean viewer){
        if(DeviceRole.chosen(a)&&DeviceRole.viewer(a)==viewer)return;
        MonitorService service=MonitorService.instance;
        if(service!=null&&service.calibrationBusy()){Toast.makeText(a,"请先完成或关闭标定页",Toast.LENGTH_SHORT).show();return;}
        try{
            DeviceRole.select(a,viewer);
            a.startActivity(new Intent(a,viewer?ViewerActivity.class:MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));a.finish();
        }catch(RuntimeException failed){Toast.makeText(a,"设备角色未能切换，请重试",Toast.LENGTH_SHORT).show();}
    }
}

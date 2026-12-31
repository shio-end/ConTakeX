package dev.contakex;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.media.projection.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

/** Ten seconds of motion measured in-app, after the owner's system capture grant. */
public final class CaptureTestActivity extends Ui implements CaptureTestService.Observer {
    private CaptureTestService.Job job;
    private StreamSpec spec;
    private StreamSpec.Source screen;
    private TextView timer,progress;
    private boolean asking;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        spec=new Devices(this).video();
        setup(null);
    }
    private LinearLayout page(String title,boolean testing) {
        if(testing) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else safe();
        ScrollView scroll=new ScrollView(this);
        scroll.setBackgroundColor(WHITE); scroll.setFillViewport(true);
        LinearLayout l=column();
        int pad=Math.max(dp(20),(getResources().getDisplayMetrics().widthPixels-dp(560))/2);
        l.setPadding(pad,dp(18),pad,dp(30)); scroll.addView(l,-1,-2);
        LinearLayout brand=add(l,row(),0);
        ImageView mark=new ImageView(this); mark.setImageResource(R.drawable.logo);
        brand.addView(mark,dp(32),dp(32)); gap(brand,10);
        flex(brand,text("ConTakeX",20,TEXT,true));
        brand.addView(text("เฉพาะเครื่องนี้",14,BLUE,true));
        add(l,text(title,26,TEXT,true),22);
        show(scroll);
        return l;
    }
    private void setup(String reason) {
        asking=false;
        Display display=getWindowManager().getDefaultDisplay();
        Point p=new Point(); display.getRealSize(p);
        int hz=Math.round(display.getRefreshRate());
        screen=new StreamSpec.Source(p.x,p.y,hz>0?hz:60);
        LinearLayout l=page("ทดสอบการแคส",false);
        body(l,"ทดสอบการจับจอและเข้ารหัสด้วยภาพเคลื่อนไหว 10 วินาที โดยไม่ใช้เครือข่าย",5);
        if(reason!=null) add(l,text(reason,15,RED,true),10);
        Pattern preview=add(l,new Pattern(false),18);
        preview.getLayoutParams().height=dp(137);
        LinearLayout c=card(l,14);
        add(c,text("จอเครื่องนี้  ·  "+screen.description(),15,SOFT,false),0);
        int[] fit=spec.size(p.x,p.y);
        add(c,text(fit[0]+" × "+fit[1]+"  ·  "+screen.limit(spec.fps)+" fps",21,TEXT,true),6);
        add(c,text(spec.label()+"  ·  "+StreamSpec.mbps(spec.kbps)+" Mbps",15,BLUE,true),4);
        add(c,link("เปลี่ยนค่าทดสอบ",BLUE,()->VideoPanel.editTest(this,screen,spec,s->{
            spec=s; setup(null);
        })),8);
        body(l,"เลือกค่าเดียวกับที่เครื่องควบคุมใช้ แล้วกดยืนยันการจับจอกับ Android แอปจะทิ้งทุกเฟรมทันที ไม่มีการเก็บหรือส่งวิดีโอ",16);
        add(l,button("เริ่มทดสอบ 10 วินาที",BLUE,this::begin),18);
        add(l,link("กลับหน้าหลัก",SOFT,this::finish),6);
    }
    private void begin() {
        if(asking || job!=null) return;
        if(ShareService.pending!=null || ShareService.live!=null || CaptureTestService.busy()) {
            toast("หยุดการแชร์และการเปิดรอก่อนทดสอบ"); return;
        }
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},67);
            return;
        }
        NotificationManager nm=getSystemService(NotificationManager.class);
        NotificationChannel channel=nm.getNotificationChannel("capture_test");
        if(!nm.areNotificationsEnabled() || (channel!=null && channel.getImportance()==NotificationManager.IMPORTANCE_NONE)) {
            toast("กรุณาเปิดการแจ้งเตือนเพื่อให้เห็นปุ่มหยุดทดสอบ");
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
            return;
        }
        MediaProjectionManager manager=getSystemService(MediaProjectionManager.class);
        Intent i=Build.VERSION.SDK_INT>=34?
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()):manager.createScreenCaptureIntent();
        asking=true;
        startActivityForResult(i,68);
    }
    @Override public void onRequestPermissionsResult(int id,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(id,permissions,results);
        if(id==67 && results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED) begin();
    }
    @Override protected void onActivityResult(int id,int result,Intent grant) {
        super.onActivityResult(id,result,grant);
        if(id!=68 || !asking) return;
        asking=false;
        if(result!=RESULT_OK || grant==null) { setup("ยังไม่ได้เริ่มจับจอ"); return; }
        job=new CaptureTestService.Job(spec,this);
        LinearLayout l=page("กำลังทดสอบการแคส",true);
        timer=add(l,text("เตรียมตัวเข้ารหัส…",22,BLUE,true),12);
        Pattern pattern=add(l,new Pattern(true),18); pattern.getLayoutParams().height=dp(234);
        progress=add(l,text("เปิดหน้านี้ไว้จนจบการทดสอบ",17,TEXT,true),16);
        body(l,"เฉพาะเครื่องนี้  ·  ไม่มีการเก็บวิดีโอ",6);
        add(l,button("หยุดทดสอบ",RED,()->{ cancel(); setup("ยกเลิกการทดสอบแล้ว"); }),20);
        try { CaptureTestService.start(this,job,grant); }
        catch(RuntimeException e) { cancel(); setup("เริ่มทดสอบไม่ได้ ลองอีกครั้ง"); }
    }
    @Override public void tick(int seconds,int fps) {
        timer.setText("เหลือ "+seconds+" วินาที");
        if(seconds<10) progress.setText("เข้ารหัสเฉลี่ย   "+fps+" fps");
    }
    @Override public void finished(CaptureSample.Result result,String reason) {
        job=null;
        if(isFinishing() || isDestroyed()) return;
        if(result==null) { setup(reason); return; }
        LinearLayout l=page("ผลทดสอบการแคส",false);
        body(l,result.w+" × "+result.h+" px  ·  เป้าหมาย "+result.target+" fps",6);
        LinearLayout card=card(l,18);
        add(card,text(result.fps+" fps",38,BLUE,true),0);
        body(card,"จับจอและเข้ารหัสเฉลี่ยใน 10 วินาที",2);
        body(card,"แอปวาดภาพทดสอบ "+result.drawn+" fps",14);
        body(card,"ช่วงห่างเฟรมนานสุด "+result.worst+" ms",5);
        if(result.age95>=0) body(card,"อายุเฟรมโดยประมาณเมื่อเข้ารหัสเสร็จ\n95% ของเฟรมไม่เกิน "+result.age95+" ms",6);
        add(card,text((result.hardware?"ฮาร์ดแวร์":"ซอฟต์แวร์")+"  ·  "+result.name,14,SOFT,false),7);
        add(l,text(result.advice(),17,TEXT,true),17);
        body(l,"การทดสอบนี้ไม่รวมเน็ต การแตะ หรือการถอดรหัสของเครื่องดู ขณะแชร์ให้แตะตัวเลขด้านบนของเครื่องดูเพื่อเทียบผล",9);
        add(l,button("ทดสอบอีกครั้ง",BLUE,()->setup(null)),20);
        add(l,link("กลับหน้าหลัก",SOFT,this::finish),7);
    }
    private void cancel() {
        CaptureTestService.cancel(job); job=null;
    }
    @Override protected void onStop() {
        if(job!=null) {
            cancel();
            if(!isFinishing()) setup("หยุดเมื่อออกจากหน้าทดสอบ");
        }
        super.onStop();
    }
    @Override protected void onDestroy() { cancel(); super.onDestroy(); }

    private final class Pattern extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean run;
        private final long start=System.nanoTime();
        private final Path clip=new Path();
        Pattern(boolean run) { super(CaptureTestActivity.this); this.run=run; }
        @Override protected void onSizeChanged(int w,int h,int ow,int oh) {
            clip.reset(); clip.addRoundRect(0,0,w,h,dp(21),dp(21),Path.Direction.CW);
        }
        @Override protected void onDraw(Canvas c) {
            int w=getWidth(),h=getHeight();
            float t=run?(System.nanoTime()-start)/1e9f:1.2f;
            c.save(); c.clipPath(clip); c.drawColor(0xff0e3981);
            float cell=dp(34);
            for(int k=0;k<6;k++) {
                float d=(t*(k+2)*cell*.62f)%cell;
                paint.setColor(k%2==0?0xff3387fa:0xff1d60c8);
                for(float x=-cell+d;x<w;x+=cell) {
                    float y=k*h/6f+dp(4);
                    c.drawRoundRect(x,y,x+cell-dp(6),y+h/6f-dp(8),dp(6),dp(6),paint);
                }
            }
            for(int i=0;i<24;i++) {
                float u=t-.018f*(23-i);
                float x=(.5f+.39f*(float)Math.sin(u*2.3f))*w;
                float y=(.5f+.31f*(float)Math.sin(u*3.7f))*h;
                paint.setColor(WHITE); paint.setAlpha(15+i*10);
                c.drawCircle(x,y,dp(1+.65f*i),paint);
                if(i==23) { paint.setColor(0xffff394c); c.drawCircle(x,y,dp(12),paint); }
            }
            c.restore();
            if(run && job!=null) { job.draws.incrementAndGet(); postInvalidateOnAnimation(); }
        }
    }
}

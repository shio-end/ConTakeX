package dev.contakex;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.Point;
import android.hardware.display.*;
import android.media.MediaCodec;
import android.media.projection.*;
import android.os.*;
import android.view.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Only the visible local test activity can start this job. No transport or video sink. */
public final class CaptureTestService extends Service {
    interface Observer {
        void tick(int seconds,int fps);
        void finished(CaptureSample.Result result,String reason);
    }
    static final class Job {
        private static long serial;
        final long id=++serial;
        final StreamSpec spec;
        final AtomicInteger draws=new AtomicInteger();
        volatile boolean cancelled;
        Observer listener;
        Job(StreamSpec spec,Observer listener) { this.spec=spec; this.listener=listener; }
    }
    private static Job pending;
    private static CaptureTestService live;
    private Job job;
    private MediaProjection projection;
    private VirtualDisplay display;
    private boolean stopped;
    private final Handler ui=new Handler(Looper.getMainLooper());

    static boolean busy() { return pending!=null || live!=null; }
    static void start(Activity owner,Job request,Intent grant) {
        if(busy() || ShareService.live!=null || ShareService.pending!=null) throw new IllegalStateException();
        pending=request;
        try {
            owner.startForegroundService(new Intent(owner,CaptureTestService.class).putExtra("grant",grant).putExtra("job",request.id));
        } catch(RuntimeException e) { pending=null; throw e; }
    }
    static void cancel(Job j) {
        if(j==null) return;
        j.listener=null; j.cancelled=true;
        if(pending==j) pending=null;
        if(live!=null && live.job==j) live.end(null,"ยกเลิกการทดสอบ");
    }
    private Notification notification() {
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("capture_test","ทดสอบการแคส",NotificationManager.IMPORTANCE_LOW));
        Intent stop=new Intent(this,CaptureTestService.class).setAction("stop");
        PendingIntent pi=PendingIntent.getService(this,12,stop,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,"capture_test")
                .setSmallIcon(R.drawable.notify).setOngoing(true)
                .setContentTitle("ConTakeX กำลังทดสอบการแคส")
                .setContentText("ทดสอบในเครื่อง ไม่มีการส่งหรือบันทึกวิดีโอ")
                .addAction(new Notification.Action.Builder(null,"หยุดทดสอบ",pi).build()).build();
    }
    @Override public int onStartCommand(Intent i,int flags,int id) {
        if(i==null || "stop".equals(i.getAction())) {
            end(null,"หยุดการทดสอบ"); return START_NOT_STICKY;
        }
        if(live!=null) return START_NOT_STICKY;
        if(pending==null || i.getLongExtra("job",-1)!=pending.id) {
            stopSelf(id); return START_NOT_STICKY;
        }
        job=pending; pending=null;
        if(job==null || job.cancelled) { stopSelf(); return START_NOT_STICKY; }
        live=this;
        try {
            startForeground(82,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            if(ShareService.live!=null || ShareService.pending!=null) throw new IllegalStateException();
            Intent grant=i.getParcelableExtra("grant");
            projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,grant);
            projection.registerCallback(new MediaProjection.Callback(){
                @Override public void onStop() { end(null,"Android หยุดการทดสอบ"); }
            },ui);
            Display screen=getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            Point size=new Point(); screen.getRealSize(size);
            int dpi=getResources().getDisplayMetrics().densityDpi;
            int hz=Math.round(screen.getRefreshRate());
            display=projection.createVirtualDisplay("ConTakeX local test",size.x,size.y,dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,null,null,ui);
            if(display==null) throw new IllegalStateException();
            ui.postDelayed(()->end(null,"ทดสอบไม่สำเร็จ ลองลดคุณภาพ"),25000);
            ui.post(new Runnable() {
                @Override public void run() {
                    if(stopped) return;
                    if(!getSystemService(PowerManager.class).isInteractive() ||
                        getSystemService(KeyguardManager.class).isKeyguardLocked()) {
                        end(null,"ปิดจอแล้ว"); return;
                    }
                    ui.postDelayed(this,300);
                }
            });
            new Thread(()->measure(size,dpi,hz>0?hz:60),"measure-capture").start();
        } catch(RuntimeException e) { end(null,"เปิดการจับจอไม่ได้ ลองทดสอบใหม่อีกครั้ง"); }
        return START_NOT_STICKY;
    }
    private void measure(Point size,int dpi,int hz) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        try {
            CaptureSample.Result result=sample(size,dpi,hz);
            if(result!=null) ui.post(()->end(result,null));
        } catch(Exception e) {
            ui.post(()->end(null,"ตัวเข้ารหัสใช้ค่านี้ไม่ได้ ลองลดความละเอียดหรือ FPS"));
        }
    }
    private CaptureSample.Result sample(Point size,int dpi,int hz) throws java.io.IOException {
        try(ScreenEncoder encoder=ScreenEncoder.open(display,size.x,size.y,dpi,hz,job.spec,false,true)) {
            long ready=SystemClock.elapsedRealtime()+1000;
            int previous=-1;
            CaptureSample sample=null;
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            while(!job.cancelled) {
                int index=encoder.next(info);
                long now=SystemClock.elapsedRealtime(),readyUs=System.nanoTime()/1000L;
                boolean frame=index>=0 && info.size>0 && (info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0;
                // Return the buffer immediately. No video data is read out of the codec.
                if(index>=0) encoder.release(index);
                if(now<ready) continue;
                if(sample==null) sample=new CaptureSample(now,job.draws.get());
                if(frame) sample.frame(now,info.presentationTimeUs,readyUs);
                if(sample.complete(now)) {
                    return sample.result(now,job.draws.get(),encoder.fps,encoder.width,
                            encoder.height,encoder.hardware,encoder.name);
                }
                int seconds=sample.remaining(now);
                if(previous!=seconds) {
                    previous=seconds; int fps=sample.fps(now);
                    ui.post(()->{ if(!stopped && job.listener!=null) job.listener.tick(seconds,fps); });
                }
            }
            return null;
        }
    }
    private void end(CaptureSample.Result result,String reason) {
        if(stopped) return;
        stopped=true;
        if(job!=null) job.cancelled=true;
        if(live==this) live=null;
        ui.removeCallbacksAndMessages(null);
        if(display!=null) display.release();
        if(projection!=null) projection.stop();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        if(job!=null && job.listener!=null) {
            Observer listener=job.listener; job.listener=null;
            listener.finished(result,reason);
        }
    }
    @Override public void onTaskRemoved(Intent root) { end(null,"ปิดแอปแล้ว"); }
    @Override public void onDestroy() { end(null,"สิ้นสุดการทดสอบ"); super.onDestroy(); }
    @Override public IBinder onBind(Intent i) { return null; }
}

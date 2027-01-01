package dev.contakex;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.Point;
import android.hardware.display.*;
import java.net.*;
import android.media.projection.*;
import android.os.*;
import android.view.*;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ShareService extends Service {
    // Accessed on the main looper. Never persist grants, sockets or PINs.
    static Lobby pending;
    static ShareService live;
    private final Handler main = new Handler(Looper.getMainLooper());
    // Keep pointer events ordered, without blocking behind UI traversal barriers.
    private final Handler input = Handler.createAsync(Looper.getMainLooper());
    private final AtomicBoolean active = new AtomicBoolean();
    private Lobby session;
    private final TouchService.Pointer pointer=new TouchService.Pointer();
    private boolean remembered;
    private MediaProjection projection;
    private volatile Encoder stream;
    MediaProjection projection() { return projection; }
    boolean soundAllowed(Wire peer) { return current(peer) && session.sound && !selecting(); }
    boolean controlEnabled() { return session!=null && session.control; }
    boolean soundEnabled() { return session!=null && session.sound; }
    void disableSound() {
        session.sound=false;
        Encoder encoder=stream;
        if(encoder!=null) encoder.stopSound();
        if(running()) announce();
    }
    private DisplayManager manager;
    private int captureW, captureH;
    private volatile long lastPong;
    private volatile long chooseUntil;
    private volatile int thermalStatus;
    int thermal() { return thermalStatus; }
    private void readThermal() {
        try { thermalStatus=getSystemService(PowerManager.class).getCurrentThermalStatus(); }
        catch(RuntimeException unavailable) { thermalStatus=PowerManager.THERMAL_STATUS_NONE; }
    }
    boolean selecting() { return chooseUntil!=0; }
    int refreshHz() {
        Display d=manager.getDisplay(Display.DEFAULT_DISPLAY);
        int hz=d==null?60:Math.round(d.getRefreshRate());
        return hz>0 && hz<=1000?hz:60;
    }
    private VirtualDisplay display;
    private int dpi;
    volatile Geometry screen;

    static final class Geometry {
        final int w, h, id, rotation;
        final boolean full;
        Geometry(int w, int h, int id, int rotation, boolean full) {
            this.w=w; this.h=h; this.id=id; this.rotation=rotation; this.full=full;
        }
    }

    static Intent stopIntent(Context c) {
        return new Intent(c, ShareService.class).setAction("stop");
    }

    private Notification notice(String address, boolean control) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("live", "กำลังแชร์จอ", NotificationManager.IMPORTANCE_LOW));
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        return new Notification.Builder(this,"live")
            .setSmallIcon(R.drawable.notify).setOngoing(true)
            .setContentTitle(waiting() ? "ConTakeX • เปิดรอเครื่องที่อนุญาต" : control ? "ConTakeX • กำลังแชร์และรับการควบคุม" : "ConTakeX • กำลังแชร์หน้าจอ")
            .setContentText(address + (soundEnabled() ? (waiting()?"  •  เปิดเสียงเมื่อเชื่อมต่อ":"  •  อนุญาตส่งเสียงเครื่อง"):"  •  แตะเพื่อกลับไปที่แอป"))
            .setContentIntent(PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),flags))
            .addAction(new Notification.Action.Builder(null,"หยุดแชร์",
                PendingIntent.getService(this,1,stopIntent(this),flags)).build()).build();
    }

    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) { finish(); }
    };
    private final DisplayManager.DisplayListener listener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) {}
        @Override public void onDisplayRemoved(int id) {}
        @Override public void onDisplayChanged(int id) {
            if (id == Display.DEFAULT_DISPLAY && running()) update();
        }
    };

    private void remember(Wire channel) {
        if (!current(channel) || remembered) return;
        remembered=true;
        if (!session.devices.connected(session.slot,session.peer.matched))
            android.widget.Toast.makeText(this,"บันทึกได้เฉพาะ IP เครื่องนี้",android.widget.Toast.LENGTH_SHORT).show();
        session.peer.matched=null;
    }

    private void update() {
        Display display=manager.getDisplay(Display.DEFAULT_DISPLAY);
        Point bounds=new Point();
        display.getRealSize(bounds);
        int rot=display.getRotation();
        int w = captureW>0 ? captureW : bounds.x;
        int h = captureH>0 ? captureH : bounds.y;
        boolean full = w==bounds.x && h==bounds.y;
        Geometry old = screen;
        if (old==null || old.w!=w || old.h!=h || old.rotation!=rot || old.full!=full) {
            pointer.release();
            screen = new Geometry(w,h,old==null?1:old.id+1,rot,full);
        }
    }

    private boolean unlocked() {
        return getSystemService(PowerManager.class).isInteractive()
            && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    boolean running() { return active.get(); }
    private long verifiedAt=-1000;
    boolean canTouch(int generation,boolean moving) {
        if (selecting() || live!=this || !current(session.peer) || !session.control || screen.id!=generation ||
            !screen.full || !unlocked()) return false;
        if (trusted() && !session.permitsReturn()) return false;
        // Avoid querying every Android network for each 8 ms sample of the same drag.
        long now=SystemClock.elapsedRealtime();
        if (moving && now-verifiedAt<100) return true;
        if (!session.tunnel.alive(this)) { verifiedAt=-1000; return false; }
        verifiedAt=now;
        return true;
    }

    private final Runnable monitor = new Runnable() {
        public void run() {
            if (!running()) return;
            if (!unlocked() || !session.tunnel.alive(ShareService.this)
                    || (session.approved!=null && !session.permitsReturn()) || (session.control && !TouchService.enabled())) {
                finish(); return;
            }
            if(soundEnabled() && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=
                    android.content.pm.PackageManager.PERMISSION_GRANTED) disableSound();
            readThermal();
            long now=SystemClock.elapsedRealtime(), deadline=chooseUntil;
            if (!waiting() && (deadline==0 ? now-lastPong>12000 : now>=deadline)) {
                pointer.release();
                Wire.close(session.peer);
            }
            main.postDelayed(this,750);
        }
    };

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if (intent==null || "stop".equals(intent.getAction())) {
            finish(); stopSelf(); return START_NOT_STICKY;
        }
        if (live!=null || pending==null) { if (live==null) stopSelf(); return START_NOT_STICKY; }
        session=pending; pending=null;
        if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=
                android.content.pm.PackageManager.PERMISSION_GRANTED) session.sound=false;
        live=this; active.set(true);
        try {
            startForeground(71,notice(session.remote,session.control),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            if (!unlocked() || !session.valid() || !session.tunnel.alive(this)) throw new IllegalStateException();
            Intent grant=intent.getParcelableExtra("grant");
            projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,grant);
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { finish(); }
                @Override public void onCapturedContentResize(int w,int h) {
                    if (running() && w>0 && h>0) { captureW=w; captureH=h; update(); }
                }
            },main);
            manager=getSystemService(DisplayManager.class);
            manager.registerDisplayListener(listener,main);
            registerReceiver(screenOff,new IntentFilter(Intent.ACTION_SCREEN_OFF));
            update();
            dpi=getResources().getDisplayMetrics().densityDpi;
            // One user grant and one VirtualDisplay. No output surface while waiting.
            display=projection.createVirtualDisplay("ConTakeX",screen.w,screen.h,dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,null,null,main);
            if (display==null) throw new IllegalStateException();
            readThermal();
            if (session.standby) waitForPeer();
            else begin(session.peer,true);
            main.post(monitor);
        } catch (Exception e) {
            android.util.Log.w("ConTakeX","Cannot start projection",e);
            finish();
        }
        return START_NOT_STICKY;
    }

    boolean current(Wire peer) {
        return running() && peer!=null && session.peer==peer && !peer.socket.isClosed();
    }
    boolean waiting() { return session.peer==null; }
    boolean trusted() { return session.approved!=null || session.months>0; }
    String remote() { return session.remote; }
    void revoke() {
        session.devices.forget(session.remote,true);
        finish();
    }
    private void announce() {
        getSystemService(NotificationManager.class).notify(71,notice(session.remote,session.control));
    }
    private void waitForPeer() {
        if (!running() || !session.permitsReturn() || !unlocked()) { finish(); return; }
        session.peer=null; chooseUntil=0;
        announce();
        new Thread(()->{
            try (ServerSocket listener=session.tunnel.listen()) {
                session.waiting=listener;
                MutualTls local=Identity.load();
                while (running()) {
                    Socket raw=listener.accept();
                    session.handshake=raw;
                    try {
                        if (!running() || !session.tunnel.accepts(raw) ||
                            !session.remote.equals(raw.getInetAddress().getHostAddress()) ||
                            !session.permitsReturn()) throw new IOException();
                        Wire channel=new Wire(local.authenticate(raw,session.approved.peer,true),raw);
                        int profile=channel.receiveResume();
                        main.post(()->{
                            if (!running() || !session.permitsReturn() || !unlocked() || !session.tunnel.alive(this)) {
                                Wire.close(raw);
                                if (running()) finish();
                                return;
                            }
                            session.profile=profile;
                            session.peer=channel;
                            begin(channel,false);
                        });
                        return;
                    } catch (Exception refused) { Wire.close(raw); }
                }
            } catch (Exception e) {
                if (running()) main.post(this::finish);
            }
        },"approved-peer").start();
    }

    private void begin(Wire channel,boolean initial) {
        lastPong=SystemClock.elapsedRealtime();
        chooseUntil=channel.options?lastPong+Wire.CHOICE_TIMEOUT:0;
        if (initial && session.months>0) {
            session.approved=new Approval(channel.offered,session.control,
                    Approval.deadline(System.currentTimeMillis(),session.months));
            session.devices.approve(session.slot,session.approved);
        }
        VideoFlow flow=new VideoFlow();
        announce();
        new Thread(()->{
            boolean failed=false;
            try (Encoder encoder=new Encoder(display,channel,this,flow)) {
                if (initial && session.approved!=null) {
                    channel.out.writeByte(Wire.TRUST);
                    channel.out.write(session.identity.fingerprint);
                    channel.out.writeBoolean(session.control);
                    channel.out.writeLong(session.approved.expires);
                    channel.out.flush();
                }
                StreamSpec choice=StreamSpec.preset(session.profile);
                if (channel.options) {
                    Geometry g=screen;
                    channel.socket.setSoTimeout(Wire.CHOICE_TIMEOUT);
                    StreamSpec fixed=session.shareVideo;
                    channel.sendScreen(new StreamSpec.Source(g.w,g.h,refreshHz()),fixed);
                    choice=channel.receiveChoice(fixed);
                    if (!current(channel) || !unlocked() || !session.tunnel.alive(this) ||
                            SystemClock.elapsedRealtime()>=chooseUntil ||
                            (initial && session.reused && !session.devices.has(session.slot)) ||
                            (session.approved!=null && !session.permitsReturn())) throw new IOException();
                }
                lastPong=SystemClock.elapsedRealtime();
                chooseUntil=0;
                stream=encoder;
                new Thread(()->receive(channel,flow,initial,encoder),"commands").start();
                encoder.stream(session,dpi,choice);
            } catch (IOException transport) {
                // A trusted peer may reconnect to this same projection.
            } catch (RuntimeException problem) {
                failed=true;
                android.util.Log.w("ConTakeX","Video stopped",problem);
            } finally {
                stream=null;
                Wire.close(channel);
                boolean fatal=failed;
                main.post(()->{
                    if (!running() || session.peer!=channel) return;
                    pointer.release();
                    if (remembered) { session.devices.disconnected(session.slot); remembered=false; }
                    channel.matched=null;
                    if (!fatal && session.permitsReturn()) waitForPeer();
                    else finish();
                });
            }
        },"capture").start();
    }

    private void receive(Wire channel,VideoFlow flow,boolean initial,Encoder encoder) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_FOREGROUND);
        int acked=0;
        Runnable pendingMove=null;
        int pendingX=-1,pendingY=-1;
        try {
            channel.socket.setSoTimeout(12000);
            DataInputStream in = channel.in;
            long lastAction=-100, lastMove=-100;
            boolean firstAck=initial;
            boolean usingPad=false,usingSingle=false;
            PadFrame previousFrame=null;
            int transitions=0;
            long window=0;
            while (current(channel)) {
                int type=in.readUnsignedByte();
                if (type==Wire.ACK) {
                    int sequence=in.readInt();
                    if (sequence<=acked || sequence>flow.sent()) throw new IOException();
                    acked=sequence;
                    flow.ack(sequence,SystemClock.elapsedRealtime());
                    if (firstAck && sequence>=2) {
                        firstAck=false;
                        main.post(()->remember(channel));
                    }
                    continue;
                }
                if (type==Wire.PONG) {
                    long sent=in.readLong(), now=SystemClock.elapsedRealtime();
                    if (sent > now || now-sent>12000) throw new IOException();
                    if (current(channel)) lastPong=now; continue;
                }
                if (type==Wire.SUBSCRIBE && channel.options) { flow.reports=true; continue; }
                if ((type==Wire.LISTEN || type==Wire.LISTEN_SMALL) && channel.options && flow.reports) {
                    encoder.listen(type==Wire.LISTEN_SMALL); continue;
                }
                if(type==Wire.LEAVE_SOUND && channel.options && flow.reports) {
                    encoder.leaveSound(); continue;
                }
                if (!session.control) throw new IOException();
                if (type==Wire.PROBE) {
                    long stamp=in.readLong();
                    if(stamp==Wire.CHECK_RECOVERY && channel.options && flow.reports && screen.full)
                        encoder.subscribeRecovery();
                    else if(stamp>=0) { flow.probe(stamp); encoder.wakeWriter(); }
                    continue;
                }
                if(type==Wire.RECOVERY && encoder.recoveryEnabled()) {
                    int id=in.readInt(),action=in.readUnsignedByte();
                    if(action<StreamRecovery.AUTOMATIC || action>StreamRecovery.RESTORE) throw new IOException();
                    Geometry g=screen;
                    if(g.full && g.id==id && current(channel)) encoder.feedback(action,SystemClock.elapsedRealtime());
                    continue;
                }
                if(type==Wire.PAD && channel.options && flow.reports) {
                    if(usingSingle) throw new IOException("mixed pointer protocols");
                    usingPad=true;
                    PadFrame frame=PadFrame.read(in);
                    Geometry bounds=screen;
                    long at=SystemClock.elapsedRealtime();
                    if(!bounds.full || frame.generation!=bounds.id) continue;
                    if(frame.moving()) {
                        if(at-lastMove<(encoder.lightCapture()?14:4)) continue;
                        lastMove=at;
                    } else {
                        if(at-window>=1000) { transitions=0; window=at; }
                        if(++transitions>160) throw new IOException("excess pointer transitions");
                    }
                    if(!frame.sameHold(previousFrame)) encoder.inputAt(at);
                    previousFrame=frame;
                    Runnable action=()->{
                        if(!current(channel)) return;
                        boolean stale=SystemClock.elapsedRealtime()-at>200;
                        if(stale) pointer.release();
                        boolean ok=!stale && pointer.multi(this,frame,bounds.w,bounds.h);
                        if(frame.pressed()) {
                            flow.applied(frame.stamp,SystemClock.elapsedRealtime()-at,ok);
                            encoder.wakeWriter();
                        }
                    };
                    // Keep the last two-finger move before a lift so apps can finish scaling.
                    if(frame.moving() && pendingMove!=null) input.removeCallbacks(pendingMove);
                    pendingMove=frame.moving()?action:null;
                    input.post(action); continue;
                }
                boolean timed=type==Wire.TIMED_DOWN && flow.reports;
                long stamp=timed?in.readLong():-1;
                int id=in.readInt();
                Geometry g=screen;
                if (timed || (type>=Wire.DOWN && type<=Wire.UP)) {
                    if(usingPad) throw new IOException("mixed pointer protocols");
                    usingSingle=true;
                    int touch=timed?Wire.DOWN:type;
                    float x=in.readFloat(), y=in.readFloat();
                    if (!Wire.valid(x) || !Wire.valid(y)) throw new IOException();
                    long received=SystemClock.elapsedRealtime();
                    if (g.id!=id || !g.full) continue;
                    if (touch==Wire.MOVE && received-lastMove<5) continue;
                    if (touch==Wire.DOWN && received-lastAction<20) continue;
                    if (touch==Wire.DOWN) lastAction=received;
                    if (touch==Wire.MOVE) lastMove=received;
                    int px=Math.round(x*(g.w-1)), py=Math.round(y*(g.h-1));
                    Runnable action=()->{
                        if (!current(channel)) return;
                        boolean stale=SystemClock.elapsedRealtime()-received>250;
                        if (stale) pointer.release();
                        boolean accepted=!stale && pointer.input(this,id,touch,px,py);
                        if(timed) {
                            flow.applied(stamp,SystemClock.elapsedRealtime()-received,accepted);
                            encoder.wakeWriter();
                        }
                    };
                    // UP already carries its final coordinates. Preserve any different last move.
                    if (pendingMove!=null && (touch==Wire.MOVE ||
                            (touch==Wire.UP && px==pendingX && py==pendingY))) input.removeCallbacks(pendingMove);
                    pendingMove=touch==Wire.MOVE?action:null;
                    pendingX=px; pendingY=py;
                    input.post(action);
                    continue;
                }
                if(Wire.volume(type) && channel.options && flow.reports) {
                    long received=SystemClock.elapsedRealtime();
                    if(g.id!=id || !g.full || received-lastAction<50) continue;
                    lastAction=received;
                    input.post(()->{
                        if(!current(channel) || SystemClock.elapsedRealtime()-received>250 || !canTouch(id,false)) return;
                        android.media.AudioManager audio=getSystemService(android.media.AudioManager.class);
                        if(audio==null || audio.isVolumeFixed()) return;
                        try {
                            audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC,
                                    type==Wire.LOUDER?android.media.AudioManager.ADJUST_RAISE:
                                    android.media.AudioManager.ADJUST_LOWER,android.media.AudioManager.FLAG_SHOW_UI);
                        } catch(SecurityException denied) { /* Respect device volume policy. */ }
                    });
                    continue;
                }
                if (type<Wire.GESTURE || type>Wire.RECENTS) throw new IOException();
                float[] point=new float[4];
                int duration=1;
                if (type==Wire.GESTURE) {
                    if(usingPad) throw new IOException("mixed pointer protocols");
                    usingSingle=true;
                    for (int i=0; i<4; i++) {
                        float v=in.readFloat();
                        if (!Wire.valid(v)) throw new IOException();
                        point[i]=v*((i%2==0 ? g.w : g.h)-1);
                    }
                    duration=in.readInt();
                    if (duration<1 || duration>1500) throw new IOException();
                }
                long now=SystemClock.elapsedRealtime();
                if (now-lastAction<25 || g.id!=id) continue;
                lastAction=now;
                boolean tap=point[0]==point[2] && point[1]==point[3];
                int ms=tap && duration<350 ? 12 : (tap?duration:Math.min(duration,120));
                input.post(() -> { if (current(channel)) TouchService.apply(this,id,type,point[0],point[1],point[2],point[3],ms); });
            }
        } catch (IOException ignored) {}
        finally { Wire.close(channel); }
    }

    String description() {
        Encoder encoder=stream;
        String status=!soundEnabled()?"ปิดเสียงเครื่อง":waiting() || selecting() || encoder==null?
                "ส่งเสียงเมื่อเชื่อมต่อ":encoder.soundStatus();
        if(thermalStatus>=PowerManager.THERMAL_STATUS_MODERATE)
            status+="\nAndroid แจ้งว่าเครื่องกำลังร้อน";
        return session.remote +
            (session.control ? "  •  ดูและควบคุม" : "  •  ดูอย่างเดียว")+"\n"+status+
            (encoder==null?"":"\nรอคิวส่งภาพนานสุด  "+encoder.queueDelayMs()+" ms");
    }

    void finish() {
        if (!active.getAndSet(false)) return;
        Encoder encoder=stream;
        if(encoder!=null) encoder.stopSound();
        pointer.release();
        if (remembered) session.devices.disconnected(session.slot);
        live=null;
        main.removeCallbacksAndMessages(null);
        input.removeCallbacksAndMessages(null);
        session.close();
        if (manager!=null) manager.unregisterDisplayListener(listener);
        try { unregisterReceiver(screenOff); } catch (IllegalArgumentException ignored) {}
        if (display!=null) display.release();
        if (projection!=null) projection.stop();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onTaskRemoved(Intent root) { finish(); }
    @Override public void onDestroy() { finish(); super.onDestroy(); }
    @Override public IBinder onBind(Intent i) { return null; }
}

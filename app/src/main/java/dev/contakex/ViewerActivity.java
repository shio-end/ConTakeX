package dev.contakex;

import android.os.*;
import android.content.Intent;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.Locale;


public final class ViewerActivity extends Ui implements SurfaceHolder.Callback {
    // Hand off the typed code in memory only, never in Intent extras or saved state.
    private static String pendingCode;
    private String code,slot;
    private Devices devices;
    private boolean remembered,liveTouch,remote;
    private volatile boolean usingSaved;
    private float lastX,lastY;
    private long movedAt;

    static void launch(MainActivity owner,String host,String typed,int quality) {
        pendingCode=typed;
        owner.startActivity(new Intent(owner,ViewerActivity.class).putExtra("ip",host).putExtra("quality",quality));
    }

    static void resumeTrusted(MainActivity owner,String host,int quality) {
        pendingCode="";
        owner.startActivity(new Intent(owner,ViewerActivity.class).putExtra("ip",host)
            .putExtra("quality",quality).putExtra("remote",true));
    }

    private final Socket socket=new Socket();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final InputPump writer=new InputPump();
    private long roundTrip=-1;
    private boolean timing;
    private android.app.Dialog picker;
    private volatile boolean selected;
    private void selectStream(StreamSpec.Source source) {
        if (closed) return;
        mode.setText("ตั้งค่าภาพ");
        message.setText("เลือกคุณภาพภายใน 2 นาที");
        picker=VideoPanel.show(this,source,devices.video(),spec->{
            if (closed) return;
            devices.saveVideo(spec);
            selected=true;
            message.setText("กำลังเริ่มรับภาพ…");
            send(spec::write);
        },()->end(null));
    }
    private TextView message, info, mode;
    private FrameLayout container;
    private LinearLayout actions,stage;
    private SurfaceView video;
    private View contact;
    private Tunnel tunnel;
    private Wire peer;
    private int width,height,generation;
    private boolean control, started;
    private volatile boolean closed;
    private volatile long lastData;
    private float startX,startY;
    private int gestureId;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        safe();
        devices=new Devices(this);
        remote=getIntent().getBooleanExtra("remote",false);
        code=pendingCode; pendingCode=null;
        if (code==null) { end(null); return; }
        tunnel=Tunnel.current(this);
        if (tunnel==null) { end("เปิด Tailscale ก่อนเชื่อมต่อ"); return; }
        slot=Devices.slot(false,tunnel.ip.getHostAddress(),getIntent().getStringExtra("ip"));
        LinearLayout root=column(); root.setBackgroundColor(WHITE);
        LinearLayout top=add(root,row(),0);
        top.setPadding(dp(12),dp(4),dp(8),dp(4));
        mode=text("เชื่อมต่อ…",13,BLUE,true); top.addView(mode);
        info=text("",12,TEXT,false); info.setGravity(Gravity.CENTER);
        flex(top,info);
        TextView exit=button("จบ",0,()->end(null));
        surface(exit,0xffffe9ed,0,16); exit.setTextColor(RED); exit.setMinHeight(dp(48)); exit.setMinWidth(dp(56));
        top.addView(exit);
        container=new FrameLayout(this); container.setBackgroundColor(0xff030509);
        stage=column();
        root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        stage.addView(container,new LinearLayout.LayoutParams(-1,0,1));
        video=new SurfaceView(this);
        video.getHolder().addCallback(this);
        container.addView(video,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        contact=new View(this);
        contact.setBackground(box(0x50ff4552,0xffff5261,17));
        contact.setVisibility(View.INVISIBLE);
        contact.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        container.addView(contact,dp(34),dp(34));
        message=text("กำลังเชื่อมต่อผ่าน Tailscale…",17,TEXT,true);
        message.setGravity(Gravity.CENTER); message.setPadding(dp(20),0,dp(20),0);
        message.setBackgroundColor(BG);
        container.addView(message,-1,-1);
        actions=add(stage,row(),0);
        actions.setPadding(dp(4),dp(2),dp(4),dp(2));
        nav("ย้อนกลับ",Wire.BACK); nav("หน้าหลัก",Wire.HOME); nav("แอปล่าสุด",Wire.RECENTS);
        actions.setVisibility(View.GONE);
        arrange();
        container.addOnLayoutChangeListener((v,l,t,r,bottom,ol,ot,or,ob)->fit());
        video.setOnTouchListener(this::touch);
        show(root);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        if (stage!=null) arrange();
    }

    private void arrange() {
        boolean rail=tablet() && getResources().getConfiguration().orientation==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        stage.setOrientation(rail?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        actions.setOrientation(rail?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        actions.setLayoutParams(new LinearLayout.LayoutParams(rail?dp(72):-1,rail?-1:-2));
        container.setLayoutParams(new LinearLayout.LayoutParams(rail?0:-1,rail?-1:0,1));
        for (int i=0;i<actions.getChildCount();i++) {
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(rail?-1:0,dp(48),rail?0:1);
            lp.setMargins(dp(4),dp(rail?6:0),dp(4),dp(rail?6:0));
            actions.getChildAt(i).setLayoutParams(lp);
        }
    }

    private void nav(String title,int type) {
        Glyph.Kind icon=type==Wire.BACK ? Glyph.Kind.BACK : type==Wire.HOME ? Glyph.Kind.HOME : Glyph.Kind.RECENT;
        Glyph item=glyph(actions,icon,BLUE,23,48);
        item.setMinimumHeight(dp(48));
        surface(item,WHITE,0,15);
        item.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        item.setContentDescription(title);
        action(item,()->{
            int id=generation;
            if (control) send(out->{ out.writeByte(type); out.writeInt(id); });
        });
    }

    private void contactAt(float x,float y) {
        contact.animate().cancel();
        contact.setAlpha(1); contact.setVisibility(View.VISIBLE);
        contact.setTranslationX(video.getLeft()+x-dp(17));
        contact.setTranslationY(video.getTop()+y-dp(17));
    }

    private void fit() {
        if (width==0 || container.getWidth()==0 || container.getHeight()==0) return;
        float k=Math.min((float)container.getWidth()/width,(float)container.getHeight()/height);
        int w=Math.round(k*width), h=Math.round(k*height);
        if (video.getLayoutParams().width!=w || video.getLayoutParams().height!=h)
            video.setLayoutParams(new FrameLayout.LayoutParams(w,h,Gravity.CENTER));
    }

    private final Runnable held=new Runnable() {
        @Override public void run() {
            if (gestureId!=0 && generation==gestureId && !closed && liveTouch) {
                point(Wire.MOVE,lastX,lastY);
                main.postDelayed(this,120);
            }
        }
    };
    private void point(int action,float x,float y) {
        int id=gestureId;
        lastX=x; lastY=y;
        enqueue(action==Wire.MOVE,out->Wire.touch(out,action,id,x,y));
    }

    private void releaseFinger() {
        main.removeCallbacks(held);
        if (liveTouch && gestureId!=0 && !closed) point(Wire.UP,lastX,lastY);
        if (gestureId!=0) contact.animate().alpha(0).setDuration(110).start();
        gestureId=0;
    }

    private boolean touch(View v,MotionEvent e) {
        if (!control || closed || v.getWidth()<1 || v.getHeight()<1) return false;
        float x=Math.max(0,Math.min(1,e.getX()/v.getWidth()));
        float y=Math.max(0,Math.min(1,e.getY()/v.getHeight()));
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                releaseFinger();
                gestureId=generation; startX=x; startY=y;
                if (liveTouch) {
                    v.requestUnbufferedDispatch(e);
                    point(Wire.DOWN,x,y);
                    movedAt=e.getEventTime();
                    main.postDelayed(held,120);
                }
                contactAt(e.getX(),e.getY());
                break;
            case MotionEvent.ACTION_MOVE:
                if (gestureId!=0) {
                    contact.setTranslationX(video.getLeft()+e.getX()-dp(17));
                    contact.setTranslationY(video.getTop()+e.getY()-dp(17));
                }
                if (liveTouch && gestureId==generation && e.getEventTime()-movedAt>=8) {
                    movedAt=e.getEventTime();
                    point(Wire.MOVE,x,y);
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                releaseFinger(); break;
            case MotionEvent.ACTION_UP:
                if (gestureId!=generation) break;
                if (liveTouch) {
                    lastX=x; lastY=y; releaseFinger(); break;
                }
                // Original hosts accept only complete gestures.
                int id=gestureId; releaseFinger();
                float a=startX,b=startY;
                boolean tap=Math.hypot((x-a)*v.getWidth(),(y-b)*v.getHeight())<dp(6);
                int duration=(int)Math.min(1500,e.getEventTime()-e.getDownTime());
                int ms=tap ? (duration<350?12:duration) : Math.max(30,Math.min(120,duration));
                send(out->{
                    out.writeByte(Wire.GESTURE); out.writeInt(id);
                    out.writeFloat(a); out.writeFloat(b);
                    out.writeFloat(tap?a:x); out.writeFloat(tap?b:y); out.writeInt(ms);
                });
                break;
        }
        return true;
    }

    private void send(InputPump.Command command) { enqueue(false,command); }
    private void enqueue(boolean move,InputPump.Command command) {
        if (!closed && !writer.offer(move,SystemClock.elapsedRealtime(),command))
            end("คำสั่งค้างมากเกินไป กรุณาเชื่อมต่อใหม่");
    }
    private void writeInput() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        try {
            while (writer.awaitWork()) writer.flush(peer.out,SystemClock.elapsedRealtime());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            if (!closed) main.post(()->end("ส่งคำสั่งไม่ได้ กรุณาเชื่อมต่อใหม่"));
            Wire.close(socket);
        }
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        if (started || closed) return;
        started=true;
        lastData=SystemClock.elapsedRealtime();
        main.post(monitor);
        new Thread(()->receive(holder.getSurface()),"video").start();
    }
    @Override public void surfaceChanged(SurfaceHolder holder,int format,int w,int h) {}
    @Override public void surfaceDestroyed(SurfaceHolder holder) { end(null); }

    private final Runnable monitor=new Runnable() {
        @Override public void run() {
            if (closed) return;
            if (!tunnel.alive(ViewerActivity.this)) { end("VPN หลุด"); return; }
            if (remote && devices.approval(slot)==null) { end("สิทธิ์อุปกรณ์หมดอายุ"); return; }
            if (usingSaved && !remembered && !devices.has(slot)) { end("รหัสหมดอายุ กรุณาจับคู่ใหม่"); return; }
            if (generation>0 && SystemClock.elapsedRealtime()-lastData>12000) { end("ขาดการเชื่อมต่อ"); return; }
            main.postDelayed(this,750);
        }
    };

    private void receive(Surface surface) {
        Decoder decoder=null;
        String issue="ตรวจ Tailscale, IP และรหัสจับคู่ แล้วอัปเดตแอปทั้งสองเครื่อง";
        try {
            if (remote) issue="ให้เครื่องแชร์เปิดโหมดนอกบ้านก่อน แล้วลองใหม่อีกครั้ง";
            tunnel.connect(socket,getIntent().getStringExtra("ip"));
            socket.setSoTimeout(8000);
            int quality=getIntent().getIntExtra("quality",0);
            if (closed) return;
            String submitted=null;
            boolean rememberedCode=false;
            if (remote) {
                issue="เชื่อมซ้ำไม่ได้ ตรวจว่าเครื่องแชร์เปิดรอนอกบ้านอยู่และสิทธิ์ยังไม่หมดอายุ";
                Approval permission=devices.approval(slot);
                if (permission==null) return;
                peer=new Wire(Identity.load().authenticate(socket,permission.peer,false));
                peer.options=true; peer.resume(quality);
                socket.setSoTimeout(12000);
                main.post(()->message.setText("ยืนยันอุปกรณ์แล้ว กำลังรับภาพ…"));
            } else {
                peer=new Wire(socket);
                String typed=code; code=null;
                if (typed==null) return;
                rememberedCode=typed.isEmpty();
                usingSaved=rememberedCode;
                submitted=rememberedCode ? devices.recall(slot) : typed;
                typed=null;
                if (submitted==null) { issue="รหัสหมดอายุ กรอกรหัสใหม่จากเครื่องแชร์"; return; }
                if (rememberedCode) issue="ใช้รหัสเดิมไม่ได้ กรอกรหัสใหม่จากเครื่องแชร์";
                byte[] fingerprint=null;
                try { fingerprint=Identity.load().fingerprint; } catch (Exception unavailable) {}
                peer.options=true; peer.hello(submitted,quality,fingerprint);
                if (peer.in.readUnsignedByte()!=Wire.WAIT) throw new IOException();
                socket.setSoTimeout(Retention.waitTimeout(devices.minutes()));
                issue="เครื่องแชร์ไม่ได้อนุญาต หรือหมดเวลา";
                String label=fingerprint==null?"":"\n\nรหัสประจำเครื่อง\n"+MutualTls.label(fingerprint);
                main.post(()->message.setText("รออนุญาตจากเครื่องแชร์\n\nIP เครื่องนี้  "+tunnel.ip.getHostAddress()+label));
            }
            new Thread(this::writeInput,"input").start();
            boolean sawOffer=false;
            boolean firstPicture=!remote;
            Approval enrollment=null;
            long check=SystemClock.elapsedRealtime();
            while (!closed) {
                int type=peer.in.readUnsignedByte();
                lastData=SystemClock.elapsedRealtime();
                if (type==Wire.SCREEN && decoder==null && !sawOffer) {
                    sawOffer=true;
                    StreamSpec.Source source=peer.readScreen();
                    peer.socket.setSoTimeout(Wire.CHOICE_TIMEOUT+10000);
                    issue="หมดเวลาเลือกภาพ หรือเครื่องแชร์หยุดการเชื่อมต่อ";
                    main.post(()->selectStream(source));
                } else if (type==Wire.TRUST && !sawOffer && firstPicture && enrollment==null && decoder==null) {
                    byte[] hostPin=new byte[32];
                    peer.in.readFully(hostPin);
                    boolean access=peer.in.readBoolean();
                    long ends=peer.in.readLong();
                    long remaining=ends-System.currentTimeMillis();
                    if (remaining>0 && remaining<=368L*86400000) enrollment=new Approval(hostPin,access,ends);
                } else if (type==Wire.FORMAT) {
                    peer.socket.setSoTimeout(12000);
                    int id=peer.in.readInt(), w=peer.in.readInt(), h=peer.in.readInt();
                    int features=peer.in.readUnsignedByte();
                    if (!sawOffer || !selected) throw new IOException();
                    int targetFps=peer.in.readInt(), kbps=peer.in.readInt();
                    if (targetFps<1 || targetFps>StreamSpec.MAX_FPS || kbps<500 || kbps>StreamSpec.MAX_KBPS)
                        throw new IOException();
                    timing=(features & Wire.TIMING)!=0;
                    Approval rights=remote?devices.approval(slot):null;
                    boolean canControl=(features & Wire.CONTROL)!=0 && (!remote || (rights!=null && rights.control));
                    if (id<1 || w<16 || h<16 || w>StreamSpec.MAX_LONG || h>StreamSpec.MAX_LONG || Math.min(w,h)>StreamSpec.MAX_SHORT) throw new IOException();
                    if (decoder!=null) { decoder.close(); decoder=null; }
                    issue="เปิดวิดีโอไม่ได้ ลองลดคุณภาพแล้วจับคู่ใหม่";
                    decoder=new Decoder(surface,w,h);
                    issue="สิ้นสุดการแชร์หรือการเชื่อมต่อขาดหาย";
                    main.post(()->{
                        releaseFinger();
                        generation=id; width=w; height=h; control=canControl;
                        liveTouch=control && (features & Wire.LIVE_TOUCH)!=0;
                        actions.setVisibility(control?View.VISIBLE:View.GONE);
                        String target=w+" × "+h+"  ·  "+targetFps+" fps  ·  "+StreamSpec.mbps(kbps)+" Mbps";
                        info.setText(target);
                        info.setOnClickListener(v->toast("ค่าที่ตัวเข้ารหัสเลือก  "+target));
                        mode.setText(control?"●  ควบคุม":"●  ดูจอ");
                        message.setVisibility(View.GONE); fit();
                    });
                } else if (type==Wire.PING && decoder!=null) {
                    long time=peer.in.readLong();
                    long start=SystemClock.elapsedRealtime();
                    boolean measure=timing;
                    writer.pong(out->{
                        out.writeByte(Wire.PONG); out.writeLong(time);
                        if (measure) { out.writeByte(Wire.PROBE); out.writeLong(start); }
                    });
                } else if (type==Wire.PROBE && timing && decoder!=null) {
                    long sent=peer.in.readLong();
                    long delta=SystemClock.elapsedRealtime()-sent;
                    if (delta>=0 && delta<=12000) roundTrip=delta;
                } else if (type==Wire.VIDEO && decoder!=null) {
                    int seq=peer.in.readInt();
                    decoder.read(peer.in);
                    if (firstPicture && seq>=2) {
                        if (rememberedCode && !devices.has(slot)) { issue="รหัสหมดอายุ กรุณาจับคู่ใหม่"; return; }
                        firstPicture=false;
                        String accepted=submitted;
                        Approval saved=enrollment;
                        submitted=null;
                        main.post(()->{
                            if (closed) return;
                            remembered=true;
                            code=null;
                            if (saved!=null && saved.expires>System.currentTimeMillis()) {
                                devices.approve(slot,saved);
                                toast("เชื่อมซ้ำได้ระหว่างเปิดรอ ถึง "+saved.date());
                            }
                            if (!devices.connected(slot,accepted)) toast("บันทึกได้เฉพาะ IP ของเครื่องนี้");
                        });
                    }
                    writer.ack(seq);
                    long now=SystemClock.elapsedRealtime();
                    if (now-check>=1000) {
                        int fps=Math.round(1000f*decoder.rendered()/(now-check));
                        check=now;
                        String suffix=roundTrip<0?"":"  ·  "+roundTrip+" ms";
                        main.post(()->info.setText(String.format(Locale.US,"%d×%d  ·  %d fps",width,height,fps)+suffix));
                    }
                } else throw new IOException();
            }
        } catch (Exception e) {
            if (!closed) android.util.Log.i("ConTakeX","Session ended: "+e.getClass().getSimpleName());
        } finally {
            String reason=issue;
            main.post(()->end(reason));
            if (decoder!=null) decoder.close();
        }
    }

    private void end(String reason) {
        if (closed) return;
        closed=true;
        if (picker!=null) picker.dismiss();
        code=null;
        if (remembered) devices.disconnected(slot);
        main.removeCallbacks(held);
        main.removeCallbacks(monitor);
        writer.close();
        Wire.close(socket);
        if (reason!=null) toast(reason);
        finish();
    }
    @Override protected void onPause() { releaseFinger(); super.onPause(); }
    @Override protected void onStop() { end(null); super.onStop(); }
    @Override protected void onDestroy() { end(null); super.onDestroy(); }
}

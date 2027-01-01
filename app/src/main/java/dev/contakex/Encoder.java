package dev.contakex;

import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.os.SystemClock;
import java.io.*;

/** In-memory live recorder. Multiplex AVC, optional device playback and responses on one VPN socket. */
final class Encoder implements AutoCloseable {
    private final VideoFlow flow;
    private final Wire peer;
    private final ShareService host;
    private final VirtualDisplay display;
    private final CastQueue queue=new CastQueue();
    private final CastStats stats=new CastStats(SystemClock.elapsedRealtime());
    private ScreenEncoder codec;
    private volatile PlaybackSource sound;
    private volatile boolean subscribed,declined;
    private final LiveAudio.Block audioPacket=new LiveAudio.Block();
    private boolean audioEndSent;
    private long previousPts;
    private volatile int activeRate;
    private volatile int queueDelayMs;
    private volatile StreamRecovery recovery;
    private volatile boolean optedIn,lightCapture;
    void subscribeRecovery() { optedIn=true; wakeWriter(); }
    boolean recoveryEnabled() { return optedIn; }
    boolean lightCapture() { return lightCapture; }
    void inputAt(long now) {
        StreamRecovery r=recovery;
        if(r!=null) r.input(now);
    }
    void feedback(int action,long now) {
        StreamRecovery r=recovery;
        if(r!=null) r.feedback(action,host.thermal(),now);
    }

    private boolean compact;
    void listen(boolean small) {
        if(subscribed) return;
        compact=small; subscribed=true; wakeWriter();
    }
    void leaveSound() { declined=true; stopSound(); }
    private boolean mayRecord() { return !declined && host.soundAllowed(peer); }
    void stopSound() {
        PlaybackSource src=sound;
        if(src!=null) src.close();
        wakeWriter();
    }
    String soundStatus() {
        PlaybackSource src=sound;
        if(declined) return "เครื่องดูหยุดรับเสียง";
        if(src==null) return "รอเครื่องดูรับเสียง";
        if(src.failed || src.ended) return "รับเสียงเครื่องไม่ได้";
        return src.recording?"กำลังส่งเสียงเครื่อง":"กำลังเตรียมเสียง";
    }
    private void startSound() {
        if(sound==null && subscribed && mayRecord()) {
            PlaybackSource src=new PlaybackSource(host.projection(),this::mayRecord,this::wakeWriter);
            sound=src;
            src.start();
        }
    }
    private boolean writeSound() throws IOException {
        if(!subscribed || declined || audioEndSent) return false;
        PlaybackSource src=sound;
        if(!host.soundAllowed(peer) || (src!=null && src.ended)) {
            audioEndSent=true;
            peer.out.writeByte(Wire.SOUND_END);
            peer.out.writeBoolean(src!=null && src.failed);
            return true;
        }
        if(src==null) return false;
        boolean any=false;
        // Bound each burst so a backlog cannot starve video or acknowledgement packets.
        for(int i=0;i<4 && src.poll(audioPacket);i++) {
            if(!mayRecord()) break;
            if(LiveAudio.now()-audioPacket.pts>LiveAudio.MAX_AGE) continue;
            audioPacket.write(peer.out,compact); any=true;
        }
        return any;
    }

    Encoder(VirtualDisplay display,Wire peer,ShareService host,VideoFlow flow) {
        this.display=display; this.flow=flow; this.peer=peer; this.host=host;
    }
    private void configure(ShareService.Geometry g,int dpi,StreamSpec choice,boolean control) throws IOException {
        if(codec!=null) { codec.close(); codec=null; }
        codec=ScreenEncoder.open(display,g.w,g.h,dpi,host.refreshHz(),choice,!peer.options,false);
        activeRate=codec.rate;
        lightCapture=codec.fps<=30 || !codec.hardware;
        recovery.opened(SystemClock.elapsedRealtime(),codec.fps);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        DataOutputStream header=new DataOutputStream(bytes);
        header.writeByte(Wire.FORMAT); header.writeInt(g.id);
        header.writeInt(codec.width); header.writeInt(codec.height);
        int features=control && g.full?Wire.CONTROL|Wire.LIVE_TOUCH|Wire.TIMING:0;
        if(peer.options) features|=Wire.METRICS;
        if(peer.options && control && g.full) features|=Wire.MULTI|Wire.VOLUME;
        if(peer.options && host.soundAllowed(peer)) features|=Wire.PLAYBACK|Wire.COMPACT;
        header.writeByte(features);
        if(peer.options) {
            header.writeInt(codec.fps); header.writeInt(codec.ceiling/1000);
        }
        CastQueue.Packet format=queue.acquire(bytes.size());
        System.arraycopy(bytes.toByteArray(),0,format.data,0,bytes.size());
        format.level=recovery.level();
        queue.format(format);
    }

    int queueDelayMs() { return queueDelayMs; }

    void wakeWriter() { queue.wake(); }
    private void send() {
        long ping=-1000,bufferCheck=-1000;
        int buffer=0,maxWait=0,level=0;
        boolean announce=true;
        boolean ready=false;
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT);
        try {
            while(queue.active() && host.current(peer)) {
                long now=SystemClock.elapsedRealtime();
                if(ready) {
                    if(now-bufferCheck>=250) {
                        int requested=flow.socketBytes(activeRate);
                        if(Math.abs(requested-buffer)>buffer/5) {
                            try { peer.socket.setSendBufferSize(requested); }
                            catch(java.net.SocketException ignored) { /* Keep OS defaults. */ }
                            buffer=requested;
                        }
                        bufferCheck=now;
                    }
                    boolean flush=false;
                    if(announce && optedIn) {
                        peer.out.writeByte(Wire.RECOVERY);
                        peer.out.writeByte(level);
                        announce=false; flush=true;
                    }
                    long[] tap=flow.takeTap();
                    if(tap!=null) {
                        peer.out.writeByte(Wire.TOUCH_ACK); peer.out.writeLong(tap[0]);
                        peer.out.writeInt((int)tap[1]); peer.out.writeBoolean(tap[2]==1);
                        flush=true;
                    }
                    long stamp=flow.takeProbe();
                    if(stamp>=0) {
                        peer.out.writeByte(Wire.PROBE); peer.out.writeLong(stamp); flush=true;
                    }
                    if(now-ping>=1000) {
                        ping=now;
                        peer.out.writeByte(Wire.PING); peer.out.writeLong(now); flush=true;
                    }
                    CastStats.Snapshot report=stats.sample(now);
                    if(report!=null) {
                        queueDelayMs=maxWait; maxWait=0;
                        if(peer.options) recovery.sample(report,host.thermal(),now);
                        if(flow.reports) { report.write(peer.out); flush=true; }
                    }
                    if(writeSound()) flush=true;
                    if(flush) peer.out.flush();
                }
                CastQueue.Packet packet=queue.take(100);
                if(packet==null) continue;
                if(!host.current(peer)) break;
                long started=SystemClock.elapsedRealtime();
                if(packet.header) {
                    ready=true; announce=true; level=packet.level;
                    peer.out.write(packet.data,0,packet.count);
                } else peer.writeVideo(flow.mark(started,packet.config?0:packet.count),packet.flags,packet.pts,packet.data,packet.count);
                peer.out.flush();
                if(!packet.header && !packet.config) {
                    maxWait=Math.max(maxWait,(int)(started-packet.queuedAt));
                    long elapsed=SystemClock.elapsedRealtime()-started;
                    flow.wrote(elapsed,queue.depth());
                    stats.sent(elapsed);
                }
                queue.recycle(packet);
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        catch (IOException ignored) {}
        finally { queue.close(); Wire.close(peer); }
    }

    void stream(Lobby session,int dpi,StreamSpec choice) throws IOException {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT);
        int generation=0;
        recovery=new StreamRecovery(choice,peer.options?host.thermal():0,SystemClock.elapsedRealtime());
        MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        new Thread(this::send,"cast-writer").start();
        while(host.current(peer) && queue.active()) {
            ShareService.Geometry g=host.screen;
            // Rotation and captured-content callbacks can arrive separately. Avoid opening
            // and immediately destroying a second encoder for the intermediate size.
            if(generation!=0 && g.id!=generation && !g.full) {
                SystemClock.sleep(60);
                if(!host.current(peer)) break;
                g=host.screen;
            }
            int action=peer.options?recovery.poll(SystemClock.elapsedRealtime()):StreamRecovery.NONE;
            if(g.id!=generation || action==StreamRecovery.REOPEN) {
                generation=g.id;
                configure(g,dpi,recovery.choice(),session.control);
            } else if(action==StreamRecovery.KEYFRAME) codec.requestKey();
            startSound();
            codec.adjust(flow,SystemClock.elapsedRealtime());
            activeRate=codec.rate;
            int index=codec.next(info);
            if(index<0) continue;
            try {
                if(info.size==0) continue;
                int flags=info.flags & (MediaCodec.BUFFER_FLAG_CODEC_CONFIG|MediaCodec.BUFFER_FLAG_KEY_FRAME);
                boolean config=(flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0;
                boolean key=(flags&MediaCodec.BUFFER_FLAG_KEY_FRAME)!=0;
                long now=SystemClock.elapsedRealtime();
                if(!config) {
                    stats.encoded(codec.hardware,codec.rate);
                    recovery.picture(now,LiveAudio.now()-info.presentationTimeUs);
                }
                if(!flow.transmit(now,config,key)) { stats.drop(1); continue; }
                CastQueue.Packet p=queue.acquire(Wire.length(info.size));
                p.config=config; p.flags=flags; p.pts=info.presentationTimeUs;
                // Some vendors rebase codec PTS. Align both live tracks to the sender's monotonic clock.
                if(!config) {
                    long ready=LiveAudio.now();
                    if(p.pts>ready+20000 || p.pts<ready-500000) p.pts=ready;
                    p.pts=previousPts=Math.max(previousPts+1,p.pts);
                }
                codec.copy(index,p.data,p.count);
                stats.drop(queue.offer(p,key,flow,now));
            } finally { codec.release(index); }
        }
    }
    @Override public void close() {
        stopSound();
        queue.close();
        if(codec!=null) codec.close();
    }
}

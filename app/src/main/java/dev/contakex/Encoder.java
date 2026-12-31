package dev.contakex;

import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.os.SystemClock;
import java.io.*;

final class Encoder implements AutoCloseable {
    private final VideoFlow flow;
    private final Wire peer;
    private final ShareService host;
    private final VirtualDisplay display;
    private final CastQueue queue=new CastQueue();
    private final CastStats stats=new CastStats(SystemClock.elapsedRealtime());
    private ScreenEncoder codec;

    Encoder(VirtualDisplay display,Wire peer,ShareService host,VideoFlow flow) {
        this.display=display; this.flow=flow; this.peer=peer; this.host=host;
    }
    private void configure(ShareService.Geometry g,int dpi,StreamSpec choice,boolean control) throws IOException {
        if(codec!=null) { codec.close(); codec=null; }
        codec=ScreenEncoder.open(display,g.w,g.h,dpi,host.refreshHz(),choice,!peer.options);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        DataOutputStream header=new DataOutputStream(bytes);
        header.writeByte(Wire.FORMAT); header.writeInt(g.id);
        header.writeInt(codec.width); header.writeInt(codec.height);
        int features=control && g.full?Wire.CONTROL|Wire.LIVE_TOUCH|Wire.TIMING:0;
        if(peer.options) features|=Wire.METRICS;
        header.writeByte(features);
        if(peer.options) {
            header.writeInt(codec.fps); header.writeInt(codec.ceiling/1000);
        }
        CastQueue.Packet format=queue.acquire(bytes.size());
        System.arraycopy(bytes.toByteArray(),0,format.data,0,bytes.size());
        queue.format(format);
    }

    void wakeWriter() { queue.wake(); }
    private void send() {
        long ping=-1000;
        boolean ready=false;
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        try {
            while(queue.active() && host.current(peer)) {
                long now=SystemClock.elapsedRealtime();
                if(ready) {
                    boolean flush=false;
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
                    if(report!=null && flow.reports) { report.write(peer.out); flush=true; }
                    if(flush) peer.out.flush();
                }
                CastQueue.Packet packet=queue.take(100);
                if(packet==null) continue;
                if(!host.current(peer)) break;
                long started=SystemClock.elapsedRealtime();
                if(packet.header) ready=true;
                else {
                    peer.out.writeByte(Wire.VIDEO);
                    peer.out.writeInt(flow.mark(started));
                    peer.out.writeInt(packet.flags);
                    peer.out.writeLong(packet.pts);
                    peer.out.writeInt(packet.count);
                }
                peer.out.write(packet.data,0,packet.count); peer.out.flush();
                if(!packet.header && !packet.config) stats.sent(SystemClock.elapsedRealtime()-started);
                queue.recycle(packet);
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        catch (IOException ignored) {}
        finally { queue.close(); Wire.close(peer); }
    }

    void stream(Lobby session,int dpi,StreamSpec choice) throws IOException {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        peer.socket.setSendBufferSize((choice.mode==Wire.FAST?40:96)*1024);
        int generation=0;
        MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        new Thread(this::send,"cast-writer").start();
        while(host.current(peer) && queue.active()) {
            ShareService.Geometry g=host.screen;
            if(g.id!=generation) {
                generation=g.id;
                configure(g,dpi,choice,session.control);
            }
            codec.adjust(flow,SystemClock.elapsedRealtime());
            int index=codec.next(info);
            if(index<0) continue;
            try {
                if(info.size==0) continue;
                int flags=info.flags & (MediaCodec.BUFFER_FLAG_CODEC_CONFIG|MediaCodec.BUFFER_FLAG_KEY_FRAME);
                boolean config=(flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0;
                boolean key=(flags&MediaCodec.BUFFER_FLAG_KEY_FRAME)!=0;
                if(!config) stats.encoded(codec.hardware,codec.rate);
                long now=SystemClock.elapsedRealtime();
                if(!flow.transmit(now,config,key)) { stats.drop(1); continue; }
                CastQueue.Packet p=queue.acquire(Wire.length(info.size));
                p.config=config; p.flags=flags; p.pts=info.presentationTimeUs;
                codec.copy(index,p.data,p.count);
                stats.drop(queue.offer(p,key,flow,now));
            } finally { codec.release(index); }
        }
    }
    @Override public void close() {
        queue.close();
        if(codec!=null) codec.close();
    }
}

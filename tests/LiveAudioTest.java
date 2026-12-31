package dev.contakex;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

public final class LiveAudioTest {
    private static int checks;
    private static void check(boolean ok) {
        if(!ok) throw new AssertionError("Sound check "+checks);
        checks++;
    }
    static void framing() throws Exception {
        LiveAudio.Block out=new LiveAudio.Block(), in=new LiveAudio.Block();
        Arrays.fill(in.pcm,(byte)1);
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        DataOutputStream d=new DataOutputStream(buf);
        out.pts=20000; out.write(d);
        check(buf.size()==11);
        DataInputStream r=new DataInputStream(new ByteArrayInputStream(buf.toByteArray()));
        check(r.readUnsignedByte()==Wire.SOUND);
        in.read(r); check(in.silent() && in.pts==20000);
        for(int n:new int[]{1,LiveAudio.BYTES-1,LiveAudio.BYTES,65535,-1}) {
            buf.reset();
            d.writeLong(n==-1?-1:50000); d.writeShort(n==-1?0:n);
            try { in.read(new DataInputStream(new ByteArrayInputStream(buf.toByteArray())));
                throw new AssertionError("invalid PCM accepted"); }
            catch(IOException expected) { checks++; }
        }
    }
    static void backlog() throws Exception {
        LiveAudio pipe=new LiveAudio();
        LiveAudio.Block b=new LiveAudio.Block(),out=new LiveAudio.Block();
        for(int i=0;i<12;i++) {
            b.pts=i*10000; b.pcm[0]=(byte)i; pipe.push(b,b.pts);
        }
        check(pipe.poll(out,110000) && out.pts==40000 && out.pcm[0]==4);
        check(pipe.poll(out,175000) && out.pts==100000);
        check(!pipe.poll(out,191000));
        pipe.close(); pipe.push(b,200000);
        check(!pipe.poll(out,200000) && !pipe.await(out));
    }
    static void sync() {
        long now=10000000, pts=1250000;
        LiveAudio.Sync timing=new LiveAudio.Sync();
        check(timing.delay(pts,now,0)==0);
        timing.displayed(pts,now);
        check(timing.delay(pts+50000,now+10000,20000)==20000);
        check(timing.delay(pts+150000,now+10000,10000)==30000);
        check(timing.delay(pts-95000,now+15000,15000)<0);
        check(timing.delay(pts+500000,now+1000000,0)==0);
        check(timing.delay(100000000,now,0)==0);
        check(LiveAudio.timestamp(now,480,960,now,0)==now-10000);
        check(LiveAudio.timestamp(now,0,0,0,0)==now-10000);
        check(LiveAudio.timestamp(now,0,0,now-500000,0)==now-10000);
        check(LiveAudio.timestamp(now,0,0,0,now-18000)==now-8000);
    }
    static void multiplex() throws Exception {
        // Interleave synthetic stereo samples with video payloads, entirely in memory and over loopback.
        try(ServerSocket server=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
            Wire viewer=new Wire(new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort()));
            Wire host=new Wire(server.accept())) {
            viewer.socket.setSoTimeout(4000); host.socket.setSoTimeout(4000);
            viewer.out.writeByte(Wire.SUBSCRIBE);
            viewer.out.writeByte(Wire.LISTEN); viewer.out.flush();
            check(host.in.readUnsignedByte()==Wire.SUBSCRIBE && host.in.readUnsignedByte()==Wire.LISTEN);
            FutureTask<Void> writer=new FutureTask<>(()->{
                LiveAudio.Block block=new LiveAudio.Block();
                for(int i=1;i<=200;i++) {
                    block.pts=i*10000L;
                    new Random(i).nextBytes(block.pcm);
                    block.write(host.out);
                    if(i%2==0) {
                        host.out.writeByte(Wire.VIDEO); host.out.writeInt(i);
                        host.out.writeInt(0); host.out.writeLong(block.pts);
                        host.out.writeInt(3); host.out.write(new byte[]{1,2,3});
                    }
                    host.out.flush();
                }
                host.out.writeByte(Wire.SOUND_END); host.out.writeBoolean(false);
                host.out.writeByte(Wire.PING); host.out.writeLong(500L); host.out.flush();
                return null;
            });
            new Thread(writer).start();
            LiveAudio.Block sample=new LiveAudio.Block();
            byte[] expected=new byte[LiveAudio.BYTES];
            for(int i=1;i<=200;i++) {
                check(viewer.in.readUnsignedByte()==Wire.SOUND);
                sample.read(viewer.in); new Random(i).nextBytes(expected);
                check(Arrays.equals(sample.pcm,expected) && sample.pts==i*10000L);
                if(i%2==0) {
                    check(viewer.in.readUnsignedByte()==Wire.VIDEO && viewer.in.readInt()==i);
                    check(viewer.in.readInt()==0 && viewer.in.readLong()==sample.pts);
                    check(viewer.in.readInt()==3 && viewer.in.readUnsignedShort()==258 && viewer.in.readUnsignedByte()==3);
                }
            }
            check(viewer.in.readUnsignedByte()==Wire.SOUND_END && !viewer.in.readBoolean());
            check(viewer.in.readUnsignedByte()==Wire.PING && viewer.in.readLong()==500);
            writer.get(3,TimeUnit.SECONDS);
        }
    }
    public static void main(String[] args) throws Exception {
        framing(); sync(); backlog(); multiplex();
        System.out.println(checks+" playback, timing and multiplexing checks passed");
    }
}

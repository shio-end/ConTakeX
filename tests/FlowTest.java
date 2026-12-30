package dev.contakex;

import java.util.ArrayDeque;
import java.util.concurrent.*;
import java.io.*;
import java.net.*;

/** Deterministic stress cases. These model ACK timing, not handset performance. */
public final class FlowTest {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static void slowLink() {
        VideoFlow video=new VideoFlow();
        ArrayDeque<long[]> pending=new ArrayDeque<>();
        long lastByte=0;
        int rate=2400000, dropped=0, shownAfter=0;
        boolean needKey=true, request=true;
        for (long now=0;now<12000;now+=16) {
            while (!pending.isEmpty() && pending.peekFirst()[0]<=now) {
                long[] sample=pending.removeFirst();
                video.ack((int)sample[1],now);
            }
            int capacity=now<2000||now>=6000?6000:850;
            request|=video.needKey(now);
            rate=video.bitrate(now,rate,4800000);
            check(rate<=4800000 && rate>=600000);
            boolean key=request || now%1008==0; request=false;
            if (!video.transmit(now,false,key)) { dropped++; needKey=true; continue; }
            check(!needKey || key);
            needKey=false;
            lastByte=Math.max(now,lastByte)+Math.max(1,rate*(key?3:1)/60/capacity);
            pending.addLast(new long[]{lastByte+65,video.mark(now)});
            if(now>=8000) shownAfter++;
        }
        check(dropped>0 && shownAfter>=220 && !needKey && rate>1000000);
    }

    static void writer() throws Exception {
        InputPump p=new InputPump();
        try (ServerSocket listener=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
             Wire viewer=new Wire(new Socket(InetAddress.getLoopbackAddress(),listener.getLocalPort()));
             Wire host=new Wire(listener.accept())) {
            host.socket.setSoTimeout(2500);
            FutureTask<Boolean> thread=new FutureTask<>(()->{
                while(p.awaitWork()) p.flush(viewer.out,100);
                return true;
            });
            new Thread(thread).start();
            try {
                for(int i=0;i<64;i++) {
                    final int id=i+1;
                    check(p.offer(false,99,out->Wire.touch(out,Wire.DOWN,id,.5f,.6f)));
                    check(p.offer(false,100,out->Wire.touch(out,Wire.UP,id,.5f,.6f)));
                    for(int expected:new int[]{Wire.DOWN,Wire.UP}) {
                        check(host.in.readUnsignedByte()==expected && host.in.readInt()==id);
                        check(host.in.readFloat()==.5f && host.in.readFloat()==.6f);
                    }
                }
                p.pong(out->{out.writeByte(Wire.PONG);out.writeLong(4);
                        out.writeByte(Wire.PROBE);out.writeLong(7);});
                check(host.in.readUnsignedByte()==Wire.PONG && host.in.readLong()==4);
                check(host.in.readUnsignedByte()==Wire.PROBE && host.in.readLong()==7);
            } finally { p.close(); }
            check(thread.get(2,TimeUnit.SECONDS));
        }
    }
    public static void main(String[] args) throws Exception {
        slowLink(); writer();
        System.out.println("Congestion recovery and 64 ordered loopback taps passed");
    }
}

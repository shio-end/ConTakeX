package dev.contakex;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

public class WireTest {
    static int checks;
    static void check(boolean ok) {
        checks++;
        if (!ok) throw new AssertionError("check "+checks);
    }
    interface Call { void run() throws Exception; }
    static void reject(Call input) throws Exception {
        try { input.run(); } catch (IOException expected) { checks++; return; }
        throw new AssertionError("invalid input was accepted");
    }

    static void pair(String sent, int quality, boolean expected) throws Exception {
        try (ServerSocket server = new ServerSocket(0,1,InetAddress.getLoopbackAddress())) {
            FutureTask<Boolean> f=new FutureTask<>(()->{
                try (Wire host=new Wire(server.accept())) {
                    host.socket.setSoTimeout(2000);
                    return host.verify("00001234")==quality;
                } catch (IOException ex) { return false; }
            });
            new Thread(f).start();
            try (Wire viewer=new Wire(new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort()))) {
                viewer.socket.setSoTimeout(2000);
                viewer.hello(sent,quality);
                check(viewer.in.read()==(expected?Wire.WAIT:-1));
            }
            check(f.get(3,TimeUnit.SECONDS)==expected);
        }
    }

    private static void retention() {
        long epoch=1000000000L;
        check(Retention.safe(-10)==10 && Retention.safe(60)==10);
        for (int m:new int[]{10,15,20,30}) {
            long max=m*60000L;
            check(Retention.ttl(m)==max && Retention.waitTimeout(m)==max+5000);
            check(Retention.remaining(m,epoch,10,2,epoch+max-1,max+9,2)==1);
            check(Retention.remaining(m,epoch,10,2,epoch+max,max+10,2)==0);
            check(Retention.remaining(m,epoch,10,2,epoch+max,3,3)==0);
            check(Retention.remaining(m,epoch,10,2,epoch+2,3,3)==max-2);
            check(Retention.remaining(m,epoch,10,2,epoch+2,max+10,2)==0);
            check(Retention.remaining(m,epoch,10,2,epoch-1,11,2)==0);
        }
        check(Retention.remaining(0,epoch,0,1,epoch+999999999L,0,2)==Long.MAX_VALUE);
        check(Retention.waitTimeout(0)==0);
    }

    private static void feedback() {
        VideoFlow link=new VideoFlow();
        int rate=18000000, cap=24000000;
        int a=link.mark(0);
        link.ack(a,20);
        check(link.bitrate(20,rate,cap)==rate);
        for (int i=0;i<12;i++) link.mark(30+16*i);
        check(link.bitrate(90,rate,cap)==rate);
        int reduced=link.bitrate(300,rate,cap);
        check(reduced<rate && reduced>=600000);
        for (int i=2;i<=link.sent();i++) link.ack(i,310);
        int next=link.bitrate(600,reduced,cap);
        link.ack(link.mark(720),740);
        check(link.bitrate(1800,next,cap)>next);
        VideoFlow slow=new VideoFlow();
        slow.ack(slow.mark(0),170);
        check(slow.bitrate(190,rate,cap)==rate);
        for (int i=0;i<160;i++) slow.mark(200);
        check(slow.bitrate(600,rate,cap)<rate);
    }

    private static void interactive() throws Exception {
        try (ServerSocket server=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
             Wire viewer=new Wire(new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort()));
             Wire host=new Wire(server.accept())) {
            viewer.socket.setSoTimeout(2000); host.socket.setSoTimeout(2000);
            viewer.hello("00006789",0);
            check(host.verify("12345678","00006789")==0 && host.matched.equals("00006789"));
            check(viewer.in.readByte()==Wire.WAIT);
            host.out.writeByte(Wire.CONTROL|Wire.LIVE_TOUCH);
            host.out.writeByte(Wire.CONTROL|Wire.LIVE_TOUCH);
            host.out.flush();
            check(viewer.in.readBoolean()); // v0.1 reader
            check((viewer.in.readByte() & Wire.LIVE_TOUCH)!=0);
            for (int type:new int[]{Wire.DOWN,Wire.MOVE,Wire.MOVE,Wire.UP}) {
                Wire.touch(viewer.out,type,7,0.25f,0.75f);
                viewer.out.flush();
                // Each segment is independently decodable before the next event.
                check(host.in.readByte()==type && host.in.readInt()==7);
                check(host.in.readFloat()==0.25f && host.in.readFloat()==0.75f);
            }
            reject(()->Wire.touch(viewer.out,Wire.DOWN,1,Float.NaN,0));
            reject(()->Wire.touch(viewer.out,Wire.DOWN,1,0,1.1f));
            reject(()->Wire.touch(viewer.out,Wire.BACK,1,0,1));
            reject(()->Wire.touch(viewer.out,Wire.UP,0,0,1));
        }
    }

    private static void pressure() throws Exception {
        InputPump pump=new InputPump();
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        DataOutputStream out=new DataOutputStream(bytes);
        // Simulate a blocked socket while 60 video ACKs and 40 pointer samples arrive.
        for(int n=1;n<=60;n++) pump.ack(n);
        pump.offer(false,0,c->c.writeByte(Wire.DOWN));
        for(int i=1;i<=40;i++) {
            int v=i;
            check(pump.offer(true,i,c->{ c.writeByte(Wire.MOVE); c.writeInt(v); }));
        }
        pump.offer(false,50,c->c.writeByte(Wire.UP));
        for(int i=0;i<3;i++) pump.flush(out,51);
        DataInputStream in=new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        check(in.readByte()==Wire.DOWN);
        check(in.readByte()==Wire.ACK && in.readInt()==60);
        check(in.readByte()==Wire.MOVE && in.readInt()==40);
        check(in.readByte()==Wire.UP && in.available()==0);
        pump.offer(false,80,c->c.writeByte(Wire.DOWN));
        reject(()->pump.flush(out,331));
        pump.close();
        check(!pump.awaitWork() && !pump.offer(false,331,c->{}));

        VideoFlow f=new VideoFlow();
        f.ack(f.mark(0),40);
        f.mark(41); f.mark(57); f.mark(73);
        check(f.transmit(130,false,false));
        check(!f.transmit(191,false,false));
        check(!f.needKey(191));
        f.ack(4,200);
        check(f.needKey(201) && !f.needKey(202));
        check(!f.transmit(203,false,false));
        check(f.transmit(204,false,true));
        check(f.transmit(205,false,false));
        f.probe(429); check(f.takeProbe()==429 && f.takeProbe()==-1);
        VideoFlow distant=new VideoFlow();
        distant.ack(distant.mark(0),220);
        for(int i=0;i<14;i++) distant.mark(221+i*16);
        check(distant.transmit(445,false,false) && !distant.needKey(445));
        check(distant.bitrate(445,2400000,4800000)==2400000);
    }

    public static void main(String[] args) throws Exception {
        retention(); feedback(); interactive(); pressure();
        for (String good:new String[]{"100.64.0.0","100.127.255.255","100.78.5.9"})
            check(Wire.address(good).getHostAddress().equals(good));
        for (String bad:new String[]{"100.63.255.255","100.128.0.0","127.0.0.1","192.168.1.5",
                "8.8.8.8","100.64.0.256","100.064.0.2","100.64.0.","100.64.9","100.64.0.1:22",
                "example.org","::1","100.69.0.-1","100.90.10.5/24",""})
            reject(()->Wire.address(bad));
        for (int i=0;i<64;i++) check(Wire.pin().matches("[0-9]{8}"));
        pair("00001234",0,true); pair("00001234",1,true); pair("00001234",2,true);
        pair("00000000",0,false); pair("00001234",3,true); pair("00001234",4,false);
        check(!Wire.valid(Float.NaN) && !Wire.valid(Float.POSITIVE_INFINITY));
        check(!Wire.valid(-0.01f) && !Wire.valid(1.01f) && Wire.valid(0) && Wire.valid(1));
        reject(()->Wire.length(-1)); reject(()->Wire.length(0)); reject(()->Wire.length(Integer.MAX_VALUE));
        check(Wire.length(Wire.MAX_PACKET)==Wire.MAX_PACKET);
        for (int p=0;p<Wire.PROFILES.length;p++) for (int[] size:new int[][]{{1440,3200},{3840,2160},{1080,2340},{720,1600},{720,1280},{2400,1080}}) {
            int[] s=Wire.size(size[0],size[1],p);
            check(s[0]%16==0 && s[1]%16==0);
            check(Math.min(s[0],s[1])<=Wire.SHORT_EDGE[p] && Math.max(s[0],s[1])<=Wire.LONG_EDGE[p]);
            check(s[0]<=size[0] && s[1]<=size[1]);
            check(Math.abs((double)s[0]*size[1]/s[1]/size[0]-1)<0.03);
        }
        System.out.println(checks+" checks passed");
    }
}

package dev.contakex;

import java.io.*;
import java.util.Arrays;

public class CastTest {
    private static int count;
    private static void check(boolean ok) {
        count++;
        if(!ok) throw new AssertionError("cast check "+count);
    }
    private interface Task { void run() throws Exception; }
    private static void reject(Task task) throws Exception {
        try { task.run(); throw new AssertionError("malformed message accepted"); }
        catch(IOException e) { count++; }
    }
    private static void queue() throws Exception {
        VideoFlow flow=new VideoFlow();
        CastQueue q=new CastQueue();
        CastQueue.Packet format=q.acquire(5), config=q.acquire(20);
        q.format(format); config.config=true;
        check(q.offer(config,false,flow,0)==0);
        check(q.offer(q.acquire(45),true,flow,0)==0);
        check(q.offer(q.acquire(8),false,flow,10)==0);
        check(q.offer(q.acquire(7),false,flow,20)==3);
        check(q.take(0)==format && q.take(0)==config && q.take(0)==null);
        check(flow.bitrate(20,4000000,4000000)<4000000);
        check(flow.needKey(21) && !flow.needKey(22));
        check(!flow.transmit(25,false,false) && flow.transmit(27,false,true));
        check(flow.transmit(28,false,false));
        for(int i=0;i<4;i++) q.offer(q.acquire(10),i==0,flow,30+i);
        CastQueue.Packet key=q.acquire(25);
        check(q.offer(key,true,flow,40)==4 && q.take(0)==key);
        check(flow.transmit(41,false,false));
        q.offer(q.acquire(10),false,flow,42);
        CastQueue.Packet rotated=q.acquire(8);
        q.format(rotated);
        check(q.take(0)==rotated && rotated.header && q.take(0)==null);
        q.close();
        check(!q.active() && q.take(1)==null);
    }
    private static void motion() {
        CaptureSample sample=new CaptureSample(200,12);
        check(sample.remaining(200)==10 && sample.remaining(201)==10 && sample.remaining(1200)==9);
        check(!sample.complete(10199) && sample.complete(10200) && sample.remaining(10200)==0);
        for(int i=1;i<=600;i++) sample.frame(200+i*1000L/60);
        CaptureSample.Result r=sample.result(10200,612,60,720,1600,true,"test");
        check(r.fps==60 && r.drawn==60 && r.worst==17 && r.advice().contains("ใกล้เป้า"));
        check(sample.result(10200,200,60,720,1600,true,"test").advice().contains("วาดได้ต่ำ"));
        CaptureSample slow=new CaptureSample(0,0);
        check(slow.result(10000,600,60,720,1600,true,"x").advice().contains("ไม่ได้รับเฟรม"));
        for(int i=1;i<=300;i++) slow.frame(i*1000L/30);
        check(slow.result(10000,600,60,720,1600,true,"x").advice().contains("เข้ารหัสได้ต่ำ"));
        CaptureSample paused=new CaptureSample(0,0);
        for(int i=1;i<=570;i++) paused.frame(i*1000L/60);
        CaptureSample.Result p=paused.result(10000,600,60,720,1600,true,"test");
        check(p.worst==500 && p.advice().contains("สะดุด"));
        check(p.age95==-1);
        CaptureSample stamped=new CaptureSample(0,0), rebased=new CaptureSample(0,0);
        for(int i=1;i<=600;i++) {
            long pts=100000000+i*16667L;
            stamped.frame(i*1000L/60,pts,pts+(i<=570?22000:100000));
            rebased.frame(i*1000L/60,pts-100000000,pts+22000);
        }
        check(stamped.result(10000,600,60,720,1600,true,"test").age95==22);
        check(rebased.result(10000,600,60,720,1600,true,"test").age95==-1);
        int shown=0;
        for(int i=0;i<60;i++) if(CastStats.show(1,16,false,60)) shown++;
        check(shown==60 && !CastStats.show(6,2,false,60) && CastStats.show(6,2,true,60));
    }
    private static DataInputStream read(ByteArrayOutputStream bytes) {
        return new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
    }
    private static void messages() throws Exception {
        CastStats stats=new CastStats(300);
        for(int i=0;i<60;i++) { stats.encoded(true,4800000); if(i<55) stats.sent(i); }
        stats.drop(5);
        check(stats.sample(1299)==null);
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        DataOutputStream out=new DataOutputStream(buf);
        stats.sample(1300).write(out);
        Wire.timedDown(out,300,1,.25f,.5f);
        DataInputStream in=read(buf);
        check(in.readUnsignedByte()==Wire.STATS);
        CastStats.Snapshot s=CastStats.Snapshot.read(in);
        check(s.encoded==60 && s.sent==55 && s.dropped==5 && s.hardware && s.kbps==4800 && s.writeMs==54);
        check(stats.sample(2300).sent==0);
        check(in.readUnsignedByte()==Wire.TIMED_DOWN && in.readLong()==300 && in.readInt()==1);
        check(in.readFloat()==.25f && in.readFloat()==.5f && in.read()==-1);
        reject(()->Wire.timedDown(out,1,1,Float.NaN,0));
        reject(()->Wire.timedDown(out,-1,1,0,1));
        buf.reset(); new CastStats.Snapshot(-1,55,0,0,4800,true).write(out);
        DataInputStream malformed=read(buf); malformed.readByte();
        reject(()->CastStats.Snapshot.read(malformed));
        VideoFlow flow=new VideoFlow();
        flow.applied(55,4,true);
        check(Arrays.equals(flow.takeTap(),new long[]{55,4,1}) && flow.takeTap()==null);
        flow.applied(60,5,false);
        check(flow.takeTap()[2]==0);
        check(CastStats.diagnosis(s,60,60,60,4,60).contains("ส่งภาพไม่ทัน"));
        check(CastStats.diagnosis(null,60,60,60,90,60).contains("คำสั่งแตะ"));
        check(CastStats.diagnosis(null,60,20,10,1,60).contains("เครื่องดู"));
    }
    public static void main(String[] args) throws Exception {
        queue(); motion(); messages();
        System.out.println(count+" capture, queue, render and telemetry checks passed");
    }
}

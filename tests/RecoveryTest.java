package dev.contakex;

import java.io.*;
import static dev.contakex.StreamRecovery.*;

public final class RecoveryTest {
    private static int checks;
    private static void check(boolean condition) {
        if(!condition) throw new AssertionError("recovery check "+(checks+1));
        checks++;
    }
    static CastStats.Snapshot sample(int fps,int drops,int ms) {
        return new CastStats.Snapshot(fps,Math.max(0,fps-drops),drops,ms,4500,true);
    }
    private static void limits() throws Exception {
        for(StreamSpec spec:new StreamSpec[]{StreamSpec.preset(0),StreamSpec.preset(1),
                StreamSpec.preset(2),StreamSpec.preset(Wire.FAST),StreamSpec.highSpeed(),
                StreamSpec.lightGame(),new StreamSpec(StreamSpec.CUSTOM,320,10,500)}) {
            int cap=spec.edge==0?2160:spec.edge, fps=spec.fps,rate=spec.kbps;
            for(int level=0;level<=MINIMUM;level++) {
                StreamSpec next=limit(spec,level);
                check(next.edge<=cap && next.fps<=fps && next.kbps<=rate);
                cap=next.edge==0?2160:next.edge;
                fps=next.fps; rate=next.kbps;
                ByteArrayOutputStream packet=new ByteArrayOutputStream();
                next.write(new DataOutputStream(packet));
                StreamSpec received=StreamSpec.read(new DataInputStream(new ByteArrayInputStream(packet.toByteArray())));
                check(received.edge==next.edge && received.kbps==rate && received.fps==fps);
                for(int[] display:new int[][]{{1080,2400},{2400,1080},{800,480}}) {
                    int[] size=received.size(display[0],display[1]);
                    check(size[0]<=display[0] && size[1]<=display[1] && Math.min(size[0],size[1])<=cap);
                }
            }
        }
        check(new StreamRecovery(StreamSpec.highSpeed(),3,0).choice().isLightGame());
        check(new StreamRecovery(StreamSpec.highSpeed(),4,0).choice().edge==480);
        check(new StreamRecovery(StreamSpec.highSpeed(),0,0).choice().isHighSpeed());
    }
    private static void overload() {
        StreamRecovery r=new StreamRecovery(StreamSpec.highSpeed(),0,0);
        r.picture(10,10000);
        for(int t=1000;t<=20000;t+=1000) {
            r.sample(sample(3,0,0),0,t);
            check(r.poll(t)==NONE);
        }
        r.input(20100);
        check(r.poll(20110)==NONE);
        r.picture(20140,17000);
        r.picture(20990,14000); // Recent frame in a slow stream, not a capture stall.
        r.sample(sample(21,0,1),0,21000);
        check(r.poll(21000)==NONE);
        r.sample(sample(18,0,3),0,22000);
        check(r.poll(22000)==REOPEN && r.choice().edge==720 && r.choice().fps==60);
        r.opened(22001,60);
        for(int t=22100;t<=25000;t+=100) {
            r.picture(t,18000);
            if(t%1000==0) r.sample(sample(60,9,130),0,t);
        }
        check(r.poll(25001)==REOPEN && r.choice().isLightGame());
        r.opened(25002,30);
        r.sample(sample(30,0,1),4,25100);
        check(r.poll(25100)==REOPEN && r.choice().fps==24);
        r.opened(25101,24);
        r.feedback(RESTORE,3,26000);
        check(r.poll(26001)==REOPEN && r.choice().isLightGame());
        r.opened(26002,30); r.picture(26003,17000);
        r.feedback(RESTORE,0,26005);
        check(r.poll(26006)==NONE);
        r.feedback(RESTORE,0,28000);
        check(r.poll(28001)==REOPEN && r.choice().isHighSpeed());
        r.opened(28002,120); r.picture(28003,17000);
        r.feedback(RESCUE,0,30000);
        check(r.poll(30001)==REOPEN && r.choice().isLightGame());
        r.opened(30002,30); r.picture(30003,17000);
        r.feedback(AUTOMATIC,0,32000);
        check(r.poll(32000)==REOPEN && r.level()==MINIMUM);
        r.opened(32001,24); r.picture(32002,17000);
        r.feedback(AUTOMATIC,0,34000);
        check(r.poll(34000)==NONE);
    }
    private static void stalls() {
        StreamRecovery r=new StreamRecovery(StreamSpec.preset(Wire.FAST),0,0);
        check(r.poll(499)==NONE && r.poll(500)==KEYFRAME);
        check(r.poll(1399)==NONE && r.poll(1400)==REOPEN && r.choice().isLightGame());
        r.opened(1410,30);
        check(r.poll(2000)==KEYFRAME && r.poll(3400)==NONE);
        r.picture(3500,20000);
        for(int t=3600;t<5100;t+=50) r.picture(t,9000000);
        check(r.poll(5100)==NONE);
        for(int t=5200;t<=6000;t+=50) r.picture(t,94000);
        check(r.poll(6001)==REOPEN && r.level()==MINIMUM);
        Viewer viewer=new Viewer();
        check(!viewer.slow(0,0) && !viewer.slow(0,0));
        check(!viewer.slow(60,10) && !viewer.slow(60,60));
        check(!viewer.slow(60,30) && viewer.slow(60,31));
        int[] xy={100,0,0,0};
        PadFrame down=new PadFrame(1,0,1,90,xy);
        check(new PadFrame(1,1,1,0,xy).sameHold(down));
        xy[0]=200;
        check(!new PadFrame(1,1,1,0,xy).sameHold(down));
        check(!new PadFrame(1,1,0,0,xy).sameHold(down));
    }
    public static void main(String[] args) throws Exception {
        limits(); overload(); stalls();
        System.out.println(checks+" recovery, heat, idle and touch checks passed");
    }
}

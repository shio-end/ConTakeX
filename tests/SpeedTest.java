package dev.contakex;

import java.util.*;

/** Deterministic serialization and ACK timing, not a measurement of a handset or VPN. */
public final class SpeedTest {
    private static void check(boolean ok) { if(!ok) throw new AssertionError(); }
    static final class Result {
        int rate,skips,maxRun,run,peakExtra,firstFull=-1;
        long delivered;
        public String toString() {
            return String.format(Locale.ROOT,"full at %d ms, last 2s %.2f Mbps, skipped %d (run %d), peak queue %d ms",
                    firstFull,delivered*4e-6,skips,maxRun,peakExtra);
        }
    }

    // High-motion scene. The 1st frame of a GOP is larger. Delivery can change mid-session.
    static Result replay(int fps,int rtt,int high,int low,int ceiling,int jitter) {
        VideoFlow flow=new VideoFlow();
        Result r=new Result();
        r.rate=VideoFlow.initialRate(ceiling);
        Random noise=new Random(13);
        ArrayDeque<long[]> pending=new ArrayDeque<>();
        double next=0;
        flow.ack(flow.mark(-rtt,0),0);
        for(int t=0,frame=0;t<12000;t++) {
            while(!pending.isEmpty() && pending.peek()[0]<=t) {
                long[] ack=pending.remove();
                flow.ack((int)ack[1],t);
                if(t>=10000) r.delivered+=ack[2];
            }
            if(t<frame*1000L/fps) continue;
            boolean key=flow.needKey(t) || frame%fps==0;
            r.rate=flow.bitrate(t,r.rate,ceiling);
            check(r.rate>0 && r.rate<=ceiling);
            if(r.rate==ceiling && r.firstFull<0) r.firstFull=t;
            frame++;
            if(!flow.transmit(t,false,key)) {
                r.maxRun=Math.max(r.maxRun,++r.run); r.skips++; continue;
            }
            check(r.run==0 || key);
            r.run=0;
            int kbps=t>=3000 && t<6500?low:high;
            int bytes=(int)(r.rate/(8.0*fps)*(key?2.5:1-1.5/(fps-1)));
            next=Math.max(next,t)+bytes*8.0/kbps;
            int due=(int)Math.ceil(next);
            r.peakExtra=Math.max(r.peakExtra,due-t);
            pending.add(new long[]{due+rtt+noise.nextInt(jitter*2+1)-jitter,flow.mark(t,bytes),bytes});
        }
        return r;
    }

    private static void scheduling() {
        VideoFlow v=new VideoFlow();
        v.ack(v.mark(0),13);
        check(v.socketBytes(60000000)>=2*97500);
        check(v.socketBytes(1000000)<=64*1024);
        check(VideoFlow.initialRate(500000)==500000);
        check(VideoFlow.initialRate(60000000)==8000000);
        CastStats.DecodeTimes d=new CastStats.DecodeTimes();
        d.received(450,1000000L);
        d.received(460,3000000L);
        d.submitted(460,10000000L);
        d.submitted(450,12000000L);
        check(d.takeMax()==11 && d.takeMax()==0);
        check(CastStats.videoKbps(7500000,1000)==60000);
        check(CastStats.videoKbps(600000,1000)==4800);
        for(int fps:new int[]{30,60,90,120}) {
            FramePacer pacer=new FramePacer(fps);
            long now=1000000000L;
            check(pacer.schedule(1,now,0)==now);
            long at=pacer.schedule(1000000/fps,now+1000000,0);
            check(at>now+1000000 && at<=now+6000000);
            check(pacer.schedule(2000000/fps,now+7000000,1)==now+7000000);
        }
    }

    public static void main(String[] args) {
        scheduling();
        for(int fps:new int[]{60,90,120}) {
            for(int kbps:new int[]{8000,10000,15000,20000,25000,30000,40000,60000,75000,100000}) {
                Result r=replay(fps,13,kbps,kbps,60000000,0);
                check(r.skips==0 && r.peakExtra<=100);
                if(kbps==100000) {
                    check(r.firstFull>0 && r.firstFull<3000 && r.delivered>=14500000);
                    System.out.printf("%d fps, 13 ms RTT, 100 Mbps: %s%n",fps,r);
                }
            }
            Result variable=replay(fps,13,100000,100000,60000000,4);
            check(variable.skips==0 && variable.delivered>=14000000);
            System.out.printf("%d fps, 13 +/- 4 ms RTT: %s%n",fps,variable);
            for(int low:new int[]{10000,3000}) {
                Result r=replay(fps,13,100000,low,60000000,0);
                System.out.printf("%d fps, 13 ms RTT, 100 -> %d -> 100 Mbps: %s%n",fps,low/1000,r);
                check(r.maxRun<fps*2 && r.delivered>=13000000);
            }
        }
        System.out.println("High-speed stream checks passed");
    }
}

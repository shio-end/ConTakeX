package dev.contakex;

import java.io.*;
import java.util.*;

public final class GameTest {
    static void check(boolean ok) { if(!ok) throw new AssertionError(); }
    private static void controls() throws Exception {
        int[] p={PadFrame.pack(0,1),PadFrame.pack(1,0),PadFrame.pack(.25f,.75f),PadFrame.pack(.5f,.1f)};
        int before=0;
        for(int next:new int[]{1,3,7,15,15,13,9,8,0}) {
            PadFrame frame=new PadFrame(8,before,next,127,p);
            ByteArrayOutputStream buf=new ByteArrayOutputStream();
            frame.write(new DataOutputStream(buf));
            DataInputStream in=new DataInputStream(new ByteArrayInputStream(buf.toByteArray()));
            check(in.readUnsignedByte()==Wire.PAD);
            PadFrame result=PadFrame.read(in);
            check(in.read()==-1 && result.before==before && result.after==next && result.generation==8);
            check(result.stamp==((next & ~before)!=0?127:0));
            if((next&1)!=0) check(result.x(0,3000)==0 && result.y(0,1300)==1299);
            if((next&4)!=0) check(result.x(2,1001)==250 && result.y(2,1001)==750);
            before=next;
        }
        for(int bad:new int[]{0,3,0x52,0x12,0x35}) {
            try {
                byte[] invalid=new byte[40]; invalid[3]=1; invalid[4]=(byte)bad;
                PadFrame.read(new DataInputStream(new ByteArrayInputStream(invalid)));
                throw new AssertionError("invalid transition "+bad);
            } catch(IOException expected) {}
        }
        check(Wire.volume(Wire.LOUDER) && Wire.volume(Wire.QUIETER) && !Wire.volume(Wire.HOME));
    }
    private static void sound() throws Exception {
        LiveAudio.Block a=new LiveAudio.Block(),b=new LiveAudio.Block();
        long sum=0,err=0;
        for(int round=0;round<80;round++) {
            for(int i=0;i<LiveAudio.BYTES;i+=2) {
                int frequency=(i%4)==0?440:880;
                int sample=(int)(20000*Math.sin(2*Math.PI*frequency*(round*480+i/4)/48000));
                a.pcm[i]=(byte)sample; a.pcm[i+1]=(byte)(sample>>8);
            }
            a.pts=round*10000;
            ByteArrayOutputStream buf=new ByteArrayOutputStream();
            a.write(new DataOutputStream(buf),true);
            check(buf.size()==GameAudio.BYTES+11);
            DataInputStream in=new DataInputStream(new ByteArrayInputStream(buf.toByteArray()));
            check(in.readUnsignedByte()==Wire.SOUND);
            b.read(in,true); check(b.pts==a.pts && in.read()==-1);
            for(int i=0;i<LiveAudio.BYTES;i+=2) {
                long original=(a.pcm[i]&255)|(a.pcm[i+1]<<8);
                long actual=(b.pcm[i]&255)|(b.pcm[i+1]<<8);
                sum+=original*original;
                err+=(original-actual)*(original-actual);
            }
        }
        check(sum>err*500);
        System.out.printf(Locale.ROOT,"Stereo tone SNR %.1f dB, %d bytes per block%n",10*Math.log10((double)sum/err),GameAudio.BYTES);
        byte[] bad=new byte[GameAudio.BYTES]; bad[4]=(byte)255;
        try { new GameAudio().unpack(bad,b.pcm); throw new AssertionError(); } catch(IOException expected) {}
    }
    // Model a 60 fps high-motion scene. ACKs follow serialization through a variable-rate link.
    static int[] replay(int low) {
        VideoFlow flow=new VideoFlow();
        ArrayDeque<long[]> pending=new ArrayDeque<>();
        int dropped=0,run=0,worst=0,rate=2400000;
        double nextFree=0;
        for(int i=0;i<1200;i++) {
            long now=i*1000L/60;
            while(!pending.isEmpty() && pending.peek()[0]<=now) {
                long[] ack=pending.remove();
                flow.ack((int)ack[1],now);
            }
            boolean key=flow.needKey(now) || i%60==0;
            rate=flow.bitrate(now,rate,4800000);
            check(rate>=600000 && rate<=4800000);
            if(!flow.transmit(now,false,key)) {
                dropped++; worst=Math.max(worst,++run); continue;
            }
            check(run==0 || key); run=0;
            int kbps=(i>=150 && i<390)||(i>=600 && i<870)?low:6600;
            int size=rate/480*(key?3:1);
            nextFree=Math.max(nextFree,now)+size*8.0/kbps;
            pending.add(new long[]{(long)nextFree+48,flow.mark(now,size)});
        }
        return new int[]{dropped,worst,rate};
    }
    private static void timing() {
        FramePacer pacer=new FramePacer(60);
        long now=2000000000L;
        check(pacer.schedule(500000,now,0)==now);
        long burst=pacer.schedule(516667,now+2000000,0);
        check(burst>now+2000000 && burst<=now+14000000);
        check(pacer.schedule(533333,now+35000000,0)==now+35000000);
        check(pacer.schedule(550000,now+37000000,3)==now+37000000);
        check(pacer.schedule(500,now+40000000,0)==now+40000000);
        now+=40000000;
        for(int i=0;i<200;i++) {
            now+=4000000;
            long result=pacer.schedule(1000000+i*16666L,now,0);
            check(result>=now && result-now<=12000000);
        }
    }
    public static void main(String[] args) throws Exception {
        controls(); sound(); timing();
        for(int low:new int[]{850,1500,2400,3600,6600}) {
            int[] r=replay(low);
            System.out.println("link "+low+" kbit/s, skipped/longest run/end rate "+Arrays.toString(r));
            check(low<2400 || r[0]==0);
            check(r[0]<=35 && r[1]<=32 && r[2]>1000000);
            if(low==1500) check(r[0]<=25);
        }
        System.out.println("Game checks passed");
    }
}

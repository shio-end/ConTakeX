package dev.contakex;

/** Aggregate timing only. No pixels, encoded bytes or device identifiers. */
final class CaptureSample {
    static final long DURATION=10000;
    private final long start;
    private final int startDraws;
    private int encoded,stampCount;
    // Virtual display timestamps normally use the local monotonic clock. Some codecs rebase them.
    private final int[] ageMs=new int[1001];
    private long priorPts;
    private long last,worst;
    CaptureSample(long now,int drawn) { start=last=now; startDraws=drawn; }
    void frame(long now) {
        worst=Math.max(worst,now-last);
        last=now; encoded++;
    }
    void frame(long now,long ptsUs,long readyUs) {
        frame(now);
        if(ptsUs<=priorPts || ptsUs>readyUs || readyUs-ptsUs>1000000L) return;
        priorPts=ptsUs;
        ageMs[(int)((readyUs-ptsUs+500)/1000)]++;
        stampCount++;
    }
    private int estimatedAge() {
        if(stampCount<30 || stampCount*10<encoded*9) return -1;
        int left=(stampCount*95+99)/100;
        for(int i=0;i<ageMs.length;i++) if((left-=ageMs[i])<=0) return i;
        return -1;
    }
    boolean complete(long now) { return now-start>=DURATION; }
    int remaining(long now) { return (int)Math.max(0,(start+DURATION-now+999)/1000); }
    int fps(long now) { return CastStats.fps(encoded,now-start); }
    Result result(long now,int draws,int target,int width,int height,boolean hw,String name) {
        return new Result(fps(now),CastStats.fps(draws-startDraws,now-start),target,
                Math.max(worst,now-last),width,height,hw,name,estimatedAge());
    }
    static final class Result {
        final int fps,drawn,target,w,h,age95;
        final long worst;
        final boolean hardware;
        final String name;
        Result(int fps,int drawn,int target,long worst,int w,int h,boolean hardware,String name,int age95) {
            this.age95=age95;
            this.fps=fps; this.drawn=drawn; this.target=target; this.worst=worst;
            this.w=w; this.h=h; this.hardware=hardware; this.name=name;
        }
        String advice() {
            if(fps==0) return "ไม่ได้รับเฟรม ลองเลือกแชร์ทั้งหน้าจอแล้วทดสอบใหม่";
            if(drawn<target*.8) return "ภาพทดสอบวาดได้ต่ำกว่าเป้า ลองปิดโหมดประหยัดพลังงานและพักเครื่องให้เย็นก่อนทดสอบใหม่";
            if(fps<target*.8) return "เครื่องแชร์จับจอและเข้ารหัสได้ต่ำกว่าเป้า ลองลดความละเอียดหรือ FPS แล้วทดสอบซ้ำ";
            if(worst>Math.max(90,3000/target)) return "ค่าเฉลี่ยใกล้เป้า แต่มีบางช่วงสะดุด ลองลดความละเอียดหนึ่งระดับ";
            if(age95>Math.max(80,3000/target)) return "FPS ใกล้เป้า แต่เฟรมบางส่วนอาจมาถึงช้า ลองลดความละเอียดแล้วเทียบอายุเฟรมอีกครั้ง";
            return "การจับจอและเข้ารหัสทำได้ใกล้เป้า ลองแชร์ด้วยค่าเดียวกันแล้วเทียบสถิติบนเครื่องดู";
        }
    }
}

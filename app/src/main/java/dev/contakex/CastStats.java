package dev.contakex;

import java.io.*;

final class CastStats {
    static final class Snapshot {
        final int encoded,sent,dropped,writeMs,kbps;
        final boolean hardware;
        Snapshot(int encoded,int sent,int dropped,int writeMs,int kbps,boolean hardware) {
            this.encoded=encoded; this.sent=sent; this.dropped=dropped;
            this.writeMs=writeMs; this.kbps=kbps; this.hardware=hardware;
        }
        void write(DataOutput out) throws IOException {
            out.writeByte(Wire.STATS);
            out.writeInt(encoded); out.writeInt(sent); out.writeInt(dropped);
            out.writeInt(writeMs); out.writeInt(kbps); out.writeBoolean(hardware);
        }
        static Snapshot read(DataInput in) throws IOException {
            Snapshot v=new Snapshot(in.readInt(),in.readInt(),in.readInt(),in.readInt(),
                    in.readInt(),in.readBoolean());
            if(v.encoded<0 || v.sent<0 || v.dropped<0 || v.writeMs<0 || v.kbps<0 ||
               v.encoded>2000 || v.sent>2000 || v.dropped>2000 || v.kbps>StreamSpec.MAX_KBPS)
                throw new IOException("Invalid video stats");
            return v;
        }
    }
    private int captured,written,lost,slowest,kbps;
    private long start;
    private boolean hardware;
    CastStats(long now) { start=now; }
    synchronized void encoded(boolean hw,int rate) { captured++; hardware=hw; kbps=rate/1000; }
    synchronized void drop(int n) { lost+=n; }
    synchronized void sent(long ms) { written++; slowest=Math.max(slowest,(int)ms); }
    synchronized Snapshot sample(long now) {
        long elapsed=now-start;
        if (elapsed<1000) return null;
        Snapshot s=new Snapshot(fps(captured,elapsed),fps(written,elapsed),fps(lost,elapsed),slowest,kbps,hardware);
        captured=written=lost=slowest=0;
        start=now; return s;
    }
    static int videoKbps(long bytes,long ms) {
        return ms<=0?0:(int)Math.round(bytes*8.0/ms);
    }

    // Track complete compressed frames until their local presentation is scheduled.
    // PTS identifies a frame, but is never subtracted from the viewer's clock.
    static final class DecodeTimes {
        private final long[] pts=new long[32], start=new long[32];
        private int next,peak;
        synchronized void received(long id,long nowNs) {
            pts[next]=id; start[next]=nowNs;
            next=(next+1)%pts.length;
        }
        synchronized void submitted(long id,long whenNs) {
            for(int i=0;i<pts.length;i++) {
                if(start[i]==0 || pts[i]!=id) continue;
                peak=Math.max(peak,(int)Math.round((whenNs-start[i])/1000000.0));
                start[i]=0;
                return;
            }
        }
        synchronized int takeMax() { int value=peak; peak=0; return value; }
    }
    static int fps(int n,long ms) { return ms<=0?0:(int)Math.round(n*1000.0/ms); }

    // One frame queued can be normal codec pipeline depth, not congestion.
    static boolean show(int pending,long sinceLast,boolean newest,int target) {
        return newest || pending<=2 || sinceLast>=Math.max(16,1000/Math.max(1,target));
    }
    static String diagnosis(Snapshot host,int received,int shown,long ping,long dispatch,int target) {
        if(dispatch>40) return "เครื่องแชร์ใช้เวลารับคำสั่งแตะนาน ลองปิดแอปที่ใช้เครื่องหนัก";
        if(host!=null && (host.dropped>=3 || host.writeMs>100))
            return "ส่งภาพไม่ทัน ลองลด Mbps ก่อนลดความละเอียด";
        if(ping>140) return "เวลาไปกลับสูง ลองตรวจเส้นทางและสัญญาณ Tailscale ทั้งสองเครื่อง";
        if(received>=15 && shown<received*.70) return "เครื่องดูแสดงภาพไม่ทัน ลองลดความละเอียดหรือ FPS";
        if(host!=null && host.encoded<target*.7)
            return "ถ้าภาพกำลังเคลื่อนไหว ลองทดสอบการแคสที่เครื่องแชร์ด้วยค่าเดียวกัน";
        return "ลองเลื่อนจอต่อเนื่อง 5 วินาทีแล้วดูตัวเลขอีกครั้ง จอนิ่งอาจมี FPS ต่ำ";
    }
}

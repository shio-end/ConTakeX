package dev.contakex;

/** Track application ACKs on the sender's monotonic clock. A fixed RTT alone is not backlog. */
final class VideoFlow {
    private final long[] sentAt=new long[128];
    private int sent, acknowledged;
    private final long[] bytesAt=new long[128];
    private long totalBytes,atSample,sampledAt=-1,measuredAt=-1000;
    private int delivery,pressure;
    private boolean blocked;
    private long lastBackoff=-1000, lastAck=-1;
    synchronized void wrote(long duration,int depth) {
        // React to a stalled write before the next round trip can confirm congestion.
        if(duration>=45 || depth>=3) blocked=true;
    }
    private long best=Long.MAX_VALUE, recent, checked=-1, increased=-1;
    private long echo=-1;
    private boolean recovering;
    private long lastRequest=-2000;
    private boolean requested;
    volatile boolean reports;
    private long tapStamp=-1, tapWork;
    private boolean accepted;
    synchronized void applied(long stamp,long work,boolean ok) {
        tapStamp=stamp; tapWork=work; accepted=ok;
    }
    synchronized long[] takeTap() {
        if(tapStamp<0) return null;
        long[] values={tapStamp,tapWork,accepted?1:0};
        tapStamp=-1; return values;
    }
    synchronized void overflow(long now) {
        recovering=true; requested=false;
        recent=Math.max(recent,base()+115);
        increased=now;
    }
    synchronized void probe(long stamp) { echo=stamp; }
    synchronized long takeProbe() { long v=echo; echo=-1; return v; }
    synchronized int mark(long now) { return mark(now,0); }
    synchronized int mark(long now,int bytes) {
        sentAt[++sent & 127]=now;
        totalBytes+=bytes; bytesAt[sent&127]=totalBytes;
        return sent;
    }
    synchronized int sent() { return sent; }
    synchronized void ack(int sequence,long now) {
        if (sequence<=acknowledged || sequence>sent) return;
        acknowledged=sequence; lastAck=now;
        if (sent-sequence>=128) return;
        long delay=Math.max(0,now-sentAt[sequence & 127]);
        best=Math.min(best,delay);
        recent=Math.max(recent,delay);
        if(delay-best>=28) pressure=Math.min(12,pressure+1);
        else pressure=delay-best<=10?0:Math.max(0,pressure-1);
        long delivered=bytesAt[sequence&127];
        if(sampledAt<0 || now-sampledAt>=180) {
            if(sampledAt>=0 && now-sampledAt<=500 && delivered>atSample) {
                delivery=(int)Math.min(100000000,(delivered-atSample)*8000/(now-sampledAt));
                measuredAt=now;
            }
            sampledAt=now; atSample=delivered;
        }
    }
    private long base() { return best==Long.MAX_VALUE ? 120 : best; }
    private long age(long now) {
        int queued=sent-acknowledged;
        return queued==0 ? 0 : queued>=128 ? 5000 : now-sentAt[(acknowledged+1)&127];
    }

    // If the link is saturated drain the codec instead of sending an ever older backlog.
    // Once a reference frame is discarded, wait for an independently decodable picture.
    synchronized boolean transmit(long now,boolean config,boolean key) {
        if (config) { recovering=false; requested=false; return true; }
        long excess=age(now)-base();
        // Under a sudden capacity collapse, avoid adding another burst to a stalled link.
        boolean starved=sent-acknowledged>=5 && lastAck>=0 && now-lastAck>=48 && excess>50;
        if (!recovering && sent-acknowledged>=2 && (excess>105 || starved) && now-lastRequest>=1000) {
            recovering=true; requested=false;
        }
        if (!recovering) return true;
        if (key && (requested || excess<40)) {
            recovering=false; lastRequest=now; return true;
        }
        return false;
    }
    synchronized boolean needKey(long now) {
        if (!recovering || age(now)>base()+32 || (requested && now-lastRequest<800)) return false;
        lastRequest=now; requested=true;
        return true;
    }
    synchronized int bitrate(long now,int current,int ceiling) {
        if (checked>=0 && now-checked<(blocked?40:80)) return current;
        checked=now;
        long extra=Math.max(age(now),recent)-base();
        recent=0;
        boolean stalled=blocked;
        blocked=false;
        // Require sustained rising delay or a backed-up socket for an early cut.
        boolean early=stalled || (pressure>=3 && extra>=28);
        if(extra>55 || early) {
            increased=now;
            if(now-lastBackoff<110 && extra<115) return current;
            lastBackoff=now;
            int percent=extra>150?58:extra>95?72:extra>55||stalled?84:90;
            int cut=(int)((long)current*percent/100);
            // ACKs are cumulative. Estimate video throughput after audio and transport overhead.
            if(delivery>0 && now-measuredAt<400 && (early || extra>95)) {
                int budget=(int)(delivery*0.88);
                cut=Math.min(cut,Math.max(current/2,budget));
            }
            return Math.min(ceiling,Math.max(Math.min(600000,ceiling),cut));
        }
        if (increased<0) increased=now;
        if (acknowledged>0 && !recovering && extra<23 && pressure==0 && now-increased>=750) {
            increased=now;
            return Math.min(ceiling,current+Math.max(60000,Math.min(ceiling/18,current/9)));
        }
        return current;
    }
}

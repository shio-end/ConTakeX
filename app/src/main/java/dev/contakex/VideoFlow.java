package dev.contakex;

/** Track application ACKs on the sender's monotonic clock. A fixed RTT alone is not backlog. */
final class VideoFlow {
    private final long[] sentAt=new long[128];
    private int sent, acknowledged;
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
    synchronized int mark(long now) {
        sentAt[++sent & 127]=now;
        return sent;
    }
    synchronized int sent() { return sent; }
    synchronized void ack(int sequence,long now) {
        if (sequence<=acknowledged || sequence>sent) return;
        acknowledged=sequence;
        if (sent-sequence>=128) return;
        long delay=Math.max(0,now-sentAt[sequence & 127]);
        best=Math.min(best,delay);
        recent=Math.max(recent,delay);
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
        if (!recovering && sent-acknowledged>=2 && excess>105 && now-lastRequest>=1000) {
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
        if (checked>=0 && now-checked<120) return current;
        checked=now;
        long extra=Math.max(age(now),recent)-base();
        recent=0;
        if (extra>55) {
            increased=now;
            int percent=extra>150?58:extra>95?72:84;
            return Math.max(Math.min(600000,ceiling),(int)((long)current*percent/100));
        }
        if (increased<0) increased=now;
        if (acknowledged>0 && !recovering && extra<24 && now-increased>=900) {
            increased=now;
            return Math.min(ceiling,current+Math.max(100000,ceiling/18));
        }
        return current;
    }
}

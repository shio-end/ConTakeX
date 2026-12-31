package dev.contakex;

/** Track application ACKs on the sender's monotonic clock. A fixed RTT alone is not backlog. */
final class VideoFlow {
    private final long[] sentAt=new long[128];
    private int sent, acknowledged;
    private final long[] bytesAt=new long[128];
    private long totalBytes,atSample,sampledAt=-1,measuredAt=-1000;
    private int delivery,pressure;
    private boolean blocked;
    private long lastSampleAck=-1;
    private int beforeBackoff;
    private boolean highRate;

    // Size the socket for one round trip plus a short burst. The codec and ACK loop
    // impose their own latency limits. The kernel can apply a different buffer size.
    synchronized int socketBytes(int rate) {
        long ms=best==Long.MAX_VALUE?32:Math.min(80,Math.max(12,best)+16);
        return (int)Math.min(512*1024,Math.max(40*1024,rate*ms/8000));
    }
    static int initialRate(int ceiling) {
        return Math.min(ceiling,8000000);
    }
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
        // A few large frames can already represent hundreds of milliseconds if the link
        // collapses. Stop feeding the socket earlier when a large burst is outstanding.
        long pendingBytes=sent-acknowledged>=128?Long.MAX_VALUE:totalBytes-bytesAt[acknowledged&127];
        if(highRate && pendingBytes>256*1024 && excess>=42 && now-lastAck>=45) starved=true;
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
        highRate=ceiling>=8000000;
        long extra=Math.max(age(now),recent)-base();
        recent=0;
        boolean stalled=blocked;
        blocked=false;
        // Require sustained rising delay or a backed-up socket for an early cut.
        boolean early=stalled || (pressure>=3 && extra>=28);
        if(extra>55 || early) {
            increased=now;
            beforeBackoff=current;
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
        // Gain bandwidth quickly on a clear link. Do not interpret a still image, an
        // isolated small ACK or a paused stream as proof of spare capacity.
        if(current>=ceiling || recovering || lastAck==lastSampleAck || pressure!=0 || extra>=23)
            return current;
        boolean recentDelivery=delivery>0 && now-measuredAt<400;
        boolean busy=highRate && recentDelivery && delivery>=current*0.60;
        boolean probing=beforeBackoff>0 && now-lastBackoff<1400 && current>=beforeBackoff*0.65;
        boolean clear=busy && extra<=13 && !probing;
        long interval=clear?240:busy?480:750;
        if(now-increased>=interval && now-lastBackoff>=400) {
            if(recentDelivery && delivery<current/4) return current;
            increased=now; lastSampleAck=lastAck;
            int gain=clear?current/3:busy?current/12:Math.min(ceiling/18,current/9);
            return Math.min(ceiling,current+Math.max(60000,gain));
        }
        return current;
    }
}

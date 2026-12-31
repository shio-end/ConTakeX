package dev.contakex;

/** Map sender intervals onto local monotonic presentation times without buffering a whole GOP. */
final class FramePacer {
    private final long intervalNs;
    private long lastPts=-1,lastNs;
    FramePacer(int fps) { intervalNs=1000000000L/Math.max(1,fps); }
    long schedule(long ptsUs,long nowNs,int waiting) {
        long when=nowNs;
        if(waiting==0 && lastPts>=0 && ptsUs>lastPts && ptsUs-lastPts<=50000 &&
                nowNs-lastNs<50000000L) {
            long delta=Math.min(intervalNs,(ptsUs-lastPts)*1000L);
            // Absorb small jitter without carrying a full extra refresh of latency forward.
            long cap=Math.min(intervalNs/3,5000000L);
            when=Math.max(nowNs,Math.min(nowNs+cap,lastNs+delta));
        }
        if(lastNs>nowNs) when=Math.max(when,lastNs);
        lastNs=when; lastPts=ptsUs;
        return when;
    }
}

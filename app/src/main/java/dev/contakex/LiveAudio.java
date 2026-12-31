package dev.contakex;

import java.io.*;
import java.util.Arrays;

/** Interleaved little-endian PCM. Ten milliseconds per independent block, no container or file. */
final class LiveAudio {
    static final int RATE=48000, FRAMES=480, BYTES=FRAMES*2*2;
    static final long STEP=10000L, MAX_AGE=80000L;
    static long now() { return System.nanoTime()/1000L; }

    static final class Block {
        final byte[] pcm=new byte[BYTES];
        long pts,queued;
        private GameAudio codec;
        private byte[] compact;
        private void prepare() {
            if(codec==null) { codec=new GameAudio(); compact=new byte[GameAudio.BYTES]; }
        }
        void copy(Block other) {
            pts=other.pts; queued=other.queued;
            System.arraycopy(other.pcm,0,pcm,0,BYTES);
        }
        boolean silent() {
            for(byte sample:pcm) if(sample!=0) return false;
            return true;
        }
        void write(DataOutput out) throws IOException { write(out,false); }
        void write(DataOutput out,boolean small) throws IOException {
            out.writeByte(Wire.SOUND);
            out.writeLong(pts);
            boolean zero=silent();
            out.writeShort(zero?0:small?GameAudio.BYTES:BYTES);
            if(zero) return;
            if(small) { prepare(); codec.pack(pcm,compact); out.write(compact); }
            else out.write(pcm);
        }
        void read(DataInput in) throws IOException { read(in,false); }
        void read(DataInput in,boolean small) throws IOException {
            pts=in.readLong();
            int n=in.readUnsignedShort();
            if(pts<0 || pts>Long.MAX_VALUE/2 || (n!=0 && n!=(small?GameAudio.BYTES:BYTES))) throw new IOException("invalid PCM block");
            if(n==0) Arrays.fill(pcm,(byte)0);
            else if(small) { prepare(); in.readFully(compact); codec.unpack(compact,pcm); }
            else in.readFully(pcm);
        }
    }
    // Fixed-size queue on each end. Never hold a lock while reading, writing or playing sound.
    private final Block[] ring=new Block[8];
    private int head,size;
    private boolean closed;
    LiveAudio() {
        for(int i=0;i<ring.length;i++) ring[i]=new Block();
    }
    synchronized void push(Block b,long now) {
        if(closed) return;
        if(size==ring.length) pop();
        Block slot=ring[(head+size++)%ring.length];
        slot.copy(b); slot.queued=now;
        notifyAll();
    }
    private void pop() { head=(head+1)%ring.length; size--; }
    synchronized boolean poll(Block dest,long now) {
        while(size>0 && now-ring[head].queued>MAX_AGE) pop();
        if(size==0 || closed) return false;
        dest.copy(ring[head]); pop(); return true;
    }
    synchronized boolean await(Block dest) throws InterruptedException {
        while(!closed) {
            if(poll(dest,now())) return true;
            wait();
        }
        return false;
    }
    synchronized void close() {
        closed=true; size=0;
        for(Block b:ring) Arrays.fill(b.pcm,(byte)0);
        notifyAll();
    }

    // Both PTS values originate on the same sender. Only compare differences between clocks.
    static final class Sync {
        private long videoPts,renderedAt;
        synchronized void displayed(long pts,long localUs) { videoPts=pts; renderedAt=localUs; }
        synchronized long delay(long audioPts,long localUs,long bufferedUs) {
            if(renderedAt==0 || localUs-renderedAt>500000 || videoPts<0 || videoPts>Long.MAX_VALUE/2)
                return 0;
            long offset=audioPts-videoPts;
            if(offset>500000 || offset< -500000) return 0;
            long lead=offset-(localUs-renderedAt)-bufferedUs;
            // A late packet can be skipped independently. Never hold video for slow audio.
            return lead< -110000 ? -1 : Math.max(0,Math.min(30000,lead));
        }
    }

    static long timestamp(long now,long firstFrame,long stampFrame,long stampUs,long previous) {
        long candidate=now-STEP;
        if(stampUs>0 && Math.abs(firstFrame-stampFrame)<RATE) {
            long measured=stampUs+(firstFrame-stampFrame)*1000000L/RATE;
            if(measured<=now && measured>=now-MAX_AGE) candidate=measured;
        }
        // Reads often arrive in pairs. Smooth small scheduling differences between them.
        if(previous>0 && Math.abs(candidate-previous-STEP)<20000) return previous+STEP;
        return Math.max(previous+1,candidate);
    }
}

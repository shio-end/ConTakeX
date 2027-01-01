package dev.contakex;

import java.io.*;

/** Snapshot of stable finger slots. Lifted slots include their final position. */
final class PadFrame {
    static final int LIMIT=4, ALL=(1<<LIMIT)-1;
    final int generation,before,after;
    final long stamp;
    private final int[] positions;

    PadFrame(int generation,int before,int after,long stamp,int[] positions) {
        this.generation=generation; this.before=before; this.after=after;
        this.stamp=stamp; this.positions=positions.clone();
    }
    static int pack(float x,float y) {
        return (Math.round(65535*Math.max(0f,Math.min(1f,x)))<<16)
                | Math.round(65535*Math.max(0f,Math.min(1f,y)));
    }
    int x(int slot,int width) { return Math.round((positions[slot]>>>16)*(width-1)/65535f); }
    int y(int slot,int height) { return Math.round((positions[slot]&65535)*(height-1)/65535f); }
    boolean sameHold(PadFrame previous) {
        if(previous==null || previous.generation!=generation || !moving() || previous.after!=after)
            return false;
        for(int i=0;i<LIMIT;i++)
            if((after & (1<<i))!=0 && positions[i]!=previous.positions[i]) return false;
        return true;
    }
    boolean moving() { return before==after; }
    boolean pressed() { return (after & ~before)!=0; }
    void write(DataOutput out) throws IOException {
        out.writeByte(Wire.PAD);
        out.writeInt(generation);
        out.writeByte((before<<4)|after);
        if(pressed()) out.writeLong(stamp);
        for(int i=0;i<LIMIT;i++) if(((before|after)&(1<<i))!=0) out.writeInt(positions[i]);
    }
    static PadFrame read(DataInput in) throws IOException {
        int id=in.readInt(), masks=in.readUnsignedByte();
        int old=masks>>>4, next=masks&ALL;
        if(id<1 || masks==0 || (next!=0 && Integer.bitCount(old^next)>1))
            throw new IOException("invalid pointer transition");
        long stamp=(next & ~old)!=0?in.readLong():0;
        if(stamp<0) throw new IOException("invalid pointer time");
        int[] p=new int[LIMIT];
        for(int i=0;i<LIMIT;i++) if(((old|next)&(1<<i))!=0) p[i]=in.readInt();
        return new PadFrame(id,old,next,stamp,p);
    }
}

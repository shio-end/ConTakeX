package dev.contakex;

import java.io.*;

/** A short-edge target keeps portrait, landscape and foldable content proportional. */
final class StreamSpec {
    static final int NATIVE=4, CUSTOM=5;
    static final int MAX_SHORT=2160, MAX_LONG=4096, MAX_KBPS=60000, MAX_FPS=120;
    final int mode, edge, fps, kbps;
    // Viewer preference only. Enable extended commands after FORMAT capability negotiation.
    final boolean gaming;
    StreamSpec gaming(boolean on) { return new StreamSpec(mode,edge,fps,kbps,on); }

    static final class Source {
        final int w,h,hz;
        Source(int width,int height,int refresh) {
            if (width<16 || height<16 || width>16384 || height>16384 || refresh<1 || refresh>1000)
                throw new IllegalArgumentException("screen");
            w=width; h=height; hz=refresh;
        }
        int limit(int requested) { return Math.min(hz,requested); }
        String description() { return w+" × "+h+" px  ·  "+hz+" Hz"; }
    }
    StreamSpec(int mode,int edge,int fps,int kbps) {
        this(mode,edge,fps,kbps,false);
    }
    private StreamSpec(int mode,int edge,int fps,int kbps,boolean gaming) {
        this.gaming=gaming;
        if (mode<0 || mode>CUSTOM || fps<10 || fps>MAX_FPS || kbps<500 || kbps>MAX_KBPS)
            throw new IllegalArgumentException("video limits");
        if (mode<CUSTOM && edge!=(mode==NATIVE?0:Wire.SHORT_EDGE[mode]))
            throw new IllegalArgumentException("preset");
        if (mode==CUSTOM && (edge<320 || edge>MAX_SHORT))
            throw new IllegalArgumentException("short edge");
        this.mode=mode; this.edge=edge; this.fps=fps; this.kbps=kbps;
    }
    static StreamSpec preset(int mode) {
        if (mode==NATIVE) return new StreamSpec(mode,0,60,24000);
        if (mode==CUSTOM) return new StreamSpec(mode,1080,60,12000);
        if (mode<0 || mode>=Wire.PROFILES.length) throw new IllegalArgumentException();
        return new StreamSpec(mode,Wire.SHORT_EDGE[mode],Wire.FPS[mode],Wire.RATE[mode]/1000);
    }
    // Keep the existing NATIVE wire representation so older peers can read the preset.
    static StreamSpec lightGame() { return new StreamSpec(CUSTOM,540,30,2800); }
    boolean isLightGame() { return mode==CUSTOM && edge==540 && fps==30 && kbps==2800; }
    static StreamSpec highSpeed() { return new StreamSpec(NATIVE,0,MAX_FPS,MAX_KBPS); }
    boolean isHighSpeed() { return mode==NATIVE && fps==MAX_FPS && kbps==MAX_KBPS; }
    String label() { return isLightGame()?"ลดภาระเครื่องแชร์":isHighSpeed()?"เน็ตความเร็วสูง":mode==NATIVE?"ตามจอจริง":mode==CUSTOM?"กำหนดเอง":Wire.PROFILES[mode]; }
    int legacy() { return mode<Wire.PROFILES.length?mode:1; }
    static String mbps(int kbps) {
        return java.math.BigDecimal.valueOf(kbps,3).stripTrailingZeros().toPlainString();
    }
    static int parseRate(String s) {
        if (!s.matches("[0-9]{1,2}([.][0-9]{1,3})?")) throw new IllegalArgumentException("Mbps");
        return new java.math.BigDecimal(s).movePointRight(3).intValueExact();
    }
    String description(Source screen) {
        int[] fit=size(screen.w,screen.h);
        return fit[0]+" × "+fit[1]+"  ·  "+screen.limit(fps)+" fps  ·  "+mbps(kbps)+" Mbps";
    }
    int[] size(int w,int h) { return size(w,h,MAX_SHORT,2); }
    int[] size(int w,int h,int fallback,int alignment) {
        int shortSide=Math.min(w,h), longSide=Math.max(w,h);
        int cap=Math.min(fallback,edge==0?MAX_SHORT:edge);
        double scale=Math.min(1,Math.min((double)cap/shortSide,(double)MAX_LONG/longSide));
        int small=Math.min(shortSide,Math.min(cap,(int)Math.round(shortSide*scale)));
        small=Math.max(16,small/alignment*alignment);
        double proportional=(double)longSide*small/shortSide;
        int large=Math.min(Math.min(longSide,MAX_LONG)/alignment*alignment,
                (int)Math.round(proportional/alignment)*alignment);
        return w<=h ? new int[]{small,large}:new int[]{large,small};
    }
    void write(DataOutput out) throws IOException {
        out.writeByte(Wire.CHOOSE);
        out.writeByte(mode); out.writeInt(edge); out.writeInt(fps); out.writeInt(kbps);
    }
    static StreamSpec read(DataInput in) throws IOException {
        if (in.readUnsignedByte()!=Wire.CHOOSE) throw new IOException("expected selection");
        try { return new StreamSpec(in.readUnsignedByte(),in.readInt(),in.readInt(),in.readInt()); }
        catch (IllegalArgumentException e) { throw new IOException("video selection",e); }
    }
}

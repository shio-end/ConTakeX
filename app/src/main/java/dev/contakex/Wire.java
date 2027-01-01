package dev.contakex;

import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.Locale;

/** Framing inside a Tailscale tunnel. All multi-byte fields are big endian. */
final class Wire implements Closeable {
    static final int PORT = 47931, MAGIC = 0x43545801;
    static final int WAIT = 1, FORMAT = 2, VIDEO = 3, PING = 4;
    static final int ACK = 5, GESTURE = 6, BACK = 7, HOME = 8, RECENTS = 9, PONG = 10;
    // v0.1 viewers read the FORMAT capability as a boolean. Bit 0 keeps
    // that behavior, and bit 1 enables streamed single-finger input.
    static final int CONTROL=1, LIVE_TOUCH=2, TIMING=4;
    static final int PROBE=15, FAST=3;
    static final int METRICS=8, SUBSCRIBE=18, STATS=19, TIMED_DOWN=20, TOUCH_ACK=21;
    // PLAYBACK is a FORMAT capability. Send no new packet until the viewer opts in.
    static final int PLAYBACK=16, LISTEN=22, SOUND=23, SOUND_END=24, LEAVE_SOUND=25;
    static final int MULTI=32, COMPACT=64, VOLUME=128;
    static final int PAD=26, LISTEN_SMALL=27, QUIETER=28, LOUDER=29;
    static boolean volume(int type) { return type==QUIETER || type==LOUDER; }
    static final int DOWN=11, MOVE=12, UP=13;
    static final int OFFER=0x43545803, TRUST=14, RESUME=0x43545804;
    static final int SCREEN=16, CHOOSE=17, OPTIONS=0x100;
    static final int HOST_SCREEN=30, HOST_READY=31;
    // Negative probes cannot be clock readings. Older control hosts silently ignore them.
    static final long CHECK_RECOVERY=-11L;
    static final int RECOVERY=32;
    static final int CHOICE_TIMEOUT=120000;
    boolean options;
    byte[] offered;
    void sendScreen(StreamSpec.Source s,StreamSpec fixed) throws IOException {
        out.writeByte(fixed==null?SCREEN:HOST_SCREEN);
        out.writeInt(s.w); out.writeInt(s.h); out.writeInt(s.hz);
        if(fixed!=null) fixed.write(out);
        out.flush();
    }
    StreamSpec receiveChoice(StreamSpec fixed) throws IOException {
        if(fixed==null) return StreamSpec.read(in);
        // A host preset can only be acknowledged, never changed by the remote.
        if(in.readUnsignedByte()!=HOST_READY) throw new IOException("expected host preset acknowledgement");
        return fixed;
    }
    StreamSpec.Source readScreen() throws IOException {
        try { return new StreamSpec.Source(in.readInt(),in.readInt(),in.readInt()); }
        catch (IllegalArgumentException invalid) { throw new IOException("invalid display",invalid); }
    }
    static final int MAX_PACKET = 8 * 1024 * 1024;
    static final String[] PROFILES = {"คมชัดสูงสุด", "สมดุล", "ประหยัดเน็ต", "ตอบสนองไว"};
    static final int[] LONG_EDGE = {3200, 2400, 1600, 1600};
    static final int[] SHORT_EDGE = {1440, 1080, 720, 720};
    static final int[] FPS = {60, 60, 30, 60};
    static final int[] RATE = {24000000, 12000000, 4000000, 4800000};
    final Socket socket;
    private final Socket transport;
    final DataInputStream in;
    final DataOutputStream out;

    Wire(Socket s) throws IOException {
        this(s,s);
    }
    Wire(Socket s,Socket transport) throws IOException {
        socket = s;
        this.transport=transport;
        s.setTcpNoDelay(true);
        in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 65536));
        out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 65536));
    }

    static String pin() {
        return String.format(Locale.US, "%08d", new SecureRandom().nextInt(100000000));
    }

    static boolean tailAddress(InetAddress ip) {
        byte[] a = ip.getAddress();
        return a.length == 4 && a[0] == 100 && (a[1] & 192) == 64;
    }

    static InetAddress address(String ip) throws IOException {
        String[] parts = ip.split("\\.", -1);
        byte[] bytes = new byte[4];
        if (parts.length != 4) throw new IOException();
        for (int i=0; i<4; i++) {
            if (!parts[i].matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(parts[i]) > 255)
                throw new IOException();
            bytes[i] = (byte)Integer.parseInt(parts[i]);
        }
        InetAddress result = InetAddress.getByAddress(bytes);
        if (!tailAddress(result)) throw new IOException();
        return result;
    }

    void hello(String pin, int profile) throws IOException {
        hello(pin,profile,null);
    }

    void hello(String pin,int profile,byte[] device) throws IOException {
        if (!pin.matches("[0-9]{8}") || (device!=null && device.length!=32)) throw new IOException();
        out.writeInt((device==null?MAGIC:OFFER)|(options?OPTIONS:0));
        out.writeInt(Integer.parseInt(pin));
        out.writeByte(profile);
        if (device!=null) out.write(device);
        out.flush();
    }

    int verify(String pin) throws IOException {
        return verify(pin,null);
    }

    String matched;
    int verify(String fresh,String remembered) throws IOException {
        matched=null;
        int version=in.readInt();
        options=(version&OPTIONS)!=0; version&=~OPTIONS;
        if (version!=MAGIC && version!=OFFER) throw new IOException();
        int code=in.readInt();
        String match=fresh!=null && code==Integer.parseInt(fresh) ? fresh :
            remembered!=null && code==Integer.parseInt(remembered) ? remembered : null;
        if (match==null) throw new IOException();
        int profile = in.readUnsignedByte();
        if (profile >= PROFILES.length) throw new IOException();
        if (version==OFFER) { offered=new byte[32]; in.readFully(offered); }
        matched=match;
        out.writeByte(WAIT);
        out.flush();
        return profile;
    }

    void resume(int quality) throws IOException {
        out.writeInt(RESUME|(options?OPTIONS:0)); out.writeByte(quality); out.flush();
    }
    int receiveResume() throws IOException {
        int version=in.readInt();
        options=(version&OPTIONS)!=0;
        if ((version&~OPTIONS)!=RESUME) throw new IOException();
        int quality=in.readUnsignedByte();
        if (quality>=PROFILES.length) throw new IOException();
        return quality;
    }

    static int[] size(int width, int height, int profile) {
        double scale = Math.min(1.0, Math.min(
            (double)LONG_EDGE[profile]/Math.max(width,height),
            (double)SHORT_EDGE[profile]/Math.min(width,height)));
        return new int[] { Math.max(16, (int)(width*scale)/16*16),
                           Math.max(16, (int)(height*scale)/16*16) };
    }

    static int length(int n) throws IOException {
        if (n <= 0 || n > MAX_PACKET) throw new IOException();
        return n;
    }

    void writeVideo(int seq,int flags,long pts,byte[] data,int count) throws IOException {
        out.writeByte(VIDEO);
        out.writeInt(seq); out.writeInt(flags); out.writeLong(pts);
        out.writeInt(length(count)); out.write(data,0,count);
    }

    static void timedDown(DataOutputStream out,long stamp,int id,float x,float y) throws IOException {
        if(stamp<0 || id<1 || !valid(x) || !valid(y)) throw new IOException();
        out.writeByte(TIMED_DOWN); out.writeLong(stamp); out.writeInt(id);
        out.writeFloat(x); out.writeFloat(y);
    }
    static void touch(DataOutputStream out,int type,int id,float x,float y) throws IOException {
        if (type<DOWN || type>UP || !valid(x) || !valid(y) || id<1) throw new IOException();
        out.writeByte(type); out.writeInt(id); out.writeFloat(x); out.writeFloat(y);
    }

    static boolean valid(float u) { return u >= 0 && u <= 1; }

    @Override public void close() {
        // Unblock a TLS reader/writer without touching a later connection.
        if (transport!=socket) close(transport);
        close(socket);
    }
    static void close(Closeable c) {
        if (c != null) try { c.close(); } catch (IOException ignored) {}
    }
}

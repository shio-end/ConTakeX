package dev.contakex;

import android.hardware.display.*;
import android.media.*;
import android.media.projection.MediaProjection;
import android.os.*;
import android.view.Surface;
import java.io.*;
import java.nio.ByteBuffer;

final class Encoder implements AutoCloseable {
    static final String MIME = MediaFormat.MIMETYPE_VIDEO_AVC;
    private final VideoFlow flow;
    private final Wire peer;
    private final ShareService host;
    private final VirtualDisplay display;
    private MediaCodec codec;
    private Surface input;
    private int width, height, rate, maxRate, configuredFps;
    private long lastPing;
    private byte[] data = new byte[65536];

    Encoder(VirtualDisplay display, Wire peer, ShareService host, VideoFlow flow) {
        this.display=display; this.flow=flow;
        this.peer = peer;
        this.host = host;
    }

    private void prepare(int[] size,StreamSpec choice,int fps,boolean fast) throws IOException {
        width=size[0]; height=size[1]; configuredFps=fps;
        maxRate=choice.kbps*1000;
        rate=choice.mode==Wire.FAST?Math.max(500000,maxRate/2):maxRate;
        MediaFormat f = MediaFormat.createVideoFormat(MIME,width,height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE,rate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE,fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
        f.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
        if (fast) {
            f.setInteger(MediaFormat.KEY_PRIORITY,0);
            f.setInteger(MediaFormat.KEY_LATENCY,0);
            f.setInteger(MediaFormat.KEY_OPERATING_RATE,fps);
            if (choice.mode==Wire.FAST) f.setInteger(MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
        }
        f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER,(float)fps);
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER,choice.mode==Wire.FAST?100000L:300000L);
        codec = MediaCodec.createEncoderByType(MIME);
        codec.configure(f,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
        input = codec.createInputSurface();
        codec.start();
    }

    private void configure(int w,int h,int dpi,StreamSpec choice,int generation,boolean control) throws IOException {
        display.setSurface(null);
        releaseCodec();
        int target=Math.min(host.refreshHz(),choice.fps);
        int[][] attempts={{2160,2,target},{2160,16,target},{2160,2,60},{1440,2,60},
                {1080,2,60},{1080,16,30},{720,2,30},{720,16,24},{480,16,24}};
        java.util.Set<String> tried=new java.util.HashSet<>();
        // Keep a single VirtualDisplay. Try the exact even width before aligning to codec blocks.
        for (int[] attempt:attempts) {
            int fps=Math.min(target,attempt[2]);
            int[] size=peer.options ? choice.size(w,h,attempt[0],attempt[1])
                : Wire.size(w,h,attempt[0]>=1440?choice.legacy():attempt[0]>=1080?
                        Math.max(1,choice.legacy()):2);
            if (!tried.add(size[0]+"x"+size[1]+"@"+fps)) continue;
            try {
                try { prepare(size,choice,fps,true); }
                catch (IOException | RuntimeException unsupported) {
                    releaseCodec(); prepare(size,choice,fps,false);
                }
                break;
            } catch (IOException | RuntimeException e) { releaseCodec(); }
        }
        if (codec==null) throw new IOException("No supported encoder format");
        display.resize(width,height,dpi);
        display.setSurface(input);
        peer.out.writeByte(Wire.FORMAT);
        peer.out.writeInt(generation);
        peer.out.writeInt(width);
        peer.out.writeInt(height);
        peer.out.writeByte(control ? Wire.CONTROL | Wire.LIVE_TOUCH | Wire.TIMING : 0);
        if (peer.options) {
            peer.out.writeInt(configuredFps);
            peer.out.writeInt(maxRate/1000);
        }
        peer.out.flush();
    }

    private void flow(long now) throws IOException {
        long stamp=flow.takeProbe();
        if (stamp>=0) {
            peer.out.writeByte(Wire.PROBE); peer.out.writeLong(stamp); peer.out.flush();
        }
        if (now-lastPing >= 1000) {
            lastPing = now;
            peer.out.writeByte(Wire.PING);
            peer.out.writeLong(now);
            peer.out.flush();
        }
        if (flow.needKey(now)) {
            Bundle sync=new Bundle();
            sync.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME,0);
            try { codec.setParameters(sync); } catch (IllegalArgumentException ignored) {}
        }
        int next=flow.bitrate(now,rate,maxRate);
        if (next != rate) {
            Bundle b = new Bundle();
            b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE,next);
            try { codec.setParameters(b); rate = next; } catch (IllegalArgumentException ignored) {}
        }
    }

    void stream(Lobby session,int dpi,StreamSpec choice) throws IOException {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        // Bound the OS send queue so old pictures cannot sit behind multiple MB of video.
        peer.socket.setSendBufferSize((choice.mode==Wire.FAST ? 40 : 96)*1024);
        int generation = 0;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (host.current(peer)) {
            ShareService.Geometry g = host.screen;
            if (g.id != generation) {
                generation = g.id;
                configure(g.w,g.h,dpi,choice,generation,session.control && g.full);
            }
            flow(SystemClock.elapsedRealtime());
            int index = codec.dequeueOutputBuffer(info,8500);
            if (index < 0) continue;
            if (info.size==0 || !flow.transmit(SystemClock.elapsedRealtime(),
                    (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0,
                    (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME)!=0)) {
                codec.releaseOutputBuffer(index,false); continue;
            }
            ByteBuffer buffer = codec.getOutputBuffer(index);
            int n = Wire.length(info.size);
            if (data.length < n) data = new byte[n];
            buffer.get(data,0,n);
            codec.releaseOutputBuffer(index,false);
            peer.out.writeByte(Wire.VIDEO);
            peer.out.writeInt(flow.mark(SystemClock.elapsedRealtime()));
            peer.out.writeInt(info.flags & (MediaCodec.BUFFER_FLAG_CODEC_CONFIG | MediaCodec.BUFFER_FLAG_KEY_FRAME));
            peer.out.writeLong(info.presentationTimeUs);
            peer.out.writeInt(n);
            peer.out.write(data,0,n);
            peer.out.flush();
        }
    }

    private void releaseCodec() {
        if (codec != null) { codec.release(); codec = null; }
        if (input != null) { input.release(); input = null; }
    }
    @Override public void close() {
        try { display.setSurface(null); } finally { releaseCodec(); }
    }
}

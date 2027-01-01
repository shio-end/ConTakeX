package dev.contakex;

import android.media.*;
import android.os.*;
import android.view.Surface;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Asynchronous output ensures that a static screen's last frame is rendered immediately. */
final class Decoder extends MediaCodec.Callback implements AutoCloseable {
    private final BlockingQueue<Integer> inputs=new LinkedBlockingQueue<>();
    private final HandlerThread output=new HandlerThread("render",android.os.Process.THREAD_PRIORITY_DISPLAY);
    private final AtomicInteger frames=new AtomicInteger();
    private final MediaCodec codec;
    private final AtomicInteger waiting=new AtomicInteger();
    private volatile long lastShown;
    private final int target;
    private final FramePacer pacer;
    final CastStats.DecodeTimes times=new CastStats.DecodeTimes();
    private final LiveAudio.Sync sync;
    final boolean hardware;
    private volatile long latestPts;
    private volatile boolean failed;

    Decoder(Surface screen,int w,int h,int fps,LiveAudio.Sync sync) throws IOException {
        this.sync=sync;
        target=fps; pacer=new FramePacer(fps);
        try { screen.setFrameRate(fps,Surface.FRAME_RATE_COMPATIBILITY_DEFAULT); }
        catch(IllegalStateException|IllegalArgumentException ignored) {}
        MediaFormat f=MediaFormat.createVideoFormat(ScreenEncoder.MIME,w,h);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,Math.min(Wire.MAX_PACKET,w*h));
        codec=MediaCodec.createDecoderByType(ScreenEncoder.MIME);
        hardware=codec.getCodecInfo().isHardwareAccelerated();
        output.start();
        try {
            if (codec.getCodecInfo().getCapabilitiesForType(ScreenEncoder.MIME)
                .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency))
                f.setInteger(MediaFormat.KEY_LOW_LATENCY,1);
            f.setInteger(MediaFormat.KEY_PRIORITY,0);
            codec.setCallback(this,new Handler(output.getLooper()));
            codec.configure(f,screen,null,0);
            codec.start();
        } catch (RuntimeException e) { close(); throw e; }
    }

    int read(DataInputStream in,boolean canRecover) throws IOException,InterruptedException {
        int flags=in.readInt();
        long pts=in.readLong();
        int n=Wire.length(in.readInt());
        if ((flags & ~(MediaCodec.BUFFER_FLAG_CODEC_CONFIG|MediaCodec.BUFFER_FLAG_KEY_FRAME))!=0)
            throw new IOException();
        // Receive this packet while the hardware is still working on the preceding frame.
        // Never hold a codec input buffer while waiting for a slow network read.
        if(scratch.length<n) scratch=new byte[n];
        in.readFully(scratch,0,n);
        boolean video=(flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0;
        // The entire packet must be consumed before reporting a stall. Keep reading
        // subsequent control/audio packets until a fresh FORMAT replaces this codec.
        if(failed && canRecover) return -n;
        if(video) times.received(pts,System.nanoTime());
        try {
            int timeout=canRecover?(lastShown==0?450:100):1000;
            Integer index=inputs.poll(timeout,TimeUnit.MILLISECONDS);
            if(failed || index==null) throw new IllegalStateException("decoder unavailable");
            ByteBuffer b=codec.getInputBuffer(index);
            if(b==null || n>b.remaining()) throw new IllegalStateException("decoder buffer");
            b.put(scratch,0,n);
            if(video) { latestPts=pts; waiting.incrementAndGet(); }
            codec.queueInputBuffer(index,0,n,pts,flags);
            return video?n:0;
        } catch(IllegalStateException e) {
            failed=true;
            if(canRecover) return -n;
            throw new IOException("decoder unavailable",e);
        }
    }

    private byte[] scratch=new byte[65536];
    int rendered() { return frames.getAndSet(0); }
    @Override public void onInputBufferAvailable(MediaCodec c,int i) { inputs.offer(i); }
    @Override public void onOutputBufferAvailable(MediaCodec c,int i,MediaCodec.BufferInfo info) {
        if (failed) return;
        try {
            // Decode every reference frame. Skip only stale presentation when catching up.
            long now=SystemClock.elapsedRealtime();
            int queued=waiting.updateAndGet(n->Math.max(0,n-1));
            boolean show=CastStats.show(queued,now-lastShown,info.presentationTimeUs>=latestPts,target);
            // The remote presentation timestamp is not on this phone's clock.
            if (show) {
                long submitted=pacer.schedule(info.presentationTimeUs,System.nanoTime(),queued);
                long pts=info.presentationTimeUs;
                c.releaseOutputBuffer(i,submitted);
                times.submitted(pts,submitted);
                sync.displayed(pts,submitted/1000L);
            }
            else c.releaseOutputBuffer(i,false);
            if (show) { frames.incrementAndGet(); lastShown=now; }
        } catch (IllegalStateException e) { failed=true; }
    }
    @Override public void onError(MediaCodec c,MediaCodec.CodecException e) { failed=true; }
    @Override public void onOutputFormatChanged(MediaCodec c,MediaFormat f) {}
    @Override public void close() {
        failed=true;
        output.quitSafely();
        codec.release();
    }
}

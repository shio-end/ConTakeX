package dev.contakex;

import android.media.*;
import android.os.Build;
import android.os.Process;

/** A separate bounded playback worker keeps a slow speaker off the network and decoder threads. */
final class SoundPlayer implements AutoCloseable {
    private final LiveAudio pipe=new LiveAudio();
    private final LiveAudio.Sync sync;
    private final Thread thread=new Thread(this::run,"live-sound");
    private final Runnable onFailure;
    private volatile boolean closed,muted;
    private volatile long lastSignal;
    private volatile AudioTrack output;

    SoundPlayer(LiveAudio.Sync sync,Runnable onFailure) {
        this.sync=sync; this.onFailure=onFailure;
        thread.start();
    }
    void offer(LiveAudio.Block block) {
        long now=LiveAudio.now();
        if(!block.silent()) lastSignal=now;
        pipe.push(block,now);
    }
    boolean signal() { return lastSignal!=0 && LiveAudio.now()-lastSignal<1500000; }
    void mute(boolean value) {
        muted=value;
        AudioTrack track=output;
        if(track!=null) try { track.setVolume(value?0f:1f); } catch(IllegalStateException ignored) {}
    }
    private AudioTrack open() {
        int mask=AudioFormat.CHANNEL_OUT_STEREO;
        int min=AudioTrack.getMinBufferSize(LiveAudio.RATE,mask,AudioFormat.ENCODING_PCM_16BIT);
        if(min<=0) throw new IllegalStateException("unsupported sound output");
        AudioAttributes attrs=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build();
        AudioFormat fmt=new AudioFormat.Builder().setSampleRate(LiveAudio.RATE)
                .setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
        return new AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(Math.max(min,LiveAudio.BYTES*4))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
    }
    private void run() {
        AudioTrack track=null;
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            if(closed) return;
            track=open();
            output=track;
            if(closed) return;
            track.setVolume(muted?0f:1f);
            if(Build.VERSION.SDK_INT>=31) track.setStartThresholdInFrames(LiveAudio.FRAMES*2);
            track.play();
            LiveAudio.Block b=new LiveAudio.Block();
            long written=0;
            while(pipe.await(b)) {
                long queuedFrames=Math.max(0,written-Integer.toUnsignedLong(track.getPlaybackHeadPosition()));
                long delay=sync.delay(b.pts,LiveAudio.now(),queuedFrames*1000000L/LiveAudio.RATE);
                if(delay<0) continue;
                if(delay>1000) Thread.sleep(delay/1000);
                int at=0;
                while(!closed && at<LiveAudio.BYTES && LiveAudio.now()-b.queued<=LiveAudio.MAX_AGE) {
                    int n=track.write(b.pcm,at,LiveAudio.BYTES-at,AudioTrack.WRITE_NON_BLOCKING);
                    if(n<0) throw new IllegalStateException("audio output failed");
                    if(n==0) { Thread.sleep(2); continue; }
                    at+=n;
                    written+=n/4;
                }
            }
        } catch(InterruptedException stop) { Thread.currentThread().interrupt(); }
        catch(RuntimeException problem) { if(!closed) onFailure.run(); }
        finally {
            pipe.close(); output=null;
            if(track!=null) {
                try { track.pause(); track.flush(); } catch(RuntimeException ignored) {}
                track.release();
            }
        }
    }
    @Override public void close() {
        closed=true; mute(true); pipe.close(); thread.interrupt();
    }
}

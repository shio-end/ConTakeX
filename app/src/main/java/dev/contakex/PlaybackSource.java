package dev.contakex;

import android.media.*;
import android.media.projection.MediaProjection;
import android.os.Process;
import java.util.function.BooleanSupplier;

/** Captures only permitted app playback. No audio source selection or microphone fallback. */
final class PlaybackSource implements AutoCloseable {
    private final MediaProjection projection;
    private final BooleanSupplier allowed;
    private final Runnable wake;
    private final LiveAudio pending=new LiveAudio();
    private volatile boolean closed;
    volatile boolean ended,failed,recording;
    private final Thread thread=new Thread(this::run,"playback-capture");

    PlaybackSource(MediaProjection projection,BooleanSupplier allowed,Runnable wake) {
        this.projection=projection; this.allowed=allowed; this.wake=wake;
    }
    void start() { thread.start(); }
    boolean poll(LiveAudio.Block block) { return !closed && pending.poll(block,LiveAudio.now()); }

    static AudioPlaybackCaptureConfiguration config(MediaProjection projection) {
        return new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .excludeUid(Process.myUid()).build();
    }
    private AudioRecord open() {
        int mask=AudioFormat.CHANNEL_IN_STEREO;
        int min=AudioRecord.getMinBufferSize(LiveAudio.RATE,mask,AudioFormat.ENCODING_PCM_16BIT);
        if(min<=0) throw new IllegalStateException("unsupported playback capture");
        AudioFormat fmt=new AudioFormat.Builder().setSampleRate(LiveAudio.RATE)
                .setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
        return new AudioRecord.Builder().setAudioFormat(fmt)
                .setAudioPlaybackCaptureConfig(config(projection))
                .setBufferSizeInBytes(Math.max(min,LiveAudio.BYTES*6)).build();
    }
    private void run() {
        AudioRecord recorder=null;
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            if(closed || !allowed.getAsBoolean()) return;
            recorder=open();
            if(closed || !allowed.getAsBoolean()) return;
            recorder.startRecording();
            if(recorder.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
            recording=true;
            LiveAudio.Block block=new LiveAudio.Block();
            AudioTimestamp stamp=new AudioTimestamp();
            int filled=0;
            long frame=0,last=0,progress=LiveAudio.now();
            while(!closed && allowed.getAsBoolean()) {
                int n=recorder.read(block.pcm,filled,LiveAudio.BYTES-filled,AudioRecord.READ_NON_BLOCKING);
                if(n<0) throw new IllegalStateException("audio read failed");
                if(n==0) {
                    if(LiveAudio.now()-progress>2000000) throw new IllegalStateException("no playback input");
                    Thread.sleep(3); continue;
                }
                filled+=n;
                if(filled<LiveAudio.BYTES) continue;
                progress=LiveAudio.now();
                boolean valid;
                try { valid=recorder.getTimestamp(stamp,AudioTimestamp.TIMEBASE_MONOTONIC)==AudioRecord.SUCCESS; }
                catch(UnsupportedOperationException unsupported) { valid=false; }
                last=block.pts=LiveAudio.timestamp(progress,frame,stamp.framePosition,valid?stamp.nanoTime/1000L:0,last);
                frame+=LiveAudio.FRAMES; filled=0;
                if(closed || !allowed.getAsBoolean()) break;
                if(progress-last<=LiveAudio.MAX_AGE) { pending.push(block,progress); wake.run(); }
            }
        } catch(InterruptedException stop) { Thread.currentThread().interrupt(); }
        catch(RuntimeException problem) { failed=!closed; }
        finally {
            recording=false;
            if(recorder!=null) {
                try { recorder.stop(); } catch(RuntimeException ignored) {}
                try { recorder.release(); } catch(RuntimeException ignored) {}
            }
            pending.close(); ended=true; wake.run();
        }
    }
    @Override public void close() { closed=true; pending.close(); thread.interrupt(); wake.run(); }
}

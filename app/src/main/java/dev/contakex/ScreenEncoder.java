package dev.contakex;

import android.hardware.display.VirtualDisplay;
import android.media.*;
import android.os.Bundle;
import android.view.Surface;
import java.io.IOException;
import java.util.*;

/** Both the local test and the live sender use this Surface-to-AVC path. */
final class ScreenEncoder implements AutoCloseable {
    static final String MIME=MediaFormat.MIMETYPE_VIDEO_AVC;
    private final VirtualDisplay display;
    final int width,height,fps,ceiling;
    final boolean hardware;
    final String name;
    private final MediaCodec codec;
    private final Surface input;
    int rate;

    static ScreenEncoder open(VirtualDisplay display,int w,int h,int dpi,int hz,
                              StreamSpec choice,boolean legacy,boolean localTest) throws IOException {
        int target=Math.min(hz,choice.fps);
        // Preserve high refresh at 1440p or 1080p when native resolution is too large.
        int[][] attempts={{2160,2,target},{2160,16,target},{1440,2,target},{1080,2,target},
                {2160,2,90},{1440,2,90},{1080,2,90},{2160,2,60},{1440,2,60},
                {1080,2,60},{1080,16,30},{720,2,30},{720,16,24},{480,16,24}};
        List<MediaCodecInfo> hardware=new ArrayList<>();
        try {
            for (MediaCodecInfo c:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (c.isEncoder() && c.isHardwareAccelerated() && !c.isAlias() &&
                    Arrays.asList(c.getSupportedTypes()).contains(MIME)) hardware.add(c);
            }
        } catch (RuntimeException ignored) { hardware.clear(); }
        // Prefer a supported hardware size over falling back to a CPU encoder at full resolution.
        for (int pass=hardware.isEmpty()?1:0;pass<2;pass++) {
            // Avoid starting a full-resolution CPU encoder alongside a running game.
            StreamSpec selected=pass==1 && !localTest && !legacy?
                    StreamRecovery.limit(choice,StreamRecovery.LIGHT):choice;
            Set<String> tried=new HashSet<>();
            for (int[] attempt:attempts) {
                int fps=Math.min(selected.fps,Math.min(target,attempt[2]));
                int[] size=legacy ? Wire.size(w,h,attempt[0]>=1440?choice.legacy():attempt[0]>=1080?
                        Math.max(1,choice.legacy()):2) : selected.size(w,h,attempt[0],attempt[1]);
                if (!tried.add(size[0]+"x"+size[1]+"@"+fps)) continue;
                int candidates=pass==0?hardware.size():1;
                for(int i=0;i<candidates;i++) {
                    MediaCodecInfo c=pass==0?hardware.get(i):null;
                    int limit=selected.kbps*1000;
                    if(c!=null) try {
                        MediaCodecInfo.VideoCapabilities caps=c.getCapabilitiesForType(MIME).getVideoCapabilities();
                        if(!caps.areSizeAndRateSupported(size[0],size[1],fps)) continue;
                        limit=Math.min(limit,caps.getBitrateRange().getUpper());
                        if(limit<500000) continue;
                    } catch (RuntimeException e) { continue; }
                    for(int n=0;n<2;n++) {
                        try {
                            return new ScreenEncoder(display,size,dpi,fps,hz,selected,c,n==0,limit,localTest);
                        } catch(IOException|RuntimeException unavailable) { /* Retry without vendor hints. */ }
                    }
                }
            }
        }
        throw new IOException("No supported AVC encoder");
    }

    private ScreenEncoder(VirtualDisplay display,int[] size,int dpi,int fps,int refresh,StreamSpec spec,
                          MediaCodecInfo selected,boolean hints,int limit,boolean localTest) throws IOException {
        this.display=display;
        width=size[0]; height=size[1]; this.fps=fps; ceiling=limit;
        rate=localTest?ceiling:VideoFlow.initialRate(ceiling);
        MediaFormat f=MediaFormat.createVideoFormat(MIME,width,height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE,rate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE,fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
        f.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
        // Throttle only when a lower cadence was requested. Filtering a display
        // already at the target rate can discard frames on small timing variations.
        if(fps<refresh) f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER,(float)fps);
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER,spec.mode==Wire.FAST || spec.isHighSpeed()?100000L:300000L);
        if (hints) {
            f.setInteger(MediaFormat.KEY_PRIORITY,(fps<=30 && Math.min(width,height)<=540) || selected==null?1:0);
            f.setInteger(MediaFormat.KEY_LATENCY,0);
            f.setInteger(MediaFormat.KEY_OPERATING_RATE,fps);
            if (spec.mode==Wire.FAST || spec.isLightGame()) f.setInteger(MediaFormat.KEY_BITRATE_MODE,
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
        }
        codec=selected==null?MediaCodec.createEncoderByType(MIME):MediaCodec.createByCodecName(selected.getName());
        Surface created=null;
        try {
            hardware=codec.getCodecInfo().isHardwareAccelerated();
            name=codec.getName();
            codec.configure(f,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            input=created=codec.createInputSurface();
            codec.start();
            display.resize(width,height,dpi);
            display.setSurface(input);
        } catch (RuntimeException failed) {
            if (created!=null) created.release();
            codec.release();
            throw failed;
        }
    }
    int next(MediaCodec.BufferInfo info) {
        return codec.dequeueOutputBuffer(info,fps<=30?20000:12000);
    }
    void copy(int index,byte[] data,int size) throws IOException {
        java.nio.ByteBuffer b=codec.getOutputBuffer(index);
        if (b==null || size>b.remaining()) throw new IOException("invalid encoder output");
        b.get(data,0,size);
    }
    void release(int index) { codec.releaseOutputBuffer(index,false); }
    void requestKey() {
        Bundle b=new Bundle(); b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME,0);
        try { codec.setParameters(b); } catch(IllegalArgumentException ignored) {}
    }
    void adjust(VideoFlow flow,long now) {
        boolean key=flow.needKey(now);
        int next=flow.bitrate(now,rate,ceiling);
        if (key) requestKey();
        if (next!=rate) {
            Bundle b=new Bundle(); b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE,next);
            try { codec.setParameters(b); rate=next; } catch(IllegalArgumentException ignored) {}
        }
    }
    @Override public void close() {
        try { display.setSurface(null); } finally {
            try { codec.release(); } finally { input.release(); }
        }
    }
}

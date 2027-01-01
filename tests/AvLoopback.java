package dev.contakex;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** Optional FFmpeg smoke test. Produce and decode synthetic media through pipes only. */
public class AvLoopback {
    private static void require(boolean ok) {
        if(!ok) throw new AssertionError("bad live stream");
    }
    private static Process ffmpeg(String...args) throws IOException {
        List<String> cmd=new ArrayList<>(Arrays.asList("ffmpeg","-nostdin","-v","error"));
        cmd.addAll(Arrays.asList(args));
        return new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.INHERIT).start();
    }
    private static List<byte[]> generate(String size,int fps,int count) throws Exception {
        Process generator=ffmpeg("-f","lavfi","-i","testsrc2=size="+size+":rate="+fps,
                "-frames:v",String.valueOf(count),"-c:v","libx264","-threads","2","-preset","ultrafast",
                "-tune","zerolatency","-x264-params","aud=1:bframes=0","-f","h264","pipe:1");
        byte[] raw=generator.getInputStream().readAllBytes();
        require(generator.waitFor()==0);
        List<byte[]> frames=new ArrayList<>();
        int start=0;
        for(int i=0;i+4<raw.length;i++) {
            if(raw[i]==0 && raw[i+1]==0 && raw[i+2]==0 && raw[i+3]==1 && (raw[i+4]&31)==9) {
                if(i>start) frames.add(Arrays.copyOfRange(raw,start,i));
                start=i;
            }
        }
        frames.add(Arrays.copyOfRange(raw,start,raw.length));
        require(frames.size()==count);
        return frames;
    }
    private static LiveAudio.Block tone(int index) {
        LiveAudio.Block block=new LiveAudio.Block();
        block.pts=index*LiveAudio.STEP;
        for(int i=0;i<LiveAudio.FRAMES;i++) {
            double t=(index*LiveAudio.FRAMES+i)/(double)LiveAudio.RATE;
            for(int channel=0;channel<2;channel++) {
                int offset=i*4+channel*2;
                int sample=(int)(Math.sin(2*Math.PI*t*(channel==0?440:660))*9000);
                block.pcm[offset]=(byte)sample;
                block.pcm[offset+1]=(byte)(sample>>8);
            }
        }
        return block;
    }
    public static void main(String[] args) throws Exception {
        run("720x1280",60);
        int[] size=StreamSpec.lightGame().size(2400,1080);
        require(size[0]==1200 && size[1]==540);
        run(size[0]+"x"+size[1],StreamSpec.lightGame().fps);
    }
    private static void run(String size,int fps) throws Exception {
        int total=2*fps;
        List<byte[]> frames=generate(size,fps,total);
        Process decoder=ffmpeg("-threads","2","-f","h264","-i","pipe:0","-f","framecrc","pipe:1");
        CompletableFuture<Long> decoded=CompletableFuture.supplyAsync(()->new BufferedReader(
                new InputStreamReader(decoder.getInputStream())).lines().filter(s->!s.startsWith("#")).count());
        try(ServerSocket server=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
            Wire viewer=new Wire(new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort()));
            Wire host=new Wire(server.accept());
            OutputStream sink=decoder.getOutputStream()) {
            viewer.socket.setSoTimeout(5000);
            FutureTask<Void> sender=new FutureTask<>(()->{
                long start=System.nanoTime();
                int v=0,a=0;
                while(a<200 || v<total) {
                    boolean audio=a*LiveAudio.STEP<=v*1000000L/fps && a<200;
                    long pts=audio?a*LiveAudio.STEP:v*1000000L/fps;
                    long remaining=start+pts*1000L-System.nanoTime();
                    if(remaining>0) TimeUnit.NANOSECONDS.sleep(remaining);
                    if(audio) tone(a++).write(host.out);
                    else {
                        byte[] frame=frames.get(v++);
                        host.writeVideo(v,v==1?1:0,pts,frame,frame.length);
                    }
                    host.out.flush();
                }
                host.out.writeByte(Wire.SOUND_END); host.out.writeBoolean(false);
                host.out.flush();
                return null;
            });
            new Thread(sender).start();
            int v=0,a=0;
            long last=-1;
            while(true) {
                int type=viewer.in.readUnsignedByte();
                if(type==Wire.SOUND_END) { require(!viewer.in.readBoolean()); break; }
                long pts;
                if(type==Wire.VIDEO) {
                    require(viewer.in.readInt()==v+1);
                    viewer.in.readInt(); pts=viewer.in.readLong();
                    byte[] frame=viewer.in.readNBytes(Wire.length(viewer.in.readInt()));
                    require(pts==v*1000000L/fps && Arrays.equals(frame,frames.get(v++)));
                    sink.write(frame);
                } else {
                    require(type==Wire.SOUND);
                    LiveAudio.Block received=new LiveAudio.Block(); received.read(viewer.in);
                    pts=received.pts;
                    require(pts==a*LiveAudio.STEP && Arrays.equals(received.pcm,tone(a++).pcm));
                }
                require(pts>=last); last=pts;
            }
            sender.get(3,TimeUnit.SECONDS);
            require(a==200 && v==total);
        }
        require(decoder.waitFor(10,TimeUnit.SECONDS) && decoder.exitValue()==0 && decoded.get()==total);
        System.out.println("AV loopback passed: "+size+" @ "+fps+", "+total+" decoded H.264 frames, 200 stereo blocks, ordered timestamps");
    }
}

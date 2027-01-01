package dev.contakex;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class StreamTest {
    private static int count;
    static void check(boolean ok) {
        count++;
        if (!ok) throw new AssertionError("stream check "+count);
    }
    interface Attempt { void run() throws IOException; }
    static void reject(Attempt a) {
        try { a.run(); throw new AssertionError("invalid value accepted"); }
        catch (IOException|IllegalArgumentException e) { count++; }
    }
    static UpdateFeed manifest(String raw) throws IOException {
        return UpdateFeed.read(new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII)));
    }
    static void updates() throws Exception {
        String hash="0123456789abcdef";
        hash+=hash; hash+=hash;
        String text="versionCode=11\nversionName=0.11.0\nsha256="+hash+"\n";
        UpdateFeed feed=manifest(text);
        check(feed.newer(10) && !feed.newer(11) && !feed.newer(12));
        check(feed.apk().equals(UpdateFeed.BASE+"ConTakeX-0.11.0.apk"));
        check(UpdateFeed.due(UpdateFeed.DAY+5,5) && !UpdateFeed.due(UpdateFeed.DAY,5));
        reject(()->manifest(text.replace("0.11.0","../file")));
        reject(()->manifest(text.replace("0.11.0","https://example.com")));
        reject(()->manifest(text.replace("=11","=-1")));
        reject(()->manifest(text.replace("sha256","hash")));
        reject(()->manifest("<html>Not Found</html>"));
        reject(()->UpdateFeed.read(new ByteArrayInputStream(new byte[2049])));
    }
    static void exchange(boolean returning,boolean identity) throws Exception {
        try(ServerSocket server=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
            Wire viewer=new Wire(new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort()));
            Wire host=new Wire(server.accept())) {
            viewer.socket.setSoTimeout(2000); host.socket.setSoTimeout(2000);
            viewer.options=true;
            if (returning) {
                viewer.resume(1);
                check(host.receiveResume()==1);
            } else {
                viewer.hello("00000019",3,identity?new byte[32]:null);
                check(host.verify("00000019")==3 && (host.offered!=null)==identity);
                check(viewer.in.readUnsignedByte()==Wire.WAIT);
            }
            check(host.options);
            host.sendScreen(new StreamSpec.Source(1220,2712,120),null);
            check(viewer.in.readUnsignedByte()==Wire.SCREEN);
            StreamSpec.Source screen=viewer.readScreen();
            check(screen.w==1220 && screen.h==2712 && screen.hz==120);
            StreamSpec request=new StreamSpec(StreamSpec.CUSTOM,960,90,8250);
            request.write(viewer.out); viewer.out.flush();
            StreamSpec result=host.receiveChoice(null);
            check(result.mode==StreamSpec.CUSTOM && result.edge==960 && result.fps==90 && result.kbps==8250);

            for(int i=0;i<=StreamSpec.CUSTOM;i++) {
                StreamSpec fixed=i==StreamSpec.CUSTOM?request:StreamSpec.preset(i);
                host.sendScreen(screen,fixed);
                check(viewer.in.readUnsignedByte()==Wire.HOST_SCREEN);
                check(viewer.readScreen().h==2712);
                StreamSpec offer=StreamSpec.read(viewer.in);
                check(offer.edge==fixed.edge && offer.fps==fixed.fps && offer.kbps==fixed.kbps);
                viewer.out.writeByte(Wire.HOST_READY); viewer.out.flush();
                check(host.receiveChoice(fixed)==fixed);
            }
            request.write(viewer.out); viewer.out.flush();
            reject(()->host.receiveChoice(StreamSpec.preset(0)));
        }
    }
    public static void main(String[] args) throws Exception {
        updates();
        exchange(false,true); exchange(false,false); exchange(true,true);
        check(StreamSpec.parseRate("4.8")==4800 && StreamSpec.parseRate("0.5")==500);
        check(StreamSpec.mbps(8250).equals("8.25"));
        reject(()->StreamSpec.parseRate("NaN"));
        reject(()->new StreamSpec(5,0,60,12000));
        reject(()->new StreamSpec(5,2161,30,12000));
        reject(()->new StreamSpec(0,720,30,12000));
        reject(()->new StreamSpec(1,1080,121,12000));
        reject(()->new StreamSpec(1,1080,0,12000));
        reject(()->new StreamSpec(1,1080,120,60001));
        reject(()->new StreamSpec(1,1080,30,-20));
        reject(()->new StreamSpec.Source(0,10,60));
        reject(()->StreamSpec.read(new DataInputStream(new ByteArrayInputStream(new byte[]{Wire.DOWN}))));
        check(Arrays.equals(StreamSpec.preset(1).size(1080,2520),new int[]{1080,2520}));
        check(Arrays.equals(StreamSpec.preset(4).size(1220,2712),new int[]{1220,2712}));
        check(Arrays.equals(StreamSpec.preset(3).size(1080,2520),new int[]{720,1680}));
        check(new StreamSpec.Source(1080,2340,60).limit(120)==60);
        for(int mode=0;mode<=5;mode++) {
            StreamSpec spec=StreamSpec.preset(mode);
            for(int[] wh:new int[][]{{1080,2520},{1440,3200},{3840,2160},{1600,2560},{1200,2670},{4320,7680},{720,1440}}) {
                int w=wh[0],h=wh[1]; int[] fit=spec.size(w,h), flipped=spec.size(h,w);
                check(fit[0]<=w && fit[1]<=h && fit[0]%2==0 && fit[1]%2==0);
                check(Math.max(fit[0],fit[1])<=4096 && Math.min(fit[0],fit[1])<=2160);
                check(fit[0]==flipped[1] && fit[1]==flipped[0]);
                check(Math.abs((double)fit[0]*h/fit[1]/w-1)<.003);
            }
        }
        VideoFlow flow=new VideoFlow();
        flow.ack(flow.mark(0),20); flow.mark(30);
        check(flow.bitrate(120,60000000,60000000)==50400000);
        System.out.println(count+" stream and release checks passed");
    }
}

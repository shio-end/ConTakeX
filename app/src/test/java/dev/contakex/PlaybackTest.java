package dev.contakex;

import android.media.*;
import android.media.projection.MediaProjection;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowAudioTrack;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,35},qualifiers="th-rTH-w393dp-h851dp-xxhdpi")
public class PlaybackTest {
    private TextView find(View v,String label) {
        if(v instanceof TextView && label.contentEquals(((TextView)v).getText())) return (TextView)v;
        if(v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++) {
                TextView t=find(g.getChildAt(i),label);
                if(t!=null) return t;
            }
        }
        return null;
    }
    @Test public void deviceSoundRequiresFreshOptInAndResetsOnCancel() {
        try(ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=ctl.get();
            View root=a.getWindow().getDecorView();
            for(int i=0;i<2;i++) {
                ((View)find(root,"แชร์หน้าจอเครื่องนี้").getParent().getParent()).performClick();
                Switch option=(Switch)find(root,"ส่งเสียงเครื่อง");
                assertFalse(option.isChecked());
                option.performClick();
                assertTrue(option.isChecked());
                find(root,"ยกเลิก").performClick();
            }
            assertFalse(new Lobby(null,new Devices(a)).sound);
        }
    }
    @Test public void disconnectedSourceDoesNotTryToOpenRecorder() throws Exception {
        CountDownLatch closed=new CountDownLatch(1);
        try(PlaybackSource audio=new PlaybackSource(null,()->false,closed::countDown)) {
            audio.start();
            assertTrue(closed.await(3,TimeUnit.SECONDS));
            assertTrue(audio.ended); assertFalse(audio.failed);
            assertFalse(audio.poll(new LiveAudio.Block()));
        }
    }
    // JVM-only stub of Android's projection authority. This test never acquires a device grant.
    private MediaProjection projection(boolean permitted) throws Exception {
        MediaProjection fake=Shadow.newInstanceOf(MediaProjection.class);
        Class<?> service=Class.forName("android.media.projection.IMediaProjection");
        Object stub=java.lang.reflect.Proxy.newProxyInstance(service.getClassLoader(),new Class<?>[]{service},
                (proxy,method,args)->"canProjectAudio".equals(method.getName())?Boolean.valueOf(permitted):null);
        ReflectionHelpers.setField(fake,"mImpl",stub);
        return fake;
    }
    @Test public void onlyMediaAndGamesInCaptureFilter() throws Exception {
        AudioPlaybackCaptureConfiguration config=PlaybackSource.config(projection(true));
        int[] matches=config.getMatchingUsages(); Arrays.sort(matches);
        assertArrayEquals(new int[]{AudioAttributes.USAGE_MEDIA,AudioAttributes.USAGE_GAME},matches);
        assertArrayEquals(new int[]{android.os.Process.myUid()},config.getExcludeUids());
        assertEquals(0,config.getMatchingUids().length);
    }
    @Test public void deniedAudioProjectionProducesNoPcm() throws Exception {
        CountDownLatch closed=new CountDownLatch(1);
        try(PlaybackSource audio=new PlaybackSource(projection(false),()->true,closed::countDown)) {
            audio.start();
            assertTrue(closed.await(4,TimeUnit.SECONDS));
            assertTrue(audio.failed); assertTrue(audio.ended);
            assertFalse(audio.poll(new LiveAudio.Block()));
        }
    }
    @Test public void stereoPlaybackDeliversSamplesAndCloses() throws Exception {
        AtomicReference<byte[]> data=new AtomicReference<>();
        AtomicReference<AudioFormat> output=new AtomicReference<>();
        CountDownLatch ready=new CountDownLatch(1);
        ShadowAudioTrack.OnAudioDataWrittenListener observer=(track,bytes,format)->{
            output.set(format); data.set(bytes.clone()); ready.countDown();
        };
        ShadowAudioTrack.addAudioDataListener(observer);
        try(SoundPlayer player=new SoundPlayer(new LiveAudio.Sync(),ready::countDown)) {
            LiveAudio.Block block=new LiveAudio.Block();
            new Random(887).nextBytes(block.pcm);
            for(int i=0;i<120;i++) {
                player.offer(block);
                if(ready.await(25,TimeUnit.MILLISECONDS)) break;
            }
            assertNotNull(output.get());
            assertEquals(48000,output.get().getSampleRate());
            assertEquals(2,output.get().getChannelCount());
            assertArrayEquals(block.pcm,data.get());
            player.mute(true);
            player.mute(false);
        } finally { ShadowAudioTrack.removeAudioDataListener(observer); }
    }
}

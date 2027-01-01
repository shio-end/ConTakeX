package dev.contakex;

import android.app.Dialog;
import java.net.*;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,35},qualifiers="th-rTH-w393dp-h851dp-xxhdpi")
public class QualityTest {
    private TextView find(View v,String label) {
        if(v instanceof TextView && label.contentEquals(((TextView)v).getText())) return (TextView)v;
        if(v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for (int i=0;i<g.getChildCount();i++) {
                TextView t=find(g.getChildAt(i),label);
                if (t!=null) return t;
            }
        }
        return null;
    }
    @Test public void selectSourceThenCustomizeAndPersist() {
        try (ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=ctl.get();
            Devices d=new Devices(a);
            StreamSpec.Source display=new StreamSpec.Source(1080,2520,90);
            Dialog dialog=VideoPanel.show(a,display,StreamSpec.preset(Wire.FAST),d::saveVideo,()->fail());
            View root=dialog.getWindow().getDecorView();
            assertNotNull(find(root,"จอต้นทาง   1080 × 2520 px  ·  90 Hz"));
            assertNotNull(find(root,"720 × 1680  ·  60 fps  ·  4.8 Mbps"));
            ((View)find(root,"ตามจอจริง").getParent()).performClick();
            assertNotNull(find(root,"1080 × 2520  ·  60 fps  ·  24 Mbps"));
            ((View)find(root,"กำหนดเอง").getParent()).performClick();
            ((EditText)find(root,"1080")).setText("960");
            ((EditText)find(root,"60")).setText("120");
            TextView save=find(root,"เริ่มรับภาพ");
            EditText rate=(EditText)find(root,"24");
            rate.setText("0.1");
            assertFalse(save.isEnabled());
            rate.setText("7.5");
            assertTrue(save.isEnabled());
            assertNotNull(find(root,"960 × 2240  ·  90 fps  ·  7.5 Mbps"));
            save.performClick();
            assertFalse(dialog.isShowing());
            StreamSpec result=new Devices(a).video();
            assertEquals(StreamSpec.CUSTOM,result.mode);
            assertEquals(960,result.edge); assertEquals(120,result.fps); assertEquals(7500,result.kbps);
        }
    }
    @Test public void oldPresetMigratesAndCancellationKeepsIt() {
        try (ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=ctl.get();
            a.getSharedPreferences("devices",0).edit().clear().commit();
            Devices d=new Devices(a);
            d.setProfile(0);
            assertEquals(1440,d.video().edge);
            Dialog dialog=VideoPanel.show(a,null,d.video(),s->fail(),()->{});
            View root=dialog.getWindow().getDecorView();
            for(String name:Wire.PROFILES) assertNotNull(find(root,name));
            ((View)find(root,"ประหยัดเน็ต").getParent()).performClick();
            find(root,"ยกเลิก").performClick();
            assertEquals(1440,d.video().edge);
        }
    }
    private View sharePanel(View parent) {
        assertTrue(((View)find(parent,"ความละเอียดที่แชร์").getParent().getParent()).performClick());
        return ShadowDialog.getLatestDialog().getWindow().getDecorView();
    }
    @Test public void senderSelectsBeforePairingAndCanResetWithoutChangingViewer() {
        try(ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=ctl.get();
            Devices book=new Devices(a);
            book.saveVideo(StreamSpec.preset(0).gaming(true));
            View root=a.getWindow().getDecorView();
            ((View)find(root,"แชร์หน้าจอเครื่องนี้").getParent().getParent()).performClick();
            assertNotNull(find(root,"ให้เครื่องดูเลือก"));
            View panel=sharePanel(root);
            assertNull(find(panel,"โหมดเกม"));
            for(String name:Wire.PROFILES) assertNotNull(find(panel,name));
            ((View)find(panel,"กำหนดเอง").getParent()).performClick();
            ((EditText)find(panel,"720")).setText("864");
            ((EditText)find(panel,"60")).setText("45");
            ((EditText)find(panel,"4.8")).setText("6.2");
            find(panel,"ใช้ค่านี้เมื่อแชร์").performClick();
            StreamSpec stored=new Devices(a).shareVideo();
            assertEquals(864,stored.edge);
            assertEquals(45,stored.fps);
            assertEquals(6200,stored.kbps);
            assertEquals(864,new Lobby(null,book).shareVideo.edge);
            panel=sharePanel(root);
            ((View)find(panel,"ตามจอจริง").getParent()).performClick();
            find(panel,"ยกเลิก").performClick();
            assertEquals(864,book.shareVideo().edge);
            find(sharePanel(root),"ให้เครื่องดูเลือก").performClick();
            assertNull(book.shareVideo());
            assertTrue(book.video().gaming);
            assertEquals(1440,book.video().edge);
        }
    }
    @Test public void changePendingChoiceBeforeProjectionPrompt() throws Exception {
        try(ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup();
            ServerSocket server=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
            Socket viewer=new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort());
            Lobby lobby=new Lobby(null,new Devices(ctl.get()))) {
            MainActivity a=ctl.get();
            lobby.peer=new Wire(server.accept());
            lobby.peer.options=true;
            ReflectionHelpers.setField(a,"lobby",lobby);
            Object page=ReflectionHelpers.getField(a,"page");
            ReflectionHelpers.setField(a,"page",page.getClass().getField("WAIT").get(null));
            a.request(lobby);
            View root=a.getWindow().getDecorView();
            assertNotNull(find(root,"อนุญาตให้ดูจอ"));
            View panel=sharePanel(root);
            ((View)find(panel,"สมดุล").getParent()).performClick();
            find(panel,"ใช้ค่านี้เมื่อแชร์").performClick();
            assertEquals(1080,lobby.shareVideo.edge);
            assertEquals(1080,new Devices(a).shareVideo().edge);
            assertFalse((boolean)ReflectionHelpers.getField(a,"granting"));
            assertNull(ShareService.pending);
        }
    }
    @Test public void highSpeedWorksWithGameToggleAndPersistsOnBothSides() {
        try(ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=ctl.get();
            Devices book=new Devices(a);
            StreamSpec.Source fast=new StreamSpec.Source(1440,3200,120);
            Dialog d=VideoPanel.show(a,fast,StreamSpec.preset(1),book::saveVideo,()->fail());
            View root=d.getWindow().getDecorView();
            ((View)find(root,"เน็ตความเร็วสูง").getParent()).performClick();
            find(root,"โหมดเกม").performClick();
            assertNotNull(find(root,"1440 × 3200  ·  120 fps  ·  60 Mbps"));
            find(root,"เริ่มรับภาพ").performClick();
            assertTrue(book.video().isHighSpeed());
            assertTrue(book.video().gaming);
            d=VideoPanel.editShare(a,new StreamSpec.Source(1080,2400,60),null,book::saveShareVideo);
            root=d.getWindow().getDecorView();
            ((View)find(root,"เน็ตความเร็วสูง").getParent()).performClick();
            assertNotNull(find(root,"1080 × 2400  ·  60 fps  ·  60 Mbps"));
            find(root,"ใช้ค่านี้เมื่อแชร์").performClick();
            assertTrue(new Lobby(null,new Devices(a)).shareVideo.isHighSpeed());
            d=VideoPanel.editShare(a,fast,book.shareVideo(),book::saveShareVideo);
            root=d.getWindow().getDecorView();
            assertTrue(((View)find(root,"เน็ตความเร็วสูง").getParent()).isSelected());
            ((EditText)find(root,"120")).setText("90");
            assertFalse(((View)find(root,"เน็ตความเร็วสูง").getParent()).isSelected());
            assertNotNull(find(root,"1440 × 3200  ·  90 fps  ·  60 Mbps"));
            find(root,"ใช้ค่านี้เมื่อแชร์").performClick();
            assertEquals(90,book.shareVideo().fps);
            assertTrue(book.video().isHighSpeed());
        }
    }
    @Test public void selectingLowerLoadIsIndependentOfViewerAndGameToggle() {
        try(ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=ctl.get();
            Devices book=new Devices(a);
            book.saveVideo(StreamSpec.highSpeed());
            StreamSpec.Source phone=new StreamSpec.Source(1080,2400,120);
            Dialog d=VideoPanel.editShare(a,phone,StreamSpec.highSpeed(),book::saveShareVideo);
            View root=d.getWindow().getDecorView();
            ((View)find(root,"ลดภาระเครื่องแชร์").getParent()).performClick();
            assertNotNull(find(root,"540 × 1200  ·  30 fps  ·  2.8 Mbps"));
            find(root,"ใช้ค่านี้เมื่อแชร์").performClick();
            assertTrue(new Lobby(null,new Devices(a)).shareVideo.isLightGame());
            assertTrue(book.video().isHighSpeed());
            d=VideoPanel.show(a,phone,book.shareVideo(),book::saveVideo,()->fail());
            root=d.getWindow().getDecorView();
            find(root,"โหมดเกม").performClick();
            find(root,"เริ่มรับภาพ").performClick();
            assertTrue(book.video().gaming);
            assertTrue(book.video().isLightGame());
        }
    }
}

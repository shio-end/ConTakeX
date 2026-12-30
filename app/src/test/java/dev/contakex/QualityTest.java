package dev.contakex;

import android.app.Dialog;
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
}

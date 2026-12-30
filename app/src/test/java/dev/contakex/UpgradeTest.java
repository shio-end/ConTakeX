package dev.contakex;

import android.accessibilityservice.GestureDescription;
import android.content.*;
import android.view.*;
import android.widget.*;
import java.time.Duration;
import javax.crypto.spec.SecretKeySpec;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowSystemClock;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,35},qualifiers="th-rTH-w393dp-h851dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class UpgradeTest {
    private Devices book;
    private Context ctx;
    private final String local="100.82.1.1",host="100.82.1.2",pin="00005719";
    private final String slot=Devices.slot(false,local,host);

    @Before public void setUp() {
        ctx=RuntimeEnvironment.getApplication();
        ctx.getSharedPreferences("devices",0).edit().clear().commit();
        book=new Devices(ctx,()->new SecretKeySpec(new byte[32],"AES"));
    }

    @Test public void sessionPausesExpiryThenRestartsIt() {
        assertEquals(10,book.minutes());
        assertTrue(book.connected(slot,pin));
        ShadowSystemClock.advanceBy(Duration.ofMinutes(31));
        book.sweep();
        assertEquals(pin,book.recall(slot));
        book.disconnected(slot);
        book.rename(host,"บ้าน");
        ShadowSystemClock.advanceBy(Duration.ofSeconds(599));
        assertEquals(pin,book.recall(slot));
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1));
        assertNull(book.recall(slot));
        assertEquals("บ้าน",book.name(host));
        assertEquals(host,book.list().get(0));
        book.setMinutes(0);
        assertNull(book.recall(slot));
    }

    @Test public void neverExpireAndManualRemoval() {
        book.setMinutes(0);
        assertTrue(book.connected(slot,pin));
        book.disconnected(slot);
        ShadowSystemClock.advanceBy(Duration.ofDays(90));
        book.sweep();
        assertEquals(pin,book.recall(slot));
        book.forget(host,false);
        assertNull(book.recall(slot));
        assertEquals(1,book.list().size());
        book.forget(host,true);
        assertTrue(book.list().isEmpty());
    }

    @Test public void shortenedPolicyPurgesImmediately() {
        book.setMinutes(30);
        assertTrue(book.connected(slot,pin));
        book.disconnected(slot);
        ShadowSystemClock.advanceBy(Duration.ofMinutes(16));
        assertTrue(book.has(slot));
        book.setMinutes(15);
        assertFalse(book.has(slot));
        book.setMinutes(30);
        assertFalse(book.has(slot));
    }

    @Test public void sealedCodeIsBoundToAddressesAndDirection() {
        assertTrue(book.connected(slot,pin));
        book.disconnected(slot);
        assertEquals(pin,book.recall(slot));
        SharedPreferences prefs=ctx.getSharedPreferences("devices",0);
        assertFalse(prefs.getAll().toString().contains(pin));
        String other=Devices.slot(true,local,host);
        assertNull(book.recall(other));
        prefs.edit().putString(other,prefs.getString(slot,null)).commit();
        assertNull(book.recall(other));
        assertNull(book.recall(Devices.slot(false,"100.82.1.3",host)));
        Devices unavailable=new Devices(ctx,()->{ throw new java.io.IOException(); });
        assertFalse(unavailable.connected(slot,pin));
        unavailable.disconnected(slot);
        assertFalse(book.has(slot));
        assertEquals(1,book.list().size());
    }

    @Test public void realAndroidStrokeSegments() {
        GestureDescription.StrokeDescription down=TouchService.Pointer.segment(null,0,0,127,91,true);
        GestureDescription.StrokeDescription move=TouchService.Pointer.segment(down,127,91,132,244,true);
        GestureDescription.StrokeDescription up=TouchService.Pointer.segment(move,132,244,132,244,false);
        assertTrue(down.willContinue());
        assertTrue(move.willContinue());
        assertFalse(up.willContinue());
        assertEquals(1,down.getDuration());
        assertEquals(6,move.getDuration());
        assertEquals(1,up.getDuration());
        for (GestureDescription.StrokeDescription s:new GestureDescription.StrokeDescription[]{down,move,up}) {
            assertEquals(1,new GestureDescription.Builder().addStroke(s).build().getStrokeCount());
        }
        GestureDescription.StrokeDescription tap=TouchService.Pointer.segment(null,0,0,0,0,true);
        assertFalse(TouchService.Pointer.segment(tap,0,0,0,0,false).willContinue());
    }

    private TextView find(View view,String title) {
        if (view instanceof TextView && title.contentEquals(((TextView)view).getText())) return (TextView)view;
        if (view instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)view;
            for (int i=0;i<g.getChildCount();i++) {
                TextView t=find(g.getChildAt(i),title);
                if (t!=null) return t;
            }
        }
        return null;
    }

    @Test public void selectSavedPeerWithoutExposingPin() {
        book.connected(slot,pin);
        book.disconnected(slot);
        book.rename(host,"บ้าน");
        try (ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()) {
            View v=ctl.get().getWindow().getDecorView();
            assertNotNull(find(v,"10 นาที  ▾"));
            find(v,"เครื่องที่บันทึก  ·  1").performClick();
            assertNull(find(v,pin));
            find(v,"บ้าน").performClick();
            assertNotNull(find(v,host));
            assertNull(find(v,pin));
        }
    }

    @Test public void modeIsRememberedForBothEntryPoints() {
        assertEquals(Wire.FAST,book.profile());
        for (int i=0;i<Wire.PROFILES.length;i++) {
            book.setProfile(i);
            assertEquals(i,new Devices(ctx).profile());
        }
        ctx.getSharedPreferences("devices",0).edit().putInt("quality",19).commit();
        assertEquals(Wire.FAST,new Devices(ctx).profile());
        assertEquals(60,Wire.FPS[Wire.FAST]);
        assertEquals(720,Wire.SHORT_EDGE[Wire.FAST]);
    }

    @Test public void latestDeviceIsImmediatelyAvailable() {
        book.connected(slot,pin);
        book.disconnected(slot);
        book.rename(host,"เครื่องทดสอบ");
        try (ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()) {
            View v=ctl.get().getWindow().getDecorView();
            assertNotNull(find(v,"ตอบสนองไว  ▾"));
            TextView name=find(v,"เครื่องทดสอบ");
            assertNotNull(name);
            assertNull(find(v,pin));
            assertTrue(((View)name.getParent().getParent()).performClick());
            assertNotNull(find(v,host));
            assertNull(find(v,pin));
        }
    }

    private void checkFold(int width,int height,boolean tablet) {
        try (ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()) {
            assertEquals(tablet,ctl.get().tablet());
            View v=ctl.get().getWindow().getDecorView();
            v.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
            v.layout(0,0,width,height);
            for(String s:new String[]{"แชร์หน้าจอเครื่องนี้","ดูหรือควบคุมอีกเครื่อง"}) {
                TextView t=find(v,s);
                int[] pos=new int[2]; t.getLocationInWindow(pos);
                assertTrue(s,pos[1]>0 && pos[1]+t.getHeight()<height);
                assertTrue(pos[0]>=0 && pos[0]+t.getWidth()<=width);
                assertTrue(((View)t.getParent().getParent()).isClickable());
            }
        }
    }
    @Test @Config(qualifiers="th-rTH-w320dp-h568dp-xhdpi")
    public void shortPhoneActionsFit() { checkFold(640,1136,false); }
    @Test @Config(qualifiers="th-rTH-sw800dp-w1200dp-h800dp-land-xhdpi")
    public void tabletActionsFit() { checkFold(2400,1600,true); }
}

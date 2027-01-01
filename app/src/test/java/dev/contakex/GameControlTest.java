package dev.contakex;

import android.accessibilityservice.GestureDescription;
import android.app.Dialog;
import android.view.*;
import android.widget.*;
import java.time.Duration;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,35},qualifiers="th-rTH-w393dp-h851dp-xxhdpi")
public class GameControlTest {
    static View find(View v,String label) {
        if(label.contentEquals(v.getContentDescription()==null?"":v.getContentDescription())) return v;
        if(v instanceof TextView && label.contentEquals(((TextView)v).getText())) return v;
        if(v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++) {
                View match=find(g.getChildAt(i),label);
                if(match!=null) return match;
            }
        }
        return null;
    }
    static PadFrame input(PadInput pad,int action,int... ids) {
        MotionEvent.PointerProperties[] props=new MotionEvent.PointerProperties[ids.length];
        MotionEvent.PointerCoords[] points=new MotionEvent.PointerCoords[ids.length];
        for(int i=0;i<ids.length;i++) {
            props[i]=new MotionEvent.PointerProperties();
            props[i].id=ids[i]; props[i].toolType=MotionEvent.TOOL_TYPE_FINGER;
            points[i]=new MotionEvent.PointerCoords();
            points[i].x=ids[i]*10; points[i].y=ids[i]*5; points[i].pressure=1;
        }
        MotionEvent e=MotionEvent.obtain(1,10,action,ids.length,props,points,0,0,1,1,0,0,
                InputDevice.SOURCE_TOUCHSCREEN,0);
        try { return pad.event(e,1000,500,7,10); } finally { e.recycle(); }
    }
    @Test public void joystickSurvivesReorderedPointersAndReleasesOnCancel() {
        PadInput pad=new PadInput();
        assertEquals(1,input(pad,MotionEvent.ACTION_DOWN,8).after);
        assertEquals(3,input(pad,MotionEvent.ACTION_POINTER_DOWN,17,8).after);
        PadFrame reordered=input(pad,MotionEvent.ACTION_MOVE,8,17);
        assertEquals(80,reordered.x(0,1001)); assertEquals(170,reordered.x(1,1001));
        PadFrame secondUp=input(pad,MotionEvent.ACTION_POINTER_UP|(1<<8),8,17);
        assertEquals(1,secondUp.after);
        assertEquals(1,pad.heartbeat().after);
        assertEquals(3,input(pad,MotionEvent.ACTION_POINTER_DOWN|(1<<8),8,9).after);
        assertEquals(2,input(pad,MotionEvent.ACTION_POINTER_UP,8,9).after);
        assertEquals(90,pad.heartbeat().x(1,1001));
        assertEquals(0,input(pad,MotionEvent.ACTION_CANCEL,9).after);
        assertNull(pad.heartbeat());
        assertNull(input(pad,MotionEvent.ACTION_MOVE,9));
    }
    @Test public void simultaneousAndroidStrokesRetainTheHeldFinger() {
        List<GestureDescription> events=new ArrayList<>();
        PadGesture.Sink sink=events::add;
        PadGesture gesture=new PadGesture();
        int[] p={PadFrame.pack(.1f,.5f),PadFrame.pack(.9f,.6f),PadFrame.pack(.7f,.4f),PadFrame.pack(.5f,.3f)};
        int before=0;
        for(int after:new int[]{1,3,7,15,13,9,1}) {
            assertTrue(gesture.apply(new PadFrame(1,before,after,10,p),1000,500,sink));
            GestureDescription g=events.get(events.size()-1);
            assertEquals(Integer.bitCount(before|after),g.getStrokeCount());
            assertTrue(g.getStroke(0).willContinue());
            before=after;
        }
        assertFalse(events.get(4).getStroke(1).willContinue());
        assertTrue(gesture.apply(new PadFrame(1,1,1,20,p),1000,500,sink));
        assertEquals(7,events.size());
        p[0]=PadFrame.pack(.3f,.6f);
        assertTrue(gesture.apply(new PadFrame(1,1,1,30,p),1000,500,sink));
        assertEquals(8,events.size());
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(420));
        assertEquals(9,events.size());
        assertFalse(events.get(8).getStroke(0).willContinue());
        assertFalse(gesture.apply(new PadFrame(1,1,1,40,p),1000,500,sink));
        assertEquals(9,events.size());
    }
    @Test public void gamePresetCanBeAdjustedAndSaved() {
        try(ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=c.get();
            Devices d=new Devices(a);
            Dialog dialog=VideoPanel.show(a,null,StreamSpec.preset(1),d::saveVideo,()->{});
            View root=dialog.getWindow().getDecorView();
            find(root,"โหมดเกม").performClick();
            assertNotNull(find(root,"720p  ·  60 fps  ·  4.8 Mbps"));
            ((EditText)find(root,"60")).setText("90");
            find(root,"บันทึกค่า").performClick();
            StreamSpec result=d.video();
            assertTrue(result.gaming);
            assertEquals(720,result.edge); assertEquals(90,result.fps);
            assertEquals(Wire.FAST,result.legacy());
        }
    }
    @Test public void floatingMenuIsDraggableAndEnforcesViewerPermissions() {
        try(ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=c.get();
            FrameLayout root=new FrameLayout(a);
            List<Integer> commands=new ArrayList<>();
            int[] opened={0};
            FloatingControls controls=new FloatingControls(a,root,()->opened[0]++,commands::add);
            controls.visible(true);
            root.measure(View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2160,View.MeasureSpec.EXACTLY));
            root.layout(0,0,1080,2160);
            View grip=root.getChildAt(0);
            float x=grip.getX();
            for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}) {
                MotionEvent e=MotionEvent.obtain(10,20,action,action==0?900:140,500,0);
                grip.dispatchTouchEvent(e); e.recycle();
            }
            assertTrue(grip.getX()<x);
            assertEquals(0,opened[0]); grip.performClick(); assertEquals(1,opened[0]);
            Runnable empty=()->{};
            controls.show(false,true,true,false,empty,empty,empty,empty);
            assertNull(find(root,"โฮม")); assertNull(find(root,"เพิ่มเสียงเครื่องแชร์"));
            assertNotNull(find(root,"ปิดเสียงเครื่องดู")); assertTrue(controls.dismiss());
            for(String name:new String[]{"ย้อนกลับ","โฮม","แอปล่าสุด"}) {
                controls.show(true,true,true,false,empty,empty,empty,empty);
                if(commands.isEmpty()) {
                    find(root,"เพิ่มเสียงเครื่องแชร์").performClick();
                    find(root,"ลดเสียงเครื่องแชร์").performClick();
                }
                find(root,name).performClick();
                assertFalse(controls.dismiss());
            }
            assertEquals(Arrays.asList(Wire.LOUDER,Wire.QUIETER,Wire.BACK,Wire.HOME,Wire.RECENTS),commands);
            controls.show(true,false,false,false,empty,empty,empty,empty);
            assertNull(find(root,"เพิ่มเสียงเครื่องแชร์"));
            assertNull(find(root,"เปิดเสียงเครื่องดู"));
        }
    }

    private void viewer(int w,int h) {
        // Bind the actual viewer UI to an already-negotiated format without opening a socket.
        ViewerActivity v=Robolectric.buildActivity(ViewerActivity.class).get();
        v.buildViewer();
        int features=Wire.CONTROL|Wire.LIVE_TOUCH|Wire.METRICS|Wire.MULTI|Wire.VOLUME;
        v.showStream(1,w,h,features,60,4800,true,true);
        View root=v.getWindow().getDecorView();
        root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
        root.layout(0,0,w,h);
        View grip=find(root,"เมนูควบคุม แตะเพื่อเปิดหรือลากเพื่อย้าย");
        assertEquals(View.VISIBLE,grip.getVisibility());
        assertEquals(View.GONE,((View)find(root,"เต็มจอ").getParent()).getVisibility());
        SurfaceView video=org.robolectric.util.ReflectionHelpers.getField(v,"video");
        assertTrue(video.getWidth()>0 && video.getHeight()>0);
        MotionEvent touch=MotionEvent.obtain(1,2,MotionEvent.ACTION_DOWN,100,100,0);
        video.dispatchTouchEvent(touch); touch.recycle();
        PadInput state=org.robolectric.util.ReflectionHelpers.getField(v,"pad");
        assertTrue(state.active());
        grip.performClick();
        assertFalse(state.active());
        assertNotNull(find(root,"เพิ่มเสียงเครื่องแชร์"));
        find(root,"แสดงแถบควบคุม").performClick();
        assertEquals(View.GONE,grip.getVisibility());
        find(root,"เต็มจอ").performClick();
        assertEquals(View.VISIBLE,grip.getVisibility());
        grip.performClick();
        v.showStream(2,h,w,Wire.METRICS,60,4800,false,true);
        assertNull(find(root,"เพิ่มเสียงเครื่องแชร์"));
        grip.performClick();
        assertNull(find(root,"โฮม"));
        assertNotNull(find(root,"ดูอย่างเดียว"));
        find(root,"จบการเชื่อมต่อ").performClick();
        assertTrue(v.isFinishing());
    }
    @Test public void portraitEntersFocusAndReleasesHeldPadWhenMenuOpens() { viewer(1080,2400); }
    @Test @Config(qualifiers="th-rTH-w800dp-h360dp-land-xhdpi")
    public void landscapeEntersFocusAndReleasesHeldPadWhenMenuOpens() { viewer(1600,720); }
    @Test public void onlyNegotiatedControlSessionsShowRecovery() {
        try(ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=ctl.get();
            FrameLayout root=new FrameLayout(a);
            int[] actions={0,0};
            Runnable noop=()->{};
            FloatingControls controls=new FloatingControls(a,root,noop,c->fail());
            controls.visible(true);
            controls.show(true,false,false,false,noop,noop,noop,noop);
            assertNull(find(root,"แก้ภาพค้าง"));
            controls.dismiss();
            controls.recovery(()->actions[0]++,()->actions[1]++);
            controls.show(false,false,false,false,noop,noop,noop,noop);
            assertNull(find(root,"แก้ภาพค้าง"));
            controls.dismiss();
            for(String label:new String[]{"แก้ภาพค้าง","คืนค่าภาพเดิม"}) {
                controls.show(true,false,false,false,noop,noop,noop,noop);
                find(root,label).performClick();
                assertFalse(controls.dismiss());
            }
            assertArrayEquals(new int[]{1,1},actions);
        }
    }
}

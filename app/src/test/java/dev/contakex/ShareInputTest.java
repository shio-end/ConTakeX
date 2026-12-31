package dev.contakex;

import android.accessibilityservice.GestureDescription;
import android.os.*;
import android.view.*;
import java.lang.reflect.Method;
import java.io.*;
import android.widget.FrameLayout;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
import static android.view.MotionEvent.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,35},qualifiers="th-rTH-w393dp-h851dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ShareInputTest {
    // Exercise Android's framework conversion in the test VM only. No input is injected.
    static final class AndroidEvents implements PadGesture.Sink {
        final Object converter;
        final Method steps, check, events;
        final List<MotionEvent> motions=new ArrayList<>();
        final PadGesture pad=new PadGesture();
        long time=1000;
        int held;
        AndroidEvents() throws Exception {
            Class<?> type=Class.forName("com.android.server.accessibility.MotionEventInjector");
            Looper main=Looper.getMainLooper();
            converter=Build.VERSION.SDK_INT>=35 ? type.getConstructor(Looper.class,
                Class.forName("com.android.server.accessibility.AccessibilityTraceManager")).newInstance(main,null)
                : type.getConstructor(Looper.class).newInstance(main);
            steps=Class.forName("android.accessibilityservice.GestureDescription$MotionEventGenerator")
                .getDeclaredMethod("getGestureStepsFromGestureDescription",GestureDescription.class,int.class);
            check=type.getDeclaredMethod("prepareToContinueOldGesture",List.class);
            events=type.getDeclaredMethod("getMotionEventsFromGestureSteps",List.class,long.class);
            steps.setAccessible(true); check.setAccessible(true); events.setAccessible(true);
        }
        @Override public boolean dispatch(GestureDescription gesture) {
            try {
                List<?> frames=(List<?>)steps.invoke(null,gesture,16);
                if(held!=0) assertEquals("Android refused continuation",true,check.invoke(converter,frames));
                List<?> result=(List<?>)events.invoke(converter,frames,time);
                assertFalse(result.isEmpty());
                for(Object event:result) motions.add((MotionEvent)event);
                time+=20;
                return true;
            } catch(ReflectiveOperationException e) { throw new AssertionError(e); }
        }
        MotionEvent apply(int next,int... xs) {
            int[] positions=new int[PadFrame.LIMIT];
            for(int i=0;i<xs.length;i++) positions[i]=PadFrame.pack(xs[i]/2000f,.5f);
            assertTrue(pad.apply(new PadFrame(1,held,next,time,positions),2001,1001,this));
            held=next;
            return motions.get(motions.size()-1);
        }
    }

    @Test public void holdTapAndReuseFirstSlot() throws Exception {
        AndroidEvents input=new AndroidEvents();
        MotionEvent first=input.apply(1,100);
        assertEquals(ACTION_DOWN,first.getActionMasked());
        int left=first.getPointerId(0);
        MotionEvent both=input.apply(3,100,1750);
        assertEquals(ACTION_POINTER_DOWN,both.getActionMasked());
        assertEquals(1,both.getActionIndex());
        assertEquals(left,both.getPointerId(0));
        assertEquals(2,both.getPointerCount());
        int right=both.getPointerId(1);
        assertNotEquals(left,right);
        MotionEvent up=input.apply(2,100,1750);
        assertEquals(ACTION_POINTER_UP,up.getActionMasked());
        assertEquals(left,up.getPointerId(up.getActionIndex()));
        MotionEvent again=input.apply(3,200,1750);
        assertEquals(ACTION_POINTER_DOWN,again.getActionMasked());
        assertEquals(1,again.getActionIndex());
        assertEquals(right,again.getPointerId(0));
        assertEquals(200f,again.getX(again.getActionIndex()),1);
        input.apply(7,200,1750,600);
        assertEquals(4,input.apply(15,200,1750,600,1200).getPointerCount());
        assertEquals(ACTION_UP,input.apply(0,200,1750,600,1200).getActionMasked());
    }
    @Test public void scaleDetectorReceivesPinchInAndOut() throws Exception {
        AndroidEvents input=new AndroidEvents();
        input.apply(1,700); input.apply(3,700,1300);
        for(int x:new int[]{500,300,100,350,550,750}) {
            MotionEvent motion=input.apply(3,x,2000-x);
            assertEquals(ACTION_MOVE,motion.getActionMasked());
            assertEquals(2,motion.getPointerCount());
            assertEquals(2000-2*x,motion.getX(1)-motion.getX(0),1);
        }
        input.apply(1,750,1250); input.apply(0,750);
        List<Float> values=new ArrayList<>();
        ScaleGestureDetector detector=new ScaleGestureDetector(RuntimeEnvironment.getApplication(),
            new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                @Override public boolean onScale(ScaleGestureDetector d) {
                    values.add(d.getScaleFactor()); return true;
                }
            });
        for(MotionEvent e:input.motions) detector.onTouchEvent(e);
        assertTrue("spread",values.stream().anyMatch(f->f>1.1f));
        assertTrue("pinch",values.stream().anyMatch(f->f<.9f));
    }
    @Test public void twoViewButtonsSeeIndependentPressAndLiftAcrossWire() throws Exception {
        AndroidEvents input=new AndroidEvents();
        PadInput viewer=new PadInput();
        FrameLayout root=new FrameLayout(RuntimeEnvironment.getApplication());
        root.setMotionEventSplittingEnabled(true);
        View a=new View(root.getContext()), b=new View(root.getContext());
        // Check delivered actions directly. A View can keep its pressed highlight after UP.
        List<String> transitions=new ArrayList<>();
        View.OnTouchListener log=(button,event)->{
            assertEquals(1,event.getPointerCount());
            if(event.getActionMasked()!=ACTION_MOVE) {
                transitions.add((button==a?"A ":"B ")+MotionEvent.actionToString(event.getActionMasked()));
            }
            return true;
        };
        a.setOnTouchListener(log); b.setOnTouchListener(log);
        root.addView(a,200,500); root.addView(b,200,500);
        root.layout(0,0,1001,501);
        a.layout(0,0,150,500); b.layout(150,0,400,500);
        PadFrame[] stream={
            GameControlTest.input(viewer,ACTION_DOWN,8),
            GameControlTest.input(viewer,ACTION_POINTER_DOWN,23,8),
            GameControlTest.input(viewer,ACTION_POINTER_UP|(1<<8),8,23),
            GameControlTest.input(viewer,ACTION_UP,8)
        };
        for(PadFrame frame:stream) {
            ByteArrayOutputStream packet=new ByteArrayOutputStream();
            frame.write(new DataOutputStream(packet));
            DataInputStream receive=new DataInputStream(new ByteArrayInputStream(packet.toByteArray()));
            assertEquals(Wire.PAD,receive.readUnsignedByte());
            PadFrame decoded=PadFrame.read(receive);
            assertTrue(input.pad.apply(decoded,1001,501,input));
            input.held=decoded.after;
            for(MotionEvent e:input.motions) root.dispatchTouchEvent(e);
            input.motions.clear();
        }
        assertEquals(Arrays.asList("A ACTION_DOWN","B ACTION_DOWN","B ACTION_UP","A ACTION_UP"),transitions);
    }
}

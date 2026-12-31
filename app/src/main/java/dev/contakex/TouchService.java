package dev.contakex;

import android.accessibilityservice.*;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;
import android.content.Intent;

/** Does not subscribe to window events or retrieve nodes. */
public final class TouchService extends AccessibilityService implements PadGesture.Sink {
    private static volatile TouchService instance;
    static boolean enabled() { return instance != null; }
    @Override protected void onServiceConnected() { instance = this; }
    @Override public boolean onUnbind(Intent intent) {
        if (instance == this) instance = null;
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }
    @Override public boolean dispatch(GestureDescription gesture) {
        return instance==this && dispatchGesture(gesture,null,null);
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}

    /** All work on the main looper. Android keeps the pointer down between continued strokes. */
    static final class Pointer {
        private final android.os.Handler main=new android.os.Handler(android.os.Looper.getMainLooper());
        private final Runnable timeout=this::release;
        private GestureDescription.StrokeDescription previous;
        private int lastX,lastY;
        private TouchService target;
        private final PadGesture pad=new PadGesture();
        boolean multi(ShareService host,PadFrame frame,int width,int height) {
            TouchService service=instance;
            if(service==null || !host.canTouch(frame.generation,frame.moving())) { release(); return false; }
            return pad.apply(frame,width,height,service);
        }

        boolean input(ShareService host,int generation,int type,int x,int y) {
            TouchService service=instance;
            if (service==null || !host.canTouch(generation,type==Wire.MOVE)) { release(); return false; }
            if (type==Wire.DOWN) {
                release();
                target=service;
            } else if (target!=service || previous==null) return false;
            main.removeCallbacks(timeout);
            if (type!=Wire.UP) main.postDelayed(timeout,400);
            if (type==Wire.MOVE && x==lastX && y==lastY) return false;
            dispatch(x,y,type!=Wire.UP);
            return previous!=null;
        }

        void release() {
            pad.release();
            main.removeCallbacks(timeout);
            if (previous!=null && target!=null && target==instance) dispatch(lastX,lastY,false);
            previous=null;
            target=null;
        }

        static GestureDescription.StrokeDescription segment(GestureDescription.StrokeDescription previous,
                int lastX,int lastY,int x,int y,boolean hold) {
            Path path=new Path();
            boolean moving=previous!=null && (lastX!=x || lastY!=y);
            path.moveTo(moving?lastX:x,moving?lastY:y);
            if (moving) path.lineTo(x,y);
            return previous==null ? new GestureDescription.StrokeDescription(path,0,1,hold) :
                    previous.continueStroke(path,0,moving?6:1,hold);
        }

        private void dispatch(int x,int y,boolean hold) {
            try {
                GestureDescription.StrokeDescription stroke=segment(previous,lastX,lastY,x,y,hold);
                GestureDescription gesture=new GestureDescription.Builder().addStroke(stroke).build();
                boolean accepted=target.dispatchGesture(gesture,null,null);
                previous=accepted && hold ? stroke : null;
                lastX=x; lastY=y;
            } catch (IllegalArgumentException | IllegalStateException e) {
                previous=null;
            }
        }
    }

    static void apply(ShareService host, int generation, int type,
                      float x, float y, float endX, float endY, int ms) {
        TouchService service = instance;
        if (service == null || !host.canTouch(generation,false)) return;
        switch (type) {
            case Wire.BACK: service.performGlobalAction(GLOBAL_ACTION_BACK); break;
            case Wire.HOME: service.performGlobalAction(GLOBAL_ACTION_HOME); break;
            case Wire.RECENTS: service.performGlobalAction(GLOBAL_ACTION_RECENTS); break;
            case Wire.GESTURE:
                Path p = new Path();
                p.moveTo(x, y);
                if (x != endX || y != endY) p.lineTo(endX, endY);
                GestureDescription g = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build();
                service.dispatchGesture(g, null, null);
                break;
        }
    }
}

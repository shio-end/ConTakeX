package dev.contakex;

import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.GestureDescription.StrokeDescription;
import android.graphics.Path;
import android.os.*;

/** Every segment continues all previously held strokes in one Android gesture. Main thread only. */
final class PadGesture {
    interface Sink { boolean dispatch(GestureDescription gesture); }
    private final Handler main=Handler.createAsync(Looper.getMainLooper());
    private final Runnable timeout=this::release;
    private final int[] x=new int[PadFrame.LIMIT],y=new int[PadFrame.LIMIT];
    private final StrokeDescription[] held=new StrokeDescription[PadFrame.LIMIT];
    private int mask;
    private Sink target;
    private void clear() {
        main.removeCallbacks(timeout);
        java.util.Arrays.fill(held,null);
        mask=0; target=null;
    }
    void release() {
        if(mask!=0) dispatch(null,0,0);
        clear();
    }
    boolean apply(PadFrame frame,int width,int height,Sink sink) {
        if(frame.before==0 && mask!=0) release();
        if(frame.before!=mask || (mask!=0 && target!=sink)) { release(); return false; }
        target=sink;
        main.removeCallbacks(timeout);
        if(frame.after!=0) main.postDelayed(timeout,400);
        if(frame.moving()) {
            boolean same=true;
            for(int i=0;i<held.length;i++)
                if(held[i]!=null && (frame.x(i,width)!=x[i] || frame.y(i,height)!=y[i])) same=false;
            if(same) return true;
        }
        return dispatch(frame,width,height);
    }
    private boolean dispatch(PadFrame f,int width,int height) {
        int next=f==null?0:f.after;
        // Android validates the first sample against exactly the previously held contacts.
        // Start an added pointer at the next key time, then end both segments together.
        int startNew=mask!=0 && (next&~mask)!=0?1:0;
        int duration=f!=null && f.moving()?5:startNew+1;
        try {
            GestureDescription.Builder builder=new GestureDescription.Builder();
            // The framework appends new pointers. Keep them last even when a lower slot was freed.
            for(int pass=0;pass<2;pass++) {
                int pending=pass==0?mask:next&~mask;
                while(pending!=0) {
                    int i=Integer.numberOfTrailingZeros(pending);
                    int bit=1<<i;
                    pending&=~bit;
                    boolean keep=(next&bit)!=0;
                    int px=f==null?x[i]:f.x(i,width),py=f==null?y[i]:f.y(i,height);
                    Path path=new Path();
                    if(held[i]==null) path.moveTo(px,py);
                    else {
                        path.moveTo(x[i],y[i]);
                        if(px!=x[i] || py!=y[i]) path.lineTo(px,py);
                    }
                    StrokeDescription stroke=held[i]==null?new StrokeDescription(path,startNew,duration-startNew,keep):
                            held[i].continueStroke(path,0,duration,keep);
                    builder.addStroke(stroke);
                    held[i]=keep?stroke:null; x[i]=px; y[i]=py;
                }
            }
            boolean ok=target.dispatch(builder.build());
            mask=next;
            if(!ok || mask==0) clear();
            return ok;
        } catch(IllegalArgumentException|IllegalStateException|SecurityException refused) {
            clear(); return false;
        }
    }
}

package dev.contakex;

import android.view.MotionEvent;

/** View-side pointer indices can be reordered by Android after every lift. */
final class PadInput {
    private final int[] ids=new int[PadFrame.LIMIT], points=new int[PadFrame.LIMIT];
    private int mask,generation;
    private long lastMove;
    boolean active() { return mask!=0; }

    PadFrame release() {
        if(mask==0) return null;
        PadFrame last=new PadFrame(generation,mask,0,0,points);
        mask=0; return last;
    }
    PadFrame heartbeat() {
        return mask==0?null:new PadFrame(generation,mask,mask,0,points);
    }
    private int slot(int id) {
        for(int i=0;i<ids.length;i++) if((mask&(1<<i))!=0 && ids[i]==id) return i;
        return -1;
    }
    PadFrame event(MotionEvent e,int width,int height,int current,long now) {
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_CANCEL || width<1 || height<1 || current<1) return release();
        if(action==MotionEvent.ACTION_DOWN) { generation=current; lastMove=-100; }
        else if(generation!=current || mask==0) return release();
        int previous=mask;
        int changed=e.getPointerId(e.getActionIndex());
        if(action==MotionEvent.ACTION_DOWN || action==MotionEvent.ACTION_POINTER_DOWN) {
            if(mask==PadFrame.ALL || slot(changed)>=0) return null;
            int free=Integer.numberOfTrailingZeros(~mask);
            ids[free]=changed; mask|=1<<free;
        } else if(action==MotionEvent.ACTION_MOVE) {
            if(now-lastMove<8) return null;
            lastMove=now;
        } else if(action!=MotionEvent.ACTION_POINTER_UP && action!=MotionEvent.ACTION_UP) return null;
        for(int i=0;i<ids.length;i++) {
            if((mask&(1<<i))==0) continue;
            int index=e.findPointerIndex(ids[i]);
            if(index<0) { mask=previous; return release(); }
            points[i]=PadFrame.pack(e.getX(index)/width,e.getY(index)/height);
        }
        if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_POINTER_UP) {
            int slot=slot(changed);
            if(slot<0) return null;
            mask&=~(1<<slot);
        }
        return new PadFrame(current,previous,mask,now,points);
    }
}

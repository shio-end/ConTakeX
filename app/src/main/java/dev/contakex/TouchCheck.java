package dev.contakex;

import android.graphics.*;
import android.view.*;
import static dev.contakex.Ui.*;

/** Local feedback from MotionEvents actually delivered to the sender's test area. */
final class TouchCheck extends View {
    private final Ui ui;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] x=new float[PadFrame.LIMIT],y=new float[PadFrame.LIMIT];
    private final int[] colors={BLUE,RED,0xff097862,0xff8044c5};
    private int count,peak;
    private float startSpan,scale=1;

    TouchCheck(Ui owner) {
        super(owner); ui=owner;
        setBackground(ui.box(ICE,LINE,18));
        setMinimumHeight(ui.dp(215));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(ui.dp(15));
        setContentDescription("พื้นที่ทดสอบการแตะและซูม");
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int action=e.getActionMasked();
        boolean end=action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL;
        if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(!end);
        if(action==MotionEvent.ACTION_DOWN) { peak=0; scale=1; }
        count=0;
        for(int i=0;!end && i<e.getPointerCount() && count<x.length;i++) {
            if(action==MotionEvent.ACTION_POINTER_UP && i==e.getActionIndex()) continue;
            x[count]=e.getX(i); y[count]=e.getY(i); count++;
        }
        peak=Math.max(peak,count);
        if(count==2) {
            float span=(float)Math.hypot(x[0]-x[1],y[0]-y[1]);
            if(startSpan==0) startSpan=Math.max(1,span);
            scale=span/startSpan;
        } else startSpan=0;
        invalidate();
        return true;
    }

    @Override protected void onDraw(Canvas c) {
        float cx=getWidth()*.5f,cy=getHeight()*.54f;
        paint.setColor(NAVY);
        c.drawText("แตะ "+count+" จุด   ·   สูงสุด "+peak+" จุด   ·   "+Math.round(scale*100)+"%",cx,ui.dp(29),paint);
        paint.setColor(0x371263d9);
        c.drawCircle(cx,cy,ui.dp(34)*Math.max(.2f,Math.min(1.9f,scale)),paint);
        paint.setColor(ACCENT);
        c.drawText("A",cx*.45f,cy+ui.dp(5),paint);
        c.drawText("B",cx*1.55f,cy+ui.dp(5),paint);
        paint.setColor(SOFT);
        c.drawText("แตะ A และ B พร้อมกัน หรือจีบและกางนิ้ว",cx,getHeight()-ui.dp(16),paint);
        for(int i=0;i<count;i++) {
            paint.setColor(colors[i]);
            c.drawCircle(x[i],y[i],ui.dp(18),paint);
            paint.setColor(WHITE);
            c.drawText(String.valueOf(i+1),x[i],y[i]+ui.dp(5),paint);
        }
    }
}

package dev.contakex;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Monoline controls drawn on a 24-unit grid. */
final class Glyph extends View {
    enum Kind { CONTROL, SHARE, SAVED, ARROW, SPEED, CLOCK, HELP, PHONE, HOME, BACK, RECENT, EYE, RIGHT, SOUND }
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private final Kind kind;
    private final float size;
    private boolean muted;
    void muteIcon(boolean value) {
        muted=value;
        setContentDescription(value?"เปิดเสียง":"ปิดเสียง");
        invalidate();
    }
    Glyph(Context ctx,Kind kind,int color,int dp) {
        super(ctx);
        this.kind=kind; size=dp*getResources().getDisplayMetrics().density;
        p.setColor(color); p.setStrokeWidth(1.8f); p.setStrokeCap(Paint.Cap.ROUND);
        p.setStyle(Paint.Style.STROKE); p.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    private void line(Canvas c,float... a) {
        path.reset(); path.moveTo(a[0],a[1]);
        for (int i=2;i<a.length;i+=2) path.lineTo(a[i],a[i+1]);
        c.drawPath(path,p);
    }
    @Override protected void onDraw(Canvas c) {
        float k=size/24f;
        c.translate((getWidth()-size)/2,(getHeight()-size)/2); c.scale(k,k);
        switch (kind) {
            case SOUND:
                line(c,3,9,7,9,12,5,12,19,7,15,3,15,3,9);
                if(muted) {
                    line(c,16,10,21,15); line(c,16,15,21,10);
                } else {
                    c.drawArc(7,6,18,18,-45,90,false,p);
                    c.drawArc(4,3,21,21,-45,90,false,p);
                }
                break;
            case CONTROL:
                c.drawArc(2,2,17,17,64,310,false,p);
                c.drawArc(6,6,13,13,85,269,false,p);
                line(c,10,10,15,22,16.5f,17,22,15,10,10); break;
            case SHARE:
                path.reset(); path.moveTo(7,8); path.lineTo(4,8); path.quadTo(2,8,2,10);
                path.lineTo(2,18); path.quadTo(2,20,4,20); path.lineTo(20,20);
                path.quadTo(22,20,22,18); path.lineTo(22,10); path.quadTo(22,8,20,8);
                path.lineTo(17,8); c.drawPath(path,p); line(c,12,14,12,2,7.6f,6.2f);
                line(c,12,2,16.4f,6.2f); break;
            case SAVED:
                c.drawRoundRect(3,3,15,20,2,2,p); line(c,7.7f,17,10.3f,17);
                line(c,18,7,21,7,21,21,18,21); break;
            case ARROW: line(c,5,12,19,12,13,6); line(c,19,12,13,18); break;
            case RIGHT: line(c,9,6,15,12,9,18); break;
            case SPEED: line(c,14,2,4,14,11,14,10,22,20,10,13,10,14,2); break;
            case CLOCK: c.drawCircle(12,12,9,p); line(c,12,7,12,12,16,14); break;
            case HELP:
                c.drawCircle(12,12,9,p);
                path.reset(); path.moveTo(9,9); path.cubicTo(9,5,16,5,15,10);
                path.cubicTo(15,11.7f,12,11.5f,12,13.5f); c.drawPath(path,p);
                c.drawPoint(12,17,p); break;
            case PHONE: c.drawRoundRect(5.5f,2,18.5f,22,3,3,p); line(c,10,19,14,19); break;
            case HOME: c.drawCircle(12,12,8,p); break;
            case BACK: line(c,16,4,8,12,16,20); break;
            case RECENT: for(int i=6;i<=18;i+=6) line(c,i,5,i,19); break;
            case EYE:
                path.reset(); path.moveTo(2,12); path.quadTo(12,-2,22,12);
                path.quadTo(12,26,2,12); c.drawPath(path,p); c.drawCircle(12,12,3,p); break;
        }
    }
}

package dev.contakex;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;

/** A moving coastal illustration with layered waves and a drifting sailboat. */
final class Seascape extends View {
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path(), petal=new Path();
    private final boolean rail,animate;
    private final long start=SystemClock.uptimeMillis();
    private Shader sky;
    Seascape(Context context,boolean rail,boolean animate) {
        super(context);
        this.rail=rail; this.animate=animate;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        p.setStrokeCap(Paint.Cap.ROUND);
        petal.moveTo(0,1); petal.cubicTo(-11,-7,-9,-24,0,-18);
        petal.cubicTo(9,-24,11,-7,0,1); petal.close();
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
        sky=new LinearGradient(0,0,0,h,new int[]{0xffffffff,0xffdfedff,0xffa3dcff},null,Shader.TileMode.CLAMP);
    }
    private void fill(int color) { p.setColor(color); p.setStyle(Paint.Style.FILL); }
    private void line(int color,float width) {
        p.setStyle(Paint.Style.STROKE); p.setColor(color); p.setStrokeWidth(width);
    }
    private void cloud(Canvas c,float x,float y,float k) {
        c.save(); c.translate(x,y); c.scale(k,k);
        fill(0xeaffffff);
        c.drawRoundRect(-58,0,58,9,5,5,p);
        c.drawRoundRect(-43,-8,26,6,7,7,p);
        c.drawRoundRect(-16,-14,17,6,8,8,p);
        c.drawRoundRect(70,3,98,8,4,4,p); c.restore();
    }
    private void polygon(Canvas c,int color,float... points) {
        fill(color); path.reset(); path.moveTo(points[0],points[1]);
        for(int i=2;i<points.length;i+=2) path.lineTo(points[i],points[i+1]);
        path.close(); c.drawPath(path,p);
    }
    private void ridge(Canvas c,float x,float y,float scale) {
        c.save(); c.translate(x,y); c.scale(scale,scale);
        polygon(c,0xff779feb,-118,82,-62,49,-21,14,-11,0,10,0,52,41,122,82);
        polygon(c,0xff376fce,-11,0,10,0,52,41,122,82,18,82,3,56,-4,30,-33,57);
        polygon(c,0xffbad8ff,-80,69,-20,13,-37,42,-11,19,-43,63,-28,50,-43,75);
        polygon(c,0xff164da1,22,28,37,39,92,78,63,77,42,52,47,64);
        polygon(c,0xffffffff,-45,35,-21,14,-11,0,10,0,43,32,21,22,27,34,8,18,10,34,-3,18,-19,40,-14,20);
        c.restore();
    }
    private void wave(Canvas c,float w,float y,float height,float phase,int color) {
        fill(color); path.reset(); path.moveTo(-w-2,241);
        for (float x=-w-2;x<=9;x+=5)
            path.lineTo(x,(float)(y+height*Math.sin(phase+x*.034)+height*.46*Math.cos(x*.06-phase)));
        path.lineTo(8,241); path.close(); c.drawPath(path,p);
    }
    private void blossom(Canvas c,float x,float y,float angle,float k) {
        c.save(); c.translate(x,y); c.rotate(angle); c.scale(k,k);
        for(int i=0;i<5;i++) {
            fill(i%2==0?0xffff4a5f:0xffec2c4a); c.drawPath(petal,p);
            line(0xffc62145,1); c.drawLine(0,0,0,-12,p); c.rotate(72);
        }
        fill(0xfffff6ee); c.drawCircle(0,0,4,p);
        for(int i=0;i<8;i++) { c.rotate(45); c.drawCircle(6,0,1.1f,p); }
        c.restore();
    }
    @Override protected void onDraw(Canvas c) {
        if (sky==null) return;
        boolean moving=animate && ValueAnimator.areAnimatorsEnabled();
        float time=moving?(SystemClock.uptimeMillis()-start)*.001f:0;
        float breeze=(float)Math.sin(.68*time), tide=(float)Math.sin(1.57*time);
        fill(0xffffffff); p.setShader(sky); c.drawRect(0,0,getWidth(),getHeight(),p); p.setShader(null);
        float scale=rail?Math.min(getWidth()/218f,getHeight()/420f):
                Math.min(getWidth()/380f,getHeight()/216f);
        if(scale<=0) return;
        float w=getWidth()/scale;
        c.save(); c.translate(getWidth(),getHeight()); c.scale(scale,scale); c.translate(0,-220);
        if(rail) { cloud(c,-187+14*breeze,14,.7f); cloud(c,-60-9*breeze,-61,.54f); }
        fill(0xffff4358); c.drawCircle(-72,105+2*breeze,40,p);
        cloud(c,-150+10*breeze,90,.56f);
        cloud(c,-10-10*breeze,111,.48f);
        ridge(c,-96,111,1.04f);
        polygon(c,0xff417cc8,-236,192,-164,164,-135,161,-64,200,0,161,20,220);
        polygon(c,0xff184c97,-167,206,-62,173,-47,170,-21,158,4,150,4,219);
        wave(c,w,190,3,time*.9f,0xff62bafb);
        wave(c,w,199,4,-time,0xfff8fcff);
        wave(c,w,202,4,-time,0xff218ce2);
        c.save(); c.translate(-127+breeze*15,201+tide*2); c.rotate(4*tide);
        polygon(c,0xfff9fdff,-13,-4,-1,-23,-1,-4);
        polygon(c,0xffff4053,1,-28,1,-4,16,-4);
        polygon(c,0xff0b397f,-17,-2,18,-2,11,4,-11,4); c.restore();
        wave(c,w,212,5,time*.6f,0xff195bbd);
        for(int i=0;i<18;i++) {
            float x=-w*(.03f+(i*.284f)%1)+6*breeze;
            line(0x99ffffff,1.5f);
            c.drawLine(x,198+i%6*4,x+5+i%9,198+i%6*4,p);
        }
        blossom(c,-17,175,26+breeze*5,1.11f);
        blossom(c,-43,197,60-breeze*4,.77f);
        blossom(c,-8,211,12+tide*7,.62f);
        for (int i=0;i<6;i++) {
            float u=(i*.375f+time*.062f)%1;
            c.save(); c.translate(-16-i*29+9*(float)Math.sin(time+i),u*262-22);
            c.rotate(time*30+i*72); c.scale(.25f,.33f); fill(0xccff586b); c.drawPath(petal,p); c.restore();
        }
        c.restore();
        if (moving && isShown() && getWindowVisibility()==VISIBLE) postInvalidateDelayed(50);
    }
}

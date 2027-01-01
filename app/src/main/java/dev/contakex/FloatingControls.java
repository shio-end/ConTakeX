package dev.contakex;

import android.view.*;
import android.widget.*;
import java.util.function.IntConsumer;
import static dev.contakex.Ui.*;

/** In-app controls above the viewer only. No system overlay permission. */
final class FloatingControls {
    private final Ui a;
    private final FrameLayout parent;
    private final ImageView grip;
    private final IntConsumer command;
    private final Runnable open;
    private FrameLayout shade;
    private Runnable rescue,restore;
    void recovery(Runnable rescue,Runnable restore) {
        this.rescue=rescue; this.restore=restore;
    }
    private float fx=1,fy=.28f,downX,downY,startX,startY;
    private boolean dragging;

    FloatingControls(Ui owner,FrameLayout parent,Runnable open,IntConsumer command) {
        a=owner; this.parent=parent; this.open=open; this.command=command;
        grip=new ImageView(a);
        grip.setImageResource(R.drawable.logo); grip.setPadding(d(6),d(6),d(6),d(6));
        grip.setBackground(a.box(0xeaffffff,WHITE,24)); grip.setAlpha(.85f);
        grip.setElevation(d(5)); grip.setVisibility(View.GONE);
        grip.setContentDescription("เมนูควบคุม แตะเพื่อเปิดหรือลากเพื่อย้าย");
        grip.setFocusable(true);
        parent.addView(grip,d(48),d(48));
        grip.setOnClickListener(v->open.run());
        grip.setOnTouchListener(this::drag);
        parent.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l!=or-ol || b-t!=ob-ot) { dismiss(); place(); }
        });
    }
    private int d(int dp) { return a.dp(dp); }
    private int range(int size) { return Math.max(1,size-d(64)); }
    private static float clamp(float n) { return Math.max(0f,Math.min(1f,n)); }
    private void place() {
        grip.setX(d(8)+fx*range(parent.getWidth()));
        grip.setY(d(8)+fy*range(parent.getHeight()));
    }
    void visible(boolean enabled) {
        dismiss();
        grip.setVisibility(enabled?View.VISIBLE:View.GONE);
        if(enabled) place();
    }
    private boolean drag(View v,MotionEvent e) {
        float x=e.getRawX(),y=e.getRawY();
        switch(e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX=x; downY=y; startX=fx; startY=fy; dragging=false;
                v.setAlpha(1f); break;
            case MotionEvent.ACTION_MOVE:
                if(!dragging && Math.hypot(x-downX,y-downY)<ViewConfiguration.get(a).getScaledTouchSlop()) break;
                dragging=true;
                fx=clamp(startX+(x-downX)/range(parent.getWidth()));
                fy=clamp(startY+(y-downY)/range(parent.getHeight()));
                place(); break;
            case MotionEvent.ACTION_UP:
                v.setAlpha(.85f); if(!dragging) v.performClick(); break;
            case MotionEvent.ACTION_CANCEL: v.setAlpha(.85f); break;
        }
        return true;
    }
    boolean dismiss() {
        if(shade==null) return false;
        parent.removeView(shade); shade=null; grip.setVisibility(View.VISIBLE);
        return true;
    }
    private Runnable done(Runnable r) { return ()->{ dismiss(); r.run(); }; }
    private void nav(LinearLayout row,Glyph.Kind icon,String name,int type) {
        LinearLayout item=a.column(); item.setGravity(Gravity.CENTER);
        a.flex(row,item); item.setMinimumHeight(d(68));
        a.surface(item,ICE,0,14);
        a.glyph(item,icon,BLUE,22,33);
        TextView title=a.text(name,13,TEXT,true);
        title.setGravity(Gravity.CENTER);
        item.addView(title);
        item.setContentDescription(name);
        a.action(item,done(()->command.accept(type)));
    }
    private void volume(LinearLayout row,String symbol,String name,int type) {
        TextView b=a.button(symbol,0,()->command.accept(type));
        b.setContentDescription(name); b.setTextSize(23); b.setTextColor(BLUE);
        b.setPadding(0,0,0,0);
        row.addView(b,d(52),d(46));
    }
    void show(boolean control,boolean volume,boolean audio,boolean muted,
              Runnable mute,Runnable stats,Runnable normal,Runnable end) {
        if(shade!=null || grip.getVisibility()!=View.VISIBLE) return;
        grip.setVisibility(View.INVISIBLE);
        shade=new FrameLayout(a);
        shade.setOnClickListener(v->dismiss());
        shade.setBackgroundColor(0x42020e25);
        parent.addView(shade,-1,-1);
        ScrollView scroll=new ScrollView(a);
        scroll.setClickable(true);
        scroll.setBackground(a.box(WHITE,0,22)); scroll.setClipToOutline(true);
        LinearLayout panel=a.column(); panel.setClickable(true);
        panel.setPadding(d(14),d(6),d(14),d(10));
        scroll.addView(panel,-1,-2);
        int w=Math.min(d(340),Math.max(1,parent.getWidth()-d(24)));
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(w,-2,
                Gravity.CENTER_VERTICAL|(fx>.5f?Gravity.RIGHT:Gravity.LEFT));
        lp.setMargins(d(12),d(8),d(12),d(8)); shade.addView(scroll,lp);
        LinearLayout header=a.add(panel,a.row(),0);
        a.gap(header,5);
        a.flex(header,a.text(control?"ควบคุมเครื่องแชร์":"ดูอย่างเดียว",18,TEXT,true));
        TextView close=a.link("×",SOFT,this::dismiss); close.setTextSize(24);
        close.setContentDescription("ปิดเมนู"); header.addView(close);
        if(control) {
            LinearLayout row=a.add(panel,a.row(),1);
            nav(row,Glyph.Kind.BACK,"ย้อนกลับ",Wire.BACK); a.gap(row,7);
            nav(row,Glyph.Kind.HOME,"โฮม",Wire.HOME); a.gap(row,7);
            nav(row,Glyph.Kind.RECENT,"แอปล่าสุด",Wire.RECENTS);
            if(volume) {
                LinearLayout sound=a.add(panel,a.row(),10);
                a.gap(sound,5); a.flex(sound,a.text("เสียงเครื่องแชร์",15,TEXT,true));
                volume(sound,"−","ลดเสียงเครื่องแชร์",Wire.QUIETER);
                a.gap(sound,7);
                volume(sound,"+","เพิ่มเสียงเครื่องแชร์",Wire.LOUDER);
            }
        }
        if(control && rescue!=null) {
            TextView fix=a.add(panel,a.button("แก้ภาพค้าง",0,done(rescue)),8);
            fix.setTextColor(ACCENT);
            fix.setMinHeight(d(46));
            if(restore!=null) a.add(panel,a.link("คืนค่าภาพเดิม",ACCENT,done(restore)),1);
        }
        if(audio) a.add(panel,a.link(muted?"เปิดเสียงเครื่องดู":"ปิดเสียงเครื่องดู",ACCENT,done(mute)),2);
        LinearLayout options=a.add(panel,a.row(),2);
        a.flex(options,a.link("ดูสถิติ",ACCENT,done(stats)));
        a.flex(options,a.link("แสดงแถบควบคุม",ACCENT,done(normal)));
        TextView stop=a.add(panel,a.button("จบการเชื่อมต่อ",0,done(end)),2);
        a.surface(stop,0xffffebee,0,14); stop.setTextColor(RED); stop.setMinHeight(d(46));
    }
}

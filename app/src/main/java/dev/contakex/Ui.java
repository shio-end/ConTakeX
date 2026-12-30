package dev.contakex;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.view.*;
import android.widget.*;

class Ui extends Activity {
    static final int BG=0xfff5f9ff, CARD=0xffffffff, LINE=0xffd6e5f7, TEXT=0xff102a4e,
        SOFT=0xff4e6582, BLUE=0xff1263d9, ACCENT=0xff065ccb, RED=0xffcc303e, WHITE=0xffffffff,
        SKY=0xffd8edff, ICE=0xffe8f3ff, NAVY=0xff103866;
    boolean tablet() {
        android.content.res.Configuration c=getResources().getConfiguration();
        return c.smallestScreenWidthDp>=600 && c.screenWidthDp>=620;
    }
    int dp(float v) { return Math.round(v*getResources().getDisplayMetrics().density); }
    void show(View screen) {
        getWindow().setDecorFitsSystemWindows(false);
        screen.setOnApplyWindowInsetsListener((v,i) -> {
            Insets b=i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(b.left,b.top,b.right,b.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(screen);
        screen.requestApplyInsets();
    }
    GradientDrawable box(int color,int border,int radius) {
        GradientDrawable d=new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius));
        if (border!=0) d.setStroke(dp(1),border);
        return d;
    }
    LinearLayout column() {
        LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l;
    }
    LinearLayout row() {
        LinearLayout l=new LinearLayout(this); l.setGravity(Gravity.CENTER_VERTICAL); return l;
    }
    <T extends View> T add(LinearLayout parent,T v,int top) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(top); parent.addView(v,lp); return v;
    }
    void flex(LinearLayout row,View v) { row.addView(v,new LinearLayout.LayoutParams(0,-2,1)); }
    LinearLayout card(LinearLayout parent,int top) {
        LinearLayout l=add(parent,column(),top); l.setBackground(box(CARD,LINE,19));
        l.setPadding(dp(18),dp(17),dp(18),dp(18)); return l;
    }
    TextView text(String s,int size,int color,boolean bold) {
        TextView t=new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif",bold?Typeface.BOLD:Typeface.NORMAL));
        t.setLineSpacing(dp(1),1); return t;
    }
    TextView body(LinearLayout l,String s,int top) { return add(l,text(s,15,SOFT,false),top); }
    TextView button(String title,int color,Runnable r) {
        TextView t=text(title,16,color==0 ? TEXT : WHITE,true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(52)); t.setPadding(dp(12),dp(9),dp(12),dp(9));
        t.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x283c71de),
            box(color==0?ICE:color,0,16),null));
        action(t,r);
        return t;
    }
    void toast(String s) { Toast.makeText(this,s,Toast.LENGTH_LONG).show(); }
    void safe() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE |
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    void action(View v,Runnable r) {
        v.setFocusable(true);
        v.setOnClickListener(view->r.run());
        android.animation.StateListAnimator state=new android.animation.StateListAnimator();
        for (int i=0;i<2;i++) {
            float scale=i==0?.973f:1;
            android.animation.ObjectAnimator a=android.animation.ObjectAnimator.ofPropertyValuesHolder(v,
                    android.animation.PropertyValuesHolder.ofFloat("scaleX",scale),
                    android.animation.PropertyValuesHolder.ofFloat("scaleY",scale));
            a.setDuration(i==0?65:120);
            state.addState(i==0?new int[]{android.R.attr.state_pressed}:new int[]{},a);
        }
        v.setStateListAnimator(state);
    }
    void surface(View view,int fill,int stroke,int radius) {
        view.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x274272b7),
            box(fill,stroke,radius),null));
    }
    Glyph glyph(LinearLayout row,Glyph.Kind kind,int color,int icon,int space) {
        Glyph g=new Glyph(this,kind,color,icon); row.addView(g,dp(space),dp(space)); return g;
    }
    void gap(LinearLayout line,int n) { line.addView(new Space(this),dp(n),1); }
    TextView link(String title,int color,Runnable r) {
        TextView t=text(title,15,color,true);
        t.setMinHeight(dp(48)); t.setGravity(Gravity.CENTER); t.setMinWidth(dp(48));
        action(t,r); return t;
    }
}

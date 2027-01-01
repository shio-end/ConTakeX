package dev.contakex;

import android.app.Dialog;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.function.Consumer;
import static dev.contakex.Ui.*;

/** Same controls for local defaults and the authenticated pre-stream choice. */
final class VideoPanel {
    private static final int[] ORDER={Wire.FAST,1,0,2,StreamSpec.NATIVE,StreamSpec.CUSTOM};
    private final Ui a;
    private final StreamSpec.Source screen;
    private final LinearLayout[] tiles=new LinearLayout[6];
    private final TextView[] titles=new TextView[6], details=new TextView[6];
    private final TextView preview,submit,summary;
    private final LinearLayout speed,light;
    private final TextView speedTitle,speedDetail,lightTitle,lightDetail;
    private final EditText width,frames,rate;
    private final LinearLayout widthRow;
    private int mode;
    private boolean binding,gaming;
    private enum Use { VIEWER, TEST, SHARE }
    private final Use use;

    static Dialog show(Ui owner,StreamSpec.Source screen,StreamSpec initial,
                       Consumer<StreamSpec> accept,Runnable cancel) {
        return present(owner,screen,initial,accept,cancel,Use.VIEWER);
    }
    static Dialog editTest(Ui owner,StreamSpec.Source screen,StreamSpec initial,Consumer<StreamSpec> save) {
        return present(owner,screen,initial,save,()->{},Use.TEST);
    }
    static Dialog editShare(Ui owner,StreamSpec.Source screen,StreamSpec initial,Consumer<StreamSpec> save) {
        return present(owner,screen,initial==null?StreamSpec.preset(Wire.FAST):initial,save,()->{},Use.SHARE);
    }
    private static Dialog present(Ui owner,StreamSpec.Source screen,StreamSpec initial,
                        Consumer<StreamSpec> accept,Runnable cancel,Use use) {
        Dialog dialog=new Dialog(owner);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll=new ScrollView(owner);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body=owner.column();
        scroll.addView(body,-1,-2);
        int pad=owner.dp(20);
        body.setPadding(pad,pad,pad,owner.dp(10));
        new VideoPanel(owner,body,screen,initial,s->{dialog.dismiss(); accept.accept(s);},dialog::cancel,use);
        dialog.setContentView(scroll);
        Window window=dialog.getWindow();
        window.setBackgroundDrawable(owner.box(CARD,0,24));
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE |
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnCancelListener(d->cancel.run());
        dialog.show();
        int available=owner.dp(owner.getResources().getConfiguration().screenWidthDp);
        window.setLayout(Math.min(owner.dp(540),available-owner.dp(22)),WindowManager.LayoutParams.WRAP_CONTENT);
        return dialog;
    }

    VideoPanel(Ui owner,LinearLayout root,StreamSpec.Source source,StreamSpec initial,
               Consumer<StreamSpec> save,Runnable cancel,Use use) {
        a=owner; screen=source; this.use=use;
        boolean local=use==Use.TEST, share=use==Use.SHARE;
        a.add(root,a.text(share?"ความละเอียดที่แชร์":local?"ตั้งค่าทดสอบ":source==null?"โหมดการรับภาพ":"เลือกภาพจากเครื่องแชร์",22,TEXT,true),0);
        a.add(root,a.text(source==null?"เลือกค่าเริ่มต้นสำหรับการเชื่อมต่อครั้งต่อไป":
                "จอต้นทาง   "+source.description(),15,BLUE,true),4);
        if(use==Use.VIEWER) {
            gaming=initial.gaming;
            LinearLayout game=a.add(root,a.column(),12);
            game.setBackground(a.box(ICE,0,15)); game.setPadding(a.dp(14),a.dp(4),a.dp(14),a.dp(11));
            Switch toggle=new Switch(a);
            toggle.setText("โหมดเกม"); toggle.setTextColor(ACCENT); toggle.setTextSize(17);
            toggle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            toggle.setSaveEnabled(false); toggle.setChecked(gaming); toggle.setMinHeight(a.dp(44));
            a.add(game,toggle,0);
            a.add(game,a.text("ลดการใช้เน็ตของเสียงและเลือกความละเอียดได้",13,SOFT,false),0);
            toggle.setOnCheckedChangeListener((v,on)->{
                gaming=on;
                if(on && !hasPresetOverride()) bind(StreamSpec.preset(Wire.FAST)); else update();
            });
        }
        LinearLayout presets=a.add(root,a.row(),12);
        presets.setBaselineAligned(false);
        light=a.column(); a.flex(presets,light);
        light.setPadding(a.dp(12),a.dp(10),a.dp(8),a.dp(10));
        lightTitle=a.add(light,a.text("ลดภาระเครื่องแชร์",15,TEXT,true),0);
        lightDetail=a.add(light,a.text("540p  ·  30 fps",13,SOFT,false),2);
        a.action(light,()->bind(StreamSpec.lightGame()));
        a.gap(presets,8);
        speed=a.column(); a.flex(presets,speed);
        speed.setPadding(a.dp(12),a.dp(10),a.dp(8),a.dp(10));
        speedTitle=a.add(speed,a.text("เน็ตความเร็วสูง",15,TEXT,true),0);
        speedDetail=a.add(speed,a.text("สูงสุด 120 fps",13,SOFT,false),2);
        a.action(speed,()->bind(StreamSpec.highSpeed()));
        for (int i=0;i<ORDER.length;i+=2) {
            LinearLayout row=a.add(root,a.row(),8);
            row.setBaselineAligned(false);
            tile(row,ORDER[i]); a.gap(row,8); tile(row,ORDER[i+1]);
        }
        widthRow=a.add(root,a.row(),12);
        width=field(widthRow,"ด้านสั้น (320–2160 px)",false);
        LinearLayout fields=a.add(root,a.row(),12); fields.setBaselineAligned(false);
        frames=field(fields,"เฟรมต่อวินาที",false);
        a.gap(fields,12);
        rate=field(fields,"บิตเรต (Mbps)",true);
        preview=a.add(root,a.text("",16,TEXT,true),13);
        summary=a.add(root,a.text("",13,SOFT,false),3);
        submit=a.add(root,a.button(share?"ใช้ค่านี้เมื่อแชร์":local?"ใช้ค่าทดสอบ":source==null?"บันทึกค่า":"เริ่มรับภาพ",BLUE,()->{
            StreamSpec selected=read();
            if(selected!=null) save.accept(selected);
        }),14);
        if(share) {
            LinearLayout actions=a.add(root,a.row(),3);
            a.flex(actions,a.link("ให้เครื่องดูเลือก",ACCENT,()->save.accept(null)));
            a.flex(actions,a.link("ยกเลิก",SOFT,cancel));
        } else a.add(root,a.link("ยกเลิก",SOFT,cancel),3);
        bind(initial);
    }
    private void tile(LinearLayout parent,int id) {
        StreamSpec s=StreamSpec.preset(id);
        LinearLayout v=tiles[id]=a.column();
        a.flex(parent,v); v.setGravity(Gravity.CENTER_VERTICAL);
        v.setMinimumHeight(a.dp(67)); v.setPadding(a.dp(12),a.dp(8),a.dp(7),a.dp(8));
        titles[id]=a.add(v,a.text(s.label(),15,TEXT,true),0);
        String detail=id==StreamSpec.NATIVE?"ตามสัดส่วนจอ":id==StreamSpec.CUSTOM?"ระบุด้านสั้นเอง":
                s.edge+"p  ·  "+s.fps+" fps";
        details[id]=a.add(v,a.text(detail,12,SOFT,false),1);
        v.setContentDescription(s.label()+" "+detail);
        a.action(v,()->{
            if (id==StreamSpec.CUSTOM && mode==id) { width.requestFocus(); return; }
            if (id==StreamSpec.CUSTOM) {
                StreamSpec before=read();
                if(before!=null) {
                    int next=before.edge!=0?before.edge:screen==null?1080:Math.max(320,Math.min(2160,Math.min(screen.w,screen.h)));
                    bind(new StreamSpec(id,next,before.fps,before.kbps)); return;
                }
            }
            bind(s);
        });
    }
    private EditText field(LinearLayout parent,String name,boolean decimal) {
        LinearLayout column=a.column(); a.flex(parent,column);
        a.add(column,a.text(name,14,SOFT,true),0);
        EditText edit=a.add(column,new EditText(a),4);
        edit.setTextColor(TEXT); edit.setTextSize(18); edit.setSingleLine(true);
        edit.setSaveEnabled(false); edit.setContentDescription(name);
        edit.setInputType(InputType.TYPE_CLASS_NUMBER | (decimal?InputType.TYPE_NUMBER_FLAG_DECIMAL:0));
        edit.setKeyListener(android.text.method.DigitsKeyListener.getInstance(decimal?"0123456789.,":"0123456789"));
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(decimal?6:4)});
        edit.setMinHeight(a.dp(48)); edit.setPadding(a.dp(13),a.dp(7),a.dp(9),a.dp(7));
        edit.setBackground(a.box(BG,LINE,12));
        edit.setSelectAllOnFocus(true);
        edit.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int i,int n,int m) {}
            public void onTextChanged(CharSequence s,int i,int n,int m) {}
            public void afterTextChanged(Editable s) { if (!binding) update(); }
        });
        return edit;
    }
    private void bind(StreamSpec s) {
        binding=true; mode=s.mode;
        widthRow.setVisibility(mode==StreamSpec.CUSTOM?View.VISIBLE:View.GONE);
        width.setText(String.valueOf(s.edge));
        frames.setText(String.valueOf(s.fps));
        rate.setText(StreamSpec.mbps(s.kbps));
        binding=false; update();
    }
    private boolean hasPresetOverride() { return speed.isSelected() || light.isSelected(); }
    private void selection(boolean fast,boolean low) {
        light.setSelected(low);
        a.surface(light,low?BLUE:ICE,low?0:LINE,14);
        lightTitle.setTextColor(low?WHITE:ACCENT);
        lightDetail.setTextColor(low?0xffe2f3ff:SOFT);
        speed.setSelected(fast);
        a.surface(speed,fast?BLUE:ICE,fast?0:LINE,14);
        speedTitle.setTextColor(fast?WHITE:ACCENT);
        speedDetail.setTextColor(fast?0xffe2f3ff:SOFT);
        for(int i:ORDER) {
            boolean on=i==mode && !fast && !low;
            tiles[i].setSelected(on);
            a.surface(tiles[i],on?BLUE:BG,on?0:LINE,14);
            titles[i].setTextColor(on?WHITE:TEXT);
            details[i].setTextColor(on?0xffe2f3ff:SOFT);
        }
    }
    private StreamSpec read() {
        try {
            int edge=mode==StreamSpec.CUSTOM?Integer.parseInt(width.getText().toString()):StreamSpec.preset(mode).edge;
            int fps=Integer.parseInt(frames.getText().toString());
            int kbps=StreamSpec.parseRate(rate.getText().toString().replace(',','.'));
            return new StreamSpec(mode,edge,fps,kbps).gaming(gaming);
        } catch (IllegalArgumentException ex) { return null; }
    }
    private void update() {
        StreamSpec s=read();
        selection(s!=null && s.isHighSpeed(),s!=null && s.isLightGame());
        submit.setEnabled(s!=null); submit.setAlpha(s==null?.45f:1f);
        preview.setTextColor(s==null?RED:TEXT);
        if (s==null) {
            preview.setText("กรุณาตรวจค่าที่กรอก");
            summary.setText("ด้านสั้น 320–2160 px  ·  10–120 fps  ·  0.5–60 Mbps");
            return;
        }
        String size=s.edge==0?"ตามจอจริง":s.edge+"p";
        preview.setText(screen!=null?s.description(screen):size+"  ·  "+s.fps+" fps  ·  "+StreamSpec.mbps(s.kbps)+" Mbps");
        summary.setText(s.isLightGame()?"แนะนำเมื่อเกมกระตุกบนเครื่องแชร์ ลดจำนวนพิกเซลและเฟรมที่ต้องเข้ารหัส":
                s.isHighSpeed()?(use==Use.TEST?"ทดสอบความเร็วสูงสุดของตัวเข้ารหัสในเครื่อง":
                "ปรับบิตเรตตามเครือข่าย วิดีโออาจใช้เน็ตถึง 27 GB ต่อชั่วโมง ค่าจริงขึ้นกับจอและตัวเข้ารหัส"):
                use==Use.SHARE?"ใช้กับการแชร์ครั้งถัดไปด้วย อัปเดตทั้งสองเครื่องเป็น 0.9.0 ขึ้นไปเพื่อให้เครื่องดูรับค่านี้อัตโนมัติ":
                use==Use.TEST?"ทดสอบในเครื่องเท่านั้น ค่านี้ไม่เปลี่ยนโหมดการรับภาพ":screen==null?"คำนวณด้านยาวอัตโนมัติ ปรับอีกครั้งได้ก่อนรับภาพ":
                "ค่าที่ขออาจลดลงตามจอ ตัวเข้ารหัส และเครือข่าย");
    }
}

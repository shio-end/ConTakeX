package dev.contakex;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.media.projection.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.util.Locale;

public final class MainActivity extends Ui {
    private enum Page { HOME, HOST, JOIN, SAVED, WAIT, APPROVE, LIVE }
    private Page page=Page.HOME;
    private final Handler main=new Handler(Looper.getMainLooper());
    private Lobby lobby;
    private Devices devices;
    private Updates updates;
    private TextView savedHint;
    private long typedUntil=Long.MAX_VALUE;
    private final java.util.Map<String,TextView> savedRows=new java.util.HashMap<>();
    private TextView timer, network, status;
    private Runnable expiry;
    private boolean granting, control, visible, sound;
    private int profile=0;
    private String ip="";
    private EditText address, digits;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        safe();
        devices=new Devices(this);
        updates=new Updates(this);
        profile=devices.profile();
        home();
    }

    private boolean wide;
    private LinearLayout sidebar;
    private TextView liveTitle;
    private String requestedStandby;
    private String bookAddress="";
    private long earliestExpiry=Long.MAX_VALUE;

    private LinearLayout page(Page next) {
        if (digits!=null) { digits.setText(""); digits=null; address=null; }
        page=next;
        savedRows.clear();
        earliestExpiry=Long.MAX_VALUE;
        Tunnel here=Tunnel.current(this);
        bookAddress=here==null?"":here.ip.getHostAddress();
        if (next==Page.LIVE) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else safe();
        timer=null; network=null; sidebar=null; liveTitle=null;
        wide=tablet();
        LinearLayout scene=column();
        scene.setBackgroundColor(WHITE);
        LinearLayout split=row(); split.setGravity(Gravity.TOP);
        split.setBackgroundColor(BG); scene.addView(split,-1,-1);
        LinearLayout root=new LinearLayout(this) {
            @Override protected void onMeasure(int w,int h) {
                int padding=Math.max(dp(wide?26:18),(MeasureSpec.getSize(w)-dp(wide?744:512))/2);
                if (getPaddingLeft()!=padding) setPadding(padding,dp(wide?27:17),padding,dp(28));
                super.onMeasure(w,h);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true); scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content=column();
        scroll.addView(content,-1,-2);

        FrameLayout mast=new FrameLayout(this) {
            @Override protected void onMeasure(int w,int h) {
                if (!wide) {
                    // The illustration fills the masthead but must never set its height.
                    View words=getChildAt(getChildCount()-1);
                    words.measure(w,MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
                    h=MeasureSpec.makeMeasureSpec(words.getMeasuredHeight(),MeasureSpec.EXACTLY);
                }
                super.onMeasure(w,h);
            }
        };
        mast.setBackgroundColor(WHITE);
        boolean art=next==Page.HOME || wide;
        if(art) mast.addView(new Seascape(this,wide,next!=Page.LIVE),-1,-1);
        sidebar=column();
        sidebar.setPadding(dp(wide?24:20),dp(wide?32:13),dp(wide?22:15),dp(art?42:12));
        mast.addView(sidebar,-1,-2);
        LinearLayout brand=add(sidebar,row(),0);
        ImageView mark=new ImageView(this); mark.setImageResource(R.drawable.logo);
        brand.addView(mark,dp(34),dp(34)); gap(brand,10);
        flex(brand,text("ConTakeX",art?23:20,TEXT,true));
        status=text("",14,BLUE,true);
        if (art) {
            if (next==Page.HOME) {
                Glyph guide=glyph(brand,Glyph.Kind.HELP,NAVY,23,46);
                guide.setBackground(box(0xe8ffffff,0x4483b8e8,23));
                guide.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                guide.setContentDescription("วิธีเชื่อมต่อจากนอกบ้าน");
                action(guide,this::help);
            }
            add(sidebar,status,wide?40:23);
            network=text("",15,BLUE,true);
            network.setPadding(dp(16),dp(10),dp(16),dp(10));
            network.setGravity(Gravity.CENTER); network.setMinHeight(dp(48));
            surface(network,0xfaffffff,0x882780d7,16);
            network.setContentDescription("เปิด Tailscale");
            action(network,this::tailscale);
            LinearLayout local=add(sidebar,row(),9);
            local.addView(network);
            if(wide && next!=Page.HOME && next!=Page.LIVE && next!=Page.APPROVE && next!=Page.WAIT)
                add(sidebar,link("วิธีเชื่อมต่อจากนอกบ้าน",BLUE,this::help),24);
        } else brand.addView(status);
        if(wide) {
            int rail=dp(Math.min(348,Math.max(246,getResources().getConfiguration().screenWidthDp/3)));
            ScrollView left=new ScrollView(this); left.setFillViewport(true);
            left.addView(mast,-1,-2); split.addView(left,new LinearLayout.LayoutParams(rail,-1));
        } else content.addView(mast,-1,-2);
        content.addView(root,-1,-2);
        split.addView(scroll,new LinearLayout.LayoutParams(0,-1,1));
        refresh(here);
        show(scene);
        return root;
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        if (!wide && !tablet()) return;
        switch (page) {
            case HOME: home(); break;
            case HOST: host(); break;
            case SAVED: saved(); break;
            case JOIN:
                ip=address.getText().toString();
                join(); break;
            case LIVE: live(); break;
            default: break;
        }
    }

    private void refresh(Tunnel t) {
        boolean online=t!=null;
        String state=online?"●   VPN พร้อมใช้งาน":"●   ยังไม่เชื่อมต่อ VPN";
        if (!wide && page!=Page.HOME) state=online?"●  VPN พร้อม":"●  รอ VPN";
        if (!state.contentEquals(status.getText())) {
            status.setText(state);
            status.setTextColor(online?BLUE:0xffae243b);
        }
        if (network!=null && page!=Page.LIVE) {
            String s=online?t.ip.getHostAddress()+"  ↗":"เปิด Tailscale  ↗";
            if (!s.contentEquals(network.getText())) {
                network.setText(s); network.setContentDescription(s+" เปิด Tailscale");
            }
        }
    }

    private void title(LinearLayout l,String s) { add(l,text(s,wide?30:26,TEXT,true),wide?0:3); }
    private void cancel(LinearLayout l) { add(l,link("ยกเลิก",BLUE,this::home),8); }

    private LinearLayout role(boolean viewer,boolean horizontal) {
        Runnable click=viewer?this::join:this::host;
        LinearLayout tile=horizontal?column():row();
        tile.setPadding(dp(16),dp(horizontal?19:15),dp(13),dp(horizontal?18:15));
        surface(tile,viewer?BLUE:CARD,viewer?0:LINE,20);
        tile.setMinimumHeight(dp(horizontal?160:92));
        LinearLayout top=horizontal?add(tile,row(),0):tile;
        Glyph symbol=glyph(top,viewer?Glyph.Kind.CONTROL:Glyph.Kind.SHARE,viewer?WHITE:RED,26,48);
        symbol.setBackground(box(viewer?0x32ffffff:0xffffeaee,0,16));
        LinearLayout words=column();
        if (horizontal) {
            flex(top,new Space(this));
            add(tile,words,17);
        } else {
            gap(top,13); flex(top,words);
        }
        glyph(top,Glyph.Kind.ARROW,viewer?WHITE:RED,21,25);
        String label=viewer?"ดูหรือควบคุมอีกเครื่อง":"แชร์หน้าจอเครื่องนี้";
        add(words,text(label,18,viewer?WHITE:TEXT,true),0);
        String detail=viewer?"เชื่อมต่อด้วย IP และรหัส":"สร้างรหัสให้อีกเครื่อง";
        add(words,text(detail,14,viewer?0xffe3f1ff:SOFT,false),3);
        tile.setContentDescription(label+" "+detail);
        tile.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        action(tile,click);
        return tile;
    }
    private void home() {
        closeLobby();
        requestedStandby=null;
        ip=""; control=false; sound=false;
        devices.sweep();
        LinearLayout l=page(Page.HOME);
        if (wide) title(l,"เชื่อมต่ออุปกรณ์");
        if (wide && getResources().getConfiguration().screenWidthDp>=910) {
            LinearLayout choices=add(l,row(),20); choices.setBaselineAligned(false);
            flex(choices,role(true,true)); gap(choices,16); flex(choices,role(false,true));
        } else {
            add(l,role(true,false),wide?18:0);
            add(l,role(false,false),11);
        }
        java.util.List<String> peers=devices.list();
        LinearLayout heading=add(l,row(),16);
        TextView saved=link("เครื่องที่บันทึก  ·  "+peers.size(),TEXT,this::saved);
        saved.setTextSize(19); saved.setGravity(Gravity.CENTER_VERTICAL);
        flex(heading,saved);
        heading.addView(link(peers.isEmpty()?"วิธีจับคู่":"ดูทั้งหมด",ACCENT,peers.isEmpty()?this::help:this::saved));
        if (peers.isEmpty()) {
            LinearLayout blank=add(l,row(),1);
            blank.setPadding(dp(14),dp(14),dp(14),dp(14));
            surface(blank,ICE,0,16);
            glyph(blank,Glyph.Kind.SAVED,BLUE,25,33);
            gap(blank,11);
            flex(blank,text("เครื่องที่จับคู่แล้วจะแสดงที่นี่",15,SOFT,false));
            action(blank,this::saved);
        }
        for (int i=0;i<Math.min(wide?3:2,peers.size());i++) quickDevice(l,peers.get(i));
        refreshSaved(Tunnel.current(this));
        settings(l);
        TextView test=button("ทดสอบการแคส  ·  10 วินาที",0,
                ()->startActivity(new Intent(this,CaptureTestActivity.class)));
        test.setTextColor(BLUE);
        add(l,test,14);
        LinearLayout updateLine=add(l,row(),5);
        updateLine.setPadding(dp(6),0,dp(6),0);
        updates.attach(updateLine);
        if (visible) updates.onHome();
    }
    private void quickDevice(LinearLayout l,String host) {
        LinearLayout line=add(l,row(),6);
        line.setPadding(dp(14),dp(13),dp(12),dp(13));
        surface(line,CARD,LINE,17);
        Glyph phone=glyph(line,Glyph.Kind.PHONE,ACCENT,23,43);
        phone.setBackground(box(ICE,0,15)); gap(line,12);
        LinearLayout detail=column(); flex(line,detail);
        String name=devices.name(host);
        add(detail,text(name.isEmpty()?host:name,17,TEXT,true),0);
        Approval join=devices.approval(slot(false,host)), send=devices.approval(slot(true,host));
        if(join!=null || send!=null) {
            if(join!=null) earliestExpiry=Math.min(earliestExpiry,join.expires);
            if(send!=null) earliestExpiry=Math.min(earliestExpiry,send.expires);
            add(detail,text(join!=null?"เชื่อมต่อจากนอกบ้าน":"เปิดรอนอกบ้าน",14,ACCENT,false),2);
        } else savedRows.put(host,add(detail,text("",14,SOFT,false),2));
        glyph(line,Glyph.Kind.RIGHT,ACCENT,18,24);
        action(line,()->{
            if(join!=null) resumePeer(host);
            else if(send!=null) arm(host);
            else { ip=host; join(); }
        });
    }
    private void resumePeer(String host) {
        if (tunnel()==null) return;
        if (devices.approval(slot(false,host))==null) { saved(); toast("สิทธิ์หมดอายุ"); return; }
        ViewerActivity.resumeTrusted(this,host,profile);
    }
    private LinearLayout property(LinearLayout list,Glyph.Kind key,String label) {
        LinearLayout line=add(list,row(),0);
        line.setMinimumHeight(dp(59));
        glyph(line,key,BLUE,21,26); gap(line,10);
        flex(line,text(label,15,TEXT,false));
        return line;
    }
    private void chooseProfile(TextView value) {
        VideoPanel.show(this,null,devices.video(),spec->{
            devices.saveVideo(spec); profile=spec.legacy();
            value.setText(spec.label()+"  ▾");
        },()->{});
    }
    private TextView qualityPicker() {
        TextView value=link(devices.video().label()+"  ▾",ACCENT,()->{});
        value.setOnClickListener(v->chooseProfile(value));
        qualityValue=value;
        return value;
    }
    private TextView qualityValue;
    private void settings(LinearLayout parent) {
        LinearLayout list=card(parent,20);
        list.setPadding(dp(15),dp(2),dp(15),dp(2));
        LinearLayout quality=property(list,Glyph.Kind.SPEED,"โหมดการรับภาพ");
        TextView value=qualityPicker(); quality.addView(value);
        quality.setOnClickListener(v->chooseProfile(value));
        View rule=add(list,new View(this),0);
        rule.setBackgroundColor(LINE); rule.getLayoutParams().height=dp(1);
        LinearLayout line=property(list,Glyph.Kind.CLOCK,"ลบรหัสเมื่อไม่ได้เชื่อมต่อ");
        line.addView(link(devices.policy()+"  ▾",ACCENT,this::chooseRetention));
        line.setOnClickListener(v->chooseRetention());
    }

    private void chooseRetention() {
        int selected=0;
        for (int i=0;i<Retention.OPTIONS.length;i++) if (Retention.OPTIONS[i]==devices.minutes()) selected=i;
        new AlertDialog.Builder(this).setTitle("ลบรหัสเมื่อไม่ได้เชื่อมต่อ")
            .setSingleChoiceItems(new String[]{"10 นาที","15 นาที","20 นาที","30 นาที","ไม่ลบอัตโนมัติ"},selected,(d,i)->{
                d.dismiss();
                int minutes=Retention.OPTIONS[i];
                if (minutes!=0) { changePolicy(minutes); return; }
                new AlertDialog.Builder(this).setTitle("เก็บรหัสไว้จนกว่าจะลบเองไหม")
                    .setMessage("รหัสที่บันทึกไว้จะไม่หมดอายุอัตโนมัติบนเครื่องนี้ ใช้กับอุปกรณ์ส่วนตัวเท่านั้น การเชื่อมต่อด้วยรหัสยังต้องยืนยันทุกครั้ง")
                    .setNegativeButton("ยกเลิก",null)
                    .setPositiveButton("เก็บรหัสไว้",(dialog,w)->changePolicy(0)).show();
            }).setNegativeButton("ยกเลิก",null).show();
    }

    private void changePolicy(int minutes) {
        devices.setMinutes(minutes);
        if (page==Page.SAVED) saved(); else home();
        toast("ตั้งค่าเฉพาะเครื่องนี้ หากต้องการเก็บรหัสเท่ากัน ให้ตั้งทั้งสองเครื่อง");
    }

    private String slot(boolean host,String other) {
        Tunnel t=Tunnel.current(this);
        return t==null?null:Devices.slot(host,t.ip.getHostAddress(),other);
    }

    private void saved() {
        ip=""; requestedStandby=null;
        devices.sweep();
        LinearLayout l=page(Page.SAVED);
        title(l,"เครื่องที่บันทึก");
        body(l,"แตะชื่อเพื่อจับคู่ด้วยรหัส หรือเลือกเชื่อมต่อจากนอกบ้านเมื่อเปิดรอไว้แล้ว",4);
        java.util.List<String> peers=devices.list();
        if (peers.isEmpty()) {
            LinearLayout empty=card(l,16);
            add(empty,text("ยังไม่มีอุปกรณ์",18,TEXT,true),0);
            body(empty,"จับคู่ครั้งแรกขณะอยู่ด้วยกัน แล้วเลือกอนุญาตให้เชื่อมซ้ำที่เครื่องแชร์",6);
        }
        for (String host:peers) deviceRow(l,host);
        refreshSaved(Tunnel.current(this));
        settings(l);
        add(l,button("กลับหน้าหลัก",0,this::home),18);
    }

    private void deviceRow(LinearLayout l,String host) {
        LinearLayout box=card(l,14);
        LinearLayout line=add(box,row(),0);
        String label=devices.name(host);
        TextView target=button(label.isEmpty()?host:label,0,()->{ip=host; join();});
        target.setTextColor(ACCENT); target.setMaxLines(2);
        flex(line,target);
        TextView edit=button("จัดการ",0,()->manage(host));
        edit.setTextSize(14);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);
        lp.leftMargin=dp(8); line.addView(edit,lp);
        savedRows.put(host,body(box,"",8));
        Approval sending=devices.approval(slot(true,host)), receiving=devices.approval(slot(false,host));
        if (sending!=null) {
            earliestExpiry=Math.min(earliestExpiry,sending.expires);
            body(box,"อนุญาตให้"+(sending.control?"ดูและควบคุม":"ดูจอ")+" ถึง "+sending.date(),6);
            add(box,button("เปิดรอนอกบ้าน",BLUE,()->arm(host)),10);
        }
        if (receiving!=null) {
            earliestExpiry=Math.min(earliestExpiry,receiving.expires);
            body(box,"เชื่อมซ้ำได้ถึง "+receiving.date(),6);
            add(box,button("เชื่อมต่อจากนอกบ้าน",ACCENT,()->resumePeer(host)),10);
        }
    }

    private void arm(String host) {
        Tunnel t=tunnel(); if (t==null) return;
        String key=Devices.slot(true,t.ip.getHostAddress(),host);
        Approval a=devices.approval(key);
        if (a==null) { saved(); toast("สิทธิ์หมดอายุ กรุณาจับคู่ใหม่"); return; }
        if (a.control && !TouchService.enabled()) { access(); return; }
        sound=false;
        LinearLayout options=column(); options.setPadding(dp(22),0,dp(22),0);
        body(options,"เครื่องนี้จะ"+(a.control?"ดูและควบคุม":"ดูจอ")+"ซ้ำได้โดยไม่ต้องกดยืนยันอีกระหว่างเปิดรอ จนถึง "+a.date()+
                " หรือจนกว่าจะหยุดแชร์ ล็อกหน้าจอ หรือ VPN หลุด\n\nวางเครื่องในที่ปลอดภัย เพราะต้องเปิดจอและปลดล็อกไว้",10);
        shareQuality(options,null);
        playbackChoice(options);
        ScrollView scroll=new ScrollView(this);
        scroll.addView(options,-1,-2);
        new AlertDialog.Builder(this).setTitle("เปิดรอ "+host+" ไหม").setView(scroll)
            .setNegativeButton("ยกเลิก",null).setPositiveButton("เปิดรอ",(dialog,w)->{
                requestedStandby=host;
                startPair();
            }).show();
    }

    private void refreshSaved(Tunnel t) {
        for (String host:savedRows.keySet()) {
            String state=t==null ? "เปิด VPN เพื่อเชื่อมต่อ" :
                devices.has(Devices.slot(false,t.ip.getHostAddress(),host)) ?
                "มีรหัสที่บันทึกไว้" : "จับคู่ใหม่ด้วยรหัส 8 หลัก";
            String line=(devices.name(host).isEmpty()?"":host+"  ·  ")+state;
            TextView label=savedRows.get(host);
            if (!line.contentEquals(label.getText())) label.setText(line);
        }
    }
    private void manage(String host) {
        String[] options={"ตั้งชื่อเครื่อง","ลบรหัส 8 หลักเท่านั้น","ถอนสิทธิ์และลบเครื่องทันที"};
        new AlertDialog.Builder(this).setTitle(host).setItems(options,(d,i)->{
            if (i==0) {
                EditText name=new EditText(this); name.setSingleLine(true);
                name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});
                name.setText(devices.name(host)); name.setHint("เช่น มือถือที่บ้าน");
                new AlertDialog.Builder(this).setTitle("ตั้งชื่อเครื่อง").setView(name)
                    .setNegativeButton("ยกเลิก",null).setPositiveButton("บันทึก",(dialog,w)->{
                        devices.rename(host,name.getText().toString()); saved();
                    }).show();
            } else new AlertDialog.Builder(this).setTitle(options[i]+"?")
                .setMessage(i==1?"สิทธิ์นอกบ้านจะยังคงอยู่":"ยกเลิกสิทธิ์ ลบชื่อ IP และรหัสของ "+host+" ออกจากเครื่องนี้")
                .setNegativeButton("ยกเลิก",null).setPositiveButton("ลบ",(dialog,w)->{
                    devices.forget(host,i==2); saved();
                }).show();
        }).show();
    }

    private void help() {
        new AlertDialog.Builder(this).setTitle("เชื่อมต่อจากนอกบ้าน")
            .setMessage("1. เปิด Tailscale ในเครือข่ายเดียวกัน จับคู่ด้วยรหัส 8 หลักขณะถือทั้งสองเครื่อง\n\n2. ที่เครื่องแชร์ ตรวจ IP และรหัสประจำเครื่อง เลือกอนุญาตให้เชื่อมซ้ำและตั้งระยะเวลา จากนั้นอนุญาตการแชร์จอของ Android\n\n3. กดจบที่เครื่องดู เครื่องแชร์จะเปิดรอต่อ หากเคยหยุดแล้ว ให้เลือก เครื่องที่บันทึก → เปิดรอนอกบ้าน ก่อนออกจากบ้าน\n\n4. ที่เครื่องดูเลือก เครื่องที่บันทึก → เชื่อมต่อจากนอกบ้าน\n\nอย่าปิดจอหรือล็อกเครื่องแชร์ เก็บไว้ในที่ปลอดภัย หากหยุดแชร์ ต้องเริ่มใหม่ที่เครื่องแชร์")
            .setPositiveButton("เข้าใจแล้ว",null).show();
    }

    private void tailscale() {
        Intent i=getPackageManager().getLaunchIntentForPackage("com.tailscale.ipn");
        if (i==null) i=new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.tailscale.ipn"));
        try { startActivity(i); } catch (ActivityNotFoundException e) { toast("ติดตั้ง Tailscale จาก Play Store"); }
    }

    private Tunnel tunnel() {
        Tunnel t=Tunnel.current(this);
        if (t==null) new AlertDialog.Builder(this).setTitle("ตรวจอินเทอร์เน็ตและ VPN")
            .setMessage("ตรวจว่า Wi-Fi หรือเน็ตมือถือเข้าอินเทอร์เน็ตได้ เปิด Tailscale ให้เครื่องนี้มี IP 100.x และตรวจว่า ConTakeX ใช้ VPN ได้")
            .setPositiveButton("เปิด Tailscale",(d,w)->tailscale()).setNegativeButton("ปิด",null).show();
        return t;
    }

    private void roleChoice(LinearLayout parent,boolean allow) {
        boolean selected=control==allow;
        LinearLayout line=add(parent,row(),12);
        line.setMinimumHeight(dp(86));
        line.setPadding(dp(14),dp(13),dp(13),dp(13));
        surface(line,selected?ICE:CARD,selected?BLUE:LINE,19);
        glyph(line,allow?Glyph.Kind.CONTROL:Glyph.Kind.EYE,BLUE,25,34); gap(line,10);
        LinearLayout content=column(); flex(line,content);
        String label=allow?"ดูและควบคุม":"ดูอย่างเดียว";
        add(content,text(label,17,TEXT,true),0);
        add(content,text(allow?"แตะได้ 4 จุด ปรับเสียงสื่อ และกดปุ่มนำทาง":"เห็นหน้าจอโดยแตะสั่งงานไม่ได้",14,SOFT,false),3);
        RadioButton radio=new RadioButton(this);
        radio.setChecked(selected); radio.setFocusable(false); radio.setClickable(false);
        line.addView(radio);
        line.setContentDescription(label);
        line.setSelected(selected);
        action(line,()->{
            if (allow && !TouchService.enabled()) { access(); return; }
            if (control!=allow) { control=allow; host(); }
        });
    }

    private void playbackChoice(LinearLayout l) {
        LinearLayout card=card(l,12);
        Switch toggle=new Switch(this);
        toggle.setText("ส่งเสียงเครื่อง"); toggle.setTextColor(TEXT); toggle.setTextSize(17);
        toggle.setTypeface(Typeface.DEFAULT_BOLD); toggle.setChecked(sound);
        toggle.setSwitchPadding(dp(12)); toggle.setMinHeight(dp(44));
        toggle.setSaveEnabled(false);
        add(card,toggle,0);
        body(card,"เสียงสื่อและเกมที่อนุญาตจากทั้งเครื่อง ไม่ใช้ไมค์",1);
        TextView detail=body(card,"Android อาจขอสิทธิ์บันทึกเสียง ใช้เน็ตเพิ่มประมาณ 1.54 Mbps เมื่อมีเสียง ส่งเสียงทุกครั้งที่เชื่อมต่อในการแชร์รอบนี้",7);
        detail.setVisibility(sound?View.VISIBLE:View.GONE);
        toggle.setOnCheckedChangeListener((v,on)->{
            sound=on;
            detail.setVisibility(on?View.VISIBLE:View.GONE);
        });
    }

    private StreamSpec.Source displayInfo() {
        Display display=getWindowManager().getDefaultDisplay();
        android.graphics.Point p=new android.graphics.Point();
        display.getRealSize(p);
        int hz=Math.round(display.getRefreshRate());
        return new StreamSpec.Source(p.x,p.y,hz>0?hz:60);
    }

    private void shareQuality(LinearLayout parent,Lobby pending) {
        LinearLayout line=add(parent,row(),12);
        line.setPadding(dp(15),dp(14),dp(12),dp(14));
        surface(line,CARD,LINE,19);
        LinearLayout words=column(); flex(line,words);
        add(words,text("ความละเอียดที่แชร์",17,TEXT,true),0);
        TextView value=add(words,text("",14,ACCENT,false),3);
        glyph(line,Glyph.Kind.RIGHT,ACCENT,18,24);
        Runnable refresh=()->{
            StreamSpec spec=devices.shareVideo();
            String detail=spec==null?"ให้เครื่องดูเลือก":spec.description(displayInfo());
            value.setText(detail);
            line.setContentDescription("ความละเอียดที่แชร์ "+detail+" แตะเพื่อเปลี่ยน");
        };
        refresh.run();
        action(line,()->VideoPanel.editShare(this,displayInfo(),devices.shareVideo(),spec->{
            if(pending!=null && (lobby!=pending || granting)) return;
            devices.saveShareVideo(spec);
            if(pending!=null) pending.shareVideo=spec;
            refresh.run();
        }));
    }

    private void host() {
        requestedStandby=null;
        LinearLayout l=page(Page.HOST);
        title(l,"แชร์หน้าจอเครื่องนี้");
        body(l,"อัดจอส่งสดผ่าน Tailscale โดยไม่เก็บไฟล์",4);
        if (!TouchService.enabled()) control=false;
        roleChoice(l,false);
        roleChoice(l,true);
        shareQuality(l,null);
        playbackChoice(l);
        if(control) body(l,"อีกเครื่องทำรายการในแอปแทนคุณได้ ให้สิทธิ์เฉพาะเครื่องที่ไว้ใจ",14);
        LinearLayout timer=property(l,Glyph.Kind.CLOCK,"ลบรหัสเมื่อไม่ได้เชื่อมต่อ");
        timer.addView(text(devices.policy(),15,ACCENT,true));
        add(l,button("สร้างรหัสจับคู่",BLUE,this::startPair),10);
        body(l,"เมื่อมีคนขอเชื่อมต่อ คุณเลือกได้ว่าจะอนุญาตให้เครื่องนั้นกลับเข้ามาอีกหรือไม่",15);
        cancel(l);
    }

    private void access() {
        new AlertDialog.Builder(this).setTitle("อนุญาตให้รับการแตะ")
            .setMessage("ConTakeX ใช้บริการการช่วยเหลือพิเศษเพื่อส่งการแตะพร้อมกันสูงสุด 4 จุด ปัด และคำสั่งนำทางไปยังหน้าจอเครื่องนี้ขณะแชร์กับเครื่องที่คุณอนุญาต บริการนี้ไม่อ่านโครงสร้างหน้าต่าง\n\nหากยอมรับ ให้เปิด ConTakeX • รับการแตะ แล้วกลับมาเลือกดูและควบคุมอีกครั้ง ปิดบริการได้เมื่อใช้งานเสร็จ")
            .setNegativeButton("ยกเลิก",null).setPositiveButton("เปิดการตั้งค่า",(d,w)->{
                try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                catch(ActivityNotFoundException e) { toast("เปิดการช่วยเหลือพิเศษในการตั้งค่า"); }
            }).show();
    }

    private void startPair() {
        if(CaptureTestService.busy()) { toast("หยุดทดสอบการแคสก่อน"); return; }
        Tunnel t=tunnel(); if (t==null) return;
        if (requestedStandby==null && control && !TouchService.enabled()) { host(); return; }
        if (Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},42);
            return;
        }
        if(sound && checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},43);
            return;
        }
        NotificationManager notifications=getSystemService(NotificationManager.class);
        NotificationChannel channel=notifications.getNotificationChannel("live");
        if (!notifications.areNotificationsEnabled() ||
                (channel!=null && channel.getImportance()==NotificationManager.IMPORTANCE_NONE)) {
            toast("เปิดการแจ้งเตือนการแชร์หน้าจอก่อนเริ่ม");
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
            return;
        }
        if (requestedStandby!=null) {
            String other=requestedStandby; requestedStandby=null;
            String key=Devices.slot(true,t.ip.getHostAddress(),other);
            Approval a=devices.approval(key);
            if (a==null || (a.control && !TouchService.enabled())) { toast("กรุณาตรวจสิทธิ์อุปกรณ์"); return; }
            lobby=new Lobby(t,devices);
            lobby.standby=true; lobby.approved=a; lobby.slot=key; lobby.remote=other;
            lobby.pin=null; lobby.control=a.control; lobby.sound=sound;
            LinearLayout wait=page(Page.APPROVE);
            title(wait,"เตรียมเปิดรอนอกบ้าน");
            body(wait,"ยืนยันการแชร์จอกับ Android เพื่อเปิดรอ "+other,12);
            grantScreen(lobby);
            return;
        }
        lobby=new Lobby(t,devices); lobby.control=control; lobby.sound=sound;
        LinearLayout l=page(Page.WAIT);
        title(l,"รออีกเครื่องเชื่อมต่อ");
        body(l,"ใช้รหัสใหม่ด้านล่าง หรือเลือกใช้รหัสเดิมที่ยังไม่หมดอายุบนมือถือที่ใช้ดูจอ",4);
        LinearLayout c=card(l,18);
        body(c,"Tailscale IP ของเครื่องนี้",0);
        add(c,text(t.ip.getHostAddress(),24,TEXT,true),4);
        body(c,"รหัสสำหรับจับคู่",22);
        String code=lobby.pin;
        TextView number=add(c,text(code.substring(0,4)+" "+code.substring(4),35,BLUE,true),2);
        number.setTypeface(Typeface.MONOSPACE,Typeface.BOLD); number.setLetterSpacing(.04f);
        timer=body(c,"การลบรหัส • "+devices.policy(),12);
        body(l,(control?"โหมดดูและควบคุม":"โหมดดูอย่างเดียว")+(sound?"  ·  ส่งเสียงเครื่อง":"  ·  ปิดเสียงเครื่อง"),18);
        cancel(l);
        lobby.open(this);
        Lobby expiring=lobby;
        expiry=()->{
            if (lobby==expiring) failed(expiring,"รหัสหมดอายุ");
        };
        if (devices.minutes()!=0) main.postDelayed(expiry,Math.max(0,lobby.until-SystemClock.elapsedRealtime()));
    }

    @Override public void onRequestPermissionsResult(int id,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(id,permissions,results);
        if (page!=Page.HOST && requestedStandby==null) return;
        if (id==43) {
            sound=results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED &&
                    checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;
            if(!sound) {
                toast("ไม่ได้รับสิทธิ์เสียง จะแชร์เฉพาะภาพ");
                if(page==Page.HOST) host();
            }
            startPair(); return;
        }
        if (id!=42) return;
        if (results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED) startPair();
        else toast("เปิดการแจ้งเตือนเพื่อให้เห็นปุ่มหยุดแชร์ระหว่างใช้งาน");
    }

    void failed(Lobby from,String why) {
        if (lobby==from) { home(); toast(why); }
    }
    void request(Lobby from) {
        if (lobby!=from || page!=Page.WAIT) return;
        if (!from.valid()) { failed(from,"รหัสหมดอายุ"); return; }
        LinearLayout l=page(Page.APPROVE);
        title(l,"อนุญาตเครื่องนี้ไหม");
        body(l,"ตรวจว่า IP ตรงกับเครื่องที่คุณถืออยู่",4);
        LinearLayout c=card(l,18);
        String host=from.peer.socket.getInetAddress().getHostAddress();
        add(c,text(host,24,TEXT,true),0);
        String name=devices.name(host);
        body(c,(name.isEmpty()?"":name+"  ·  ")+(from.reused?"ใช้รหัสเดิม":"ใช้รหัสใหม่"),6);
        add(c,text(control?"ดูและควบคุม":"ดูอย่างเดียว",18,BLUE,true),12);
        if(from.sound) body(c,"ส่งเสียงจากสื่อและเกมของทั้งเครื่องเมื่อเชื่อมต่อ รวมถึงเมื่อเชื่อมซ้ำระหว่างเปิดรอ",5);
        if(from.peer.options) shareQuality(l,from);
        else body(c,"เครื่องดูรุ่นเก่า ใช้โหมด"+Wire.PROFILES[from.profile]+" กรุณาอัปเดตเพื่อเลือกความละเอียด",4);
        if (from.peer.offered!=null && from.identity!=null) {
            LinearLayout trust=card(l,12);
            add(trust,text("เชื่อมซ้ำจากนอกบ้าน",18,ACCENT,true),0);
            body(trust,"ตรวจรหัสประจำเครื่องให้ตรงกับจอเครื่องควบคุม",5);
            TextView tag=add(trust,text(MutualTls.label(from.peer.offered),23,TEXT,true),4);
            tag.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
            CheckBox confirm=new CheckBox(this);
            confirm.setText("รหัสตรงกัน อนุญาตให้เชื่อมซ้ำ");
            confirm.setTextColor(TEXT); confirm.setMinHeight(dp(48));
            add(trust,confirm,6);
            LinearLayout line=add(trust,row(),4);
            flex(line,text("ลบอุปกรณ์อัตโนมัติ",14,SOFT,false));
            TextView months=button(devices.months()+" เดือน  ▾",0,()->{});
            months.setTextColor(BLUE); months.setTextSize(14); line.addView(months);
            months.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("ลบสิทธิ์และข้อมูลเครื่องหลังจาก")
                .setItems(new String[]{"1 เดือน","3 เดือน","6 เดือน","12 เดือน"},(dialog,i)->{
                    devices.setMonths(Approval.MONTHS[i]);
                    months.setText(devices.months()+" เดือน  ▾");
                    if (confirm.isChecked()) from.months=devices.months();
                }).show());
            line.setVisibility(View.GONE);
            TextView warning=body(trust,"เครื่องนี้จะเชื่อมต่อซ้ำได้โดยไม่ต้องกดยืนยันขณะเปิดรอ อย่าล็อกจอ วางเครื่องในที่ปลอดภัย",8);
            warning.setVisibility(View.GONE);
            confirm.setOnCheckedChangeListener((b,checked)->{
                from.months=checked?devices.months():0;
                line.setVisibility(checked?View.VISIBLE:View.GONE);
                warning.setVisibility(checked?View.VISIBLE:View.GONE);
            });
        } else body(l,"การจับคู่ครั้งนี้ใช้ได้ครั้งเดียว อัปเดตทั้งสองเครื่องเพื่อใช้โหมดนอกบ้าน",10);
        body(l,"อีกเครื่องจะเห็นทั้งจอรวมถึงการแจ้งเตือน อย่าเปิดข้อมูลลับขณะแชร์",14);
        add(l,button(control?"อนุญาตให้ดูและควบคุม":"อนุญาตให้ดูจอ",BLUE,()->grantScreen(from)),16);
        cancel(l);
    }

    private void grantScreen(Lobby from) {
        if (lobby!=from || granting) return;
        if (!from.valid()) { failed(from,"สิทธิ์หรือรหัสหมดอายุ"); return; }
        MediaProjectionManager m=getSystemService(MediaProjectionManager.class);
        Intent prompt=Build.VERSION.SDK_INT>=34 ?
            m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) :
            m.createScreenCaptureIntent();
        granting=true;
        startActivityForResult(prompt,7);
    }
    @Override protected void onActivityResult(int id,int result,Intent grant) {
        super.onActivityResult(id,result,grant);
        if (id!=7) return;
        granting=false;
        if (lobby==null || page!=Page.APPROVE || result!=RESULT_OK || grant==null || !lobby.valid()
                || !lobby.tunnel.alive(this)) { home(); return; }
        Lobby accepted=lobby;
        if (expiry!=null) main.removeCallbacks(expiry); expiry=null;
        lobby=null;
        ShareService.pending=accepted;
        try {
            startForegroundService(new Intent(this,ShareService.class).putExtra("grant",grant));
            live();
            main.postDelayed(()->{
                if (ShareService.pending==accepted) { ShareService.pending=null; accepted.close(); }
            },8000);
        } catch (RuntimeException e) {
            ShareService.pending=null; accepted.close(); home(); toast("เริ่มแชร์ไม่ได้");
        }
    }

    private void live() {
        LinearLayout l=page(Page.LIVE);
        ShareService service=ShareService.live;
        Lobby p=ShareService.pending;
        boolean trusted=service!=null?service.trusted():p!=null && (p.standby || p.months>0);
        liveTitle=add(l,text("กำลังเตรียมแชร์จอ",26,TEXT,true),25);
        LinearLayout c=card(l,16);
        network=add(c,text("กำลังเชื่อมต่อ…",17,BLUE,true),0);
        if (trusted) {
            body(c,"เปิดแอปหน้านี้ไว้ที่เครื่องแชร์ก่อนออกจากบ้าน และวางในที่ปลอดภัย จอต้องเปิดอยู่และไม่ล็อก",10);
            body(c,"เครื่องที่อนุญาตจะเชื่อมซ้ำได้โดยไม่ต้องยืนยันจนกว่าจะหยุดแชร์หรือสิทธิ์หมดอายุ",10);
        } else body(c,"ปิดหน้าจอหรือแตะหยุดแชร์ในการแจ้งเตือนเพื่อจบการเชื่อมต่อ",10);
        if(service!=null?service.soundEnabled():p!=null && p.sound) {
            TextView stop=add(l,button("ปิดการส่งเสียงเครื่อง",0,()->{}),18);
            stop.setOnClickListener(v->{
                if(ShareService.live!=null) ShareService.live.disableSound();
                if(ShareService.pending!=null) ShareService.pending.sound=false;
                stop.setVisibility(View.GONE);
                network.setText("ปิดการส่งเสียงแล้ว");
            });
        }
        add(l,button("หยุดแชร์และปิดการรอ",RED,()->stopSharing(false)),20);
        if(service!=null?service.controlEnabled():p!=null && p.control) {
            TextView toggle=add(l,link("ทดสอบการแตะและซูม",ACCENT,()->{}),10);
            TouchCheck area=add(l,new TouchCheck(this),4);
            area.setVisibility(View.GONE);
            toggle.setOnClickListener(v->{
                boolean show=area.getVisibility()!=View.VISIBLE;
                area.setVisibility(show?View.VISIBLE:View.GONE);
                toggle.setText(show?"ปิดพื้นที่ทดสอบ":"ทดสอบการแตะและซูม");
                if(show) area.post(()->area.requestRectangleOnScreen(
                        new android.graphics.Rect(0,0,area.getWidth(),area.getHeight())));
            });
        }
        if (trusted) add(l,button("ถอนสิทธิ์และลบเครื่อง",0,()->{
            new AlertDialog.Builder(this).setTitle("หยุดและลบสิทธิ์เครื่องนี้ทันทีไหม")
                .setMessage("ลบชื่อ IP และรหัสของอุปกรณ์นี้ออกจากเครื่องแชร์ การใช้งานครั้งหน้าต้องจับคู่ใหม่")
                .setPositiveButton("ถอนสิทธิ์",(dialog,i)->stopSharing(true)).setNegativeButton("ยกเลิก",null).show();
        }),12);
    }

    private void stopSharing(boolean revoke) {
        ShareService service=ShareService.live;
        if (service!=null) { if (revoke) service.revoke(); else service.finish(); }
        if (ShareService.pending!=null) {
            if (revoke) devices.forget(ShareService.pending.remote,true);
            ShareService.pending.close(); ShareService.pending=null;
        }
        home();
    }
    private EditText input(LinearLayout l,String hint,String value,int kind,int length) {
        EditText e=add(l,new EditText(this),6);
        e.setTextColor(TEXT); e.setHintTextColor(0xff667a94); e.setTextSize(19);
        e.setSingleLine(true); e.setInputType(kind);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(length)});
        e.setBackground(box(BG,LINE,12)); e.setPadding(dp(14),dp(12),dp(14),dp(12));
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setHint(hint); e.setText(value); e.setContentDescription(hint); return e;
    }

    private void join() {
        LinearLayout l=page(Page.JOIN);
        title(l,"เชื่อมต่ออีกเครื่อง");
        body(l,"กรอก IP และรหัสจากหน้าจอเครื่องที่แชร์",4);
        if (!devices.list().isEmpty())
            add(l,button("เลือกเครื่องที่บันทึก",0,this::saved),12);
        LinearLayout c=card(l,14);
        body(c,"Tailscale IP ของเครื่องแชร์",0);
        address=input(c,"100.x.x.x",ip,InputType.TYPE_CLASS_PHONE,15);
        address.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789."));
        body(c,"รหัสจับคู่ 8 หลัก",12);
        digits=input(c,"00000000","",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD,8);
        digits.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        digits.setSaveEnabled(false);
        digits.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI |
                android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        digits.setOnEditorActionListener((v,id,event)->{
            if (id!=android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            connect(); return true;
        });
        digits.addTextChangedListener(new TextWatcher() {
            public void afterTextChanged(Editable e) {
                typedUntil=e.length()==0 || devices.minutes()==0 ? Long.MAX_VALUE :
                    SystemClock.elapsedRealtime()+Retention.ttl(devices.minutes());
            }
            public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
            public void onTextChanged(CharSequence s,int a,int b,int c) {}
        });
        savedHint=body(c,"",6);
        address.addTextChangedListener(new TextWatcher() {
            public void afterTextChanged(Editable e) { digits.setText(""); refreshHint(); }
            public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
            public void onTextChanged(CharSequence s,int a,int b,int c) {}
        });
        refreshHint();
        LinearLayout quality=property(c,Glyph.Kind.SPEED,"โหมดการรับภาพ");
        TextView value=qualityPicker(); quality.addView(value);
        quality.setOnClickListener(v->chooseProfile(value));
        add(l,button("เชื่อมต่อ",ACCENT,this::connect),16);
        cancel(l);
    }

    private void refreshHint() {
        if (page!=Page.JOIN || digits==null) return;
        String host=address.getText().toString().trim();
        Tunnel t=Tunnel.current(this);
        boolean saved=t!=null && devices.has(Devices.slot(false,t.ip.getHostAddress(),host));
        String hint=saved?"ใช้รหัสที่บันทึกไว้":"00000000";
        if (!hint.contentEquals(digits.getHint())) digits.setHint(hint);
        savedHint.setVisibility(saved?View.VISIBLE:View.GONE);
        if (saved) savedHint.setText("เว้นว่างเพื่อใช้รหัสเดิม หรือกรอกรหัสใหม่แทน");
    }

    private boolean clearExpiredInput() {
        if (digits==null || SystemClock.elapsedRealtime()<typedUntil) return false;
        digits.setText("");
        digits.setError("ลบรหัสที่กรอกไว้แล้ว กรุณาใช้รหัสใหม่");
        return true;
    }

    private void connect() {
        if (clearExpiredInput()) return;
        ip=address.getText().toString().trim();
        try { Wire.address(ip); } catch(IOException e) { address.setError("ใช้ IP ของ Tailscale เท่านั้น"); return; }
        Tunnel t=tunnel(); if (t==null) return;
        String local=t.ip.getHostAddress();
        if (ip.equals(local)) { address.setError("กรอก IP ของอีกเครื่อง"); return; }
        String code=digits.getText().toString();
        String slot=Devices.slot(false,local,ip);
        if (code.isEmpty() && !devices.has(slot)) { digits.setError("กรอกรหัสใหม่จากเครื่องแชร์"); return; }
        if (!code.isEmpty() && !code.matches("[0-9]{8}")) { digits.setError("กรอกรหัสให้ครบ 8 หลัก"); return; }
        digits.setText("");
        ViewerActivity.launch(this,ip,code,profile);
    }

    private final Runnable tick=new Runnable() {
        public void run() {
            if (!visible) return;
            if (ShareService.live!=null || ShareService.pending!=null) {
                if (page!=Page.LIVE) live();
                if (ShareService.live!=null) {
                    ShareService service=ShareService.live;
                    String heading=service.waiting()?"เปิดรอนอกบ้านอยู่":service.selecting()?"กำลังตั้งค่าภาพ":"กำลังแชร์หน้าจอ";
                    if (!heading.contentEquals(liveTitle.getText())) liveTitle.setText(heading);
                    String note=service.description();
                    if (!note.contentEquals(network.getText())) network.setText(note);
                }
            } else if (page==Page.LIVE) {
                home(); toast("สิ้นสุดการแชร์หน้าจอ");
            } else {
                Tunnel current=Tunnel.current(MainActivity.this);
                refresh(current);
                if (page==Page.SAVED || page==Page.HOME) {
                    String local=current==null?"":current.ip.getHostAddress();
                    if (!local.equals(bookAddress) || System.currentTimeMillis()>=earliestExpiry) {
                        if (page==Page.SAVED) saved(); else home();
                    } else refreshSaved(current);
                }
                if (page==Page.JOIN) { clearExpiredInput(); refreshHint(); }
                if (lobby!=null) {
                    if (!lobby.valid() || !lobby.tunnel.alive(MainActivity.this)) failed(lobby,"รหัสหมดอายุหรือ VPN หลุด");
                    else if (timer!=null && lobby.until!=Long.MAX_VALUE) {
                        long seconds=Math.max(0,lobby.until-SystemClock.elapsedRealtime()+999)/1000;
                        timer.setText(String.format(Locale.US,"ใช้ได้อีก %02d:%02d นาที",seconds/60,seconds%60));
                    }
                }
            }
            main.postDelayed(this,1000);
        }
    };

    private void closeLobby() {
        if (expiry!=null) { main.removeCallbacks(expiry); expiry=null; }
        if (lobby!=null) { lobby.close(); lobby=null; }
    }
    @Override protected void onResume() {
        super.onResume(); devices.sweep();
        profile=devices.profile();
        if (qualityValue!=null) qualityValue.setText(devices.video().label()+"  ▾");
        if (page==Page.SAVED && !granting && requestedStandby==null) saved();
        if (page==Page.HOME && ShareService.live==null && ShareService.pending==null && !devices.list().isEmpty()) home();
        visible=true; tick.run();
        if(page==Page.HOME) updates.onHome();
    }
    @Override protected void onPause() {
        visible=false; main.removeCallbacks(tick); super.onPause();
    }
    @Override protected void onStop() {
        if (digits!=null) digits.setText("");
        if (lobby!=null && !granting) home();
        super.onStop();
    }
    @Override protected void onDestroy() { closeLobby(); super.onDestroy(); }
    @Override public void onBackPressed() {
        if (page==Page.HOME || page==Page.LIVE) super.onBackPressed();
        else home();
    }
}

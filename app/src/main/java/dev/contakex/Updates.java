package dev.contakex;

import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.*;
import android.widget.*;

/** Foreground update check. Android's installer remains in charge of upgrade signatures. */
final class Updates {
    private final Ui ui;
    private final SharedPreferences prefs;
    private final String installed;
    private final long code;
    private UpdateFeed result;
    private boolean checking,failed;
    private long lastAttempt;
    private TextView status;
    private AlertDialog dialog;
    Updates(Ui ui) {
        this.ui=ui;
        prefs=ui.getSharedPreferences("updates",Context.MODE_PRIVATE);
        try {
            PackageInfo info=ui.getPackageManager().getPackageInfo(ui.getPackageName(),0);
            installed=info.versionName; code=info.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }
        try {
            String cached=prefs.getString("verified",null);
            if(cached!=null) result=UpdateFeed.read(new java.io.ByteArrayInputStream(
                    cached.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        } catch(java.io.IOException ignored) {}
    }
    private boolean enabled() { return prefs.getBoolean("auto",true); }
    private boolean available() { return result!=null && result.newer(code); }
    private void render() {
        if(status==null) return;
        status.setText(available()?"รุ่น "+result.version+"  ›":checking?"กำลังตรวจ…":"ตรวจอัปเดต  ›");
        status.setTextColor(available()?Ui.RED:Ui.BLUE);
    }
    void attach(LinearLayout line) {
        ui.flex(line,ui.text("ConTakeX  "+installed,15,Ui.SOFT,true));
        status=ui.link("",Ui.BLUE,this::open);
        line.addView(status);
        line.setOnClickListener(v->open());
        render();
    }
    void onHome() {
        long now=System.currentTimeMillis();
        if(checking || !enabled() || !UpdateFeed.due(now,lastAttempt) ||
                !UpdateFeed.due(now,prefs.getLong("last",0))) return;
        ConnectivityManager cm=ui.getSystemService(ConnectivityManager.class);
        for(Network n:cm.getAllNetworks()) {
            NetworkCapabilities caps=cm.getNetworkCapabilities(n);
            if(caps!=null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                lastAttempt=now;
                check();
                return;
            }
        }
    }
    private void check() {
        if(checking) return;
        checking=true; failed=false; render();
        new Thread(()->{
            UpdateFeed fresh=null;
            try { fresh=UpdateFeed.fetch(); } catch (Exception ignored) {}
            UpdateFeed release=fresh;
            ui.runOnUiThread(()->{
                if(ui.isFinishing() || ui.isDestroyed()) return;
                checking=false; failed=release==null;
                if(release!=null) {
                    result=release;
                    prefs.edit().putLong("last",System.currentTimeMillis()).putString("verified",
                        "versionCode="+release.code+"\nversionName="+release.version+"\nsha256="+release.digest).apply();
                }
                render();
                if(dialog!=null && dialog.isShowing()) {
                    dialog.dismiss(); details();
                }
            });
        },"release-check").start();
    }
    private void browse(String url) {
        try { ui.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url))); }
        catch(ActivityNotFoundException ex) { ui.toast("เปิดลิงก์ไม่ได้ กรุณาตรวจเบราว์เซอร์"); }
    }
    private void open() {
        check(); details();
    }
    private void details() {
        LinearLayout body=ui.column();
        body.setPadding(ui.dp(22),ui.dp(12),ui.dp(22),0);
        ui.add(body,ui.text("รุ่นที่ติดตั้ง  "+installed,15,Ui.SOFT,false),2);
        String heading=checking?"กำลังตรวจ GitHub…":failed?"ตรวจไม่ได้ในขณะนี้":
                available()?"มีรุ่นใหม่  "+result.version:"คุณใช้รุ่นล่าสุดแล้ว";
        ui.add(body,ui.text(heading,18,Ui.TEXT,true),10);
        if(!checking && failed) ui.body(body,"ตรวจอินเทอร์เน็ตแล้วลองอีกครั้ง",4);
        if(!checking && !failed && available()) {
            ui.add(body,ui.button("ดาวน์โหลด APK "+result.version,Ui.BLUE,()->browse(result.apk())),12);
            ui.body(body,"เปิดไฟล์ในโฟลเดอร์ดาวน์โหลด แล้วยืนยันการติดตั้งกับ Android ทั้งสองเครื่อง",8);
        }
        CheckBox auto=new CheckBox(ui);
        auto.setText("ตรวจอัตโนมัติวันละครั้งเมื่อเปิดแอป");
        auto.setChecked(enabled()); auto.setTextColor(Ui.TEXT);
        ui.add(body,auto,10);
        auto.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("auto",on).apply());
        ui.add(body,ui.link("ดูทุกรุ่นบน GitHub",Ui.BLUE,()->browse(UpdateFeed.RELEASES)),3);
        ScrollView scroll=new ScrollView(ui); scroll.addView(body);
        AlertDialog.Builder b=new AlertDialog.Builder(ui).setTitle("อัปเดต ConTakeX").setView(scroll)
            .setNegativeButton("ปิด",null);
        if (failed) b.setPositiveButton("ลองอีกครั้ง",(d,i)->open());
        dialog=b.show();
    }
}

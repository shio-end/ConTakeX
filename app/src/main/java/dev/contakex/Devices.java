package dev.contakex;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Private device book. A remembered code is scoped to both VPN addresses and one direction. */
final class Devices {
    private static final String KEY="contakex.pairing.v1";
    private static final Set<String> active=Collections.synchronizedSet(new HashSet<>());
    private final SharedPreferences prefs;
    private final Context ctx;
    private final int boot;
    private final KeySource keys;
    interface KeySource { SecretKey get() throws Exception; }

    Devices(Context c) { this(c,Devices::key); }
    Devices(Context c,KeySource source) {
        ctx=c.getApplicationContext();
        prefs=ctx.getSharedPreferences("devices",Context.MODE_PRIVATE);
        boot=Settings.Global.getInt(ctx.getContentResolver(),Settings.Global.BOOT_COUNT,-1);
        keys=source;
    }

    private static synchronized SecretKey key() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY)) return (SecretKey)ks.getKey(KEY,null);
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build());
        return g.generateKey();
    }

    static String slot(boolean host,String local,String peer) {
        return "code/"+peer+"/"+local+"/"+(host?"host":"viewer");
    }
    int profile() {
        int saved=prefs.getInt("quality",Wire.FAST);
        return saved>=0 && saved<Wire.PROFILES.length ? saved : Wire.FAST;
    }
    void setProfile(int profile) {
        if (profile<0 || profile>=Wire.PROFILES.length) throw new IllegalArgumentException();
        prefs.edit().putInt("quality",profile).apply();
    }
    // A null host override leaves the quality decision to the viewer.
    StreamSpec shareVideo() {
        if(!prefs.contains("share.mode")) return null;
        try {
            return new StreamSpec(prefs.getInt("share.mode",-1),prefs.getInt("share.edge",-1),
                    prefs.getInt("share.fps",-1),prefs.getInt("share.kbps",-1));
        } catch(IllegalArgumentException invalid) { return null; }
    }
    void saveShareVideo(StreamSpec s) {
        SharedPreferences.Editor edit=prefs.edit();
        if(s==null) edit.remove("share.mode").remove("share.edge").remove("share.fps").remove("share.kbps");
        else edit.putInt("share.mode",s.mode).putInt("share.edge",s.edge)
                .putInt("share.fps",s.fps).putInt("share.kbps",s.kbps);
        edit.apply();
    }
    StreamSpec video() {
        if (!prefs.contains("video.mode")) return StreamSpec.preset(profile());
        try {
            return new StreamSpec(prefs.getInt("video.mode",Wire.FAST),prefs.getInt("video.edge",720),
                    prefs.getInt("video.fps",60),prefs.getInt("video.kbps",4800)).gaming(prefs.getBoolean("video.game",false));
        } catch (IllegalArgumentException invalid) { return StreamSpec.preset(Wire.FAST); }
    }
    void saveVideo(StreamSpec s) {
        prefs.edit().putInt("quality",s.legacy()).putInt("video.mode",s.mode).putInt("video.edge",s.edge)
                .putInt("video.fps",s.fps).putInt("video.kbps",s.kbps).putBoolean("video.game",s.gaming).apply();
    }
    int minutes() { return Retention.safe(prefs.getInt("minutes",10)); }
    void setMinutes(int m) {
        sweep(); // A later, longer policy must never reactivate an expired code.
        prefs.edit().putInt("minutes",Retention.safe(m)).apply();
        sweep();
    }
    String policy() { return minutes()==0?"ไม่ลบอัตโนมัติ":minutes()+" นาที"; }
    String name(String ip) { return prefs.getString("name/"+ip,""); }
    void rename(String ip,String label) {
        if (prefs.contains("seen/"+ip)) prefs.edit().putString("name/"+ip,label.trim()).apply();
    }
    List<String> list() {
        List<String> ips=new ArrayList<>();
        for (String k:prefs.getAll().keySet()) if (k.startsWith("seen/")) ips.add(k.substring(5));
        ips.sort((a,b)->Long.compare(prefs.getLong("seen/"+b,0),prefs.getLong("seen/"+a,0)));
        return ips;
    }
    int months() {
        int n=prefs.getInt("months",1);
        for (int m:Approval.MONTHS) if (m==n) return n;
        return 1;
    }
    void setMonths(int n) { Approval.deadline(System.currentTimeMillis(),n); prefs.edit().putInt("months",n).apply(); }
    private static String auth(String slot) { return "trust/"+slot.substring(5); }

    void approve(String slot,Approval a) {
        long now=System.currentTimeMillis();
        if (a.expires<=now || a.expires-now>368L*86400000) throw new IllegalArgumentException();
        String record=stamp()+a.expires+":"+(a.control?1:0)+":"+Base64.encodeToString(a.peer,Base64.NO_WRAP);
        prefs.edit().putString(auth(slot),record).putLong("seen/"+slot.split("/")[1],now).apply();
        sweep();
    }
    private long remainingApproval(String record) {
        try {
            String[] f=record.split(":",6);
            long at=Long.parseLong(f[0]), start=Long.parseLong(f[1]), expiry=Long.parseLong(f[3]);
            long now=System.currentTimeMillis(), elapsed=SystemClock.elapsedRealtime();
            if (now<at || expiry<=now || expiry-at>368L*86400000) return 0;
            if (boot!=Integer.parseInt(f[2])) return expiry-now;
            if (elapsed<start) return 0;
            return Math.max(0,Math.min(expiry-now,expiry-at-(elapsed-start)));
        } catch (RuntimeException e) { return 0; }
    }
    Approval approval(String slot) {
        if (slot==null) return null;
        String record=prefs.getString(auth(slot),null);
        if (record==null) return null;
        if (remainingApproval(record)<=0) { sweep(); return null; }
        try {
            String[] f=record.split(":",6);
            return new Approval(Base64.decode(f[5],Base64.NO_WRAP),"1".equals(f[4]),Long.parseLong(f[3]));
        } catch (RuntimeException e) { return null; }
    }
    private void removeAll(String ip, SharedPreferences.Editor e) {
        for (String k:prefs.getAll().keySet())
            if (k.startsWith("code/"+ip+"/") || k.startsWith("trust/"+ip+"/")) e.remove(k);
        e.remove("name/"+ip).remove("seen/"+ip);
    }
    void forget(String ip,boolean removeDevice) {
        SharedPreferences.Editor e=prefs.edit();
        for (String k:prefs.getAll().keySet())
            if (k.startsWith("code/"+ip+"/")) e.remove(k);
        if (removeDevice) removeAll(ip,e);
        e.apply(); sweep();
    }

    private long left(String value) {
        try {
            String[] fields=value.split(":",5);
            return Retention.remaining(minutes(),Long.parseLong(fields[0]),Long.parseLong(fields[1]),
                    Integer.parseInt(fields[2]),System.currentTimeMillis(),SystemClock.elapsedRealtime(),boot);
        } catch (RuntimeException bad) { return 0; }
    }
    private String stamp() {
        return System.currentTimeMillis()+":"+SystemClock.elapsedRealtime()+":"+boot+":";
    }
    boolean has(String slot) {
        String record=prefs.getString(slot,null);
        if (record==null) return false;
        if (left(record)>0 || active.contains(slot)) return true;
        prefs.edit().remove(slot).apply();
        return false;
    }
    String recall(String slot) {
        if (!has(slot)) return null;
        String value=prefs.getString(slot,null);
        if (value==null) return null;
        try {
            String[] fields=value.split(":",5);
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE,keys.get(),new GCMParameterSpec(128,Base64.decode(fields[3],Base64.NO_WRAP)));
            c.updateAAD(slot.getBytes(StandardCharsets.US_ASCII));
            String result=new String(c.doFinal(Base64.decode(fields[4],Base64.NO_WRAP)),StandardCharsets.US_ASCII);
            if (result.matches("[0-9]{8}") && has(slot)) return result;
        } catch (Exception ignored) {}
        prefs.edit().remove(slot).apply();
        return null;
    }

    // Called only after a confirmed session has actually transferred video.
    boolean connected(String slot,String pin) {
        String ip=slot.split("/")[1];
        SharedPreferences.Editor e=prefs.edit().putLong("seen/"+ip,System.currentTimeMillis()).remove(slot);
        boolean saved=false;
        try {
            if (pin!=null && pin.matches("[0-9]{8}")) {
                Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.ENCRYPT_MODE,keys.get());
                c.updateAAD(slot.getBytes(StandardCharsets.US_ASCII));
                byte[] encrypted=c.doFinal(pin.getBytes(StandardCharsets.US_ASCII));
                e.putString(slot,stamp()+Base64.encodeToString(c.getIV(),Base64.NO_WRAP)+":"+
                        Base64.encodeToString(encrypted,Base64.NO_WRAP));
                saved=true;
            }
        } catch (Exception unavailable) { /* Keep the address only. Never store plaintext. */ }
        e.apply();
        active.add(slot);
        sweep();
        return saved;
    }
    void disconnected(String slot) {
        if (slot==null || !active.remove(slot)) return;
        String value=prefs.getString(slot,null);
        if (value!=null) {
            String[] fields=value.split(":",5);
            if (fields.length==5) prefs.edit().putString(slot,stamp()+fields[3]+":"+fields[4]).apply();
        }
        sweep();
    }

    // Android may defer the cleanup alarm during Doze. has() and recall() always
    // check the deadline themselves, including after process death or a reboot.
    void sweep() {
        long next=Long.MAX_VALUE;
        SharedPreferences.Editor e=prefs.edit();
        for (Map.Entry<String,?> entry:prefs.getAll().entrySet()) {
            String k=entry.getKey();
            if (k.startsWith("trust/")) {
                long remaining=remainingApproval((String)entry.getValue());
                if (remaining==0) removeAll(k.split("/")[1],e);
                else next=Math.min(next,remaining);
                continue;
            }
            if (!k.startsWith("code/") || active.contains(k)) continue;
            long left=left((String)entry.getValue());
            if (left<=0) e.remove(k);
            else next=Math.min(next,left);
        }
        e.apply();
        AlarmManager alarms=ctx.getSystemService(AlarmManager.class);
        PendingIntent task=PendingIntent.getBroadcast(ctx,0,new Intent(ctx,PinCleanup.class),PendingIntent.FLAG_IMMUTABLE);
        if (next==Long.MAX_VALUE) alarms.cancel(task);
        else alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME,SystemClock.elapsedRealtime()+next,task);
    }
}

package dev.contakex;

import android.os.SystemClock;
import java.net.*;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owned by the foreground Activity until the system screen-capture dialog returns. */
final class Lobby implements Closeable {
    final Tunnel tunnel;
    volatile String pin = Wire.pin();
    final long until;
    final Devices devices;
    String slot;
    boolean reused;
    final AtomicBoolean closed = new AtomicBoolean();
    private volatile ServerSocket server;
    private volatile Socket candidate;
    volatile Wire peer;
    MutualTls identity;
    String remote;
    int months;
    Approval approved;
    boolean standby;
    volatile Socket handshake;
    volatile ServerSocket waiting;
    boolean permitsReturn() {
        return !closed.get() && approved!=null && approved.permits(devices.approval(slot),control);
    }
    int profile;
    volatile StreamSpec shareVideo;
    boolean control;
    // Explicit permission for this projection only. Never stored with device approvals.
    volatile boolean sound;

    Lobby(Tunnel t,Devices book) {
        tunnel=t; devices=book; shareVideo=book.shareVideo();
        until=book.minutes()==0 ? Long.MAX_VALUE : SystemClock.elapsedRealtime()+Retention.ttl(book.minutes());
    }

    boolean valid() {
        if (standby) return permitsReturn();
        return !closed.get() && SystemClock.elapsedRealtime()<until &&
            (!reused || devices.has(slot));
    }

    void open(MainActivity owner) {
        new Thread(() -> {
            try (ServerSocket listener = tunnel.listen()) {
                server = listener;
                for (int attempt=0; attempt<4 && !closed.get(); attempt++) {
                    Socket s = listener.accept();
                    candidate = s;
                    try {
                        if (closed.get() || !tunnel.accepts(s)) throw new IOException();
                        s.setSoTimeout(5000);
                        Wire w = new Wire(s);
                        String key=Devices.slot(true,tunnel.ip.getHostAddress(),s.getInetAddress().getHostAddress());
                        String previous=devices.recall(key);
                        int quality=w.verify(pin,previous);
                        if (w.offered!=null) try { identity=Identity.load(); } catch (Exception unsupported) { identity=null; }
                        synchronized (this) {
                            remote=s.getInetAddress().getHostAddress();
                            if (closed.get()) throw new IOException();
                            slot=key;
                            reused=!w.matched.equals(pin);
                            if (!valid()) throw new IOException();
                            pin=null;
                            peer = w;
                            profile = quality;
                        }
                        owner.runOnUiThread(() -> owner.request(this));
                        return;
                    } catch (IOException badPin) { Wire.close(s); }
                }
            } catch (IOException ignored) {}
            owner.runOnUiThread(() -> owner.failed(this, "เปิดรับการเชื่อมต่อไม่ได้ หรือกรอกรหัสผิดหลายครั้ง"));
        }, "pair").start();
    }

    @Override public synchronized void close() {
        closed.set(true);
        pin=null;
        if (peer!=null) peer.matched=null;
        Wire.close(waiting);
        Wire.close(handshake);
        Wire.close(peer);
        Wire.close(server);
        Wire.close(candidate);
    }
}

package dev.contakex;

import java.util.ArrayDeque;
import java.util.Iterator;

/** Single capture producer, single network writer. Never block the codec on a socket. */
final class CastQueue {
    static final class Packet {
        byte[] data=new byte[0];
        int count,flags,level;
        long pts,queuedAt;
        boolean header,config;
        void reserve(int n) {
            if (data.length<n) data=new byte[Math.max(16384,n+n/4)];
            count=n;
        }
    }
    private static final int LIMIT=4;
    private final ArrayDeque<Packet> pending=new ArrayDeque<>(), pool=new ArrayDeque<>();
    private boolean closed,signalled;

    synchronized Packet acquire(int size) {
        Packet p=pool.pollFirst();
        if (p==null) p=new Packet();
        p.header=false; p.config=false; p.reserve(size);
        return p;
    }
    synchronized void recycle(Packet p) {
        if (!closed && pool.size()<LIMIT+2 && p.data.length<=1024*1024) pool.addLast(p);
    }
    synchronized void format(Packet header) {
        if (closed) return;
        while(!pending.isEmpty()) recycle(pending.removeFirst());
        header.header=true;
        pending.addLast(header); notifyAll();
    }
    // A missing reference invalidates the rest of that GOP. Keep headers, and resume at a keyframe.
    synchronized int offer(Packet p,boolean key,VideoFlow flow,long now) {
        if (closed) return 0;
        int dropped=0;
        if(pending.size()>=LIMIT) {
            Iterator<Packet> it=pending.iterator();
            while(it.hasNext()) {
                Packet old=it.next();
                if(!old.header && !old.config) { it.remove(); recycle(old); dropped++; }
            }
            if (pending.size()>=LIMIT) throw new IllegalStateException("Too many codec headers");
            if (!p.config && !key) {
                recycle(p); flow.overflow(now);
                return dropped+1;
            }
        }
        p.queuedAt=now;
        pending.addLast(p); notifyAll(); return dropped;
    }
    synchronized void wake() { signalled=true; notifyAll(); }
    synchronized Packet take(int waitMs) throws InterruptedException {
        if (pending.isEmpty() && !closed && !signalled && waitMs>0) wait(waitMs);
        signalled=false;
        return pending.pollFirst();
    }
    synchronized void close() { closed=true; pending.clear(); pool.clear(); notifyAll(); }
    synchronized int depth() { return pending.size(); }
    synchronized boolean active() { return !closed; }
}

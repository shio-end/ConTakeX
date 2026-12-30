package dev.contakex;

import java.io.*;
import java.util.ArrayDeque;

/** A single writer for both TLS and plain VPN connections. Never queue an ACK per frame. */
final class InputPump {
    interface Command { void write(DataOutputStream out) throws IOException; }
    private static final class Event {
        final boolean move;
        final long at;
        final Command command;
        Event(boolean move,long at,Command command) {
            this.move=move; this.at=at; this.command=command;
        }
    }
    private final ArrayDeque<Event> input=new ArrayDeque<>();
    private int ack;
    private Command pong;
    private boolean closed;

    synchronized boolean offer(boolean move,long now,Command command) {
        if (closed) return false;
        if (move && !input.isEmpty() && input.getLast().move) input.removeLast();
        if (input.size()>=32) return false;
        input.addLast(new Event(move,now,command));
        notifyAll();
        return true;
    }
    synchronized void ack(int seq) {
        if (!closed) { ack=Math.max(seq,ack); notifyAll(); }
    }
    synchronized void pong(Command command) {
        if (!closed) { pong=command; notifyAll(); }
    }
    synchronized void close() {
        closed=true; input.clear(); ack=0; pong=null; notifyAll();
    }
    synchronized boolean awaitWork() throws InterruptedException {
        while (!closed && input.isEmpty() && ack==0 && pong==null) wait();
        return !closed;
    }
    void flush(DataOutputStream out,long now) throws IOException {
        Event event;
        Command heartbeat;
        int seq;
        synchronized(this) {
            if (closed) return;
            event=input.pollFirst();
            heartbeat=pong; pong=null;
            seq=ack; ack=0;
        }
        if (event!=null) {
            if (now-event.at>250) throw new IOException("stale input");
            event.command.write(out);
        }
        if (heartbeat!=null) heartbeat.write(out);
        if (seq>0) { out.writeByte(Wire.ACK); out.writeInt(seq); }
        out.flush();
    }
}

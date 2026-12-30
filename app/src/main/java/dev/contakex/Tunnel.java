package dev.contakex;

import android.content.Context;
import android.net.*;
import java.io.*;
import java.net.*;

/** Fail closed. No DNS, public endpoint, LAN discovery, or fallback transport. */
final class Tunnel {
    final Network vpn;
    final InetAddress ip;
    private Tunnel(Network n, InetAddress addr) { vpn=n; ip=addr; }

    static Tunnel current(Context ctx) {
        ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
        Tunnel tunnel = null;
        boolean internet = false;
        // A split tunnel can leave cellular or Wi-Fi as the default network.
        // Require a validated uplink even when a local VPN route is still available.
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null) continue;
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                Tunnel candidate = inspect(cm,n);
                if (candidate != null) tunnel = candidate;
            } else if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                       caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                internet = true;
            }
        }
        return internet ? tunnel : null;
    }

    private static Tunnel inspect(ConnectivityManager cm, Network n) {
        LinkProperties lp = cm.getLinkProperties(n);
        if (lp != null) for (LinkAddress a : lp.getLinkAddresses()) {
            if (Wire.tailAddress(a.getAddress())) return new Tunnel(n, a.getAddress());
        }
        return null;
    }

    boolean alive(Context ctx) {
        Tunnel now = current(ctx);
        return now != null && now.vpn.equals(vpn) && now.ip.equals(ip);
    }

    ServerSocket listen() throws IOException {
        ServerSocket server = new ServerSocket();
        try {
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(ip, Wire.PORT), 1);
            return server;
        } catch (IOException e) { Wire.close(server); throw e; }
    }

    boolean accepts(Socket socket) {
        return ip.equals(socket.getLocalAddress()) && Wire.tailAddress(socket.getInetAddress())
            && !ip.equals(socket.getInetAddress());
    }

    void connect(Socket s, String remote) throws IOException {
        InetAddress host = Wire.address(remote);
        if (ip.equals(host)) throw new IOException();
        vpn.bindSocket(s);
        s.bind(new InetSocketAddress(ip, 0));
        s.connect(new InetSocketAddress(host, Wire.PORT), 8000);
    }
}

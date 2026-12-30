package dev.contakex;

import java.io.*;
import java.net.*;
import java.time.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.concurrent.*;

public final class TrustTest {
    static int count;
    static void check(boolean ok) {
        count++;
        if (!ok) throw new AssertionError("check "+count);
    }
    static MutualTls identity(String file) throws Exception {
        KeyStore store=KeyStore.getInstance("PKCS12");
        char[] pass="test-only".toCharArray();
        try (InputStream in=new FileInputStream(file)) { store.load(in,pass); }
        return new MutualTls((PrivateKey)store.getKey("test",pass),(X509Certificate)store.getCertificate("test"));
    }
    static void handshake(MutualTls host,MutualTls viewer,byte[] allowedClient,byte[] knownServer,boolean accept) throws Exception {
        try (ServerSocket server=new ServerSocket(0,1,InetAddress.getLoopbackAddress())) {
            FutureTask<Boolean> attempt=new FutureTask<>(()->{
                try (Socket raw=server.accept(); Wire channel=new Wire(host.authenticate(raw,allowedClient,true),raw)) {
                    if (channel.receiveResume()!=1) return false;
                    channel.out.writeInt(999);
                    channel.out.flush();
                    return true;
                } catch (IOException|GeneralSecurityException refused) { return false; }
            });
            new Thread(attempt).start();
            boolean success=false;
            try (Socket raw=new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort());
                 Wire client=new Wire(viewer.authenticate(raw,knownServer,false))) {
                client.resume(1);
                success=client.in.readInt()==999;
            } catch (IOException|GeneralSecurityException refused) {}
            check(success==accept);
            check(attempt.get(10,TimeUnit.SECONDS)==accept);
        }
    }
    public static void main(String[] args) throws Exception {
        MutualTls host=identity(args[0]),viewer=identity(args[1]);
        handshake(host,viewer,viewer.fingerprint,host.fingerprint,true);
        handshake(host,viewer,host.fingerprint,host.fingerprint,false);
        handshake(host,viewer,viewer.fingerprint,viewer.fingerprint,false);
        try (ServerSocket server=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
             Wire client=new Wire(new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort()));
             Wire owner=new Wire(server.accept())) {
            client.hello("00123456",2,viewer.fingerprint);
            check(owner.verify("00123456")==2);
            check(MessageDigest.isEqual(owner.offered,viewer.fingerprint));
            check(client.in.readUnsignedByte()==Wire.WAIT);
        }
        long now=Instant.parse("2027-01-31T11:00:00Z").toEpochMilli();
        for (int m:Approval.MONTHS) {
            long until=Approval.deadline(now,m);
            check(until-now>=30L*86400000);
            check(until>=Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).plusMonths(m).toInstant().toEpochMilli());
            Approval a=new Approval(viewer.fingerprint,false,until);
            check(a.permits(a,false));
            check(!a.permits(a,true));
            check(!a.permits(null,false));
            check(!a.permits(new Approval(host.fingerprint,false,until),false));
            check(!a.permits(new Approval(viewer.fingerprint,false,until+1),false));
        }
        System.out.println(count+" approval and mutual TLS checks passed");
    }
}

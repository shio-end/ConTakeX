package dev.contakex;

import java.io.IOException;
import java.net.Socket;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Locale;
import javax.net.ssl.*;

/** TLS 1.3, with a single pinned certificate on each side. No system CA fallback. */
final class MutualTls extends X509ExtendedKeyManager {
    private final PrivateKey key;
    private final X509Certificate cert;
    final byte[] fingerprint;

    MutualTls(PrivateKey key,X509Certificate cert) throws GeneralSecurityException {
        this.key=key;
        this.cert=cert;
        this.fingerprint=digest(cert);
    }
    private static byte[] digest(X509Certificate c) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(c.getEncoded());
    }
    static String label(byte[] hash) {
        StringBuilder b=new StringBuilder();
        for (int i=0;i<6;i++) b.append(String.format(Locale.US,"%s%02X",i>0 && i%2==0?" ":"",hash[i]&255));
        return b.toString();
    }
    private static String alias(String type) { return "EC".equalsIgnoreCase(type) ? "client" : null; }
    @Override public String[] getClientAliases(String type,Principal[] issuers) {
        return alias(type)==null ? null : new String[]{"client"};
    }
    @Override public String[] getServerAliases(String type,Principal[] issuers) { return getClientAliases(type,issuers); }
    @Override public String chooseServerAlias(String type,Principal[] issuers,Socket socket) { return alias(type); }
    @Override public String chooseClientAlias(String[] types,Principal[] issuers,Socket socket) {
        if (types!=null) for (String type:types) if (alias(type)!=null) return alias(type);
        return null;
    }
    @Override public String chooseEngineServerAlias(String type,Principal[] issuers,SSLEngine engine) { return alias(type); }
    @Override public String chooseEngineClientAlias(String[] types,Principal[] issuers,SSLEngine engine) {
        return chooseClientAlias(types,issuers,null);
    }
    @Override public X509Certificate[] getCertificateChain(String a) { return new X509Certificate[]{cert}; }
    @Override public PrivateKey getPrivateKey(String a) { return key; }

    SSLSocket authenticate(Socket socket,byte[] expected,boolean server) throws GeneralSecurityException,IOException {
        if (expected==null || expected.length!=32) throw new CertificateException();
        X509TrustManager pins=new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            public void checkClientTrusted(X509Certificate[] chain,String auth) throws CertificateException { check(chain); }
            public void checkServerTrusted(X509Certificate[] chain,String auth) throws CertificateException { check(chain); }
            private void check(X509Certificate[] chain) throws CertificateException {
                if (chain==null || chain.length<1) throw new CertificateException();
                chain[0].checkValidity();
                try {
                    if (!MessageDigest.isEqual(digest(chain[0]),expected)) throw new CertificateException();
                } catch (GeneralSecurityException e) { throw new CertificateException("Device identity mismatch",e); }
            }
        };
        SSLContext context=SSLContext.getInstance("TLSv1.3");
        context.init(new KeyManager[]{this},new TrustManager[]{pins},null);
        SSLSocket tls=(SSLSocket)context.getSocketFactory().createSocket(socket,
                socket.getInetAddress().getHostAddress(),socket.getPort(),true);
        tls.setUseClientMode(!server);
        tls.setEnabledProtocols(new String[]{"TLSv1.3"});
        if (server) tls.setNeedClientAuth(true);
        tls.setSoTimeout(8000);
        tls.startHandshake();
        return tls;
    }
}

package dev.contakex;

import java.io.*;
import java.net.*;
import java.util.Properties;
import javax.net.ssl.HttpsURLConnection;

/** Release metadata is public. Do not send device details or use URLs supplied by the feed. */
final class UpdateFeed {
    static final String BASE="https://raw.githubusercontent.com/shio-end/ConTakeX/main/downloads/";
    static final String RELEASES="https://github.com/shio-end/ConTakeX/releases";
    static final long DAY=86400000L;
    final int code;
    final String version,digest;

    private UpdateFeed(int code,String name,String digest) {
        this.code=code; this.version=name; this.digest=digest;
    }
    String apk() { return BASE+"ConTakeX-"+version+".apk"; }
    boolean newer(long installed) { return code>installed; }
    static boolean due(long now,long last) { return last==0 || now<last || now-last>=DAY; }

    static UpdateFeed read(InputStream stream) throws IOException {
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        byte[] chunk=new byte[512];
        int count;
        while ((count=stream.read(chunk))!=-1) {
            if (count+buffer.size()>2048) throw new IOException("release manifest too large");
            buffer.write(chunk,0,count);
        }
        Properties p=new Properties();
        try {
            p.load(new ByteArrayInputStream(buffer.toByteArray()));
            int n=Integer.parseInt(p.getProperty("versionCode",""));
            String version=p.getProperty("versionName",""), hash=p.getProperty("sha256","");
            if (n<1 || !version.matches("[0-9]{1,6}([.][0-9]{1,6}){2}") || !hash.matches("[0-9a-f]{64}"))
                throw new IOException("invalid release");
            return new UpdateFeed(n,version,hash);
        } catch (IllegalArgumentException invalid) { throw new IOException("invalid manifest",invalid); }
    }
    static UpdateFeed fetch() throws IOException {
        HttpsURLConnection conn=(HttpsURLConnection)new URL(BASE+"latest.properties").openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        conn.setConnectTimeout(6000); conn.setReadTimeout(6000);
        conn.setRequestProperty("User-Agent","ConTakeX-Android");
        try {
            if (conn.getResponseCode()!=200) throw new IOException("release feed unavailable");
            try(InputStream input=conn.getInputStream()) { return read(input); }
        } finally { conn.disconnect(); }
    }
}

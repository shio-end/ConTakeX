package dev.contakex;

import java.util.Arrays;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** An approval has a fixed deadline. Reconnecting never renews it. */
final class Approval {
    static final int[] MONTHS={1,3,6,12};
    final byte[] peer;
    final boolean control;
    final long expires;

    Approval(byte[] peer,boolean control,long expires) {
        if (peer==null || peer.length!=32) throw new IllegalArgumentException();
        this.peer=peer.clone(); this.control=control; this.expires=expires;
    }

    static long deadline(long now,int months) {
        for (int m:MONTHS) if (months==m) {
            long date=Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).plusMonths(m).toInstant().toEpochMilli();
            return Math.max(date,now+30L*86400000);
        }
        throw new IllegalArgumentException();
    }
    String date() {
        return DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm",Locale.US)
                .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(expires));
    }
    boolean same(Approval a) {
        return a!=null && expires==a.expires && control==a.control && Arrays.equals(peer,a.peer);
    }
    boolean permits(Approval current,boolean requestControl) {
        return same(current) && (!requestControl || control);
    }
}

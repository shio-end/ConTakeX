package dev.contakex;

import android.content.Context;
import java.time.Duration;
import javax.crypto.spec.SecretKeySpec;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,35})
public class ApprovalTest {
    private Devices book;
    private String slot;
    private final String self="100.88.0.1", peer="100.88.0.2";
    private Approval grant;

    @Before public void setup() {
        Context c=RuntimeEnvironment.getApplication();
        c.getSharedPreferences("devices",0).edit().clear().commit();
        book=new Devices(c,()->new SecretKeySpec(new byte[32],"AES"));
        slot=Devices.slot(true,self,peer);
        grant=new Approval(new byte[32],false,Approval.deadline(System.currentTimeMillis(),1));
    }

    @Test public void approvalIsSeparateFromPinAndCannotElevate() {
        book.approve(slot,grant);
        book.connected(slot,"01234567");
        book.disconnected(slot);
        ShadowSystemClock.advanceBy(Duration.ofMinutes(11));
        book.sweep();
        assertFalse(book.has(slot));
        assertTrue(grant.permits(book.approval(slot),false));
        assertFalse(grant.permits(book.approval(slot),true));
        assertNull(book.approval(Devices.slot(false,self,peer)));
        assertNull(book.approval(Devices.slot(true,"100.88.0.3",peer)));
        assertNull(book.approval(Devices.slot(true,self,"100.88.0.3")));
        book.setMonths(12);
        assertEquals(grant.expires,book.approval(slot).expires);
    }

    @Test public void deviceExpiryDeletesAllEvenWithPinRetentionOff() {
        book.setMinutes(0);
        book.approve(slot,grant);
        book.connected(slot,"00112233"); book.disconnected(slot);
        book.rename(peer,"บ้าน");
        ShadowSystemClock.advanceBy(Duration.ofDays(29));
        assertNotNull(book.approval(slot));
        ShadowSystemClock.advanceBy(Duration.ofDays(3));
        assertNull(book.approval(slot));
        assertFalse(book.has(slot));
        assertTrue(book.list().isEmpty());
        assertEquals("",book.name(peer));
    }

    @Test public void manualRevokeStopsReturn() {
        book.approve(slot,grant);
        Lobby l=new Lobby(null,book);
        l.approved=grant; l.slot=slot; l.standby=true;
        assertTrue(l.valid());
        book.forget(peer,false);
        assertTrue(l.permitsReturn());
        book.forget(peer,true);
        assertFalse(l.valid());
        assertFalse(l.permitsReturn());
        l.close();
        assertTrue(book.list().isEmpty());
    }

    @Test public void replacingCertificateAndClosingProjectionInvalidateSession() {
        book.approve(slot,grant);
        Lobby l=new Lobby(null,book);
        l.approved=grant; l.slot=slot;
        assertTrue(l.permitsReturn());
        byte[] changed=new byte[32]; changed[0]=1;
        book.approve(slot,new Approval(changed,false,grant.expires));
        assertFalse(l.permitsReturn());
        book.approve(slot,grant);
        l.close();
        assertFalse(l.permitsReturn());
        assertNotNull(book.approval(slot));
    }
}

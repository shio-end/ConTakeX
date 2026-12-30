package dev.contakex;

import android.net.*;
import android.view.*;
import android.widget.TextView;
import java.net.InetAddress;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,35}, qualifiers="th-rTH-w393dp-h851dp-xxhdpi")
public class ConnectionTest {
    private TextView find(View v, String msg) {
        if (v instanceof TextView && msg.contentEquals(((TextView)v).getText())) return (TextView)v;
        if (v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for (int i=0; i<g.getChildCount(); i++) {
                TextView t=find(g.getChildAt(i),msg);
                if (t!=null) return t;
            }
        }
        return null;
    }

    @Test public void noVpnBlocksPairing() {
        try (ActivityController<MainActivity> c=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=c.get();
            View v=a.getWindow().getDecorView();
            assertNull(Tunnel.current(a));
            assertTrue(((View)find(v,"แชร์หน้าจอเครื่องนี้").getParent().getParent()).performClick());
            assertNotNull(find(v,"ดูอย่างเดียว"));
            find(v,"สร้างรหัสจับคู่").performClick();
            assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing());
            ShadowAlertDialog.getLatestAlertDialog().dismiss();
            find(v,"ยกเลิก").performClick();
            ((View)find(v,"ดูหรือควบคุมอีกเครื่อง").getParent().getParent()).performClick();
            find(v,"เชื่อมต่อ").performClick();
            assertFalse(a.isFinishing());
        }
    }

    @Test public void onlyVpnInTailRangeIsUsable() throws Exception {
        android.content.Context ctx=RuntimeEnvironment.getApplication();
        ShadowConnectivityManager cm=shadowOf(ctx.getSystemService(ConnectivityManager.class));
        cm.clearAllNetworks();
        Network net=ShadowNetwork.newInstance(77);
        cm.addNetwork(net,ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_MOBILE,0,true,true));
        LinkProperties links=new LinkProperties();
        LinkProperties.class.getMethod("addLinkAddress",LinkAddress.class)
            .invoke(links,LinkAddress.class.getConstructor(InetAddress.class,int.class).newInstance(InetAddress.getByName("100.88.77.66"),32));
        cm.setLinkProperties(net,links);
        NetworkCapabilities caps=ShadowNetworkCapabilities.newInstance();
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR);
        cm.setNetworkCapabilities(net,caps);
        assertNull(Tunnel.current(ctx));
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_VPN);
        cm.setNetworkCapabilities(net,caps);
        assertNull(Tunnel.current(ctx)); // VPN alone cannot replace Internet access.
        Network mobile=ShadowNetwork.newInstance(88);
        cm.addNetwork(mobile,ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_MOBILE,0,true,true));
        NetworkCapabilities uplink=ShadowNetworkCapabilities.newInstance();
        shadowOf(uplink).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR);
        shadowOf(uplink).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        shadowOf(uplink).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        cm.setNetworkCapabilities(mobile,uplink);
        cm.setNetworkCapabilities(net,uplink);
        assertNull(Tunnel.current(ctx)); // CGNAT on mobile without a VPN
        cm.setNetworkCapabilities(net,caps);
        Tunnel t=Tunnel.current(ctx);
        assertNotNull(t);
        assertEquals("100.88.77.66",t.ip.getHostAddress());
        assertTrue(t.alive(ctx));
        cm.setNetworkCapabilities(mobile,ShadowNetworkCapabilities.newInstance());
        assertFalse(t.alive(ctx));
        cm.setNetworkCapabilities(mobile,uplink);
        assertTrue(t.alive(ctx));
        cm.setLinkProperties(net,new LinkProperties());
        assertFalse(t.alive(ctx));
        cm.clearAllNetworks();
        assertNull(Tunnel.current(ctx));
    }
}

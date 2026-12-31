package dev.contakex;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={30,35},qualifiers="th-rTH-w393dp-h851dp-xxhdpi")
public class CaptureTest {
    private TextView find(View v,String label) {
        if(v instanceof TextView && label.contentEquals(((TextView)v).getText())) return (TextView)v;
        if(v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++) {
                TextView t=find(g.getChildAt(i),label);
                if(t!=null) return t;
            }
        }
        return null;
    }
    private void result(CaptureTestActivity a,boolean accept) throws Exception {
        // Only emulate the system activity result. The service remains pending, with no real capture grant.
        java.lang.reflect.Field flag=CaptureTestActivity.class.getDeclaredField("asking");
        flag.setAccessible(true);
        flag.setBoolean(a,true);
        a.onActivityResult(68,accept?Activity.RESULT_OK:Activity.RESULT_CANCELED,accept?new Intent():null);
    }
    @Test public void homeOpensLocalOnlyTestWithoutVpn() throws Exception {
        try(ActivityController<MainActivity> ctl=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=ctl.get();
            assertNull(Tunnel.current(a));
            find(a.getWindow().getDecorView(),"ทดสอบการแคส  ·  10 วินาที").performClick();
            ComponentName launched=Shadows.shadowOf(a).getNextStartedActivity().getComponent();
            assertEquals(CaptureTestActivity.class.getName(),launched.getClassName());
            assertFalse(a.getPackageManager().getActivityInfo(launched,0).exported);
            ServiceInfo service=a.getPackageManager().getServiceInfo(new ComponentName(a,CaptureTestService.class),0);
            assertFalse(service.exported);
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,service.getForegroundServiceType());
        }
    }
    @Test public void changesDoNotOverwriteSavedVideoAndDenialDoesNotStartService() throws Exception {
        try(ActivityController<CaptureTestActivity> ctl=Robolectric.buildActivity(CaptureTestActivity.class).setup()) {
            CaptureTestActivity a=ctl.get();
            Devices d=new Devices(a);
            d.saveVideo(StreamSpec.preset(1));
            find(a.getWindow().getDecorView(),"เปลี่ยนค่าทดสอบ").performClick();
            Dialog dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
            View v=dialog.getWindow().getDecorView();
            ((View)find(v,"ประหยัดเน็ต").getParent()).performClick();
            find(v,"ใช้ค่าทดสอบ").performClick();
            assertNotNull(find(a.getWindow().getDecorView(),"ประหยัดเน็ต  ·  4 Mbps"));
            assertEquals(1080,d.video().edge);
            result(a,false);
            assertFalse(CaptureTestService.busy());
            assertNotNull(find(a.getWindow().getDecorView(),"ยังไม่ได้เริ่มจับจอ"));
            assertNull(Shadows.shadowOf(a).getNextStartedService());
        }
    }
    @Test public void stopAndLeavingCancelPendingJobAndRestoreSecureWindow() throws Exception {
        try(ActivityController<CaptureTestActivity> ctl=Robolectric.buildActivity(CaptureTestActivity.class).setup()) {
            CaptureTestActivity a=ctl.get();
            result(a,true);
            assertTrue(CaptureTestService.busy());
            assertEquals(0,a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
            find(a.getWindow().getDecorView(),"หยุดทดสอบ").performClick();
            assertFalse(CaptureTestService.busy());
            assertNotEquals(0,a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
            result(a,true);
            assertTrue(CaptureTestService.busy());
            ctl.pause().stop();
            assertFalse(CaptureTestService.busy());
            assertNotEquals(0,a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
        }
    }
    @Test public void testResultIsVisibleAndCanBeRetried() {
        try(ActivityController<CaptureTestActivity> ctl=Robolectric.buildActivity(CaptureTestActivity.class).setup()) {
            CaptureTestActivity a=ctl.get();
            a.finished(new CaptureSample.Result(38,60,60,175,720,1560,true,"test",34),null);
            View root=a.getWindow().getDecorView();
            assertNotNull(find(root,"38 fps"));
            assertNotNull(find(root,"ช่วงห่างเฟรมนานสุด 175 ms"));
            find(root,"ทดสอบอีกครั้ง").performClick();
            assertNotNull(find(root,"เริ่มทดสอบ 10 วินาที"));
        }
    }
}

package dev.contakex;

import android.content.*;

/** Local expiry only. Never starts a network connection or screen capture. */
public final class PinCleanup extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i) { new Devices(c).sweep(); }
}

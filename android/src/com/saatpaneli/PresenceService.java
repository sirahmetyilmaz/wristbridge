package com.saatpaneli;

import android.companion.CompanionDeviceService;

/**
 * Called by Android when an associated watch comes into / leaves range (mode "presence").
 * The system wakes the app only for these events; no background service runs in between.
 */
public class PresenceService extends CompanionDeviceService {
    @Override
    @SuppressWarnings("deprecation")
    public void onDeviceAppeared(String address) {
        St.log("Saat yakında: " + address);
        if (St.presence(this)) WatchService.send(this, "appeared", address);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onDeviceDisappeared(String address) {
        St.log("Saat uzaklaştı: " + address);
        if (WatchService.inst != null) WatchService.send(this, "disappeared", address);
    }
}

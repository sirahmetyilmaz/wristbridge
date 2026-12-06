package com.saatpaneli;

/** Callbacks from the watch clients to the service. */
public interface Sink {
    /** src = "hw" or "hl"; type e.g. "status", "battery", "hr", "findphone", "media", "weather_request". */
    void ev(String src, String type, Object value);

    /** Now-playing info for the Huawei music screen: artist, title, playing(1/2/3), maxVol, curVol. */
    Object[] music();
}

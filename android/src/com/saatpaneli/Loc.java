package com.saatpaneli;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationManager;

import java.util.List;
import java.util.Locale;

/** Takes the weather location from the phone (last known position, no GPS polling) and names it with the Geocoder. */
final class Loc {
    private Loc() { }

    static boolean auto(Context c) { return St.on(c, "auto_loc", true); }

    static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** Updates lat/lon/city/label if the phone moved more than ~2 km. Call off the main thread. Returns true if changed. */
    static synchronized boolean update(Context c) {
        if (!auto(c) || !allowed(c)) return false;
        Location best = null;
        try {
            LocationManager lm = c.getSystemService(LocationManager.class);
            for (String p : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
        } catch (SecurityException e) {
            return false;
        }
        if (best == null) return false;
        double lat = WatchService.num(St.s(c, "lat", ""), 999), lon = WatchService.num(St.s(c, "lon", ""), 999);
        float[] d = new float[1];
        if (lat != 999 && lon != 999) {
            Location.distanceBetween(lat, lon, best.getLatitude(), best.getLongitude(), d);
            if (d[0] < 2000 && !St.s(c, "city", "").isEmpty()) return false;
        }
        String city = null;
        try {
            if (Geocoder.isPresent()) {
                @SuppressWarnings("deprecation")
                List<Address> a = new Geocoder(c, new Locale("tr", "TR")).getFromLocation(best.getLatitude(), best.getLongitude(), 1);
                if (a != null && !a.isEmpty()) {
                    Address x = a.get(0);
                    city = x.getSubAdminArea() != null ? x.getSubAdminArea() : x.getLocality() != null ? x.getLocality() : x.getAdminArea();
                }
            }
        } catch (Exception ignored) { }
        if (city == null || city.isEmpty()) city = String.format(Locale.US, "%.2f, %.2f", best.getLatitude(), best.getLongitude());
        String label = city.replaceAll("[^\\p{L}]", "");
        label = label.isEmpty() ? "Konm" : label.substring(0, Math.min(4, label.length()));
        St.p(c).edit().putString("lat", String.format(Locale.US, "%.4f", best.getLatitude()))
                .putString("lon", String.format(Locale.US, "%.4f", best.getLongitude()))
                .putString("city", city).putString("label", label).apply();
        Weather.cache = null;
        St.log("Konum telefondan alındı: " + city);
        return true;
    }
}

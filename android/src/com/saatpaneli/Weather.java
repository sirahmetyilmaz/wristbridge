package com.saatpaneli;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Open-Meteo forecast (no API key). */
public final class Weather {
    static JSONObject cache;
    static long cacheAt;

    public static synchronized JSONObject fetch(double lat, double lon) throws Exception {
        if (cache != null && System.currentTimeMillis() - cacheAt < 15 * 60 * 1000) return cache;
        String url = String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                + "&current=temperature_2m,weather_code,relative_humidity_2m,wind_speed_10m,apparent_temperature,uv_index"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset"
                + "&hourly=temperature_2m,weather_code,precipitation_probability,uv_index&timeformat=unixtime"
                + "&timezone=auto&forecast_days=8", lat, lon);
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "SaatPaneli/1.0");
        try (InputStream in = c.getInputStream()) {
            JSONObject o = new JSONObject(new String(St.readAll(in), StandardCharsets.UTF_8));
            cache = o;
            cacheAt = System.currentTimeMillis();
            return o;
        } finally {
            c.disconnect();
        }
    }

    static String describe(int code) {
        if (code == 0) return "açık";
        if (code <= 2) return "az bulutlu";
        if (code == 3) return "kapalı";
        if (code == 45 || code == 48) return "sisli";
        if (code >= 51 && code <= 67) return "yağmurlu";
        if (code >= 71 && code <= 77) return "karlı";
        if (code >= 80 && code <= 82) return "sağanak";
        if (code >= 85 && code <= 86) return "kar sağanağı";
        if (code >= 95) return "fırtınalı";
        return "";
    }
}

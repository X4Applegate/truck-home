// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/** Forecast from Open-Meteo (no account or key). Position is rounded to about 1 km before it is sent. */
final class Weather {
    int temp, high, low, rain;
    String text, icon, sunset;
    final String[] hours = new String[8], icons = new String[8];
    final int[] temps = new int[8];
    int count;
    long at;

    static Weather fetch(double lat, double lon) throws Exception {
        URL u = new URL(String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f"
                + "&current=temperature_2m,weather_code,is_day&hourly=temperature_2m,weather_code,is_day"
                + "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunset"
                + "&temperature_unit=fahrenheit&timezone=auto&forecast_days=2", lat, lon));
        HttpURLConnection c = (HttpURLConnection) u.openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        try {
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) { out.write(b, 0, n); if (out.size() > 300000) throw new Exception("too big"); }
            }
            return parse(out.toString("UTF-8"));
        } finally { c.disconnect(); }
    }

    private static Weather parse(String s) throws Exception {
        JSONObject j = new JSONObject(s), cur = j.getJSONObject("current"), h = j.getJSONObject("hourly"), d = j.getJSONObject("daily");
        Weather w = new Weather();
        w.temp = (int) Math.round(cur.getDouble("temperature_2m"));
        int code = cur.getInt("weather_code");
        w.icon = icon(code, cur.optInt("is_day", 1) == 1);
        w.text = text(code);
        w.high = (int) Math.round(d.getJSONArray("temperature_2m_max").getDouble(0));
        w.low = (int) Math.round(d.getJSONArray("temperature_2m_min").getDouble(0));
        w.rain = d.getJSONArray("precipitation_probability_max").optInt(0, 0);
        w.sunset = clock(d.getJSONArray("sunset").getString(0), true);
        JSONArray t = h.getJSONArray("time");
        String now = cur.getString("time").substring(0, 13);
        int i = 0;
        while (i < t.length() && t.getString(i).substring(0, 13).compareTo(now) < 0) i++;
        for (; i < t.length() && w.count < 8; i++, w.count++) {
            w.hours[w.count] = clock(t.getString(i), false);
            w.temps[w.count] = (int) Math.round(h.getJSONArray("temperature_2m").getDouble(i));
            w.icons[w.count] = icon(h.getJSONArray("weather_code").getInt(i), h.getJSONArray("is_day").optInt(i, 1) == 1);
        }
        w.at = System.currentTimeMillis();
        return w;
    }

    static String clock(String iso, boolean minutes) {
        int h = Integer.parseInt(iso.substring(11, 13));
        return (h % 12 == 0 ? 12 : h % 12) + (minutes ? iso.substring(13, 16) : "") + (h < 12 ? " AM" : " PM");
    }

    static String text(int c) {
        if (c == 0) return "Clear";
        if (c <= 2) return "Partly cloudy";
        if (c == 3) return "Cloudy";
        if (c <= 48) return "Fog";
        if (c <= 57) return "Drizzle";
        if (c == 66 || c == 67) return "Freezing rain";
        if (c <= 65 || (c >= 80 && c <= 82)) return "Rain";
        if (c <= 77 || c == 85 || c == 86) return "Snow";
        return "Thunderstorm";
    }

    static String icon(int c, boolean day) {
        if (c == 0) return day ? "☀️" : "🌙";
        if (c <= 2) return day ? "⛅" : "☁️";
        if (c == 3) return "☁️";
        if (c <= 48) return "🌫️";
        if (c <= 67 || (c >= 80 && c <= 82)) return "🌧️";
        if (c <= 77 || c == 85 || c == 86) return "🌨️";
        return "⛈️";
    }
}

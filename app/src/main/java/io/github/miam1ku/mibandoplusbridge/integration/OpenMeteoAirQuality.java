// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.miam1ku.mibandoplusbridge.integration;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.LongSupplier;
import org.json.JSONObject;

/**
 * US AQI for a place whose OHealth weather has no air quality, such as a city outside mainland
 * China. Runs inside OHealth next to its location fix, so the position never reaches the bridge.
 * Open-Meteo only receives the position rounded to 0.1 degree (about 11 km); the CAMS global
 * forecast behind it is 0.4 degree anyway. Data: Open-Meteo.com, CC BY 4.0, from Copernicus CAMS.
 */
public final class OpenMeteoAirQuality {
    public static final String SOURCE = "open-meteo";
    static final String ENDPOINT = "https://air-quality-api.open-meteo.com/v1/air-quality";
    static final long FRESH_MS = 60 * 60_000L;
    static final long RETRY_MS = 10 * 60_000L;
    private static final int TIMEOUT_MS = 4_000;
    private static final int MAX_BODY = 16 * 1024;

    public interface Download {
        String get(String url) throws IOException;
    }

    private final Download download;
    private final LongSupplier clock;
    private String cachedUrl;
    private Integer cachedValue;
    private long cachedAtMs;

    /** {@code clock} is a monotonic millisecond clock, such as {@code SystemClock::elapsedRealtime}. */
    public OpenMeteoAirQuality(Download download, LongSupplier clock) {
        this.download = download;
        this.clock = clock;
    }

    /**
     * The index for this place, or null when Open-Meteo has none or cannot be reached.
     * A value is reused for an hour and a failure for ten minutes, so the 30-minute weather
     * poll asks Open-Meteo at most once an hour.
     */
    public synchronized Integer lookup(double latitude, double longitude) {
        String url = url(latitude, longitude);
        if (url == null) return null;
        long now = clock.getAsLong();
        if (url.equals(cachedUrl) && now - cachedAtMs >= 0
                && now - cachedAtMs < (cachedValue == null ? RETRY_MS : FRESH_MS)) return cachedValue;
        Integer value;
        try {
            value = parse(download.get(url));
        } catch (Exception unavailable) {
            value = null;
        }
        cachedUrl = url;
        cachedValue = value;
        cachedAtMs = now;
        return value;
    }

    static String url(double latitude, double longitude) {
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude)
                || Math.abs(latitude) > 90 || Math.abs(longitude) > 180) return null;
        return String.format(Locale.ROOT, "%s?latitude=%.1f&longitude=%.1f&current=us_aqi",
                ENDPOINT, Math.round(latitude * 10) / 10.0, Math.round(longitude * 10) / 10.0);
    }

    /** Reads {@code current.us_aqi}. Open-Meteo reports a failure as {@code {"error":true,"reason":...}}. */
    static Integer parse(String body) {
        if (body == null) return null;
        try {
            JSONObject root = new JSONObject(body);
            if (root.optBoolean("error", false)) return null;
            JSONObject current = root.optJSONObject("current");
            Object value = current == null ? null : current.opt("us_aqi");
            if (!(value instanceof Number number)) return null;
            double index = number.doubleValue();
            if (!Double.isFinite(index) || index < 0) return null;
            // The US index can pass 500 in heavy smoke; the band's field stops at 500.
            return (int) Math.min(500, Math.round(index));
        } catch (Exception invalid) {
            return null;
        }
    }

    /** Plain HTTPS GET: no cookies, no cache, no redirects, no identifiers beyond the rounded position. */
    public static String download(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        try {
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) throw new IOException("OPEN_METEO_HTTP_" + code);
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                for (int read; (read = in.read(chunk)) != -1; ) {
                    if (body.size() + read > MAX_BODY) throw new IOException("OPEN_METEO_BODY_TOO_LARGE");
                    body.write(chunk, 0, read);
                }
                return body.toString(StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }
}

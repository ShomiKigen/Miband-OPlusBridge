// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.miam1ku.mibandoplusbridge.integration;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class OpenMeteoAirQualityTest {
    private static final String ANSWER = "{\"latitude\":31.2,\"longitude\":121.4,"
            + "\"current_units\":{\"time\":\"iso8601\",\"interval\":\"seconds\",\"us_aqi\":\"USAQI\"},"
            + "\"current\":{\"time\":\"2026-12-20T05:00\",\"interval\":900,\"us_aqi\":42}}";

    @Test public void onlyARoundedPositionLeavesThePhone() {
        String url = OpenMeteoAirQuality.url(31.234567, 121.476543);
        assertEquals("https://air-quality-api.open-meteo.com/v1/air-quality"
                + "?latitude=31.2&longitude=121.5&current=us_aqi", url);
        assertEquals("https://air-quality-api.open-meteo.com/v1/air-quality"
                + "?latitude=-33.9&longitude=-70.7&current=us_aqi", OpenMeteoAirQuality.url(-33.8749, -70.6693));
        assertNull(OpenMeteoAirQuality.url(Double.NaN, 0));
        assertNull(OpenMeteoAirQuality.url(91, 0));
        assertNull(OpenMeteoAirQuality.url(0, 180.5));
    }

    @Test public void readsTheCurrentUsIndex() {
        assertEquals(Integer.valueOf(42), OpenMeteoAirQuality.parse(ANSWER));
        assertEquals(Integer.valueOf(43), OpenMeteoAirQuality.parse("{\"current\":{\"us_aqi\":42.6}}"));
        assertEquals(Integer.valueOf(500), OpenMeteoAirQuality.parse("{\"current\":{\"us_aqi\":612}}"));
        assertEquals(Integer.valueOf(0), OpenMeteoAirQuality.parse("{\"current\":{\"us_aqi\":0}}"));
    }

    @Test public void anythingElseIsNoValue() {
        assertNull(OpenMeteoAirQuality.parse(null));
        assertNull(OpenMeteoAirQuality.parse(""));
        assertNull(OpenMeteoAirQuality.parse("<html>busy</html>"));
        assertNull(OpenMeteoAirQuality.parse("{\"error\":true,\"reason\":\"Latitude must be in range\"}"));
        assertNull(OpenMeteoAirQuality.parse("{\"current\":{\"us_aqi\":null}}"));
        assertNull(OpenMeteoAirQuality.parse("{\"current\":{\"us_aqi\":\"42\"}}"));
        assertNull(OpenMeteoAirQuality.parse("{\"current\":{\"us_aqi\":-1}}"));
        assertNull(OpenMeteoAirQuality.parse("{\"current\":{}}"));
        assertNull(OpenMeteoAirQuality.parse("{\"hourly\":{\"us_aqi\":[42]}}"));
    }

    @Test public void aValueIsReusedForAnHourAndAFailureForTenMinutes() {
        AtomicLong now = new AtomicLong(5_000);
        List<String> asked = new ArrayList<>();
        String[] answer = {ANSWER};
        var air = new OpenMeteoAirQuality(url -> {
            asked.add(url);
            if (answer[0] == null) throw new IOException("offline");
            return answer[0];
        }, now::get);

        assertEquals(Integer.valueOf(42), air.lookup(31.21, 121.44));
        now.addAndGet(OpenMeteoAirQuality.FRESH_MS - 1);
        assertEquals(Integer.valueOf(42), air.lookup(31.24, 121.41));
        assertEquals(1, asked.size());

        now.addAndGet(1);
        answer[0] = null;
        assertNull(air.lookup(31.21, 121.44));
        assertEquals(2, asked.size());
        now.addAndGet(OpenMeteoAirQuality.RETRY_MS - 1);
        assertNull(air.lookup(31.21, 121.44));
        assertEquals(2, asked.size());

        now.addAndGet(1);
        answer[0] = "{\"current\":{\"us_aqi\":77}}";
        assertEquals(Integer.valueOf(77), air.lookup(31.21, 121.44));
        assertEquals(3, asked.size());

        assertEquals(Integer.valueOf(77), air.lookup(39.9, 116.4));
        assertEquals(4, asked.size());
        assertTrue(asked.get(3).contains("latitude=39.9&longitude=116.4"));
    }
}

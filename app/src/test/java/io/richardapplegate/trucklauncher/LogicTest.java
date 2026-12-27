// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

import static org.junit.Assert.*;
import org.junit.Test;

public class LogicTest {
    @Test public void obd() {
        assertEquals(0x1F, ObdParse.firstByte("410D1F\r\r", "0D"));
        assertEquals(0x5A, ObdParse.firstByte("SEARCHING...\r41 05 5A\r", "05"));
        assertEquals(-1, ObdParse.firstByte("NO DATA\r", "0D"));
        assertEquals(-1, ObdParse.firstByte("410D", "0D"));
        assertEquals(-1, ObdParse.firstByte("410DZZ", "0D"));
        assertEquals(194, ObdParse.coolantF(130));
        assertEquals(62, ObdParse.mph(100));
        assertEquals(14.6, ObdParse.volts("14.6V\r\r"), 0.001);
        assertTrue(Double.isNaN(ObdParse.volts("?\r")));
    }
    @Test public void odometer() {
        assertEquals(25, Odo.step(25, 1, 5, 25), 0.001);
        assertEquals(0, Odo.step(3, 1, 5, 0.2), 0.001);
        assertEquals(0, Odo.step(500, 1, 5, 25), 0.001);
        assertEquals(0, Odo.step(25, 1, 80, 25), 0.001);
        assertEquals(3094, Odo.left(51906, 50000, 5000), 0.001);
        assertEquals(0.3812f, Odo.used(51906, 50000, 5000), 0.001f);
        assertEquals(1f, Odo.used(60000, 50000, 5000), 0f);
    }
    @Test public void weather() {
        assertEquals("4:25 PM", Weather.clock("2026-12-27T16:25", true));
        assertEquals("12 AM", Weather.clock("2026-12-27T00:00", false));
        assertEquals("Rain", Weather.text(61));
        assertEquals("Freezing rain", Weather.text(66));
        assertEquals("Snow", Weather.text(75));
    }
    @Test public void fuelStaysSteadyWhileSloshing() {
        FuelGauge g = new FuelGauge();
        java.util.Random r = new java.util.Random(7);
        long now = 0;
        int changes = 0, last = FuelGauge.NONE;
        assertEquals(FuelGauge.NONE, g.percent());
        for (int i = 0; i < 600; i++, now += 6000) {            // one hour, 77% falling to 72%
            double real = 77 - 5 * i / 600.0;
            g.add(real + (r.nextDouble() - 0.5) * 16, now);     // sensor swings 8 points each way
            int p = g.percent();
            if (i > 40) { assertEquals(real, p, 4); if (last != FuelGauge.NONE && p != last) changes++; last = p; }
        }
        assertTrue("changed " + changes + " times", changes <= 12);
    }
    @Test public void fuelShowsAFillUp() {
        FuelGauge g = new FuelGauge();
        long now = 0;
        for (int i = 0; i < 60; i++, now += 6000) g.add(20, now);
        for (int i = 0; i < 25; i++, now += 6000) g.add(98, now); // filled with the key on: 2.5 minutes
        assertEquals(98, g.percent());
        now += 11 * 60_000;
        for (int i = 0; i < 3; i++, now += 6000) g.add(50, now);  // after a long stop: right away
        assertEquals(50, g.percent());
    }
}

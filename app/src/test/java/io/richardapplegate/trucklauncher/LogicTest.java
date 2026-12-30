// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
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

    @Test public void mapLinks() {
        org.junit.Assert.assertArrayEquals(new String[]{"google.navigation:q=1%20Main%20St%20%26%202nd", "geo:0,0?q=1%20Main%20St%20%26%202nd"}, Maps.links(Maps.GOOGLE, "1 Main St & 2nd", true));
        org.junit.Assert.assertArrayEquals(new String[]{"geo:0,0?q=coffee"}, Maps.links(Maps.GOOGLE, "coffee", false));
        org.junit.Assert.assertArrayEquals(new String[]{"https://waze.com/ul?q=coffee&navigate=yes", "geo:0,0?q=coffee"}, Maps.links(Maps.WAZE, "coffee", true));
        org.junit.Assert.assertEquals("https://waze.com/ul?q=coffee", Maps.links(Maps.WAZE, "coffee", false)[0]);
    }

    @Test public void lettersStayReadableOnEveryColor() {
        for (int i = 0; i < Look.COLORS.length; i++) {
            double a = light(Look.COLORS[i]), b = light(Look.on(Look.COLORS[i]));
            double contrast = (Math.max(a, b) + .05) / (Math.min(a, b) + .05);
            org.junit.Assert.assertTrue(Look.COLOR_NAMES[i] + " " + contrast, contrast >= 3); // the WCAG limit for large bold text
        }
    }

    private static double light(int c) {
        double sum = 0;
        double[] part = {.2126, .7152, .0722};
        for (int i = 0; i < 3; i++) { double v = (c >> (16 - 8 * i) & 255) / 255.0; sum += part[i] * (v <= .03928 ? v / 12.92 : Math.pow((v + .055) / 1.055, 2.4)); }
        return sum;
    }

    private static byte[] tight(String s) { byte[] b = new byte[s.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16); return b; }

    /** Published samples from https://github.com/keshavdv/victron-ble (public domain), with their published keys. */
    @Test public void victronReadout() {
        Victron.Reading r = Victron.read(tight("100289a302b040af925d09a4d89aa0128bdef48c6298a9"), "aff4d0995b7d1e176c0c33ecb9e70dcd");
        assertEquals(Victron.BATTERY, r.kind); assertEquals(12.53, r.volts, .001); assertEquals(50, r.percent, .01); assertEquals(0, r.amps, .001); assertEquals(-1, r.minutes); assertEquals(0, r.alarm);
        r = Victron.read(tight("1000c0a304121d64ca8d442b90bbdf6a8cba"), "64ba49f1a8562e45197a8e1fe50d7658");
        assertEquals(Victron.CHARGER, r.kind); assertEquals(13.15, r.input, .001); assertTrue(Double.isNaN(r.volts)); assertEquals("Off, engine stopped", Victron.state(r));
        assertNull(Victron.read(tight("1000c0a304121d64ca8d442b90bbdf6a8cba"), "aff4d0995b7d1e176c0c33ecb9e70dcd"));
        assertNull(Victron.read(new byte[3], "aff4d0995b7d1e176c0c33ecb9e70dcd"));
        r = new Victron.Reading(); r.volts = 14.16; r.amps = .58; assertEquals("Charging 8 W · 0.6 A", Victron.flow(r));
        r.volts = 13; r.amps = -10; r.minutes = 725; assertEquals("Using 130 W · 10.0 A · 12 h left", Victron.flow(r));
    }

    /** Answers marked "truck" are what his F-150 really said on 2026-12-29. */
    @Test public void dashboardValues() {
        assertEquals(180.4, Dash.trans("621E1C0527\r\r"), .1); assertTrue(Double.isNaN(Dash.trans("NO DATA\r"))); assertEquals(14, Dash.trans("621E1CFF60\r"), .1); // truck; below freezing
        assertEquals(600.25, Dash.value(Dash.RPM, "410C0961\r"), .01); assertEquals(194, Dash.value(Dash.COOLANT, "410582\r"), .01); assertEquals(14.4, Dash.value(Dash.VOLTS, "41423840\r"), .01);
        assertEquals(0, Dash.value(Dash.TRIM_S1, "410680\r"), .01); assertEquals(-100, Dash.value(Dash.TRIM_L2, "410900\r"), .01); assertEquals(10, Dash.value(Dash.TIMING, "410E94\r"), .01);
        assertEquals(1450.4, Dash.value(Dash.RAIL, "412303E8\r"), .1); assertEquals(752, Dash.value(Dash.CATALYST, "413C1130\r"), .1); assertEquals(11, Dash.value(Dash.RUNNING, "411F0294\r"), .01);
        assertTrue(Double.isNaN(Dash.value(Dash.LOAD, "NO DATA\r"))); assertTrue(Double.isNaN(Dash.value(Dash.LOAD, "411180\r")));
        for (int w = 0; w < Dash.COUNT; w++) if (w != Dash.SPEED && w != Dash.GEAR && w != Dash.TRANS && w < Dash.TIRES) assertTrue(ObdParse.reads(Dash.question(w)));
        assertEquals(Dash.COUNT, Dash.NAMES.length);

        Dash d = new Dash(); long now = 100_000;
        assertEquals("--", d.text(Dash.RPM, now)); d.answer(Dash.RPM, "410C2648\r", now); assertEquals("2,450", d.text(Dash.RPM, now)); assertEquals("--", d.text(Dash.RPM, now + 5000)); // old values are not shown
        d.set(Dash.TRANS, 180.4, now); assertEquals("180 °F", d.text(Dash.TRANS, now)); assertFalse(d.warn(Dash.TRANS, now)); d.set(Dash.TRANS, 231, now); assertTrue(d.warn(Dash.TRANS, now)); assertFalse(d.warn(Dash.TRANS, now + 5000));
        d.gear(0x64, 0x46, now); assertEquals("P", d.text(Dash.GEAR, now)); d.gear(0x65, 0x3C, now); assertEquals("R", d.text(Dash.GEAR, now)); d.gear(0x66, 0x32, now); assertEquals("N", d.text(Dash.GEAR, now)); // truck
        d.gear(0x67, 1, now); assertEquals("D1", d.text(Dash.GEAR, now)); d.gear(0x67, 0x46, now); assertEquals("D", d.text(Dash.GEAR, now)); d.gear(-1, 3, now); assertEquals("D", d.text(Dash.GEAR, now));
        d.set(Dash.VOLTS, 12.0, now); assertTrue(d.warn(Dash.VOLTS, now)); d.set(Dash.RPM, 0, now); assertFalse(d.warn(Dash.VOLTS, now));
        d.set(Dash.TRIM_S1, -0.3, now); assertEquals("+0%", d.text(Dash.TRIM_S1, now)); d.set(Dash.TRIM_S1, -3.1, now); assertEquals("-3%", d.text(Dash.TRIM_S1, now)); d.set(Dash.RUNNING, 75, now); assertEquals("1 h 15 min", d.text(Dash.RUNNING, now));
        java.util.Set<Integer> asked = new java.util.HashSet<>(); for (int i = 0; i < 60; i++) asked.add(d.next()); assertEquals(15, asked.size());
        for (int i = 0; i < 4; i++) d.answer(Dash.CATALYST, "NO DATA\r", now); asked.clear(); for (int i = 0; i < 60; i++) asked.add(d.next()); assertFalse(asked.contains(Dash.CATALYST)); assertEquals(14, asked.size());
        assertFalse(d.tiresKnown()); assertTrue(d.tiresDue(now)); d.tire(0, ObdParse.fordTwo("62281302BC\r\r", "2813"), now); assertEquals("35 psi", d.text(Dash.TIRES, now)); assertTrue(d.tiresKnown()); assertFalse(d.tiresDue(now + 30_000)); assertTrue(d.tiresDue(now + 30_001));
        d.tire(1, 560, now); assertTrue(d.warn(Dash.TIRES + 1, now)); assertFalse(d.warn(Dash.TIRES, now)); d.tire(2, 0xFFFF, now); assertEquals("--", d.text(Dash.TIRES + 2, now)); assertEquals("--", d.text(Dash.TIRES, now + 180_000));
        d.forget(); for (int i = 0; i < 4; i++) d.tire(0, -1, now); assertFalse(d.tiresDue(now + 60_000)); assertEquals(-1, ObdParse.fordTwo("7F2231\r", "2813")); // a truck that does not tell is not asked forever
        for (String q : new String[]{"ATSH726", "ATCRA72E", "ATAR", "222813"}) assertTrue(ObdParse.reads(q)); for (String q : new String[]{"ATCRA7E8", "ATSH760", "ATCP18", "2F2813"}) assertFalse(ObdParse.reads(q));
        d.forget(); assertEquals("--", d.text(Dash.GEAR, now));
    }

    @Test public void troubleCodes() {
        assertEquals("[]", String.valueOf(Dash.codes("4300\r\r", "3"))); assertEquals("[]", String.valueOf(Dash.codes("4A00\r", "A")));  // truck: none
        assertEquals("[P0301]", String.valueOf(Dash.codes("43010301\r", "3"))); assertEquals("[P0171, P0174]", String.valueOf(Dash.codes("470201710174\r4700\r", "7")));
        assertEquals("[P0133, P0420, U0121, C1234]", String.valueOf(Dash.codes("00A\r0:430401330420\r1:C12152340000AA\r", "3").toString()));
        for (String no : new String[]{"NO DATA\r", "", "?\r", "4700\r", "430203\r", "7F0311\r"}) assertNull(no, Dash.codes(no, "3")); // unknown is not "none"
        assertEquals("B1234", Dash.code("9234")); assertEquals("Misfire in cylinder 4", Dash.meaning("P0304")); assertEquals("Look this code up", Dash.meaning("P1ABC"));
        Dash d = new Dash(); assertTrue(d.codesDue(5)); assertFalse(d.codesKnown(1000)); assertTrue(d.codeLines(1000).isEmpty());
        d.codes(null, java.util.List.of(), null, 1000); assertFalse(d.codesKnown(1000)); assertFalse(d.codesDue(60_000)); assertTrue(d.codesDue(61_001));
        d.codes(java.util.List.of("P0301"), java.util.List.of("P0301", "P0171"), java.util.List.of("P0420"), 1000); assertTrue(d.codesKnown(1000));
        assertEquals(java.util.List.of("P0301 · Misfire in cylinder 1", "P0171 · Too little fuel, side 1 (seen once, not sure yet)", "P0420 · Catalytic converter weak, side 1 (fixed, still being checked)"), d.codeLines(1000));
    }

    @Test public void onlyReadingQuestionsLeave() {
        for (String[] round : new String[][]{Dash.ENGINE_ROUND, Dash.TIRE_ROUND}) {
            for (String q : round) assertTrue(q, ObdParse.reads(q));
            assertEquals("ATSH7DF", round[round.length - 1]);
        }
        assertEquals("ATAR", Dash.TIRE_ROUND[6]); assertEquals("[ATSH726, ATCRA72E, 222813, 222814, 222816, 222815, ATAR, ATSH7DF]", java.util.Arrays.toString(Dash.TIRE_ROUND)); // front left, front right, rear left, rear right
        assertTrue(Dash.NAMES[Dash.TIRES + 2].endsWith("rear left")); assertTrue(Dash.NAMES[Dash.TIRES + 3].endsWith("rear right"));
        for (String q : ObdParse.SETUP) { assertTrue(ObdParse.allowed(q)); assertFalse(ObdParse.reads(q)); }
        for (String q : new String[]{"04", "2E2813", "2F1E1203", "31010203", "14FFFFFF", "1101", "ATPP", "ATCAF0", "", "03 04", "0100\r04"}) assertFalse(q, ObdParse.allowed(q));
        for (int w = 0; w < Dash.TIRES; w++) if (w != Dash.SPEED && w != Dash.GEAR && w != Dash.TRANS) assertTrue(Dash.question(w).matches("01[0-9A-F]{2}1"));
    }

    @Test public void dashboardDoesNotShowOldThings() {
        Dash d = new Dash(); long now = 1_000_000;
        d.codes(java.util.List.of("P0301"), java.util.List.of(), null, now); assertTrue(d.codesKnown(now + 179_999)); assertEquals(1, d.codeLines(now + 179_999).size()); assertFalse(d.codesKnown(now + 180_000)); assertTrue(d.codeLines(now + 180_000).isEmpty());
        d.forget(); assertFalse(d.codesKnown(now)); assertTrue(d.codeLines(now).isEmpty());
        d.set(Dash.COOLANT, 234, now); assertFalse(d.warn(Dash.COOLANT, now)); d.set(Dash.COOLANT, 235, now); assertTrue(d.warn(Dash.COOLANT, now)); assertEquals("235 °F", d.text(Dash.COOLANT, now + 19_999)); assertEquals("--", d.text(Dash.COOLANT, now + 20_000));
        d.set(Dash.FUEL, 14, now); assertTrue(d.warn(Dash.FUEL, now)); d.set(Dash.FUEL, 15, now); assertFalse(d.warn(Dash.FUEL, now));
        for (int i = 0; i < 9; i++) d.answer(Dash.FUEL, "NO DATA\r", now); java.util.Set<Integer> asked = new java.util.HashSet<>(); for (int i = 0; i < 60; i++) asked.add(d.next()); assertTrue(asked.contains(Dash.FUEL)); // it answered before, so it is asked again
        assertTrue(d.tiresDue(now)); d.noTires(); assertFalse(d.tiresDue(now + 999_999)); d.forget(); assertTrue(d.tiresDue(now));
        assertEquals("[P0301, P0302, P0303, P0420, P0430, P0171]", String.valueOf(Dash.codes("008\r0:430303010302\r1:0303AAAAAAAAAA\r008\r0:430304200430\r1:0171AAAAAAAAAA\r", "3"))); // two computers, each with a long answer
    }
}

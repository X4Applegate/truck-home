// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** What the dashboard page shows and how the truck's answers become numbers. Reading only. No Android in here. */
final class Dash {
    static final int RPM = 0, SPEED = 1, GEAR = 2, TRANS = 3, COOLANT = 4, VOLTS = 5, LOAD = 6, THROTTLE = 7, FUEL = 8, INTAKE = 9, OUTSIDE = 10, TIMING = 11,
            TRIM_S1 = 12, TRIM_L1 = 13, TRIM_S2 = 14, TRIM_L2 = 15, RAIL = 16, CATALYST = 17, RUNNING = 18, TIRES = 19, COUNT = 23;
    /** Tire pressures as other Ford owners found them in the body computer. Compared with the display of a 2018 F-150. */
    static final String[] TIRE_IDS = {"2813", "2814", "2816", "2815"};
    /** Questions for one computer: first the settings, then the values, and at the end the usual settings again. */
    static final String[] ENGINE_ROUND = {"ATSH7E0", "221E23", "221E12", "221E1C", "ATSH7DF"},
            TIRE_ROUND = {"ATSH726", "ATCRA72E", "22" + TIRE_IDS[0], "22" + TIRE_IDS[1], "22" + TIRE_IDS[2], "22" + TIRE_IDS[3], "ATAR", "ATSH7DF"};
    static final String[] NAMES = {"RPM", "Speed", "Gear", "Transmission", "Coolant", "Battery", "Engine load", "Throttle", "Fuel level", "Intake air", "Outside air", "Spark timing",
            "Fuel trim now, side 1", "Fuel trim learned, side 1", "Fuel trim now, side 2", "Fuel trim learned, side 2", "Fuel pressure", "Catalyst", "Engine running",
            "Tire, front left", "Tire, front right", "Tire, rear left", "Tire, rear right"};
    /** Questions of the usual kind, or empty where the value comes from somewhere else. */
    private static final String[] ASK = {"0C", "", "", "", "05", "42", "04", "11", "2F", "0F", "46", "0E", "06", "07", "08", "09", "23", "3C", "1F", "", "", "", ""};
    /** Asked in turn, two each round. */
    private static final int[] TURN = {LOAD, THROTTLE, COOLANT, VOLTS, LOAD, THROTTLE, INTAKE, TIMING, LOAD, THROTTLE, TRIM_S1, TRIM_S2, LOAD, THROTTLE, FUEL, OUTSIDE,
            LOAD, THROTTLE, TRIM_L1, TRIM_L2, LOAD, THROTTLE, RAIL, CATALYST, LOAD, RUNNING};
    private static final long FRESH_MS = 20_000, QUICK_MS = 5000, TIRE_MS = 180_000;
    private static final int GIVE_UP = 4;

    private final double[] value = new double[COUNT];
    private final long[] at = new long[COUNT];
    private final int[] missed = new int[COUNT];
    private int turn, lever = -1;

    Dash() { forget(); }

    synchronized void forget() {
        java.util.Arrays.fill(value, Double.NaN);
        java.util.Arrays.fill(at, 0);
        java.util.Arrays.fill(missed, 0);
        lever = -1;
        stored = pending = permanent = null;
        codesAt = tiresAt = 0;
    }

    private long tiresAt;
    /** After a tire round the truck went quiet: not again until the adapter is started anew. */
    synchronized void noTires() { missed[TIRES] = GIVE_UP; }
    synchronized boolean tiresDue(long now) { return missed[TIRES] < GIVE_UP && (tiresAt == 0 || now - tiresAt > 30_000); }
    synchronized boolean tiresKnown() { for (int i = 0; i < 4; i++) if (at[TIRES + i] > 0) return true; return false; }

    /** Twentieths of a psi. Anything a tire can't have is taken as not known. */
    synchronized void tire(int which, int raw, long now) {
        double psi = raw / 20.0;
        set(TIRES + which, raw < 0 || psi < 1 || psi > 120 ? Double.NaN : psi, now);
        tiresAt = now;
    }

    static String question(int what) { return "01" + ASK[what] + "1"; }

    /** The next value to ask for. One that this truck never answered is left out. */
    synchronized int next() {
        for (int i = 0; i < TURN.length; i++) {
            int w = TURN[turn = (turn + 1) % TURN.length];
            if (missed[w] < GIVE_UP) return w;
        }
        return LOAD;
    }

    synchronized void answer(int what, String a, long now) { set(what, value(what, a), now); }

    synchronized void set(int what, double v, long now) {
        if (Double.isNaN(v)) { if (at[what] == 0) missed[what]++; return; }
        value[what] = v;
        at[what] = now;
        missed[what] = 0;
    }

    /** Lever and gear as this truck tells them; gear is 1 to 10 while driving. */
    synchronized void gear(int lever, int gear, long now) {
        if (lever < 0 || gear < 0) return;
        this.lever = lever;
        set(GEAR, gear, now);
    }

    private synchronized boolean fresh(int what, long now) { return at[what] > 0 && now - at[what] < (what >= TIRES ? TIRE_MS : what <= TRANS || what == LOAD || what == THROTTLE ? QUICK_MS : FRESH_MS); }

    /** NaN when the answer holds no such value. */
    static double value(int what, String a) {
        String id = ASK[what];
        if (id.isEmpty()) return Double.NaN;
        boolean two = what == RPM || what == VOLTS || what == RAIL || what == CATALYST || what == RUNNING;
        int x = two ? ObdParse.twoBytes(a, id) : ObdParse.firstByte(a, id);
        if (x < 0) return Double.NaN;
        switch (what) {
            case RPM: return x / 4.0;
            case COOLANT: case INTAKE: case OUTSIDE: return fahrenheit(x - 40);
            case CATALYST: return fahrenheit(x / 10.0 - 40);
            case VOLTS: return x / 1000.0;
            case TIMING: return x / 2.0 - 64;
            case TRIM_S1: case TRIM_L1: case TRIM_S2: case TRIM_L2: return x * 100 / 128.0 - 100;
            case RAIL: return x * 10 * 0.145038;
            case RUNNING: return x / 60.0;
            default: return x * 100 / 255.0;
        }
    }

    static double fahrenheit(double c) { return c * 9 / 5 + 32; }

    /** Transmission temperature from Ford's 221E1C: sixteenths of a degree Celsius. */
    static double trans(String a) {
        for (String line : a.split("[\\r\\n]+")) {
            String s = line.replace(" ", "").trim().toUpperCase(Locale.US);
            if (s.matches("621E1C[0-9A-F]{4}")) return fahrenheit((short) Integer.parseInt(s.substring(6), 16) / 16.0);
        }
        return Double.NaN;
    }

    synchronized String text(int what, long now) {
        if (!fresh(what, now)) return "--";
        double v = value[what];
        switch (what) {
            case RPM: return String.format(Locale.US, "%,d", Math.round(v / 10) * 10);
            case SPEED: return Math.round(v) + " mph";
            case GEAR: return lever == 0x64 ? "P" : lever == 0x65 ? "R" : lever == 0x66 ? "N" : (lever == 0x67 ? "D" : "") + (v >= 1 && v <= 10 ? Math.round(v) : "");
            case VOLTS: return String.format(Locale.US, "%.1f V", v);
            case TIMING: return Math.round(v) + "°";
            case RAIL: return String.format(Locale.US, "%,d psi", Math.round(v));
            case RUNNING: return v >= 60 ? (int) v / 60 + " h " + (int) v % 60 + " min" : (int) v + " min";
            case TRANS: case COOLANT: case INTAKE: case OUTSIDE: case CATALYST: return String.format(Locale.US, "%,d °F", Math.round(v));
            case TRIM_S1: case TRIM_L1: case TRIM_S2: case TRIM_L2: return String.format(Locale.US, "%+.0f%%", v + 0.0).replace("-0%", "+0%");
            case TIRES: case TIRES + 1: case TIRES + 2: case TIRES + 3: return Math.round(v) + " psi";
            default: return Math.round(v) + "%";
        }
    }

    /** Worth a red number. The limits are ours, on the careful side; the truck's own warning lights come first. */
    synchronized boolean warn(int what, long now) {
        if (!fresh(what, now)) return false;
        double v = value[what];
        switch (what) {
            case TRANS: return v >= 230;
            case COOLANT: return v >= 235;
            case VOLTS: return v > 15.5 || v < (fresh(RPM, now) && value[RPM] > 0 ? 12.2 : 11.6);
            case FUEL: return v < 15;
            case TIRES: case TIRES + 1: case TIRES + 2: case TIRES + 3: return v < 30 || v > 50;
            case TRIM_L1: case TRIM_L2: return Math.abs(v) >= 20;
            default: return false;
        }
    }

    // ---------- trouble codes ----------
    private List<String> stored, pending, permanent;
    private long codesAt;

    /** Null in any of them: the truck did not tell. */
    synchronized void codes(List<String> s, List<String> p, List<String> n, long now) { stored = s; pending = p; permanent = n; codesAt = now; }
    synchronized boolean codesDue(long now) { return codesAt == 0 || now - codesAt > 60_000; }
    private static final long CODES_MS = 180_000;
    synchronized boolean codesKnown(long now) { return codesAt > 0 && now - codesAt < CODES_MS && stored != null && pending != null; }

    /** One line for each code, stored ones first. Nothing when they were read too long ago. */
    synchronized List<String> codeLines(long now) {
        if (codesAt == 0 || now - codesAt >= CODES_MS) return new ArrayList<>();
        List<String> l = new ArrayList<>(), seen = new ArrayList<>();
        List<List<String>> all = java.util.Arrays.asList(stored, pending, permanent);
        String[] kind = {"", " (seen once, not sure yet)", " (fixed, still being checked)"};
        for (int i = 0; i < 3; i++) if (all.get(i) != null) for (String c : all.get(i)) if (!seen.contains(c)) { seen.add(c); l.add(c + " · " + meaning(c) + kind[i]); }
        return l;
    }

    /** The codes in an answer to mode 3, 7 or A, or null when it is no such answer. Long answers come in numbered parts. */
    static List<String> codes(String answer, String mode) {
        String want = "4" + mode, joined = "";
        List<String> parts = new ArrayList<>(), found = new ArrayList<>();
        for (String line : answer.split("[\\r\\n]+")) {
            String s = line.replace(" ", "").trim().toUpperCase(Locale.US);
            if (s.matches("0:[0-9A-F]+")) { if (!joined.isEmpty()) parts.add(joined); joined = s.substring(2); }
            else if (s.matches("[1-9A-F]:[0-9A-F]+") && !joined.isEmpty()) joined += s.substring(2);
            else if (s.startsWith(want) && s.matches("[0-9A-F]+")) parts.add(s);
        }
        if (!joined.isEmpty()) parts.add(joined);
        boolean any = false;
        for (String s : parts) {
            if (!s.startsWith(want) || s.length() < 4) continue;
            int n = Integer.parseInt(s.substring(2, 4), 16);
            if (s.length() < 4 + 4 * n) return null; // cut off: better unknown than half
            any = true;
            for (int i = 0; i < n; i++) { String c = code(s.substring(4 + 4 * i, 8 + 4 * i)); if (!found.contains(c)) found.add(c); }
        }
        return any ? found : null;
    }

    static String code(String four) {
        int a = Character.digit(four.charAt(0), 16);
        return "PCBU".charAt(a >> 2) + "" + (a & 3) + four.substring(1);
    }

    static String meaning(String c) {
        if (c.matches("P030[1-8]")) return "Misfire in cylinder " + c.charAt(4);
        switch (c) {
            case "P0300": return "Misfire in several cylinders";
            case "P0171": return "Too little fuel, side 1";
            case "P0174": return "Too little fuel, side 2";
            case "P0172": return "Too much fuel, side 1";
            case "P0175": return "Too much fuel, side 2";
            case "P0420": return "Catalytic converter weak, side 1";
            case "P0430": return "Catalytic converter weak, side 2";
            case "P0128": return "Engine stays too cool, often the thermostat";
            case "P0440": case "P0441": case "P0442": case "P0446": case "P0455": case "P0456": return "Fuel vapor system, often a small leak or the fuel door seal";
            case "P0457": return "Fuel vapor leak, fuel door not closed well";
            case "P0087": return "Fuel pressure too low";
            case "P0117": case "P0118": return "Coolant temperature sensor";
            case "P0112": case "P0113": return "Intake air temperature sensor";
            case "P0011": case "P0012": case "P0021": case "P0022": return "Camshaft timing";
            case "P0500": return "Vehicle speed sensor";
            case "P0562": return "System voltage too low";
            case "P0563": return "System voltage too high";
            case "P0700": return "Transmission reports a problem";
            case "P0741": return "Torque converter clutch";
            case "P2135": return "Throttle position sensors do not agree";
            case "P2138": return "Gas pedal sensors do not agree";
            case "U0100": return "Lost contact with the engine computer";
            case "U0101": return "Lost contact with the transmission computer";
            case "U0121": return "Lost contact with the ABS computer";
            default: return "Look this code up";
        }
    }
}

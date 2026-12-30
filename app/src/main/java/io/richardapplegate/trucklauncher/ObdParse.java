// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

/** Parsing of ELM327 / OBDLink text answers (echo, headers and spaces off). */
final class ObdParse {
    private ObdParse() { }

    /** First data byte of a mode 01 answer, or -1. */
    static int firstByte(String answer, String pid) {
        String want = "41" + pid;
        for (String line : answer.split("[\\r\\n]+")) {
            String s = line.replace(" ", "").trim().toUpperCase();
            if (s.startsWith(want) && s.length() >= want.length() + 2) {
                try { return Integer.parseInt(s.substring(want.length(), want.length() + 2), 16); }
                catch (NumberFormatException e) { return -1; }
            }
        }
        return -1;
    }

    /** The first two data bytes as one number, or -1. */
    static int twoBytes(String answer, String pid) {
        String want = "41" + pid;
        for (String line : answer.split("[\\r\\n]+")) {
            String s = line.replace(" ", "").trim().toUpperCase();
            if (s.startsWith(want) && s.length() >= want.length() + 4) {
                try { return Integer.parseInt(s.substring(want.length(), want.length() + 4), 16); }
                catch (NumberFormatException e) { return -1; }
            }
        }
        return -1;
    }

    /** 0 to 255 as a percentage with one decimal; empty when there was no answer. */
    static String percent(int raw) { return raw < 0 ? "" : String.format(java.util.Locale.US, "%.1f", raw * 100 / 255.0); }

    static double volts(String answer) {
        for (String line : answer.split("[\\r\\n]+")) {
            String s = line.trim().toUpperCase();
            if (s.endsWith("V")) {
                try { return Double.parseDouble(s.substring(0, s.length() - 1).trim()); }
                catch (NumberFormatException e) { /* next line */ }
            }
        }
        return Double.NaN;
    }

    static int mph(int kmh) { return (int) Math.round(kmh * 0.621371); }
    static int coolantF(int raw) { return (int) Math.round((raw - 40) * 9 / 5.0 + 32); }

    /** The truck counts quarter turns. Rounded up, so a turning engine is never 0. */
    static int rpm(int quarters) { return quarters < 0 ? -1 : (quarters + 3) / 4; }

    /** Like twoBytes, but the highest when more than one computer answers. */
    static int mostTwoBytes(String answer, String pid) {
        int most = -1;
        for (String line : answer.split("[\\r\\n]+")) most = Math.max(most, twoBytes(line, pid));
        return most;
    }

    static final String[] SETUP = {"ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0"};

    /** All that may ever be sent to the adapter. */
    static boolean allowed(String q) { return reads(q) || java.util.Arrays.asList(SETUP).contains(q); }

    /** Whether a question only reads: OBD modes 1, 2, 3, 7, 9 and A, Ford's read mode 22, and choosing which computer to ask. */
    static boolean reads(String q) { return q.matches("(0[12][0-9A-F]{2}([0-9A-F]{2})?1?|0[37A]|09[0-9A-F]{2}|22[0-9A-F]{4}|ATSH7(DF|E[0-7]|26)|ATCRA72E|ATAR|ATDPN|ATRV)"); }

    /** One byte from Ford's read mode 22, or -1. */
    static int ford(String answer, String id) {
        for (String line : answer.split("[\\r\\n]+")) {
            String s = line.replace(" ", "").trim().toUpperCase();
            if (s.matches("62" + id + "[0-9A-F]{2}")) return Integer.parseInt(s.substring(6), 16);
        }
        return -1;
    }

    /** Two bytes from Ford's read mode 22, or -1. */
    static int fordTwo(String answer, String id) {
        for (String line : answer.split("[\\r\\n]+")) {
            String s = line.replace(" ", "").trim().toUpperCase();
            if (s.matches("62" + id + "[0-9A-F]{4}")) return Integer.parseInt(s.substring(6), 16);
        }
        return -1;
    }
}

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
    static int fuelPct(int raw) { return (int) Math.round(raw * 100 / 255.0); }
}

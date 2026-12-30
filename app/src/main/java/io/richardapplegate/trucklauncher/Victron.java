// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.os.SystemClock;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Victron's own "Instant readout": their devices broadcast a few values, encrypted with a key that the owner reads in
 * VictronConnect. This only listens. It never connects to a device and can't change anything on it.
 * Format: Victron, "Extra manufacturer data", 2022-12-14.
 */
final class Victron {
    static final String APP = "com.victronenergy.victronconnect", BATTERY_KEY = "victronBattery", CHARGER_KEY = "victronCharger";
    static final int COMPANY = 0x02E1, BATTERY = 2, CHARGER = 4;
    private static final long FRESH_MS = 45_000;

    /** Values are NaN or -1 when the device does not know them. */
    static final class Reading {
        int kind;
        double volts = Double.NaN, amps = Double.NaN, percent = Double.NaN, input = Double.NaN;
        int minutes = -1, alarm, state = -1, error;
        long off;
    }

    private Reading battery, charger;
    private long batteryAt = -FRESH_MS, chargerAt = -FRESH_MS;
    private String batteryKey = "", chargerKey = "";
    /** Something was heard, but the saved key does not fit it. */
    boolean wrongBattery, wrongCharger;
    String problem = "";
    private boolean scanning;

    void keys(String b, String c) {
        if (!b.equals(batteryKey)) { battery = null; wrongBattery = false; }
        if (!c.equals(chargerKey)) { charger = null; wrongCharger = false; }
        batteryKey = b;
        chargerKey = c;
    }

    Reading battery() { return battery != null && SystemClock.elapsedRealtime() - batteryAt < FRESH_MS ? battery : null; }
    Reading charger() { return charger != null && SystemClock.elapsedRealtime() - chargerAt < FRESH_MS ? charger : null; }

    // ---------- listening ----------
    private final ScanCallback heard = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult r) {
            ScanRecord s = r.getScanRecord();
            byte[] d = s == null ? null : s.getManufacturerSpecificData(COMPANY);
            if (d != null) take(d);
        }
        @Override public void onScanFailed(int code) { scanning = false; problem = "Bluetooth is busy"; }
    };

    private void take(byte[] d) {
        int kind = kind(d);
        if (kind != BATTERY && kind != CHARGER) return;
        String key = kind == BATTERY ? batteryKey : chargerKey;
        if (key.isEmpty()) return;
        Reading r = read(d, key);
        if (kind == BATTERY) { if (r == null) wrongBattery = true; else { battery = r; batteryAt = SystemClock.elapsedRealtime(); wrongBattery = false; } }
        else if (r == null) wrongCharger = true; else { charger = r; chargerAt = SystemClock.elapsedRealtime(); wrongCharger = false; }
    }

    @SuppressLint("MissingPermission")
    void start() {
        if (scanning || (batteryKey.isEmpty() && chargerKey.isEmpty())) return;
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            BluetoothLeScanner s = a == null || !a.isEnabled() ? null : a.getBluetoothLeScanner();
            if (s == null) { problem = "Bluetooth is off"; return; }
            s.startScan(List.of(new ScanFilter.Builder().setManufacturerData(COMPANY, new byte[]{0x10}, new byte[]{(byte) 0xFF}).build()),
                    new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build(), heard);
            scanning = true;
            problem = "";
        } catch (SecurityException e) { problem = "Allow nearby devices first"; }
        catch (RuntimeException e) { problem = "Bluetooth is busy"; }
    }

    @SuppressLint("MissingPermission")
    void stop() {
        if (!scanning) return;
        scanning = false;
        try { BluetoothLeScanner s = BluetoothAdapter.getDefaultAdapter().getBluetoothLeScanner(); if (s != null) s.stopScan(heard); } catch (RuntimeException ignored) { }
    }

    // ---------- decoding ----------
    /** The type of a broadcast without its company number, or -1. */
    static int kind(byte[] d) { return d.length < 10 || d[0] != 0x10 ? -1 : d[4] & 255; }

    static boolean looksLikeKey(String s) { return s.matches("[0-9a-fA-F]{32}"); }

    /** Null when the key belongs to another device. */
    static Reading read(byte[] d, String key) {
        int kind = kind(d);
        if (!looksLikeKey(key) || (kind != BATTERY && kind != CHARGER)) return null;
        byte[] k = new byte[16];
        for (int i = 0; i < 16; i++) k[i] = (byte) Integer.parseInt(key.substring(2 * i, 2 * i + 2), 16);
        if (d[7] != k[0]) return null; // the first byte of the key is sent along to tell which one is needed
        byte[] start = new byte[16], b;
        start[0] = d[5];
        start[1] = d[6];
        try {
            Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k, "AES"), new IvParameterSpec(start));
            b = c.doFinal(d, 8, Math.min(16, d.length - 8)); // one block, so the way the counter grows does not matter
        } catch (GeneralSecurityException e) { return null; }
        return plain(kind, b);
    }

    static Reading plain(int kind, byte[] b) {
        if (b.length < (kind == BATTERY ? 15 : 6)) return null;
        Reading r = new Reading();
        r.kind = kind;
        if (kind == BATTERY) {
            long minutes = bits(b, 0, 16), volts = signed(b, 16, 16), amps = signed(b, 66, 22), percent = bits(b, 108, 10);
            r.minutes = minutes == 0xFFFF ? -1 : (int) minutes;
            r.volts = volts == 0x7FFF ? Double.NaN : volts / 100.0;
            r.alarm = (int) bits(b, 32, 16);
            r.amps = bits(b, 66, 22) == 0x3FFFFF ? Double.NaN : amps / 1000.0;
            r.percent = percent == 0x3FF ? Double.NaN : percent / 10.0;
        } else {
            long in = bits(b, 16, 16), out = signed(b, 32, 16);
            r.state = (int) bits(b, 0, 8);
            r.error = (int) bits(b, 8, 8);
            r.input = in == 0xFFFF ? Double.NaN : in / 100.0;
            r.volts = out == 0x7FFF ? Double.NaN : out / 100.0;
            r.off = b.length >= 10 ? bits(b, 48, 32) : 0;
        }
        return r;
    }

    private static long bits(byte[] b, int from, int count) {
        long v = 0;
        for (int i = 0; i < count; i++) v |= (long) (b[(from + i) >> 3] >> ((from + i) & 7) & 1) << i;
        return v;
    }

    private static long signed(byte[] b, int from, int count) { long v = bits(b, from, count); return v >> (count - 1) == 0 ? v : v - (1L << count); }

    // ---------- words ----------
    static String number(double v, String form) { return Double.isNaN(v) ? "--" : String.format(Locale.US, form, v); }

    static String flow(Reading r) {
        if (Double.isNaN(r.amps)) return "";
        double a = Math.abs(r.amps);
        if (a < .05) return "Resting";
        String watts = Double.isNaN(r.volts) ? "" : String.format(Locale.US, "%.0f W · ", a * r.volts);
        String left = r.amps < 0 && r.minutes >= 0 ? " · " + (r.minutes >= 60 ? r.minutes / 60 + " h" : r.minutes + " min") + " left" : "";
        return (r.amps > 0 ? "Charging " : "Using ") + watts + String.format(Locale.US, "%.1f A", a) + left;
    }

    static String state(Reading r) {
        if (r.error != 0 && r.error != 255) return "Fault " + r.error;
        switch (r.state) {
            case 0: return (r.off & 0x80) != 0 ? "Off, engine stopped" : (r.off & 1) != 0 ? "Off, no input power" : "Off";
            case 2: return "Fault";
            case 3: return "Bulk";
            case 4: return "Absorption";
            case 5: return "Float";
            case 6: return "Storage";
            case 11: return "Power supply";
            case 245: return "Starting";
            default: return r.state < 0 || r.state == 255 ? "--" : "On";
        }
    }
}

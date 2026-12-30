// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.os.SystemClock;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Read-only live data from a paired OBDLink / ELM327 adapter. Only asks for mode 01 values, never writes to the truck. */
final class Obd {
    static final int NONE = Integer.MIN_VALUE;
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final long FRESH_MS = 3000; // then GPS speed takes over

    volatile String status = "Off";
    /** The dashboard page: its values, and until when it wants them. */
    static final Dash dash = new Dash();
    static volatile long dashUntil;
    /** Until when the truck card on the home page wants the tires. */
    static volatile long tiresUntil;
    /** How often asking for the tires upset the adapter. The card on the home page stays away from it after the second time. */
    private static int tireTrouble;



    private volatile int speed = NONE, coolant = NONE;
    private final FuelGauge fuel = new FuelGauge();
    private volatile double volts = Double.NaN;
    private volatile long speedAt, slowAt;
    private Worker worker;

    synchronized void start(String address) {
        if (worker != null && worker.address.equals(address) && worker.isAlive()) { worker.wake(); return; }
        stop();
        worker = new Worker(address);
        worker.start();
    }

    synchronized void stop() {
        if (worker != null) { worker.quit(); worker = null; }
        status = "Off";
        clear();
    }

    int speedMph() { return SystemClock.elapsedRealtime() - speedAt < FRESH_MS ? speed : NONE; }
    int coolantF() { return slowFresh() ? coolant : NONE; }
    int fuelPct() { return slowFresh() ? fuel.percent() : NONE; }
    double volts() { return slowFresh() ? volts : Double.NaN; }
    private boolean slowFresh() { return SystemClock.elapsedRealtime() - slowAt < 20000; }
    private void clear() { dash.forget(); speed = coolant = NONE; volts = Double.NaN; speedAt = slowAt = -1000000; }

    private final class Worker extends Thread {
        final String address;
        private volatile boolean running = true;
        private volatile BluetoothSocket socket;
        private final Object nap = new Object();
        private boolean woken;

        Worker(String address) { super("obd"); this.address = address; }

        void quit() { running = false; interrupt(); closeSocket(); }

        private void closeSocket() {
            BluetoothSocket s = socket;
            if (s != null) try { s.close(); } catch (IOException ignored) { }
        }

        /** Back on the home screen: try again now instead of waiting out the pause. */
        void wake() { synchronized (nap) { woken = true; nap.notifyAll(); } }

        private void say(String s) {
            if (!running) return;
            if (!s.equals(status)) android.util.Log.i("TruckObd", s);
            status = s;
        }

        @Override public void run() {
            long wait = 5000;
            while (running) {
                try {
                    say("Connecting");
                    session();
                } catch (SecurityException e) {
                    say("Needs Bluetooth permission");
                } catch (Exception e) {
                    if ("live".equals(e.getMessage())) wait = 5000;
                    say("quiet".equals(e.getMessage()) ? "Connected, but the truck isn't answering (is it on?)"
                            : "Not connected (is another app using it?)");
                } finally {
                    closeSocket();
                }
                if (!running) return;
                try {
                    synchronized (nap) {
                        if (!woken) nap.wait(wait);
                        wait = woken ? 5000 : Math.min(wait * 2, 60000);
                        woken = false;
                    }
                } catch (InterruptedException e) { return; }
            }
        }

        @SuppressLint("MissingPermission")
        private void session() throws Exception {
            BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
            if (bt == null || !bt.isEnabled()) throw new IOException("bluetooth off");
            BluetoothDevice dev = bt.getRemoteDevice(address);
            socket = dev.createRfcommSocketToServiceRecord(SPP);
            if (!running) return;
            socket.connect();
            for (String c : ObdParse.SETUP) ask(c, 4000);
            String first = ask("0100", 15000);
            if (!first.replace(" ", "").contains("4100")) throw new IOException("quiet");
            boolean live = false;
            try {
                int n = 0;
                while (running) {
                    int v = ObdParse.firstByte(ask(live ? "010D1" : "010D", 3000), "0D"); // the 1: one answer is enough, so the adapter does not wait for more
                    if (v < 0 && live) v = ObdParse.firstByte(ask("010D", 3000), "0D"); // now and then the truck skips one answer
                    if (afterTires) { afterTires = false; if (v < 0) { tireTrouble++; dash.noTires(); } }
                    if (v >= 0) { speed = ObdParse.mph(v); speedAt = SystemClock.elapsedRealtime(); live = true; say("Live"); }
                    // One of the slow ones per round, so the speed never has to wait for all three.
                    int slow = n++ % 9;
                    if (slow == 0) {
                        int c = ObdParse.firstByte(ask("0105", 3000), "05");
                        coolant = c >= 0 ? ObdParse.coolantF(c) : NONE;
                        if (c >= 0) slowAt = SystemClock.elapsedRealtime();
                    } else if (slow == 3) {
                        int f = ObdParse.firstByte(ask("012F", 3000), "2F");
                        if (f >= 0) { fuel.add(f * 100 / 255.0, SystemClock.elapsedRealtime()); slowAt = SystemClock.elapsedRealtime(); }
                    } else if (slow == 6) {
                        volts = ObdParse.volts(ask("ATRV", 3000));
                        if (!Double.isNaN(volts)) slowAt = SystemClock.elapsedRealtime();
                    }
                    if (v < 0 && SystemClock.elapsedRealtime() - speedAt > 15000) throw new IOException("truck stopped answering");
                    boolean page = SystemClock.elapsedRealtime() < dashUntil;
                    if (v >= 0 && !page && tireTrouble < 2 && SystemClock.elapsedRealtime() < tiresUntil && dash.tiresDue(SystemClock.elapsedRealtime())) tires();
                    if (v < 0 || !page) { Thread.sleep(400); continue; }
                    int rpm = ObdParse.twoBytes(ask("010C1", 3000), "0C");
                    dash(n, v, rpm);
                    Thread.sleep(40);
                }
            } catch (IOException e) {
                throw new IOException(live ? "live" : "dead");
            }
        }


        private boolean afterTires;

        /** All answers of one such round, or null when its first settings did not work. When the last ones don't, the adapter is started anew. */
        private String[] round(String[] q) throws IOException, InterruptedException {
            String[] a = new String[q.length];
            boolean asked = false, there = true, back = true;
            for (int i = 0; i < q.length; i++) {
                a[i] = ask(q[i], 3000);
                if (!q[i].startsWith("AT")) asked = true; else if (!a[i].contains("OK")) { if (asked) back = false; else there = false; }
            }
            if (back) return there ? a : null;
            dash.noTires();
            throw new IOException("header");
        }

        /** From the body computer, which answers under its own number. */
        private void tires() throws IOException, InterruptedException {
            long now = SystemClock.elapsedRealtime();
            String[] a;
            try { a = round(Dash.TIRE_ROUND); } catch (IOException e) { tireTrouble++; throw e; }
            for (int i = 0; i < 4; i++) dash.tire(i, a == null ? -1 : ObdParse.fordTwo(a[2 + i], Dash.TIRE_IDS[i]), now);
            afterTires = true;
        }

        /** One round for the dashboard page: two values in turn, and every third time what only the engine computer tells. */
        private void dash(int round, int kmh, int rpm) throws IOException, InterruptedException {
            long now = SystemClock.elapsedRealtime();
            dash.set(Dash.SPEED, kmh * 0.621371, now);
            if (rpm >= 0) dash.set(Dash.RPM, rpm / 4.0, now);
            for (int i = 0; i < 2; i++) { int w = dash.next(); dash.answer(w, ask(Dash.question(w), 3000), SystemClock.elapsedRealtime()); }
            if (round % 3 == 0) {
                now = SystemClock.elapsedRealtime();
                String[] a = round(Dash.ENGINE_ROUND);
                if (a != null) { dash.gear(ObdParse.ford(a[1], "1E23"), ObdParse.ford(a[2], "1E12"), now); dash.set(Dash.TRANS, Dash.trans(a[3]), now); }
            }
            if (dash.tiresDue(now)) tires();
            if (dash.codesDue(now)) dash.codes(Dash.codes(ask("03", 5000), "3"), Dash.codes(ask("07", 5000), "7"), Dash.codes(ask("0A", 5000), "A"), SystemClock.elapsedRealtime());
        }




        /** Sends one command and reads up to the '>' prompt. Bluetooth reads have no timeout, so poll available(). */
        private String ask(String cmd, long timeoutMs) throws IOException, InterruptedException {
            if (!ObdParse.allowed(cmd)) throw new IOException("not a reading question");
            InputStream in = socket.getInputStream();
            while (in.available() > 0) if (in.read() < 0) throw new IOException("closed");
            socket.getOutputStream().write((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
            StringBuilder sb = new StringBuilder();
            long end = SystemClock.elapsedRealtime() + timeoutMs;
            while (SystemClock.elapsedRealtime() < end) {
                while (in.available() > 0) {
                    int c = in.read();
                    if (c < 0) throw new IOException("closed");
                    if (c == '>') return sb.toString();
                    if (c != 0 && sb.length() < 2000) sb.append((char) c);
                }
                Thread.sleep(15);
            }
            throw new IOException("timeout");
        }
    }
}

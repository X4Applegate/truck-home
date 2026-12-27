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
    private void clear() { speed = coolant = NONE; volts = Double.NaN; speedAt = slowAt = -1000000; }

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

        private void say(String s) { if (running) status = s; }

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
            for (String c : new String[]{"ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0"}) ask(c, 4000);
            String first = ask("0100", 15000);
            if (!first.replace(" ", "").contains("4100")) throw new IOException("quiet");
            boolean live = false;
            try {
                int n = 0;
                while (running) {
                    int v = ObdParse.firstByte(ask("010D", 3000), "0D");
                    if (v >= 0) { speed = ObdParse.mph(v); speedAt = SystemClock.elapsedRealtime(); live = true; say("Live"); }
                    if (n++ % 10 == 0) {
                        int c = ObdParse.firstByte(ask("0105", 3000), "05");
                        int f = ObdParse.firstByte(ask("012F", 3000), "2F");
                        double b = ObdParse.volts(ask("ATRV", 3000));
                        coolant = c >= 0 ? ObdParse.coolantF(c) : NONE;
                        if (f >= 0) fuel.add(f * 100 / 255.0, SystemClock.elapsedRealtime());
                        volts = b;
                        if (c >= 0 || f >= 0 || !Double.isNaN(b)) slowAt = SystemClock.elapsedRealtime();
                    }
                    if (v < 0 && SystemClock.elapsedRealtime() - speedAt > 15000) throw new IOException("truck stopped answering");
                    Thread.sleep(400);
                }
            } catch (IOException e) {
                throw new IOException(live ? "live" : "dead");
            }
        }

        /** Sends one command and reads up to the '>' prompt. Bluetooth reads have no timeout, so poll available(). */
        private String ask(String cmd, long timeoutMs) throws IOException, InterruptedException {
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

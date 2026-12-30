// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

import java.util.ArrayDeque;

/**
 * Steadies the fuel level. The adapter gives the raw tank sensor, which moves with every turn, stop and hill,
 * so this shows the middle value of the last few minutes and ignores small wobbles.
 */
final class FuelGauge {
    static final int NONE = Integer.MIN_VALUE;
    private static final long WINDOW_MS = 6 * 60_000, GAP_MS = 10 * 60_000;
    private static final int MIN_SAMPLES = 3, FILL_SAMPLES = 10;
    private static final double STEP = 2.5, FILL_STEP = 10;

    private final ArrayDeque<double[]> samples = new ArrayDeque<>();
    private double shown = Double.NaN;
    private int higher;

    synchronized void add(double percent, long now) {
        // After a long break the tank may have been filled, so start fresh.
        if (!samples.isEmpty() && now - samples.peekLast()[0] > GAP_MS) { samples.clear(); shown = Double.NaN; higher = 0; }
        // About a minute of readings far above the shown level is a fill-up, not sloshing.
        higher = percent > shown + FILL_STEP ? higher + 1 : 0;
        if (higher >= FILL_SAMPLES) { samples.clear(); shown = Double.NaN; higher = 0; }
        samples.addLast(new double[]{now, percent});
        while (now - samples.peekFirst()[0] > WINDOW_MS) samples.removeFirst();
        if (samples.size() < MIN_SAMPLES) return;
        double[] v = samples.stream().mapToDouble(s -> s[1]).sorted().toArray();
        double middle = v.length % 2 == 1 ? v[v.length / 2] : (v[v.length / 2 - 1] + v[v.length / 2]) / 2;
        if (Double.isNaN(shown) || Math.abs(middle - shown) >= STEP) shown = middle;
    }

    synchronized int percent() { return Double.isNaN(shown) ? NONE : (int) Math.round(shown); }
}

// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

/** Odometer and oil-change arithmetic. */
final class Odo {
    private Odo() { }
    /** Metres to add for a GPS step, ignoring drift while parked, bad fixes and jumps. */
    static double step(double metres, double seconds, double accuracy, double speed) {
        if (accuracy > 30 || speed < 1.5 || seconds <= 0 || seconds > 30) return 0;
        if (metres / seconds > 70) return 0;
        return metres;
    }
    static double left(double odometer, double last, double every) { return last + every - odometer; }
    static float used(double odometer, double last, double every) {
        if (every <= 0) return 0;
        return (float) Math.max(0, Math.min(1, (odometer - last) / every));
    }
}

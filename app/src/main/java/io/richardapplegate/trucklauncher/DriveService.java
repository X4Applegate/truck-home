// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

/** Keeps the GPS speed and the odometer estimate going while other apps (Google Maps) are in front. */
public class DriveService extends Service implements LocationListener {
    static volatile Location last;
    static volatile boolean homeVisible;
    private static final long PARKED_MS = 20 * 60_000;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private long movedAt = SystemClock.elapsedRealtime();
    /** Parked with the home screen not showing: stop using GPS. Opening the home screen starts it again. */
    private final Runnable parked = new Runnable() {
        @Override public void run() {
            if (homeVisible) movedAt = SystemClock.elapsedRealtime();
            if (SystemClock.elapsedRealtime() - movedAt > PARKED_MS) stopSelf(); else ui.postDelayed(this, 60_000);
        }
    };
    private Location prev;
    private double pending;
    private SharedPreferences prefs;

    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("home", MODE_PRIVATE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("drive", "Speed and miles", NotificationManager.IMPORTANCE_MIN));
        ui.postDelayed(parked, 60_000);
        // Before raising targetSdk to 34, add the FOREGROUND_SERVICE_LOCATION permission or this fails.
        try {
            startForeground(1, new Notification.Builder(this, "drive").setSmallIcon(R.drawable.ic_car)
                    .setContentTitle("Truck Home").setContentText("Tracking speed and miles").build());
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) { stopSelf(); return; }
            LocationManager lm = getSystemService(LocationManager.class);
            for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                if (!lm.getAllProviders().contains(p)) continue;
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (last == null || l.getTime() > last.getTime())) last = l;
            }
            if (lm.getAllProviders().contains(LocationManager.GPS_PROVIDER))
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper());
        } catch (RuntimeException e) {
            stopSelf();
        }
    }

    @Override public int onStartCommand(Intent i, int flags, int id) { return START_NOT_STICKY; }

    @Override public void onLocationChanged(Location l) {
        last = l;
        if (prev != null) {
            double s = (l.getElapsedRealtimeNanos() - prev.getElapsedRealtimeNanos()) / 1e9;
            pending += Odo.step(prev.distanceTo(l), s, l.getAccuracy(), l.hasSpeed() ? l.getSpeed() : 0);
            boolean moving = l.hasSpeed() && l.getSpeed() >= 1.5;
            if (moving) movedAt = SystemClock.elapsedRealtime();
            if (pending > 160 || !moving) save(); // stopping may mean the key is about to go off
        }
        prev = l;
    }

    private void save() {
        if (pending <= 0 || prefs.getFloat("odo", 0) <= 0) { pending = 0; return; }
        // Miles driven are kept apart from the typed-in reading so float rounding can't eat small steps.
        prefs.edit().putFloat("driven", prefs.getFloat("driven", 0) + (float) (pending / 1609.344)).apply();
        pending = 0;
    }

    @Override public void onDestroy() {
        ui.removeCallbacks(parked);
        try { getSystemService(LocationManager.class).removeUpdates(this); } catch (RuntimeException ignored) { }
        save();
        super.onDestroy();
    }

    @Override public void onProviderEnabled(String p) { }
    @Override public void onProviderDisabled(String p) { }
    @Override public void onStatusChanged(String p, int s, Bundle b) { }
    @Override public IBinder onBind(Intent i) { return null; }
}

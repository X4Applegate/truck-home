// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.LinearLayout;

/** A box whose content can be swiped sideways. Buttons and sliders inside keep working. */
final class SwipeBox extends LinearLayout {
    /** What a swipe to that side does, or null. */
    Runnable left, right;
    private float x, y;
    private boolean done;

    SwipeBox(Context c) { super(c); setOrientation(VERTICAL); }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) { return follow(e); }

    @android.annotation.SuppressLint("ClickableViewAccessibility") // each swipe also has a button
    @Override public boolean onTouchEvent(MotionEvent e) { follow(e); return true; }

    private boolean follow(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { x = e.getX(); y = e.getY(); done = false; return false; }
        if (done) return true;
        if (e.getActionMasked() != MotionEvent.ACTION_MOVE) return false;
        float dx = e.getX() - x, dy = e.getY() - y;
        if (Math.abs(dx) < 70 * getResources().getDisplayMetrics().density || Math.abs(dx) < 2 * Math.abs(dy)) return false;
        Runnable r = dx < 0 ? left : right;
        if (r == null) return false;
        done = true;
        post(r);
        return true;
    }
}

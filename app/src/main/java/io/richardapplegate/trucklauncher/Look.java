// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import java.io.File;

/** Theme, color and background of the home page. Used on the main thread only. */
final class Look {
    private Look() { }
    static final String[] THEMES = {"Dark", "Black", "Light"};
    static final String[] COLOR_NAMES = {"Blue", "Teal", "Green", "Yellow", "Orange", "Red", "Pink", "Purple"};
    static final int[] COLORS = {0xFF3D7BF2, 0xFF1698A6, 0xFF2E9E5B, 0xFFF2C230, 0xFFE8742C, 0xFFD93F3F, 0xFFD6479A, 0xFF8257E0};
    static final String[] BACKS = {"Plain", "Night sky", "Sunset", "Forest", "My color", "My photo"};
    static final int PLAIN = 0, MINE = 4, PHOTO = 5;
    private static final int[][] SKIES = {null, {0xFF0B1030, 0xFF2B4C8C, 0xFF141B33}, {0xFF2A1036, 0xFF93404A, 0xFFC27A35}, {0xFF0C1F1A, 0xFF27694F, 0xFF12201C}},
            PALE = {null, {0xFFC3D5F7, 0xFF8FB3EE, 0xFFD8E2F7}, {0xFFE9C6E0, 0xFFF5B49C, 0xFFFADDA8}, {0xFFC2E5CF, 0xFF8CCBA6, 0xFFD6EDDF}};

    static int theme, color, back;
    static boolean light;
    static int bg, panel, line, text, dim, slot, soft, faint, drawer, accent, onAccent, warn, press;
    private static Bitmap photo;

    static { colors(); }

    static File photoFile(Context c) { return new File(c.getFilesDir(), "background.jpg"); }

    static void load(Context c, SharedPreferences p) {
        theme = within(p.getInt("theme", 0), THEMES.length);
        color = within(p.getInt("color", 0), COLORS.length);
        back = within(p.getInt("back", 0), BACKS.length);
        if (photo == null && photoFile(c).exists()) try { photo = BitmapFactory.decodeFile(photoFile(c).getPath()); } catch (RuntimeException | OutOfMemoryError e) { photo = null; }
        if (back == PHOTO && photo == null) back = PLAIN;
        colors();
    }

    /** A new photo was saved. */
    static void forgetPhoto() { photo = null; }

    static boolean hasPhoto() { return photo != null; }

    private static int within(int n, int size) { return n < 0 || n >= size ? 0 : n; }

    private static void colors() {
        light = theme == 2;
        bg = themeBg(theme);
        int solid = light ? 0xFFFFFFFF : theme == 1 ? 0xFF0C0E13 : 0xFF171C27;
        panel = (solid & 0xFFFFFF) | (back == PLAIN ? 0xE6000000 : 0xD0000000);
        line = light ? 0x33000000 : 0x55FFFFFF;
        text = light ? 0xFF12151C : 0xFFFFFFFF;
        dim = light ? 0xFF4F5A69 : 0xFFAAB3C2;
        slot = light ? 0xFFD3DBE6 : theme == 1 ? 0xFF0C0E13 : 0xFF1A2030;
        soft = light ? 0x1F000000 : 0x33FFFFFF;
        faint = light ? 0x12000000 : 0x22FFFFFF;
        drawer = (bg & 0xFFFFFF) | 0xF5000000;
        accent = COLORS[color];
        onAccent = on(accent);
        warn = light ? 0xFFA85400 : 0xFFFFB04A;
        press = light ? 0x33000000 : 0x44FFFFFF;
    }

    static int themeBg(int t) { return t == 2 ? 0xFFE8ECF2 : t == 1 ? 0xFF000000 : 0xFF12151C; }

    /** Dark letters on bright colors, white on the others. */
    static int on(int c) { return (c >> 16 & 255) * 299 + (c >> 8 & 255) * 587 + (c & 255) * 114 > 165_000 ? 0xFF12151C : 0xFFFFFFFF; }

    static int mix(int a, int b, float part) {
        int out = 0xFF;
        for (int s = 16; s >= 0; s -= 8) out = out << 8 | Math.round((a >> s & 255) * (1 - part) + (b >> s & 255) * part);
        return out;
    }

    static Drawable backdrop(int which) {
        if (which == PHOTO && photo != null) return new Photo(photo);
        int[] c = which == MINE ? new int[]{mix(bg, accent, .15f), mix(bg, accent, .6f), mix(bg, accent, .2f)} : which > PLAIN && which < SKIES.length ? (light ? PALE : SKIES)[which] : null;
        if (c == null) return new ColorDrawable(bg);
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR, c);
    }

    /** Fills the space without stretching the picture. */
    private static final class Photo extends Drawable {
        private final Bitmap b;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        Photo(Bitmap b) { this.b = b; }
        @Override public void draw(Canvas c) {
            Rect to = getBounds();
            if (to.isEmpty()) return;
            float s = Math.min(b.getWidth() / (float) to.width(), b.getHeight() / (float) to.height());
            int w = Math.round(to.width() * s), h = Math.round(to.height() * s), x = (b.getWidth() - w) / 2, y = (b.getHeight() - h) / 2;
            c.drawBitmap(b, new Rect(x, y, x + w, y + h), to, paint);
        }
        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }
}

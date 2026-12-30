// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;


import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public class MainActivity extends Activity {
    private static final int DOCK = 5, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT, MATCH = ViewGroup.LayoutParams.MATCH_PARENT;

    private static final class App { String label, pkg, cls; Drawable icon; }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    /** One for the whole app: the stereo may open this page twice, and only one of them could have the adapter. */
    private static final Obd obd = new Obd();
    private static MainActivity front; // the one that is showing
    private final Runnable obdOff = () -> { if (front == null) obd.stop(); };
    private long songLength;
    private SharedPreferences prefs;
    private List<App> apps = new ArrayList<>();
    private Weather weather;
    private boolean weatherBusy;
    private long weatherTry;
    private Location weatherFrom;

    private FrameLayout root;
    private LinearLayout topRow, bottom, dock, card;
    private int barHeight;
    private FrameLayout content;
    private View drawer;
    private final ImageView[] tabs = new ImageView[5];
    private int tab;
    private static final int POWER = 4;
    private static final int[] TAB_ORDER = {0, 1, 2, 3, POWER};
    private final Victron victron = new Victron();
    private TextView clock, topWeather, strip, bigSpeed;
    private FrameLayout mapSlot;
    /** A question, list or settings page is open. */
    static boolean panel;
    private boolean leaving, started, settled, asking, mapPending;
    private AlertDialog dialog;
    private float scale = 1;
    private long mapShownAt = -100000, leftAt, reopenFrom = -100000;
    private int reopened;
    private final Runnable showMap = this::showMap;
    private final Runnable mapWorked = this::mapWorked;

    // Music
    private MediaSessionManager sessions;
    private MediaController player;
    private boolean musicAllowed, seeking;
    private ImageView art, playBtn;
    private TextView title, artist;
    private SeekBar seek;
    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsChanged = this::pickPlayer;
    private final MediaController.Callback playerChanged = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState s) { showMusic(); }
        @Override public void onMetadataChanged(MediaMetadata m) { songLength = length(m); showMusic(); }
        @Override public void onSessionDestroyed() { refreshSessions(); }
    };

    // Truck tab
    private TextView tVolts, tCoolant, tStatus;
    private final TextView[] tTires = new TextView[4];

    private final Runnable ticker = new Runnable() {
        @Override public void run() { tick(); ui.postDelayed(this, 1000); }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        panel = false;
        prefs = getSharedPreferences("home", MODE_PRIVATE);
        sessions = getSystemService(MediaSessionManager.class);
        // Everything shrinks a little on a short screen (for example 768x874), which leaves more room for the map.
        scale = Math.max(0.78f, Math.min(1f, getResources().getConfiguration().screenHeightDp / 850f));
        // Whoever used an older version already has everything set up.
        if (!prefs.contains("setupDone")) prefs.edit().putBoolean("setupDone", prefs.contains("picked") || prefs.contains("asked")).apply();
        Look.load(this, prefs);
        root = new FrameLayout(this);
        setContentView(root);
        buildHome();
        lastWeather();
        loadApps();
        if (setupDone()) askPermissions();
    }

    // ---------- small view helpers ----------
    private int dp(float v) { return Math.round(v * scale * getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(int color, float radius, boolean line) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        if (line) g.setStroke(dp(1), Look.line);
        return g;
    }

    private Drawable press(int color, float radius, boolean line) {
        return new RippleDrawable(ColorStateList.valueOf(Look.press), shape(color, radius, line), shape(0xFFFFFFFF, radius, false));
    }

    private TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(Math.max(13.5f, size * scale));
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private ImageView round(int icon, int color, String label, float size, View.OnClickListener l) {
        ImageView v = new ImageView(this);
        v.setImageResource(icon);
        v.setImageTintList(ColorStateList.valueOf(color == Look.accent ? Look.onAccent : Look.text));
        v.setBackground(press(color, size / 2, color == Look.panel));
        int p = dp(size * 0.26f);
        v.setPadding(p, p, p, p);
        v.setContentDescription(label);
        v.setOnClickListener(l);
        return v;
    }

    private LinearLayout box(boolean vertical) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        l.setGravity(vertical ? Gravity.NO_GRAVITY : Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout.LayoutParams lp(int w, int h, float weight, int margin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(margin, margin, margin, margin);
        return p;
    }

    private TextView button(String s, View.OnClickListener l) {
        TextView b = text(s, 18, Look.onAccent, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(press(Look.accent, 26, false));
        b.setPadding(dp(24), dp(13), dp(24), dp(13));
        b.setOnClickListener(l);
        return b;
    }

    // ---------- map ----------
    // The real Google Maps app (with the driver's own Google account) runs in an Android freeform window that is
    // placed exactly over mapSlot. Needs "Enable freeform windows" in the stereo's developer options, once.

    private boolean windowsAllowed() {
        try {
            return getPackageManager().hasSystemFeature("android.software.freeform_window_management")
                    || Settings.Global.getInt(getContentResolver(), "enable_freeform_support", 0) == 1;
        } catch (RuntimeException e) { return false; }
    }

    /** False only when the page is laid out and leaves too little room for a usable map. */
    private boolean slotFits() {
        return mapSlot == null || mapSlot.getWidth() == 0 || (mapSlot.getWidth() >= dp(200) && mapSlot.getHeight() >= dp(150));
    }

    private boolean canWindow() { return windowsAllowed() && slotFits() && !prefs.getBoolean("windowFailed", false); }

    /** This page is still visible a while after opening the map, so Maps really is in its window. */
    private void mapWorked() {
        mapPending = false;
        if (prefs.getInt("mapTakeovers", 0) != 0) prefs.edit().putInt("mapTakeovers", 0).apply();
    }

    /** Puts Google Maps in its place on the page, or moves it back there. Never covers the page by itself. */
    private void showMap() {
        ui.removeCallbacks(showMap);
        settled = true; // the stereo's own bars can arrive late after power-on, so the first time waits longer
        fillSlot();
        if (panel || !canWindow()) return;
        Intent i = launchIntent(mapApp());
        if (i != null) inWindow(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void showMapSoon() { ui.removeCallbacks(showMap); ui.postDelayed(showMap, settled ? 350 : 2500); }

    private void inWindow(Intent i) {
        int[] at = new int[2];
        mapSlot.getLocationOnScreen(at);
        if (mapSlot.getWidth() == 0) return;
        ActivityOptions o = ActivityOptions.makeBasic();
        o.setLaunchBounds(new Rect(at[0], at[1], at[0] + mapSlot.getWidth(), at[1] + mapSlot.getHeight()));
        // Android ignores this for a window that is already open. Closing it with its X and tapping Show map resets it.
        Bundle b = o.toBundle();
        b.putInt("android.activity.windowingMode", 5); // freeform
        mapShownAt = SystemClock.elapsedRealtime();
        leaving = false;
        mapPending = true;
        ui.removeCallbacks(mapWorked);
        ui.postDelayed(mapWorked, 8000);
        try { startActivity(i, b); } catch (RuntimeException e) {
            mapPending = false;
            note("The stereo could not open " + mapName() + "."); }
    }

    /** The map app chosen in the settings. Google Maps when nothing was chosen or the chosen app is gone. */
    private String mapApp() {
        String p = prefs.getString("map", Maps.GOOGLE);
        return launchIntent(p) == null ? Maps.GOOGLE : p;
    }

    private String mapName() { return appName(mapApp(), "Google Maps"); }

    private String appName(String pkg, String otherwise) {
        if (pkg.equals(Maps.GOOGLE)) return "Google Maps"; // its own label is just "Maps"
        try { return String.valueOf(getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0))); }
        catch (PackageManager.NameNotFoundException e) { return otherwise; }
    }

    private void fullMap() {
        Intent i = launchIntent(mapApp());
        if (i == null) note(mapName() + " is not installed on the stereo."); else open(i);
    }

    /** What is seen behind the map window: help when it can't be shown, or a button when it was closed. */
    private void fillSlot() {
        mapSlot.removeAllViews();
        LinearLayout l = box(true);
        l.setGravity(Gravity.CENTER);
        boolean small = !slotFits(), failed = !small && windowsAllowed() && !canWindow();
        TextView t = text(canWindow() ? mapName() : small ? "This screen is too small for the map window." : failed ? "The map window didn't open. Restart the stereo, then tap Try again."
                : "To show " + mapName() + " here: open Developer options,\nturn on “Enable freeform windows”, then restart the stereo.", 18, Look.dim, false);
        t.setSingleLine(false);
        t.setGravity(Gravity.CENTER);
        l.addView(t, lp(MATCH, WRAP, 0, dp(8)));
        LinearLayout keys = box(false);
        keys.setGravity(Gravity.CENTER);
        if (canWindow()) keys.addView(button("Show map", v -> {
            if (launchIntent(mapApp()) == null) note(mapName() + " is not installed on the stereo."); else showMap();
        }), lp(WRAP, WRAP, 0, dp(5)));
        else {
            if (!small) keys.addView(failed ? button("Try again", v -> { prefs.edit().putBoolean("windowFailed", false).putInt("mapTakeovers", 0).apply(); showMap(); })
                    : button("Developer options", v -> open(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))), lp(WRAP, WRAP, 0, dp(5)));
            keys.addView(button("Open " + mapName(), v -> fullMap()), lp(WRAP, WRAP, 0, dp(5)));
        }
        l.addView(keys);
        mapSlot.addView(l, new FrameLayout.LayoutParams(MATCH, MATCH));
    }












    /** App lists and questions would open behind the map window, so bring this page to the front first. */
    private void panelOpen() {
        panel = true;
        ui.removeCallbacks(showMap);
        if (canWindow()) startActivity(new Intent(this, MainActivity.class).putExtra("panel", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void panelClosed() {
        if (dialog != null || drawer != null || asking) return;
        panel = false;
        if (!leaving) showMapSoon();
    }

    private AlertDialog.Builder builder() { return new AlertDialog.Builder(this, Look.light ? R.style.DialogLight : R.style.DialogDark); }

    private void show(AlertDialog.Builder b) { show(b.create()); }

    /** One question at a time: a second tap replaces the first one instead of leaving it behind the map. */
    private void show(AlertDialog d) {
        closeDialog();
        panelOpen();
        dialog = d;
        d.setOnDismissListener(x -> { if (dialog == d) { dialog = null; refreshHere(); panelClosed(); } });
        d.show();
    }

    private void closeDialog() {
        AlertDialog d = dialog;
        dialog = null;
        if (d != null) d.dismiss();
    }

    private void searchMaps() {
        ask("Where to?", "", InputType.TYPE_CLASS_TEXT, s -> {
            if (!s.isEmpty()) view(s, false);
        });
    }

    private void navigate(String key, String name) {
        String a = prefs.getString(key, "");
        if (a.isEmpty()) askAddress(key, name);
        else view(a, true);
    }

    /** The briefcase button: pick a work place and start directions to it. */
    private void pickWork() {
        List<String> l = new ArrayList<>();
        for (String p : BuildConfig.WORK_PLACES) if (p.contains("|")) l.add(p);
        String own = prefs.getString("work", "");
        if (l.isEmpty()) { navigate("work", "Work"); return; }
        if (!own.isEmpty()) l.add("My saved work address|" + own);
        ArrayAdapter<String> rows = new ArrayAdapter<String>(this, 0, l) {
            @Override public View getView(int i, View old, ViewGroup parent) {
                String[] p = l.get(i).split("\\|", 2);
                LinearLayout v = box(true);
                v.setPadding(dp(24), dp(9), dp(24), dp(9));
                v.addView(text(p[0], 21, Look.text, true));
                v.addView(text(p[1], 16, Look.dim, false));
                return v;
            }
        };
        show(builder().setTitle("Which work place?").setAdapter(rows,
                (d, i) -> view(l.get(i).split("\\|", 2)[1], true)).setNegativeButton("Cancel", null));
    }

    private void askAddress(String key, String name) {
        ask(name + " address (kept only on this stereo)", prefs.getString(key, ""),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS,
                s -> prefs.edit().putString(key, s).apply());
    }

    /** Search and directions open in the map window when it is available. */
    private void view(String place, boolean drive) {
        Intent found = null;
        for (String uri : Maps.links(mapApp(), place, drive)) {
            Intent x = new Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(mapApp()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (x.resolveActivity(getPackageManager()) != null) { found = x; break; }
        }
        if (found == null) { note(mapName() + " can't take an address from another app. Choose another map app in the settings."); return; }
        final Intent i = found;
        if (!canWindow()) { open(i); return; }
        ui.postDelayed(() -> { if (panel) return; ui.removeCallbacks(showMap); inWindow(i); }, 300);
    }

    // ---------- home layout ----------
    private View homePage;

    private boolean setupDone() { return prefs.getBoolean("setupDone", true); }

    /** Draws the home page again in the chosen theme, color and background. */
    private void restyle() {
        Look.load(this, prefs);
        root.removeView(homePage);
        buildHome();
        if (weather != null) topWeather.setText(weather.icon + " " + weather.temp + "°");
        root.requestApplyInsets();
        refreshHere();
    }

    private void buildHome() {
        root.setBackground(Look.backdrop(Look.back));
        root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | (Look.light ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0));
        LinearLayout top = box(false);
        LinearLayout go = box(false);
        go.addView(round(R.drawable.ic_search, Look.panel, "Search the map", 60, v -> searchMaps()), lp(dp(60), dp(60), 0, dp(5)));
        go.addView(round(R.drawable.ic_home, Look.panel, "Drive home", 60, v -> navigate("home", "Home")), lp(dp(60), dp(60), 0, dp(5)));
        go.addView(round(R.drawable.ic_work, Look.panel, "Choose a work place", 60, v -> pickWork()), lp(dp(60), dp(60), 0, dp(5)));
        top.addView(go);
        top.addView(new View(this), lp(0, 1, 1, 0));
        LinearLayout speedBox = box(false);
        speedBox.setBackground(press(Look.panel, 30, true));
        speedBox.setPadding(dp(22), 0, dp(22), 0);
        bigSpeed = text("--", 40, Look.text, true);
        speedBox.addView(bigSpeed);
        speedBox.addView(text(" mph", 16, Look.dim, false));
        speedBox.setOnClickListener(v -> select(1));
        top.addView(speedBox, lp(WRAP, dp(60), 0, dp(5)));
        top.addView(new View(this), lp(0, 1, 1, 0));
        topWeather = text("--°", 20, Look.text, true);
        topWeather.setBackground(press(Look.panel, 26, true));
        topWeather.setPadding(dp(18), dp(12), dp(18), dp(12));
        topWeather.setOnClickListener(v -> select(2));
        top.addView(topWeather, lp(WRAP, WRAP, 0, dp(5)));
        LinearLayout page = box(true);
        page.addView(top, new LinearLayout.LayoutParams(MATCH, WRAP));
        mapSlot = new FrameLayout(this);
        mapSlot.setBackgroundColor(Look.slot);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(MATCH, 0, 1);
        sp.setMargins(dp(11), dp(4), dp(11), dp(4));
        page.addView(mapSlot, sp);
        mapSlot.addOnLayoutChangeListener((v, l, t, rr, b, ol, ot, or, ob) -> {
            if ((rr - l != or - ol || b - t != ob - ot || t != ot) && started) showMapSoon();
        });

        bottom = box(true);
        SwipeBox side = new SwipeBox(this);
        side.left = this::dashboard;
        card = side;
        card.setBackground(shape(Look.panel, 28, true));
        card.setPadding(dp(16), dp(10), dp(16), dp(12));
        LinearLayout bar = box(false);
        int[] icons = {R.drawable.ic_music, R.drawable.ic_car, R.drawable.ic_cloud, R.drawable.ic_wrench, R.drawable.ic_battery};
        String[] names = {"Music", "Truck", "Weather", "Maintenance", "Second battery"};
        for (int i : TAB_ORDER) {
            final int n = i;
            tabs[i] = round(icons[i], 0, names[i], 54, v -> select(n));
            bar.addView(tabs[i], lp(dp(54), dp(54), 0, dp(4)));
        }
        showTabs();
        strip = text("", 16, Look.text, true);
        strip.setGravity(Gravity.CENTER);
        strip.setOnClickListener(v -> select(1));
        bar.addView(strip, lp(0, WRAP, 1, dp(4)));
        card.addView(bar);
        content = new FrameLayout(this);
        card.addView(content, new LinearLayout.LayoutParams(MATCH, dp(108)));
        bottom.addView(card, lp(MATCH, WRAP, 0, dp(5)));

        dock = box(false);
        dock.setBackground(shape(Look.panel, 30, true));
        dock.setPadding(dp(16), dp(6), dp(10), dp(6));
        bottom.addView(dock, lp(MATCH, dp(84), 0, dp(5)));
        page.addView(bottom, new LinearLayout.LayoutParams(MATCH, WRAP));
        homePage = page;
        root.addView(page, 0, new FrameLayout.LayoutParams(MATCH, MATCH));
        fillSlot();
        topRow = top;
        root.setOnApplyWindowInsetsListener((v, in) -> {
            barHeight = in.getSystemWindowInsetTop();
            top.setPadding(in.getSystemWindowInsetLeft() + dp(6), barHeight + dp(4), in.getSystemWindowInsetRight() + dp(6), 0);
            bottom.setPadding(in.getSystemWindowInsetLeft() + dp(6), 0, in.getSystemWindowInsetRight() + dp(6), in.getSystemWindowInsetBottom() + dp(4));
            return in;
        });
        tab = prefs.getInt("tab", 0);
        select(tab);
        fillDock();
    }

    /** Redraws a tab with new data, if it is the one showing. */
    private void refreshTab(int n) { if (tab == n) select(n); }

    private void select(int n) {
        if (n == POWER && !victronHere()) n = 0;
        tab = n;
        prefs.edit().putInt("tab", n).apply();
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setBackground(press(i == n ? Look.accent : 0, 27, false));
            tabs[i].setImageTintList(ColorStateList.valueOf(i == n ? Look.onAccent : Look.text));
        }
        content.removeAllViews();
        art = playBtn = null;
        title = artist = null;
        seek = null;
        tVolts = tCoolant = tStatus = null;
        pBattery = pBatteryNote = pCharger = pChargerNote = null;
        View v = n == 0 ? musicTab() : n == 1 ? truckTab() : n == 2 ? weatherTab() : n == POWER ? powerTab() : careTab();
        content.addView(v, new FrameLayout.LayoutParams(MATCH, MATCH));
        victronListen();
        showPower();
        if (n == 0) showMusic();
        showTruck();
    }

    private void fillDock() {
        if (dock == null) return;
        dock.removeAllViews();
        clock = text("", 24, Look.text, true);
        dock.addView(clock, lp(WRAP, WRAP, 0, dp(4)));
        dock.addView(new View(this), lp(0, 1, 1, 0));
        // On a narrow screen show fewer apps, so "All apps" and "Settings" always fit.
        int fit = Math.max(1, Math.min(DOCK, ((int) (getResources().getConfiguration().screenWidthDp / scale) - 300) / 68));
        for (int i = 0; i < fit; i++) {
            final int n = i;
            App a = apps.isEmpty() ? remembered(prefs.getString("dock" + i, "")) : find(prefs.getString("dock" + i, ""));
            ImageView v = new ImageView(this);
            if (a != null) v.setImageDrawable(a.icon); else { v.setImageResource(R.drawable.ic_apps); v.setImageTintList(ColorStateList.valueOf(Look.text)); v.setAlpha(0.35f); }
            v.setContentDescription(a == null ? "Empty spot, tap to pick an app" : a.label);
            v.setPadding(dp(6), dp(6), dp(6), dp(6));
            v.setBackground(press(0, 16, false));
            v.setOnClickListener(x -> { if (a != null) launch(a); else pickApp("App for this spot", "dock" + n); });
            v.setOnLongClickListener(x -> { pickApp("App for this spot", "dock" + n); return true; });
            dock.addView(v, lp(dp(62), dp(62), 0, dp(3)));
        }
        dock.addView(new View(this), lp(0, 1, 1, 0));
        dock.addView(round(R.drawable.ic_apps, Look.soft, "All apps", 54, v -> openDrawer("Apps", null)), lp(dp(54), dp(54), 0, dp(3)));
        dock.addView(round(R.drawable.ic_tune, 0, "Settings", 54, v -> settings()), lp(dp(54), dp(54), 0, dp(3)));
        showClock();
    }

    // ---------- music ----------
    private View musicTab() {
        LinearLayout all = box(true);
        if (!musicAllowed) {
            LinearLayout row = box(false);
            TextView t = text("To show and control your music, turn on “Truck Home music controls” on the next screen.", 17, Look.text, false);
            t.setSingleLine(false);
            t.setMaxLines(3);
            row.addView(t, lp(0, WRAP, 1, dp(8)));
            row.addView(button("Turn on", v -> open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))), lp(WRAP, WRAP, 0, dp(6)));
            all.setGravity(Gravity.CENTER_VERTICAL);
            all.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
            return all;
        }
        LinearLayout row = box(false);
        art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackgroundColor(0xFF26406F);
        art.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(16)); }
        });
        art.setClipToOutline(true);
        row.addView(art, lp(dp(68), dp(68), 0, dp(3)));
        LinearLayout names = box(true);
        title = text("", 21, Look.text, true);
        artist = text("", 17, Look.dim, false);
        names.addView(title);
        names.addView(artist);
        names.setPadding(dp(14), 0, 0, 0);
        row.addView(names, lp(0, WRAP, 1, 0));
        LinearLayout keys = box(false);
        keys.setGravity(Gravity.CENTER);
        keys.addView(round(R.drawable.ic_prev, Look.soft, "Previous song", 58, v -> { if (player != null) player.getTransportControls().skipToPrevious(); }), lp(dp(58), dp(58), 0, dp(4)));
        playBtn = round(R.drawable.ic_play, Look.accent, "Play or pause", 66, v -> playPause());
        keys.addView(playBtn, lp(dp(66), dp(66), 0, dp(4)));
        keys.addView(round(R.drawable.ic_next, Look.soft, "Next song", 58, v -> { if (player != null) player.getTransportControls().skipToNext(); }), lp(dp(58), dp(58), 0, dp(4)));
        row.addView(keys, lp(WRAP, WRAP, 0, 0));
        row.setOnClickListener(v -> openMusic());
        all.addView(row);
        seek = new SeekBar(this);
        seek.setMax(1000);
        seek.setProgressTintList(ColorStateList.valueOf(Look.accent));
        seek.setThumbTintList(ColorStateList.valueOf(Look.accent));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(Look.dim));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { }
            @Override public void onStartTrackingTouch(SeekBar s) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                seeking = false;
                long d = songLength;
                if (player != null && d > 0) player.getTransportControls().seekTo(d * s.getProgress() / 1000);
            }
        });
        all.addView(seek, new LinearLayout.LayoutParams(MATCH, dp(30)));
        return all;
    }

    private void refreshSessions() {
        boolean ok;
        try {
            ComponentName me = new ComponentName(this, MusicAccess.class);
            sessions.removeOnActiveSessionsChangedListener(sessionsChanged);
            sessions.addOnActiveSessionsChangedListener(sessionsChanged, me);
            List<MediaController> l = sessions.getActiveSessions(me);
            ok = true;
            pickPlayer(l);
        } catch (SecurityException e) {
            ok = false;
            pickPlayer(null);
        }
        if (ok != musicAllowed) { musicAllowed = ok; refreshTab(0); }
    }

    private void pickPlayer(List<MediaController> l) {
        MediaController best = null;
        if (l != null) for (MediaController c : l) if (best == null || (playing(c) && !playing(best))) best = c;
        if (player != null) player.unregisterCallback(playerChanged);
        player = best;
        if (player != null) player.registerCallback(playerChanged, ui);
        songLength = player == null ? 0 : length(player.getMetadata());
        showMusic();
    }

    private static boolean playing(MediaController c) {
        PlaybackState s = c == null ? null : c.getPlaybackState();
        return s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING);
    }

    /** Kept in songLength, because asking the player each second would copy the album art each time. */
    private static long length(MediaMetadata m) { return m == null ? 0 : m.getLong(MediaMetadata.METADATA_KEY_DURATION); }

    private void showMusic() {
        if (title == null) return;
        MediaMetadata m = player == null ? null : player.getMetadata();
        CharSequence t = m == null ? null : m.getText(MediaMetadata.METADATA_KEY_TITLE);
        CharSequence a = m == null ? null : m.getText(MediaMetadata.METADATA_KEY_ARTIST);
        title.setText(TextUtils.isEmpty(t) ? "Nothing playing" : t);
        artist.setText(TextUtils.isEmpty(t) ? "Press play to open your music app" : a);
        Bitmap b = m == null ? null : m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null && m != null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        int p = b == null ? dp(26) : 0;
        art.setPadding(p, p, p, p);
        if (b != null) art.setImageBitmap(b); else art.setImageResource(R.drawable.ic_music);
        playBtn.setImageResource(playing(player) ? R.drawable.ic_pause : R.drawable.ic_play);
        showSeek();
    }

    private void showSeek() {
        if (seek == null || seeking) return;
        long d = songLength;
        PlaybackState s = player == null ? null : player.getPlaybackState();
        seek.setEnabled(d > 0);
        if (d <= 0 || s == null) { seek.setProgress(0); return; }
        long pos = s.getPosition();
        if (playing(player)) pos += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
        seek.setProgress((int) Math.max(0, Math.min(1000, pos * 1000 / d)));
    }

    private void playPause() {
        if (player == null) { openMusic(); return; }
        if (playing(player)) player.getTransportControls().pause(); else player.getTransportControls().play();
    }

    private void openMusic() {
        if (player != null && launchIntent(player.getPackageName()) != null) launchPackage(player.getPackageName());
        else openPicked("music", "Your music app");
    }

    // ---------- second battery ----------
    private TextView pBattery, pBatteryNote, pCharger, pChargerNote;

    private boolean victronHere() { return saved(Victron.BATTERY_KEY) || saved(Victron.CHARGER_KEY) || launchIntent(Victron.APP) != null; }

    private void showTabs() {
        tabs[POWER].setVisibility(victronHere() ? View.VISIBLE : View.GONE);
    }

    /** Listens only while this tab is showing, so the OBDLink has Bluetooth to itself otherwise. */
    private final Runnable victronOff = victron::stop;

    private void victronListen() {
        ui.removeCallbacks(victronOff);
        victron.keys(prefs.getString(Victron.BATTERY_KEY, ""), prefs.getString(Victron.CHARGER_KEY, ""));
        if (started && tab == POWER) victron.start(); else ui.postDelayed(victronOff, 30_000); // Android limits how often listening may start
    }

    private View powerTab() {
        LinearLayout row = box(false);
        TextView[] a = powerCard(row, "Second battery", Victron.BATTERY_KEY), b = powerCard(row, "Truck charger", Victron.CHARGER_KEY);
        pBattery = a[0];
        pBatteryNote = a[1];
        pCharger = b[0];
        pChargerNote = b[1];
        return row;
    }

    private TextView[] powerCard(LinearLayout row, String name, String key) {
        LinearLayout c = box(true);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setBackground(press(Look.faint, 18, false));
        c.setPadding(dp(16), dp(2), dp(10), dp(2));
        c.addView(text(name, 15, Look.dim, false));
        TextView big = text("--", 27, Look.text, true), small = text("", 16, Look.dim, false);
        c.addView(big);
        c.addView(small);
        c.setOnClickListener(v -> { if (saved(key)) launchPackage(Victron.APP); else settings("victron"); });
        row.addView(c, lp(0, MATCH, 1, dp(5)));
        return new TextView[]{big, small};
    }

    private void showPower() {
        if (tab != POWER || pBattery == null) return;
        victron.start(); // again if Bluetooth was off before
        Victron.Reading b = victron.battery(), c = victron.charger();
        pBattery.setText(b == null ? "--" : Victron.number(b.percent, "%.0f%%") + "  ·  " + Victron.number(b.volts, "%.2f V"));
        pBattery.setTextColor(b != null && (b.alarm != 0 || b.percent < 20) ? Look.warn : Look.text);
        pBatteryNote.setText(b != null ? (b.alarm != 0 ? "Alarm · " : "") + Victron.flow(b) : powerNote(Victron.BATTERY_KEY, victron.wrongBattery));
        pCharger.setText(c == null ? "--" : Victron.state(c));
        pCharger.setTextColor(c != null && Victron.state(c).startsWith("Fault") ? Look.warn : Look.text);
        pChargerNote.setText(c != null ? "Out " + Victron.number(c.volts, "%.2f V") + "  ·  In " + Victron.number(c.input, "%.2f V") : powerNote(Victron.CHARGER_KEY, victron.wrongCharger));
    }

    private String powerNote(String key, boolean wrong) {
        return !saved(key) ? "Tap to set up" : wrong ? "The key does not fit" : !victron.problem.isEmpty() ? victron.problem : "Listening…";
    }

    private void victronKey(String key, String device) {
        AlertDialog.Builder b = builder().setTitle(device).setMessage("1. Tap Open VictronConnect and open this device.\n2. Tap the gear, then the three dots, then Product info.\n3. Switch on Instant readout via Bluetooth.\n4. Tap Show next to the encryption data and copy the encryption key.\n5. Come back here and tap Paste key.\n\nThe key stays on this stereo. It only allows reading.")
                .setNegativeButton("Open VictronConnect", (d, i) -> launchPackage(Victron.APP)).setPositiveButton("Paste key", (d, i) -> pasteVictronKey(key));
        if (saved(key)) b.setNeutralButton("Remove", (d, i) -> { prefs.edit().remove(key).apply(); victronListen(); refreshHere(); }); else b.setNeutralButton("Cancel", null);
        show(b);
    }

    private void pasteVictronKey(String key) {
        android.content.ClipboardManager m = getSystemService(android.content.ClipboardManager.class);
        android.content.ClipData c = m.getPrimaryClip();
        String k = c == null || c.getItemCount() == 0 ? "" : String.valueOf(c.getItemAt(0).coerceToText(this)).replaceAll("\\s", "");
        if (!Victron.looksLikeKey(k)) { ui.post(() -> note("No encryption key was copied. It has 32 letters and numbers. Copy it in VictronConnect, then come back and tap Paste key.")); return; }
        String other = key.equals(Victron.BATTERY_KEY) ? Victron.CHARGER_KEY : Victron.BATTERY_KEY;
        if (k.equalsIgnoreCase(prefs.getString(other, ""))) { ui.post(() -> note("That is the key of the other device. Each device has its own key.")); return; }
        prefs.edit().putString(key, k).apply();
        m.clearPrimaryClip();
        victronListen();
        refreshHere();
        ui.post(() -> note("Saved. Look at the battery tab next to the wrench. The values can take about 20 seconds."));
    }

    // ---------- truck ----------
    private View truckTab() {
        LinearLayout all = box(true);
        LinearLayout a = box(false);
        tVolts = tile(a, "Battery");
        tCoolant = tile(a, "Coolant");
        tires(a);
        a.setOnClickListener(v -> dashboard());
        a.addView(round(R.drawable.ic_next, Look.soft, "Open the dashboard", 54, v -> dashboard()), lp(dp(54), dp(54), 0, dp(4)));
        all.addView(a, new LinearLayout.LayoutParams(MATCH, 0, 1));
        tStatus = text("", 16, Look.dim, false);
        tStatus.setPadding(dp(8), dp(2), dp(8), dp(2));
        tStatus.setOnClickListener(v -> pickObd());
        all.addView(tStatus);
        return all;
    }

    private String tiresKept = "";

    private void keepTires(String now) {
        if (now.contains("--") || now.equals(tiresKept)) return;
        tiresKept = now;
        prefs.edit().putString("tires", now).putLong("tiresAt", System.currentTimeMillis()).apply();
    }

    /** From the last day, or null. */
    private String[] lastTires() {
        String[] t = prefs.getString("tires", "").split(",");
        long age = System.currentTimeMillis() - prefs.getLong("tiresAt", 0);
        return t.length == 4 && age >= 0 && age < 24 * 3600_000L ? t : null;
    }

    /** Four small numbers around a truck, seen from above like on the truck's own display. */
    private void tires(LinearLayout row) {
        LinearLayout t = box(false);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setBackground(shape(Look.faint, 18, false));
        t.setPadding(dp(14), dp(2), dp(10), dp(2));
        t.addView(text("Tires\npsi", 15, Look.dim, false));
        for (int side = 0; side < 2; side++) {
            LinearLayout c = box(true);
            c.setGravity(Gravity.CENTER);
            for (int i = side; i < 4; i += 2) { // front left, front right, rear left, rear right
                TextView v = tTires[i] = text("--", 22, Look.text, true);
                v.setGravity(side == 0 ? Gravity.END : Gravity.START);
                v.setPadding(dp(12), 0, dp(12), 0);
                v.setIncludeFontPadding(false);
                v.setContentDescription(Dash.NAMES[Dash.TIRES + i]);
                c.addView(v, lp(MATCH, WRAP, 0, dp(1)));
            }
            t.addView(c, lp(0, MATCH, 1, 0));
            if (side == 0) {
                View truck = new View(this);
                android.graphics.drawable.Drawable d = getDrawable(R.drawable.truck_top).mutate();
                d.setTint(Look.dim);
                truck.setBackground(d);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(24), dp(50));
                p.gravity = Gravity.CENTER_VERTICAL;
                t.addView(truck, p);
            }
        }
        row.addView(t, lp(0, MATCH, 1.7f, dp(5)));
    }

    private TextView tile(LinearLayout row, String name) {
        LinearLayout t = box(true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setBackground(shape(Look.faint, 18, false));
        t.setPadding(dp(14), dp(2), dp(8), dp(2));
        t.addView(text(name, 15, Look.dim, false));
        TextView v = text("--", 25, Look.text, true);
        t.addView(v);
        row.addView(t, lp(0, MATCH, 1, dp(5)));
        return v;
    }

    private void showTruck() {
        int mph = obd.speedMph();
        if (mph == Obd.NONE) {
            Location l = DriveService.last;
            if (l != null && l.hasSpeed() && SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos() < 5_000_000_000L)
                mph = (int) Math.round(l.getSpeed() * 2.236936);
        }
        String speed = mph == Obd.NONE ? "--" : String.valueOf(mph);
        String volts = Double.isNaN(obd.volts()) ? "--" : String.format(Locale.US, "%.1f V", obd.volts());
        String cool = obd.coolantF() == Obd.NONE ? "--" : obd.coolantF() + " °F";
        String fuel = obd.fuelPct() == Obd.NONE ? "--" : obd.fuelPct() + "%";
        bigSpeed.setText(speed);
        boolean set = !prefs.getString("obd", "").isEmpty();
        strip.setText(set ? volts + "  ·  " + cool + "  ·  " + fuel : "Connect OBDLink");
        if (tVolts == null) return;
        long now = SystemClock.elapsedRealtime();
        if (started) Obd.tiresUntil = now + 3000;
        String[] tires = new String[4], old = lastTires();
        for (int i = 0; i < 4; i++) {
            tires[i] = Obd.dash.text(Dash.TIRES + i, now).replace(" psi", "");
            boolean known = !tires[i].equals("--"), past = !known && old != null; // the last ones in gray until the truck tells new ones
            tTires[i].setText(past ? old[i] : tires[i]);
            tTires[i].setTextColor(Obd.dash.warn(Dash.TIRES + i, now) ? Look.warn : past ? Look.dim : Look.text);
        }
        keepTires(String.join(",", tires));
        tVolts.setText(volts);
        tCoolant.setText(cool);
        tStatus.setText(set ? "OBDLink: " + obd.status : "OBDLink not chosen. Tap here to pick it.");
    }

    @SuppressLint("MissingPermission")
    private void pickObd() {
        if (Build.VERSION.SDK_INT >= 31 && !has(Manifest.permission.BLUETOOTH_CONNECT)) {
            // After two refusals Android stops asking, so go to the app's own settings page.
            if (prefs.getBoolean("asked", false) && !shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT))
                open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            else askPermissions();
            return;
        }
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        List<BluetoothDevice> l = bt == null || !bt.isEnabled() ? new ArrayList<>() : new ArrayList<>(bt.getBondedDevices());
        if (l.isEmpty()) { note("Turn on Bluetooth and pair the OBDLink in the stereo's settings first."); return; }
        String[] names = new String[l.size() + 1];
        for (int i = 0; i < l.size(); i++) names[i] = l.get(i).getName() == null ? l.get(i).getAddress() : l.get(i).getName();
        names[l.size()] = "Off";
        show(builder().setTitle("Pick your OBDLink").setItems(names, (d, i) -> {
            obd.stop();
            prefs.edit().putString("obd", i == l.size() ? "" : l.get(i).getAddress()).apply();
            startObd();
        }));
    }


    private void startObd() {
        String a = prefs.getString("obd", "");
        if (!a.isEmpty()) obd.start(a);
    }

    // ---------- dashboard page ----------
    private static final int[] DASH_BIG = {Dash.RPM, Dash.TRANS, Dash.COOLANT, Dash.VOLTS};
    private final TextView[] dashText = new TextView[Dash.COUNT];
    private TextView dashStatus, dashCodes;
    private View dashTires;

    private void dashboard() {
        if (!setupDone() || panel && drawer != herePage) return;
        java.util.Arrays.fill(dashText, null);
        SwipeBox l = new SwipeBox(this);
        l.right = this::closeMenu;
        dashStatus = text("", 17, Look.dim, false);
        dashStatus.setPadding(dp(8), 0, dp(8), dp(2));
        dashStatus.setOnClickListener(v -> pickObd());
        l.addView(dashStatus);
        java.util.List<Integer> big = new ArrayList<>();
        for (int i = 0; i < DASH_BIG.length; i++) { int w = prefs.getInt("dash" + i, DASH_BIG[i]); big.add(w < 0 || w >= Dash.COUNT || big.contains(w) ? DASH_BIG[i] : w); }
        LinearLayout row = null;
        for (int i = 0; i < big.size(); i++) {
            if (i % 2 == 0) l.addView(row = box(false), lp(MATCH, WRAP, 0, 0));
            int n = i;
            dashTile(row, big.get(i), 46, 118).setOnClickListener(v -> pickDash(n, big));
        }
        int k = 0;
        for (int w = 0; w < Dash.TIRES; w++) {
            if (big.contains(w)) continue;
            if (k++ % 3 == 0) l.addView(row = box(false), lp(MATCH, WRAP, 0, 0));
            dashTile(row, w, 24, 76);
        }
        while (k++ % 3 != 0) row.addView(new View(this), lp(0, dp(1), 1, dp(4)));
        LinearLayout tires = box(false);
        for (int w = Dash.TIRES; w < Dash.COUNT; w++) if (!big.contains(w)) dashTile(tires, w, 24, 76);
        dashTires = tires;
        l.addView(tires, lp(MATCH, WRAP, 0, 0));
        LinearLayout c = box(true);
        c.setBackground(shape(Look.faint, 18, false));
        c.setPadding(dp(16), dp(10), dp(16), dp(12));
        c.addView(text("Trouble codes, engine computer", 15, Look.dim, false));
        dashCodes = text("", 19, Look.text, false);
        dashCodes.setSingleLine(false);
        c.addView(dashCodes);
        l.addView(c, lp(MATCH, WRAP, 0, dp(4)));
        about(l, "Tap a big number to show another one there. Swipe right to go back. This page only reads.");
        menuPage("dash", menuHead("Dashboard", null), l, null, this::dashboard, null);
        ui.removeCallbacks(dashLoop);
        dashLoop.run();
    }

    private View dashTile(LinearLayout row, int what, int size, int height) {
        LinearLayout t = box(true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setBackground(size > 30 ? press(Look.faint, 18, false) : shape(Look.faint, 18, false));
        t.setPadding(dp(14), dp(2), dp(8), dp(2));
        t.addView(text(Dash.NAMES[what], size > 30 ? 17 : 14, Look.dim, false));
        t.addView(dashText[what] = text("--", size, Look.text, true));
        row.addView(t, lp(0, dp(height), 1, dp(4)));
        return t;
    }

    private void pickDash(int place, java.util.List<Integer> big) {
        show(builder().setTitle("What to show here").setItems(Dash.NAMES, (d, w) -> {
            SharedPreferences.Editor e = prefs.edit();
            int other = big.indexOf(w); // already big: the two change places
            for (int i = 0; i < big.size(); i++) e.putInt("dash" + i, i == place ? w : i == other ? big.get(place) : big.get(i));
            e.apply();
        }));
    }

    /** Runs only while the page is open. The extra questions stop by themselves two seconds later. */
    private final Runnable dashLoop = new Runnable() {
        @Override public void run() {
            ui.removeCallbacks(this);
            if (!started || !hereKey.equals("dash") || drawer == null || drawer != herePage) { Obd.dashUntil = 0; return; }
            long now = SystemClock.elapsedRealtime();
            Obd.dashUntil = now + 2000;
            for (int w = 0; w < Dash.COUNT; w++) if (dashText[w] != null) {
                dashText[w].setText(Obd.dash.text(w, now));
                dashText[w].setTextColor(Obd.dash.warn(w, now) ? Look.warn : Look.text);
            }
            dashStatus.setText(prefs.getString("obd", "").isEmpty() ? "OBDLink not chosen. Tap here to pick it." : "OBDLink: " + obd.status);
            dashTires.setVisibility(Obd.dash.tiresKnown() ? View.VISIBLE : View.GONE);
            List<String> codes = Obd.dash.codeLines(now);
            dashCodes.setText(!codes.isEmpty() ? String.join("\n", codes) : Obd.dash.codesKnown(now) ? "None" : "Not read yet");
            dashCodes.setTextColor(codes.isEmpty() ? Look.text : Look.warn);
            ui.postDelayed(this, 400);
        }
    };

    // ---------- weather ----------
    private View weatherTab() {
        LinearLayout all = box(true);
        all.setGravity(Gravity.CENTER_VERTICAL);
        Weather w = weather;
        if (w == null) {
            all.addView(text(DriveService.last == null ? "Waiting for your location…" : "Getting the weather…", 18, Look.dim, false));
            return all;
        }
        LinearLayout row = box(false);
        LinearLayout now = box(true);
        LinearLayout head = box(false);
        head.addView(text(w.icon + " " + w.temp + "°", 30, Look.text, true));
        TextView place = text(w.place, 18, Look.text, true);
        place.setMaxWidth(dp(150));
        place.setPadding(dp(10), 0, 0, 0);
        head.addView(place);
        now.addView(head);
        now.addView(text(w.text, 16, Look.text, false));
        now.addView(text("H " + w.high + "° · L " + w.low + "° · Rain " + w.rain + "%", 14, Look.dim, false));
        row.addView(now, lp(WRAP, WRAP, 0, dp(6)));
        LinearLayout hours = box(false);
        for (int i = 0; i < Math.min(6, w.count); i++) {
            LinearLayout h = box(true);
            h.setGravity(Gravity.CENTER);
            for (TextView t : new TextView[]{text(w.hours[i], 14, Look.dim, false), text(w.icons[i], 20, Look.text, false), text(w.temps[i] + "°", 17, Look.text, true)}) {
                t.setGravity(Gravity.CENTER);
                h.addView(t, new LinearLayout.LayoutParams(MATCH, WRAP));
            }
            hours.addView(h, lp(0, WRAP, 1, 0));
        }
        hours.setBackground(shape(Look.faint, 18, false));
        hours.setPadding(dp(4), dp(6), dp(4), dp(6));
        row.addView(hours, lp(0, WRAP, 1, dp(4)));
        all.addView(row);
        return all;
    }

    /** Every 20 minutes, or after 10 miles of driving but not more often than every 5 minutes. */
    private boolean weatherDue(Location l, long now) {
        if (weather == null || now - weather.at >= 20 * 60_000) return true;
        return now - weather.at >= 5 * 60_000 && weatherFrom != null && weatherFrom.distanceTo(l) > 16_000;
    }

    /** Town name from Android's own place lookup (Google on most stereos), with the position rounded to about 1 km. */
    private String placeName(Location l) {
        try {
            List<Address> a = new Geocoder(this, Locale.US).getFromLocation(Math.round(l.getLatitude() * 100) / 100.0, Math.round(l.getLongitude() * 100) / 100.0, 1);
            if (a == null || a.isEmpty()) return "";
            for (String s : new String[]{a.get(0).getLocality(), a.get(0).getSubLocality(), a.get(0).getSubAdminArea()}) if (s != null && !s.isEmpty()) return s;
        } catch (Exception ignored) { }
        return "";
    }

    private java.io.File weatherFile() { return new java.io.File(getCacheDir(), "weather.json"); }

    /** The last forecast at once after a start, until a new one is here. */
    private void lastWeather() {
        double[] at = new double[2];
        Weather w = Weather.load(weatherFile(), System.currentTimeMillis(), 2 * 3600_000L, at);
        if (w == null) return;
        weather = w;
        weatherFrom = new Location("saved");
        weatherFrom.setLatitude(at[0]);
        weatherFrom.setLongitude(at[1]);
        topWeather.setText(w.icon + " " + w.temp + "°");
        refreshTab(2);
    }

    private void refreshWeather() {
        Location l = DriveService.last;
        long now = System.currentTimeMillis();
        if (weather != null && now - weather.at > 2 * 3600_000L) { weather = null; topWeather.setText("--°"); refreshTab(2); }
        if (l == null || weatherBusy || now - weatherTry < 60_000 || !weatherDue(l, now)) return;
        weatherBusy = true;
        weatherTry = now;
        io.execute(() -> {
            Weather w = null;
            try { w = Weather.fetch(l.getLatitude(), l.getLongitude()); } catch (Exception ignored) { }
            if (w != null) { w.place = placeName(l); w.save(weatherFile(), l.getLatitude(), l.getLongitude()); }
            final Weather got = w;
            ui.post(() -> {
                weatherBusy = false;
                if (got == null || isDestroyed()) return;
                weather = got;
                weatherFrom = l;
                topWeather.setText(got.icon + " " + got.temp + "°");
                refreshTab(2);
            });
        });
    }

    // ---------- maintenance ----------
    private double odometer() { return prefs.getFloat("odo", 0) + (double) prefs.getFloat("driven", 0); }

    private View careTab() {
        LinearLayout all = box(true);
        all.setGravity(Gravity.CENTER_VERTICAL);
        float last = prefs.getFloat("oilLast", 0), every = prefs.getFloat("oilEvery", 5000);
        double odo = odometer();
        LinearLayout head = box(false);
        head.addView(text("Oil change", 20, Look.text, true), lp(WRAP, WRAP, 0, dp(3)));
        double left = Odo.left(odo, last, every);
        String s = odo <= 0 ? "Set your odometer" : last <= 0 ? "Set the last change" : left > 0 ? miles(left) + " left" : "Due now (" + miles(-left) + " over)";
        TextView next = text((last > 0 ? "Next " + miles(last + every) : "") + (last > 0 && odo > 0 ? "  ·  " : "") + (odo > 0 ? "Now about " + miles(odo) : ""), 15, Look.dim, false);
        next.setGravity(Gravity.CENTER);
        head.addView(next, lp(0, WRAP, 1, dp(3)));
        head.addView(text(s, 18, odo > 0 && last > 0 && left < 300 ? Look.warn : Look.text, true), lp(WRAP, WRAP, 0, dp(4)));
        all.addView(head);
        ProgressBar p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(1000);
        p.setProgressTintList(ColorStateList.valueOf(Look.accent));
        p.setProgressBackgroundTintList(ColorStateList.valueOf(Look.dim));
        p.setProgress(odo <= 0 || last <= 0 ? 0 : Math.round(Odo.used(odo, last, every) * 1000));
        all.addView(p, lp(MATCH, dp(8), 0, dp(3)));
        LinearLayout keys = box(false);
        keys.addView(button("Set odometer", v -> setOdometer()), lp(0, WRAP, 1, dp(5)));
        keys.addView(button("Oil change done", v -> oilDone()), lp(0, WRAP, 1, dp(5)));
        all.addView(keys);
        return all;
    }



    private static String miles(double m) { return String.format(Locale.US, "%,.0f mi", m); }

    private void askNumber(String q, double now, Consumer<Float> done) {
        ask(q, now > 0 ? String.format(Locale.US, "%.0f", now) : "", InputType.TYPE_CLASS_NUMBER, s -> {
            try {
                float f = Float.parseFloat(s);
                if (f > 0 && f < 2_000_000) { done.accept(f); if (here == null) select(3); else refreshTab(3); }
            } catch (NumberFormatException ignored) { }
        });
    }

    private void setOdometer() {
        askNumber("Miles on your dashboard", odometer(), f -> prefs.edit().putFloat("odo", f).putFloat("driven", 0).apply());
    }

    private void oilDone() {
        askNumber("Oil just changed: miles on your dashboard now", odometer(),
                f -> prefs.edit().putFloat("oilLast", f).putFloat("odo", f).putFloat("driven", 0).apply());
    }

    // ---------- apps ----------
    private void loadApps() {
        io.execute(() -> {
            PackageManager pm = getPackageManager();
            List<App> l = new ArrayList<>();
            try { for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
                if (r.activityInfo.packageName.equals(getPackageName())) continue;
                App a = new App();
                a.label = String.valueOf(r.loadLabel(pm));
                a.pkg = r.activityInfo.packageName;
                a.cls = r.activityInfo.name;
                a.icon = r.loadIcon(pm);
                l.add(a);
            } } catch (RuntimeException e) { return; } // keep the old list, never crash the home screen
            l.sort((x, y) -> x.label.compareToIgnoreCase(y.label));
            ui.post(() -> {
                if (isDestroyed()) return;
                apps = l;
                keepIcons();
                firstPicks();
                fillDock();
                showTabs();
                refreshHere();
            });
        });
    }

    private java.io.File iconFile(String id) { return new java.io.File(getCacheDir(), "icon-" + Integer.toHexString(id.hashCode()) + ".png"); }

    /** Reading all apps takes a moment after a start, so the pictures of the bottom row are kept. */
    private App remembered(String id) {
        int cut = id.indexOf('/');
        Bitmap b = cut < 1 ? null : android.graphics.BitmapFactory.decodeFile(iconFile(id).getPath());
        if (b == null) return null;
        App a = new App();
        a.label = "App";
        a.pkg = id.substring(0, cut);
        a.cls = id.substring(cut + 1);
        a.icon = new android.graphics.drawable.BitmapDrawable(getResources(), b);
        return a;
    }

    private static final java.util.Set<String> keptIcons = new java.util.HashSet<>();

    private void keepIcons() {
        for (int i = 0; i < DOCK; i++) {
            App a = find(prefs.getString("dock" + i, ""));
            if (a == null || !keptIcons.add(id(a))) continue; // once after each start, so a new picture is noticed too
            Bitmap b = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888);
            Drawable d = a.icon.getConstantState() == null ? a.icon : a.icon.getConstantState().newDrawable(getResources());
            d.setBounds(0, 0, 144, 144);
            d.draw(new android.graphics.Canvas(b));
            java.io.File f = iconFile(id(a)), fresh = new java.io.File(f.getPath() + ".new");
            io.execute(() -> {
                try (java.io.FileOutputStream o = new java.io.FileOutputStream(fresh)) { if (!b.compress(Bitmap.CompressFormat.PNG, 100, o)) return; }
                catch (java.io.IOException e) { return; }
                if (!fresh.renameTo(f)) fresh.delete();
            });
        }
    }

    /** First run: fill the dock and the music button with likely apps. All can be changed. */
    private void firstPicks() {
        if (prefs.getBoolean("picked", false) || apps.isEmpty()) return;
        SharedPreferences.Editor e = prefs.edit().putBoolean("picked", true);
        String[] want = {"YT Music|YouTube Music", "Bluetooth", "Maps", "Chrome", "CAM|Camera"};
        for (int i = 0; i < DOCK; i++) { App a = byLabel(want[i]); if (a != null) e.putString("dock" + i, id(a)); }
        App music = byLabel("YT Music|YouTube Music|Spotify");
        if (music != null) e.putString("music", id(music));
        e.apply();
    }

    private App byLabel(String names) {
        for (String n : names.split("\\|")) for (App a : apps) if (a.label.equalsIgnoreCase(n)) return a;
        return null;
    }

    private static String id(App a) { return a.pkg + "/" + a.cls; }
    private App find(String id) { for (App a : apps) if (id(a).equals(id)) return a; return null; }

    private void openPicked(String key, String ask) {
        App a = find(prefs.getString(key, ""));
        if (a != null) launch(a); else pickApp(ask, key);
    }

    private void pickApp(String t, String key) {
        openDrawer(t, a -> { prefs.edit().putString(key, id(a)).apply(); fillDock(); });
    }

    private void openDrawer(String name, Consumer<App> pick) {
        if (drawer != null) root.removeView(drawer);
        panelOpen();
        LinearLayout d = box(true);
        d.setBackgroundColor(Look.drawer);
        d.setClickable(true);
        WindowInsets in = root.getRootWindowInsets();
        d.setPadding(dp(16), (in == null ? 0 : in.getSystemWindowInsetTop()) + dp(12), dp(16), in == null ? 0 : in.getSystemWindowInsetBottom());
        LinearLayout head = box(false);
        head.addView(text(name, 26, Look.text, true), lp(0, WRAP, 1, dp(8)));
        head.addView(round(R.drawable.ic_close, Look.soft, "Close", 60, v -> closeDrawer()), lp(dp(60), dp(60), 0, dp(4)));
        d.addView(head);
        GridView g = new GridView(this);
        g.setNumColumns(GridView.AUTO_FIT);
        g.setColumnWidth(dp(132));
        g.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        g.setVerticalSpacing(dp(10));
        final List<App> list = apps;
        g.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return list.size(); }
            @Override public Object getItem(int i) { return list.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View old, ViewGroup parent) {
                LinearLayout c = (LinearLayout) old;
                if (c == null) {
                    c = box(true);
                    c.setGravity(Gravity.CENTER_HORIZONTAL);
                    c.setPadding(dp(4), dp(10), dp(4), dp(10));
                    c.addView(new ImageView(MainActivity.this), new LinearLayout.LayoutParams(dp(68), dp(68)));
                    TextView t = text("", 16, Look.text, false);
                    t.setGravity(Gravity.CENTER);
                    t.setPadding(0, dp(6), 0, 0);
                    c.addView(t, new LinearLayout.LayoutParams(MATCH, WRAP));
                }
                ((ImageView) c.getChildAt(0)).setImageDrawable(list.get(i).icon);
                ((TextView) c.getChildAt(1)).setText(list.get(i).label);
                return c;
            }
        });
        g.setOnItemClickListener((p, v, i, x) -> { leaving = pick == null; if (pick != null) pick.accept(list.get(i)); closeDrawer(); if (pick == null) launch(list.get(i)); });
        if (pick == null) g.setOnItemLongClickListener((p, v, i, x) -> {
            open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + list.get(i).pkg)));
            return true;
        });
        d.addView(g, new LinearLayout.LayoutParams(MATCH, 0, 1));
        drawer = d;
        root.addView(d, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    private boolean closeDrawer() {
        if (drawer == null) return false;
        boolean step = drawer != herePage && here != null; // a list opened from the settings: go back there
        root.removeView(drawer);
        drawer = null;
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        if (step) { here.run(); return true; }
        leaveMenu();
        panelClosed();
        return true;
    }

    private void launch(App a) {
        open(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(a.pkg, a.cls)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
    }

    private Intent launchIntent(String pkg) { return getPackageManager().getLaunchIntentForPackage(pkg); }

    private void launchPackage(String pkg) {
        Intent i = launchIntent(pkg);
        if (i == null) note("That app is not installed on the stereo."); else open(i);
    }

    private void open(Intent i) {
        leaving = true;
        leftAt = SystemClock.elapsedRealtime();
        ui.removeCallbacks(showMap);
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (ActivityNotFoundException | SecurityException e) { leaving = false; note("The stereo could not open that."); }
    }

    // ---------- settings and dialogs ----------
    // Settings and the first setup share the same parts, so each choice looks the same in both places.
    private Runnable here, up; // draws the page that is open now; goes one page back
    private View herePage;
    private String hereKey = "";
    private android.widget.ScrollView hereScroll;

    private void refreshHere() { if (here != null && drawer != null && drawer == herePage) here.run(); }

    private void leaveMenu() { Obd.dashUntil = 0; here = up = null; hereKey = ""; hereScroll = null; if (drawer != herePage) herePage = null; }

    private void menuPage(String key, View head, View body, View foot, Runnable self, Runnable back) {
        int y = key.equals(hereKey) && hereScroll != null ? hereScroll.getScrollY() : 0;
        if (!panel) panelOpen();
        if (drawer != null) root.removeView(drawer);
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout all = box(true);
        all.setBackgroundColor(Look.bg);
        all.setClickable(true);
        all.addView(head, new LinearLayout.LayoutParams(MATCH, WRAP));
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.setScrollbarFadingEnabled(false);
        scroll.addView(body, new FrameLayout.LayoutParams(MATCH, WRAP));
        all.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        if (foot != null) all.addView(foot, new LinearLayout.LayoutParams(MATCH, WRAP));
        View.OnApplyWindowInsetsListener edges = (v, in) -> {
            v.setPadding(in.getSystemWindowInsetLeft() + dp(14), in.getSystemWindowInsetTop() + dp(8), in.getSystemWindowInsetRight() + dp(14), in.getSystemWindowInsetBottom() + dp(6));
            return in;
        };
        WindowInsets now = root.getRootWindowInsets();
        if (now != null) edges.onApplyWindowInsets(all, now);
        all.setOnApplyWindowInsetsListener(edges);
        if (y > 0) scroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int rr, int b, int ol, int ot, int or, int ob) { v.removeOnLayoutChangeListener(this); v.scrollTo(0, y); }
        });
        here = self;
        up = back;
        hereKey = key;
        hereScroll = scroll;
        herePage = drawer = all;
        root.addView(all, new FrameLayout.LayoutParams(MATCH, MATCH));
        all.requestApplyInsets();
    }

    private View menuHead(String name, Runnable back) {
        LinearLayout head = box(false);
        if (back != null) head.addView(round(R.drawable.ic_back, Look.soft, "Back", 60, v -> back.run()), lp(dp(60), dp(60), 0, dp(4)));
        head.addView(text(name, 27, Look.text, true), lp(0, WRAP, 1, dp(10)));
        head.addView(round(R.drawable.ic_close, Look.soft, "Close", 60, v -> closeMenu()), lp(dp(60), dp(60), 0, dp(4)));
        return head;
    }

    private void closeMenu() { leaveMenu(); closeDrawer(); }

    // ----- building blocks -----
    /** One big line: icon, name, what it is set to now, and an arrow or a check mark. */
    private View row(Drawable picture, int icon, String name, String value, int end, View.OnClickListener l) {
        LinearLayout r = box(false);
        r.setBackground(l == null ? shape(Look.light ? 0xFFFFFFFF : Look.faint, 20, false) : press(Look.light ? 0xFFFFFFFF : Look.faint, 20, false));
        r.setPadding(dp(16), dp(9), dp(14), dp(9));
        r.setMinimumHeight(dp(70));
        if (picture != null || icon != 0) {
            ImageView i = new ImageView(this);
            if (picture != null) i.setImageDrawable(picture);
            else { i.setImageResource(icon); i.setImageTintList(ColorStateList.valueOf(Look.text)); }
            r.addView(i, lp(dp(picture != null ? 44 : 32), dp(picture != null ? 44 : 32), 0, dp(picture != null ? 2 : 8)));
        }
        LinearLayout words = box(true);
        words.setPadding(dp(12), 0, dp(8), 0);
        words.addView(text(name, 20, Look.text, true));
        if (!value.isEmpty()) { TextView t = text(value, 16, Look.dim, false); t.setSingleLine(false); t.setMaxLines(2); words.addView(t); }
        r.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
        if (end != 0) {
            ImageView e = new ImageView(this);
            e.setImageResource(end);
            boolean check = end == R.drawable.ic_check;
            e.setImageTintList(ColorStateList.valueOf(check ? Look.onAccent : Look.dim));
            if (check) { e.setBackground(shape(Look.accent, 15, false)); e.setPadding(dp(5), dp(5), dp(5), dp(5)); }
            r.addView(e, lp(dp(30), dp(30), 0, dp(2)));
        }
        r.setContentDescription(name + (value.isEmpty() ? "" : ", " + value) + (end == R.drawable.ic_check ? ", chosen" : ""));
        if (l != null) r.setOnClickListener(l);
        return r;
    }

    private View row(int icon, String name, String value, View.OnClickListener l) { return row(null, icon, name, value, l == null ? 0 : R.drawable.ic_more, l); }

    private void put(LinearLayout to, View v) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP); p.setMargins(dp(4), dp(4), dp(4), dp(4)); to.addView(v, p); }

    private void heading(LinearLayout to, String s) { TextView t = text(s, 18, Look.dim, true); t.setPadding(dp(8), dp(12), 0, dp(2)); put(to, t); }

    private void about(LinearLayout to, String s) { TextView t = text(s, 17, Look.dim, false); t.setSingleLine(false); t.setPadding(dp(8), dp(2), dp(8), dp(4)); put(to, t); }

    // ----- settings -----
    private void settings() {
        LinearLayout l = box(true);
        put(l, row(R.drawable.ic_map, "Map app", mapName(), v -> settings("maps")));
        put(l, row(R.drawable.ic_look, "Look", Look.THEMES[Look.theme] + " · " + Look.COLOR_NAMES[Look.color] + " · " + Look.BACKS[Look.back], v -> settings("look")));
        put(l, row(R.drawable.ic_home, "Home and work", "Home " + (saved("home") ? "is set" : "is not set") + " · " + workWords(), v -> settings("places")));
        put(l, row(R.drawable.ic_music, "Music", pickedName("music", "No music app chosen") + (musicAllowed ? "" : " · controls are off"), v -> settings("music")));
        put(l, row(R.drawable.ic_car, "Truck and oil change", (saved("obd") ? "OBDLink chosen" : "No OBDLink") + " · every " + miles(prefs.getFloat("oilEvery", 5000)), v -> settings("truck")));
        put(l, row(R.drawable.ic_apps, "Bottom row apps", dockWords(), v -> settings("apps")));
        int missing = missing();
        put(l, row(R.drawable.ic_wrench, "Stereo and permissions", missing == 0 ? "Everything is allowed" : missing == 1 ? "1 thing is not allowed" : missing + " things are not allowed", v -> settings("stereo")));
        put(l, row(R.drawable.ic_tune, "Run the setup again", "Goes through every choice, one page at a time", v -> setup(0)));
        put(l, row(R.drawable.ic_home, "About Truck Home " + BuildConfig.VERSION_NAME, "Created by Richard Applegate", v -> aboutApp()));
        menuPage("settings", menuHead("Settings", null), l, null, this::settings, null);
    }

    private void aboutApp() {
        show(builder().setTitle("Truck Home " + BuildConfig.VERSION_NAME).setMessage("Created and maintained by Richard Applegate\n" + PROJECT + "\n\nCopyright © 2026 Richard Applegate\nLicensed under the Apache License 2.0"
                + "\n\nIcon shapes: Google Material Icons, Apache License 2.0.\nNot affiliated with Google, Ford, OBDLink, Victron or Eonon.")
                .setPositiveButton("Open GitHub", (d, i) -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("https://" + PROJECT)))).setNegativeButton("Close", null));
    }

    private static final String PROJECT = "github.com/X4Applegate/truck-home";

    private void settings(String which) {
        Runnable back = which.equals("victron") ? () -> settings("truck") : this::settings;
        menuPage(which, menuHead(title(which), back), part(which), null, () -> settings(which), back);
    }

    private String title(String which) {
        switch (which) {
            case "maps": return "Map app";
            case "look": return "Look";
            case "places": return "Home and work";
            case "music": return "Music";
            case "truck": return "Truck and oil change";
            case "victron": return "Second battery";
            case "apps": return "Bottom row apps";
            case "allow": return "Permissions";
            default: return "Stereo and permissions";
        }
    }

    private LinearLayout part(String which) {
        LinearLayout l = box(true);
        switch (which) {
            case "maps": mapPart(l); break;
            case "look": lookPart(l); break;
            case "places":
                put(l, row(R.drawable.ic_home, "Home", saved("home") ? prefs.getString("home", "") : "Tap to enter your address", v -> askAddress("home", "Home")));
                put(l, row(R.drawable.ic_work, "Work", saved("work") ? prefs.getString("work", "") : "Tap to enter an address", v -> askAddress("work", "Work")));
                if (BuildConfig.WORK_PLACES.length > 0) about(l, "The briefcase button also lists the " + BuildConfig.WORK_PLACES.length + " work places that came with this version.");
                about(l, "Addresses stay on this stereo. The house and briefcase buttons start directions in " + mapName() + ".");
                break;
            case "music":
                put(l, row(iconOf("music"), R.drawable.ic_music, "Music app", pickedName("music", "Tap to choose"), R.drawable.ic_more, v -> pickApp("Your music app", "music")));
                put(l, row(null, R.drawable.ic_play, "Music controls", musicAllowed ? "Allowed" : "Off. Tap, then turn on “Truck Home music controls”", musicAllowed ? R.drawable.ic_check : R.drawable.ic_more, v -> open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));
                about(l, "The controls show the song and the play, pause and skip buttons on the home page.");
                break;
            case "truck":
                put(l, row(R.drawable.ic_car, "OBDLink adapter", saved("obd") ? obdName() + " · " + obd.status : "Tap to choose. Pair it in the stereo's Bluetooth settings first.", v -> pickObd()));
                put(l, row(R.drawable.ic_tune, "Miles on your dashboard", odometer() > 0 ? "About " + miles(odometer()) : "Tap to enter", v -> setOdometer()));
                put(l, row(R.drawable.ic_wrench, "Miles at the last oil change", prefs.getFloat("oilLast", 0) > 0 ? miles(prefs.getFloat("oilLast", 0)) : "Tap to enter", v -> askNumber("Miles at the last oil change", prefs.getFloat("oilLast", 0), f -> prefs.edit().putFloat("oilLast", f).apply())));
                put(l, row(R.drawable.ic_wrench, "Change the oil every", miles(prefs.getFloat("oilEvery", 5000)), v -> askNumber("Miles between oil changes", prefs.getFloat("oilEvery", 5000), f -> prefs.edit().putFloat("oilEvery", f).apply())));
                put(l, row(R.drawable.ic_battery, "Second battery (Victron)", saved(Victron.BATTERY_KEY) || saved(Victron.CHARGER_KEY) ? "Set up" : "Tap to show it on the home page", v -> settings("victron")));
                break;
            case "victron":
                put(l, row(null, R.drawable.ic_battery, "Battery monitor", saved(Victron.BATTERY_KEY) ? "Key saved" : "Tap to add its key", saved(Victron.BATTERY_KEY) ? R.drawable.ic_check : R.drawable.ic_more, v -> victronKey(Victron.BATTERY_KEY, "Battery monitor")));
                put(l, row(null, R.drawable.ic_battery, "Charger", saved(Victron.CHARGER_KEY) ? "Key saved" : "Tap to add its key", saved(Victron.CHARGER_KEY) ? R.drawable.ic_check : R.drawable.ic_more, v -> victronKey(Victron.CHARGER_KEY, "Charger")));
                about(l, "For a SmartShunt or BMV and an Orion Smart charger. Truck Home only listens to what they broadcast and can't change their settings.");
                break;
            case "apps":
                about(l, "Pick the apps at the bottom of the home page.");
                for (int i = 0; i < DOCK; i++) { String k = "dock" + i; put(l, row(iconOf(k), R.drawable.ic_apps, "Spot " + (i + 1), pickedName(k, "Empty"), R.drawable.ic_more, v -> pickApp("App for this spot", k))); }
                break;
            default: stereoPart(l, which.equals("stereo"));
        }
        return l;
    }


    private boolean saved(String key) { return !prefs.getString(key, "").isEmpty(); }
    private Drawable iconOf(String key) { App a = find(prefs.getString(key, "")); return a == null ? null : a.icon; }
    private String pickedName(String key, String none) { App a = find(prefs.getString(key, "")); return a == null ? none : a.label; }
    private String workWords() { int n = BuildConfig.WORK_PLACES.length; return n > 0 ? n + " work places" : "work " + (saved("work") ? "is set" : "is not set"); }

    private String dockWords() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < DOCK; i++) { String n = pickedName("dock" + i, ""); if (!n.isEmpty()) b.append(b.length() == 0 ? "" : ", ").append(n); }
        return b.length() == 0 ? "Empty" : b.toString();
    }

    @SuppressLint("MissingPermission")
    private String obdName() {
        try { String n = BluetoothAdapter.getDefaultAdapter().getRemoteDevice(prefs.getString("obd", "")).getName(); return n == null ? "Adapter" : n; }
        catch (RuntimeException e) { return "Adapter"; }
    }

    // ----- map app -----
    private void mapPart(LinearLayout l) {
        about(l, "This app is shown on the home page. Search, Home and Work open in it too.");
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>(java.util.Arrays.asList(Maps.GOOGLE, Maps.WAZE));
        PackageManager pm = getPackageManager();
        try { for (ResolveInfo x : pm.queryIntentActivities(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=a")), 0)) if (launchIntent(x.activityInfo.packageName) != null) all.add(x.activityInfo.packageName); }
        catch (RuntimeException ignored) { }
        String now = mapApp();
        all.add(now);
        for (String p : all) {
            Drawable icon = null;
            try { icon = pm.getApplicationIcon(p); } catch (PackageManager.NameNotFoundException ignored) { }
            boolean there = launchIntent(p) != null;
            String name = appName(p, "Waze");
            put(l, row(there ? icon : null, R.drawable.ic_map, name, there ? "" : "Not on this stereo. Tap to get it.", !there ? R.drawable.ic_more : p.equals(now) ? R.drawable.ic_check : 0,
                    v -> { if (there) chooseMap(p); else open(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + p))); }));
        }
        put(l, row(R.drawable.ic_apps, "Another app", "Pick from all apps on this stereo", v -> openDrawer("Your map app", a -> chooseMap(a.pkg))));
        heading(l, "Map on the home page");
        if (!windowsAllowed()) put(l, row(R.drawable.ic_tune, "Map window is off", "Tap, turn on “Enable freeform windows”, then restart the stereo", v -> open(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))));
        else if (prefs.getBoolean("windowFailed", false)) put(l, row(R.drawable.ic_tune, mapName() + " took the whole screen", "Tap to try the map window again", v -> { retryWindow(); refreshHere(); }));
        else put(l, row(null, R.drawable.ic_map, "Map window", "On", R.drawable.ic_check, null));
        if (!now.equals(Maps.GOOGLE)) about(l, "Not every map app works in a window. If it keeps taking the whole screen, Truck Home stops opening it by itself, and you can choose Google Maps again here.");
    }

    private void retryWindow() { prefs.edit().putBoolean("windowFailed", false).putInt("mapTakeovers", 0).apply(); reopened = 0; }

    private void chooseMap(String pkg) {
        if (!pkg.equals(mapApp())) retryWindow(); // another app may do better in the window
        prefs.edit().putString("map", pkg).apply();
        fillSlot();
        refreshHere();
    }

    // ----- look -----
    private void lookPart(LinearLayout l) {
        heading(l, "Theme");
        LinearLayout r = box(false);
        for (int i = 0; i < Look.THEMES.length; i++) {
            final int n = i;
            r.addView(sample(new android.graphics.drawable.ColorDrawable(Look.themeBg(i)), Look.THEMES[i], i == 2 ? 0xFF12151C : 0xFFFFFFFF, i == Look.theme, v -> look("theme", n)), lp(0, dp(84), 1, dp(5)));
        }
        put(l, r);
        heading(l, "Color");
        for (int from = 0; from < Look.COLORS.length; from += 8) {
            r = box(false);
            for (int i = from; i < Math.min(from + 8, Look.COLORS.length); i++) {
                final int n = i;
                ImageView v = new ImageView(this);
                v.setBackground(press(Look.COLORS[i], 30, false));
                v.setPadding(dp(14), dp(14), dp(14), dp(14));
                if (i == Look.color) { v.setImageResource(R.drawable.ic_check); v.setImageTintList(ColorStateList.valueOf(Look.on(Look.COLORS[i]))); }
                v.setContentDescription(Look.COLOR_NAMES[i] + (i == Look.color ? ", chosen" : ""));
                v.setOnClickListener(x -> look("color", n));
                FrameLayout hold = new FrameLayout(this);
                hold.addView(v, new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER));
                r.addView(hold, lp(0, dp(64), 1, 0));
            }
            put(l, r);
        }
        heading(l, "Background");
        for (int from = 0; from < Look.BACKS.length; from += 3) {
            r = box(false);
            for (int i = from; i < from + 3; i++) {
                final int n = i;
                String name = i == Look.PHOTO && !Look.hasPhoto() ? "Choose photo" : i == Look.PHOTO && i == Look.back ? "Change photo" : Look.BACKS[i];
                r.addView(sample(Look.backdrop(i), name, Look.text, i == Look.back, v -> { if (n == Look.PHOTO && (n == Look.back || !Look.hasPhoto())) pickPhoto(); else look("back", n); }), lp(0, dp(84), 1, dp(5)));
            }
            put(l, r);
        }
        if (Look.light) about(l, "Light is easy to read in the sun, but bright at night. Dark or Black is better for night driving.");
    }

    private View sample(Drawable back, String name, int color, boolean on, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(this);
        View b = new View(this);
        b.setBackground(back);
        b.setOutlineProvider(new ViewOutlineProvider() { @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(18)); } });
        b.setClipToOutline(true);
        f.addView(b, new FrameLayout.LayoutParams(MATCH, MATCH));
        TextView t = text(name, 17, color, true);
        t.setGravity(Gravity.CENTER);
        t.setShadowLayer(dp(4), 0, 0, Look.on(color) == 0xFFFFFFFF ? 0xAAFFFFFF : 0xCC000000);
        f.addView(t, new FrameLayout.LayoutParams(MATCH, MATCH));
        GradientDrawable edge = shape(0, 18, true);
        edge.setStroke(dp(on ? 4 : 1), on ? Look.accent : Look.line);
        f.setForeground(edge);
        if (on) {
            ImageView e = new ImageView(this);
            e.setImageResource(R.drawable.ic_check);
            e.setImageTintList(ColorStateList.valueOf(Look.onAccent));
            e.setBackground(shape(Look.accent, 13, false));
            e.setPadding(dp(4), dp(4), dp(4), dp(4));
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP | Gravity.END);
            p.setMargins(0, dp(9), dp(9), 0);
            f.addView(e, p);
        }
        f.setContentDescription(name + (on ? ", chosen" : ""));
        f.setOnClickListener(l);
        return f;
    }

    private void look(String key, int n) { prefs.edit().putInt(key, n).apply(); restyle(); }

    private void pickPhoto() {
        leaving = true;
        leftAt = SystemClock.elapsedRealtime();
        for (String a : new String[]{Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT})
            try { startActivityForResult(new Intent(a).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 7); return; } catch (ActivityNotFoundException | SecurityException ignored) { }
        leaving = false;
        note("This stereo has no app to pick a photo with.");
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        Uri from = code == 7 && result == RESULT_OK && data != null ? data.getData() : null;
        if (from == null) return;
        io.execute(() -> {
            boolean ok = false;
            java.io.File f = Look.photoFile(this), fresh = new java.io.File(getFilesDir(), "background.new");
            try {
                // A smaller copy, so the photo can be deleted or the USB stick removed.
                Bitmap b = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(getContentResolver(), from), (d, info, src) -> {
                    float s = Math.min(1, 1600f / Math.max(info.getSize().getWidth(), info.getSize().getHeight()));
                    d.setTargetSize(Math.max(1, Math.round(info.getSize().getWidth() * s)), Math.max(1, Math.round(info.getSize().getHeight() * s)));
                    d.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                });
                try (java.io.FileOutputStream o = new java.io.FileOutputStream(fresh)) { ok = b.compress(Bitmap.CompressFormat.JPEG, 90, o); }
                ok = ok && fresh.renameTo(f);
            } catch (java.io.IOException | RuntimeException | OutOfMemoryError ignored) { }
            final boolean done = ok;
            ui.post(() -> {
                if (isDestroyed()) return;
                if (!done) { note("That photo could not be used. Try another one."); return; }
                Look.forgetPhoto();
                look("back", Look.PHOTO);
            });
        });
    }

    // ----- permissions and stereo -----
    private String[] bluetooth() { return Build.VERSION.SDK_INT >= 31 ? new String[]{Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN} : new String[0]; }
    private String[] notices() { return Build.VERSION.SDK_INT >= 33 ? new String[]{Manifest.permission.POST_NOTIFICATIONS} : new String[0]; }
    private boolean hasAll(String[] l) { for (String p : l) if (!has(p)) return false; return true; }
    private int missing() { return (has(Manifest.permission.ACCESS_FINE_LOCATION) ? 0 : 1) + (hasAll(bluetooth()) ? 0 : 1) + (hasAll(notices()) ? 0 : 1); }

    private void stereoPart(LinearLayout l, boolean more) {
        permission(l, "Location", "For speed, miles and the weather", Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
        permission(l, "Nearby devices (Bluetooth)", "For the OBDLink adapter and the second battery", bluetooth());
        permission(l, "Notifications", "Android needs this to show that miles are being counted", notices());
        if (!more) return;
        heading(l, "Stereo");
        put(l, row(R.drawable.ic_tune, "Android settings", "Wi-Fi, Bluetooth, display and sound", v -> open(new Intent(Settings.ACTION_SETTINGS))));
        put(l, row(R.drawable.ic_home, "Switch to another home screen", "", v -> open(new Intent(Settings.ACTION_HOME_SETTINGS))));
    }




    private void permission(LinearLayout l, String name, String why, String... need) {
        boolean ok = hasAll(need);
        put(l, row(null, 0, name, ok ? "Allowed. " + why + "." : why + ". Tap to allow.", ok ? R.drawable.ic_check : R.drawable.ic_more, ok ? null : v -> {
            // After two refusals Android stops asking, so go to the app's own settings page.
            if (prefs.getBoolean("asked:" + need[0], false) && !shouldShowRequestPermissionRationale(need[0])) {
                open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                return;
            }
            prefs.edit().putBoolean("asked:" + need[0], true).apply();
            asking = true;
            requestPermissions(need, 1);
        }));
    }

    // ----- first setup -----
    private List<String> steps() {
        List<String> l = new ArrayList<>(java.util.Arrays.asList("welcome", "allow", "maps", "look", "places", "music", "truck", "apps"));
        l.add("done");
        return l;
    }

    private void setup(int at) {
        List<String> all = steps();
        final int n = Math.max(0, Math.min(at, all.size() - 1));
        String which = all.get(n);
        boolean first = n == 0, last = n == all.size() - 1, again = setupDone();
        prefs.edit().putInt("setupStep", n).apply();
        LinearLayout head = box(true), line = box(false);
        line.addView(text(first ? "Welcome to Truck Home" : last ? "You're all set" : title(which), 28, Look.text, true), lp(0, WRAP, 1, dp(8)));
        if (!last) {
            TextView skip = button(again ? "Close" : "Skip setup", v -> endSetup());
            skip.setBackground(press(Look.soft, 26, false));
            skip.setTextColor(Look.text);
            line.addView(skip, lp(WRAP, WRAP, 0, dp(4)));
        }
        head.addView(line);
        LinearLayout dots = box(false);
        for (int i = 0; i < all.size(); i++) { View d = new View(this); d.setBackground(shape(i <= n ? Look.accent : Look.soft, 3, false)); dots.addView(d, lp(0, dp(6), 1, dp(3))); }
        head.addView(dots, lp(MATCH, WRAP, 0, dp(5)));

        LinearLayout body;
        if (first) {
            body = box(true);
            about(body, "Let's set up your home screen. It takes a few minutes. Do this while parked.");
            put(body, row(R.drawable.ic_map, "Your map app", "Google Maps, Waze or another one", null));
            put(body, row(R.drawable.ic_look, "Your look", "Theme, color and background", null));
            put(body, row(R.drawable.ic_music, "Your music and apps", "", null));
            put(body, row(R.drawable.ic_car, "Your truck", "OBDLink and oil change", null));
            about(body, "You can skip any page and change everything later: tap the sliders button at the bottom right of the home page.");
        } else if (last) {
            body = box(true);
            put(body, row(R.drawable.ic_map, "Map app", mapName(), v -> setup(all.indexOf("maps"))));
            put(body, row(R.drawable.ic_look, "Look", Look.THEMES[Look.theme] + " · " + Look.COLOR_NAMES[Look.color] + " · " + Look.BACKS[Look.back], v -> setup(all.indexOf("look"))));
            put(body, row(R.drawable.ic_home, "Home and work", "Home " + (saved("home") ? "is set" : "is not set") + " · " + workWords(), v -> setup(all.indexOf("places"))));
            put(body, row(R.drawable.ic_music, "Music", pickedName("music", "No music app chosen") + (musicAllowed ? "" : " · controls are off"), v -> setup(all.indexOf("music"))));
            put(body, row(R.drawable.ic_car, "OBDLink", saved("obd") ? obdName() : "Not chosen", v -> setup(all.indexOf("truck"))));
            about(body, "Tap a line to change it. Later you find all of this under the sliders button at the bottom right of the home page.");
        } else body = part(which);

        LinearLayout foot = box(false);
        if (!first) {
            TextView b = button("Back", v -> setup(n - 1));
            b.setBackground(press(Look.soft, 26, false));
            b.setTextColor(Look.text);
            foot.addView(b, lp(0, dp(62), 1, dp(6)));
        }
        foot.addView(button(first ? "Start" : last ? "Go to my home page" : "Next", v -> { if (last) endSetup(); else setup(n + 1); }), lp(0, dp(62), 2, dp(6)));
        menuPage("setup " + which, head, body, foot, () -> setup(n), first ? null : () -> setup(n - 1));
    }

    private void endSetup() {
        boolean ask = !setupDone();
        prefs.edit().putBoolean("setupDone", true).remove("setupStep").apply();
        closeMenu();
        if (ask && prefs.getInt("setupAsked", 0) == 0) { prefs.edit().putInt("setupAsked", 1).apply(); if (missing() > 0) askPermissions(); }
    }

    private void ask(String q, String now, int type, Consumer<String> done) {
        AlertDialog.Builder box = builder();
        EditText e = new EditText(box.getContext());
        e.setInputType(type);
        e.setText(now);
        e.setTextSize(22);
        e.setSelectAllOnFocus(true);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(22), dp(10), dp(22), 0);
        f.addView(e);
        AlertDialog d = box.setTitle(q).setView(f).setNegativeButton("Cancel", null)
                .setPositiveButton("OK", (x, w) -> done.accept(e.getText().toString().trim())).create();
        d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        show(d);
        e.requestFocus();
    }

    private void note(String s) { show(builder().setMessage(s).setPositiveButton("OK", null)); }

    // ---------- permissions and life cycle ----------
    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private void askPermissions() {
        List<String> l = new ArrayList<>();
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION)) { l.add(Manifest.permission.ACCESS_FINE_LOCATION); l.add(Manifest.permission.ACCESS_COARSE_LOCATION); }
        if (Build.VERSION.SDK_INT >= 31 && !hasAll(bluetooth())) l.addAll(java.util.Arrays.asList(bluetooth()));
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) l.add(Manifest.permission.POST_NOTIFICATIONS);
        prefs.edit().putBoolean("asked", true).apply();
        if (l.isEmpty()) return;
        asking = true; // keeps the map from opening over Android's question
        if (started) panelOpen(); else panel = true;
        requestPermissions(l.toArray(new String[0]), 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        asking = false;
        startDrive();
        refreshHere();
        panelClosed();
    }

    private void startDrive() {
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION)) return;
        try { startForegroundService(new Intent(this, DriveService.class)); } catch (RuntimeException ignored) { }
    }

    private void showClock() {
        if (clock != null) clock.setText(new SimpleDateFormat("h:mm", Locale.US).format(new Date()));
    }

    private void tick() {
        showPower();
        showClock();
        showTruck();
        showSeek();
        refreshWeather();
    }


    @Override protected void onStart() {
        super.onStart();
        DriveService.homeVisible = true;
        started = true;
        front = this;
        victronListen();
        dashLoop.run();
        root.requestApplyInsets();
        leaving = false;
        showMapSoon();
        ui.removeCallbacks(obdOff);
        startObd();
        loadApps();
        if (!setupDone() && here == null) setup(prefs.getInt("setupStep", 0));
    }

    @Override protected void onResume() {
        super.onResume();
        startDrive();
        refreshSessions();
        refreshTab(3);
        refreshHere(); // a permission may have changed in Android's own settings
        ui.removeCallbacks(ticker);
        ui.post(ticker);
    }

    /** The Back button or the X can close Google Maps; put it back, unless a list or another app is opening. */
    @Override public void onTopResumedActivityChanged(boolean top) {
        long now = SystemClock.elapsedRealtime();
        if (!top || !started) return;
        if (leaving && now - leftAt > 1000) leaving = false; // back from something that never covered this page
        if (panel || leaving || now - mapShownAt < 3000) return;
        // If Maps keeps closing by itself, stop reopening it for a while. "Show map" still works.
        if (now - reopenFrom > 60_000) { reopenFrom = now; reopened = 0; }
        if (reopened++ < 5) showMapSoon();
    }

    @Override protected void onPause() {
        ui.removeCallbacks(ticker);
        super.onPause();
    }

    @Override protected void onStop() {
        if (front == this || front == null) { front = null; DriveService.homeVisible = false; }
        started = false;
        victron.stop();
        ui.removeCallbacks(showMap);
        // Something covered this page right after the map was opened. Once can be a call or the reverse camera; three
        // times in a row means Maps takes the whole screen, and then Home could never be reached.
        ui.removeCallbacks(mapWorked);
        if (mapPending && !leaving) {
            int n = prefs.getInt("mapTakeovers", 0) + 1;
            prefs.edit().putInt("mapTakeovers", n).putBoolean("windowFailed", n >= 3).commit();
        }
        mapPending = false;
        ui.postDelayed(obdOff, 60_000); // lets FORScan and others use the adapter
        super.onStop();
    }

    @Override protected void onDestroy() {
        closeDialog();
        ui.removeCallbacksAndMessages(null);
        if (front == this) front = null;
        if (front == null) obd.stop();
        io.shutdownNow();
        sessions.removeOnActiveSessionsChangedListener(sessionsChanged);
        if (player != null) player.unregisterCallback(playerChanged);
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        // Any app can start a home screen with broken extras, which would crash here on older Android.
        try { if (i.getBooleanExtra("panel", false)) return; } catch (RuntimeException ignored) { }
        leaving = false;
        closeDialog();
        if (!setupDone() && here != null) { if (drawer != herePage) closeDrawer(); return; } // the first setup stays until it is finished or skipped
        leaveMenu();
        if (!closeDrawer()) panelClosed();
    }

    @Override public void onBackPressed() {
        if (drawer != null && drawer == herePage && up != null) up.run();
        else if (setupDone() || drawer != herePage) closeDrawer();
    }
}

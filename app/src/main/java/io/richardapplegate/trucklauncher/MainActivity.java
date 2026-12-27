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
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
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
    private static final String GMAPS = "com.google.android.apps.maps";
    private static final int BLUE = 0xFF3D7BF2, DIM = 0xFFAAB3C2, PANEL = 0xE6171C27, LINE = 0x55FFFFFF;
    private static final int DOCK = 5, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT, MATCH = ViewGroup.LayoutParams.MATCH_PARENT;

    private static final class App { String label, pkg, cls; Drawable icon; }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Obd obd = new Obd();
    private final Runnable obdOff = obd::stop;
    private long songLength;
    private SharedPreferences prefs;
    private List<App> apps = new ArrayList<>();
    private Weather weather;
    private boolean weatherBusy;
    private long weatherTry;

    private FrameLayout root;
    private LinearLayout bottom, dock, card;
    private FrameLayout content;
    private View drawer;
    private final ImageView[] tabs = new ImageView[4];
    private int tab;
    private TextView clock, topWeather, strip, bigSpeed;
    private FrameLayout mapSlot;
    private boolean panel, leaving, started, settled, asking, mapPending;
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
    private TextView tSpeed, tVolts, tCoolant, tFuel, tStatus;

    private final Runnable ticker = new Runnable() {
        @Override public void run() { tick(); ui.postDelayed(this, 1000); }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("home", MODE_PRIVATE);
        sessions = getSystemService(MediaSessionManager.class);
        // Everything shrinks a little on a short screen (for example 768x874), which leaves more room for the map.
        scale = Math.max(0.78f, Math.min(1f, getResources().getConfiguration().screenHeightDp / 850f));
        root = new FrameLayout(this);
        root.setBackgroundColor(getColor(R.color.bg));
        setContentView(root);
        root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        buildHome();
        loadApps();
        askPermissions();
    }

    // ---------- small view helpers ----------
    private int dp(float v) { return Math.round(v * scale * getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(int color, float radius, boolean line) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        if (line) g.setStroke(dp(1), LINE);
        return g;
    }

    private Drawable press(int color, float radius, boolean line) {
        return new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), shape(color, radius, line), shape(Color.WHITE, radius, false));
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
        v.setBackground(press(color, size / 2, color == PANEL));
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
        TextView b = text(s, 18, Color.WHITE, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(press(BLUE, 26, false));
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
        Intent i = launchIntent(GMAPS);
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
            note("The stereo could not open Google Maps."); }
    }

    private void fullMap() {
        Intent i = launchIntent(GMAPS);
        if (i == null) note("Google Maps is not installed on the stereo."); else open(i);
    }

    /** What is seen behind the map window: help when it can't be shown, or a button when it was closed. */
    private void fillSlot() {
        mapSlot.removeAllViews();
        LinearLayout l = box(true);
        l.setGravity(Gravity.CENTER);
        boolean small = !slotFits(), failed = !small && windowsAllowed() && !canWindow();
        TextView t = text(canWindow() ? "Google Maps" : small ? "This screen is too small for the map window." : failed ? "The map window didn't open. Restart the stereo, then tap Try again."
                : "To show Google Maps here: open Developer options,\nturn on “Enable freeform windows”, then restart the stereo.", 18, DIM, false);
        t.setSingleLine(false);
        t.setGravity(Gravity.CENTER);
        l.addView(t, lp(MATCH, WRAP, 0, dp(8)));
        LinearLayout keys = box(false);
        keys.setGravity(Gravity.CENTER);
        if (canWindow()) keys.addView(button("Show map", v -> {
            if (launchIntent(GMAPS) == null) note("Google Maps is not installed on the stereo."); else showMap();
        }), lp(WRAP, WRAP, 0, dp(5)));
        else {
            if (!small) keys.addView(failed ? button("Try again", v -> { prefs.edit().putBoolean("windowFailed", false).putInt("mapTakeovers", 0).apply(); showMap(); })
                    : button("Developer options", v -> open(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))), lp(WRAP, WRAP, 0, dp(5)));
            keys.addView(button("Open Google Maps", v -> fullMap()), lp(WRAP, WRAP, 0, dp(5)));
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

    private void show(AlertDialog.Builder b) { show(b.create()); }

    /** One question at a time: a second tap replaces the first one instead of leaving it behind the map. */
    private void show(AlertDialog d) {
        closeDialog();
        panelOpen();
        dialog = d;
        d.setOnDismissListener(x -> { if (dialog == d) { dialog = null; panelClosed(); } });
        d.show();
    }

    private void closeDialog() {
        AlertDialog d = dialog;
        dialog = null;
        if (d != null) d.dismiss();
    }

    private void searchMaps() {
        ask("Where to?", "", InputType.TYPE_CLASS_TEXT, s -> {
            if (!s.isEmpty()) view("geo:0,0?q=" + Uri.encode(s));
        });
    }

    private void navigate(String key, String name) {
        String a = prefs.getString(key, "");
        if (a.isEmpty()) askAddress(key, name);
        else view("google.navigation:q=" + Uri.encode(a));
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
                v.addView(text(p[0], 21, Color.WHITE, true));
                v.addView(text(p[1], 16, DIM, false));
                return v;
            }
        };
        show(new AlertDialog.Builder(this).setTitle("Which work place?").setAdapter(rows,
                (d, i) -> view("google.navigation:q=" + Uri.encode(l.get(i).split("\\|", 2)[1]))).setNegativeButton("Cancel", null));
    }

    private void askAddress(String key, String name) {
        ask(name + " address (kept only on this stereo)", prefs.getString(key, ""),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS,
                s -> prefs.edit().putString(key, s).apply());
    }

    /** Search and directions open in the map window when it is available. */
    private void view(String uri) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(GMAPS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!canWindow()) { open(i); return; }
        ui.postDelayed(() -> { if (panel) return; ui.removeCallbacks(showMap); inWindow(i); }, 300);
    }

    // ---------- home layout ----------
    private void buildHome() {
        LinearLayout top = box(false);
        LinearLayout go = box(false);
        go.addView(round(R.drawable.ic_search, PANEL, "Search Google Maps", 60, v -> searchMaps()), lp(dp(60), dp(60), 0, dp(5)));
        go.addView(round(R.drawable.ic_home, PANEL, "Drive home", 60, v -> navigate("home", "Home")), lp(dp(60), dp(60), 0, dp(5)));
        go.addView(round(R.drawable.ic_work, PANEL, "Choose a work place", 60, v -> pickWork()), lp(dp(60), dp(60), 0, dp(5)));
        top.addView(go);
        top.addView(new View(this), lp(0, 1, 1, 0));
        LinearLayout speedBox = box(false);
        speedBox.setBackground(press(PANEL, 30, true));
        speedBox.setPadding(dp(22), 0, dp(22), 0);
        bigSpeed = text("--", 40, Color.WHITE, true);
        speedBox.addView(bigSpeed);
        speedBox.addView(text(" mph", 16, DIM, false));
        speedBox.setOnClickListener(v -> select(1));
        top.addView(speedBox, lp(WRAP, dp(60), 0, dp(5)));
        top.addView(new View(this), lp(0, 1, 1, 0));
        topWeather = text("--°", 20, Color.WHITE, true);
        topWeather.setBackground(press(PANEL, 26, true));
        topWeather.setPadding(dp(18), dp(12), dp(18), dp(12));
        topWeather.setOnClickListener(v -> select(2));
        top.addView(topWeather, lp(WRAP, WRAP, 0, dp(5)));
        LinearLayout page = box(true);
        page.addView(top, new LinearLayout.LayoutParams(MATCH, WRAP));
        mapSlot = new FrameLayout(this);
        mapSlot.setBackgroundColor(0xFF1A2030);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(MATCH, 0, 1);
        sp.setMargins(dp(11), dp(4), dp(11), dp(4));
        page.addView(mapSlot, sp);
        mapSlot.addOnLayoutChangeListener((v, l, t, rr, b, ol, ot, or, ob) -> {
            if ((rr - l != or - ol || b - t != ob - ot || t != ot) && started) showMapSoon();
        });

        bottom = box(true);
        card = box(true);
        card.setBackground(shape(PANEL, 28, true));
        card.setPadding(dp(16), dp(10), dp(16), dp(12));
        LinearLayout bar = box(false);
        int[] icons = {R.drawable.ic_music, R.drawable.ic_car, R.drawable.ic_cloud, R.drawable.ic_wrench};
        String[] names = {"Music", "Truck", "Weather", "Maintenance"};
        for (int i = 0; i < 4; i++) {
            final int n = i;
            tabs[i] = round(icons[i], 0, names[i], 54, v -> select(n));
            bar.addView(tabs[i], lp(dp(54), dp(54), 0, dp(4)));
        }
        strip = text("", 16, Color.WHITE, true);
        strip.setGravity(Gravity.CENTER);
        strip.setOnClickListener(v -> select(1));
        bar.addView(strip, lp(0, WRAP, 1, dp(4)));
        card.addView(bar);
        content = new FrameLayout(this);
        card.addView(content, new LinearLayout.LayoutParams(MATCH, dp(108)));
        bottom.addView(card, lp(MATCH, WRAP, 0, dp(5)));

        dock = box(false);
        dock.setBackground(shape(PANEL, 30, true));
        dock.setPadding(dp(16), dp(6), dp(10), dp(6));
        bottom.addView(dock, lp(MATCH, dp(84), 0, dp(5)));
        page.addView(bottom, new LinearLayout.LayoutParams(MATCH, WRAP));
        root.addView(page, new FrameLayout.LayoutParams(MATCH, MATCH));
        fillSlot();
        root.setOnApplyWindowInsetsListener((v, in) -> {
            top.setPadding(in.getSystemWindowInsetLeft() + dp(6), in.getSystemWindowInsetTop() + dp(4), in.getSystemWindowInsetRight() + dp(6), 0);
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
        tab = n;
        prefs.edit().putInt("tab", n).apply();
        for (int i = 0; i < 4; i++) tabs[i].setBackground(press(i == n ? BLUE : 0, 27, false));
        content.removeAllViews();
        art = playBtn = null;
        title = artist = null;
        seek = null;
        tSpeed = tVolts = tCoolant = tFuel = tStatus = null;
        View v = n == 0 ? musicTab() : n == 1 ? truckTab() : n == 2 ? weatherTab() : careTab();
        content.addView(v, new FrameLayout.LayoutParams(MATCH, MATCH));
        if (n == 0) showMusic();
        showTruck();
    }

    private void fillDock() {
        if (dock == null) return;
        dock.removeAllViews();
        clock = text("", 24, Color.WHITE, true);
        dock.addView(clock, lp(WRAP, WRAP, 0, dp(4)));
        dock.addView(new View(this), lp(0, 1, 1, 0));
        // On a narrow screen show fewer apps, so "All apps" and "Settings" always fit.
        int fit = Math.max(1, Math.min(DOCK, ((int) (getResources().getConfiguration().screenWidthDp / scale) - 300) / 68));
        for (int i = 0; i < fit; i++) {
            final int n = i;
            App a = find(prefs.getString("dock" + i, ""));
            ImageView v = new ImageView(this);
            if (a != null) v.setImageDrawable(a.icon); else { v.setImageResource(R.drawable.ic_apps); v.setAlpha(0.35f); }
            v.setContentDescription(a == null ? "Empty spot, tap to pick an app" : a.label);
            v.setPadding(dp(6), dp(6), dp(6), dp(6));
            v.setBackground(press(0, 16, false));
            v.setOnClickListener(x -> { if (a != null) launch(a); else pickApp("App for this spot", "dock" + n); });
            v.setOnLongClickListener(x -> { pickApp("App for this spot", "dock" + n); return true; });
            dock.addView(v, lp(dp(62), dp(62), 0, dp(3)));
        }
        dock.addView(new View(this), lp(0, 1, 1, 0));
        dock.addView(round(R.drawable.ic_apps, 0x33FFFFFF, "All apps", 54, v -> openDrawer("Apps", null)), lp(dp(54), dp(54), 0, dp(3)));
        dock.addView(round(R.drawable.ic_tune, 0, "Settings", 54, v -> settings()), lp(dp(54), dp(54), 0, dp(3)));
        showClock();
    }

    // ---------- music ----------
    private View musicTab() {
        LinearLayout all = box(true);
        if (!musicAllowed) {
            LinearLayout row = box(false);
            TextView t = text("To show and control your music, turn on “Truck Home music controls” on the next screen.", 17, Color.WHITE, false);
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
        title = text("", 21, Color.WHITE, true);
        artist = text("", 17, DIM, false);
        names.addView(title);
        names.addView(artist);
        names.setPadding(dp(14), 0, 0, 0);
        row.addView(names, lp(0, WRAP, 1, 0));
        LinearLayout keys = box(false);
        keys.setGravity(Gravity.CENTER);
        keys.addView(round(R.drawable.ic_prev, 0x33FFFFFF, "Previous song", 58, v -> { if (player != null) player.getTransportControls().skipToPrevious(); }), lp(dp(58), dp(58), 0, dp(4)));
        playBtn = round(R.drawable.ic_play, BLUE, "Play or pause", 66, v -> playPause());
        keys.addView(playBtn, lp(dp(66), dp(66), 0, dp(4)));
        keys.addView(round(R.drawable.ic_next, 0x33FFFFFF, "Next song", 58, v -> { if (player != null) player.getTransportControls().skipToNext(); }), lp(dp(58), dp(58), 0, dp(4)));
        row.addView(keys, lp(WRAP, WRAP, 0, 0));
        row.setOnClickListener(v -> openMusic());
        all.addView(row);
        seek = new SeekBar(this);
        seek.setMax(1000);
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

    // ---------- truck ----------
    private View truckTab() {
        LinearLayout all = box(true);
        LinearLayout a = box(false);
        tSpeed = tile(a, "Speed");
        tVolts = tile(a, "Battery");
        tCoolant = tile(a, "Coolant");
        tFuel = tile(a, "Fuel level");
        all.addView(a, new LinearLayout.LayoutParams(MATCH, 0, 1));
        tStatus = text("", 16, DIM, false);
        tStatus.setPadding(dp(8), dp(2), dp(8), dp(2));
        tStatus.setOnClickListener(v -> pickObd());
        all.addView(tStatus);
        return all;
    }

    private TextView tile(LinearLayout row, String name) {
        LinearLayout t = box(true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setBackground(shape(0x22FFFFFF, 18, false));
        t.setPadding(dp(14), dp(2), dp(8), dp(2));
        t.addView(text(name, 15, DIM, false));
        TextView v = text("--", 25, Color.WHITE, true);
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
        if (tSpeed == null) return;
        tSpeed.setText(speed + " mph");
        tVolts.setText(volts);
        tCoolant.setText(cool);
        tFuel.setText(fuel);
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
        show(new AlertDialog.Builder(this).setTitle("Pick your OBDLink").setItems(names, (d, i) -> {
            obd.stop();
            prefs.edit().putString("obd", i == l.size() ? "" : l.get(i).getAddress()).apply();
            startObd();
        }));
    }

    private void startObd() {
        String a = prefs.getString("obd", "");
        if (!a.isEmpty()) obd.start(a);
    }

    // ---------- weather ----------
    private View weatherTab() {
        LinearLayout all = box(true);
        all.setGravity(Gravity.CENTER_VERTICAL);
        Weather w = weather;
        if (w == null) {
            all.addView(text(DriveService.last == null ? "Waiting for your location…" : "Getting the weather…", 18, DIM, false));
            return all;
        }
        LinearLayout row = box(false);
        LinearLayout now = box(true);
        now.addView(text(w.icon + " " + w.temp + "°", 32, Color.WHITE, true));
        now.addView(text(w.text, 16, Color.WHITE, true));
        now.addView(text("H " + w.high + "° · L " + w.low + "° · Rain " + w.rain + "%", 14, DIM, false));
        row.addView(now, lp(WRAP, WRAP, 0, dp(6)));
        LinearLayout hours = box(false);
        for (int i = 0; i < Math.min(6, w.count); i++) {
            LinearLayout h = box(true);
            h.setGravity(Gravity.CENTER);
            for (TextView t : new TextView[]{text(w.hours[i], 14, DIM, false), text(w.icons[i], 20, Color.WHITE, false), text(w.temps[i] + "°", 17, Color.WHITE, true)}) {
                t.setGravity(Gravity.CENTER);
                h.addView(t, new LinearLayout.LayoutParams(MATCH, WRAP));
            }
            hours.addView(h, lp(0, WRAP, 1, 0));
        }
        hours.setBackground(shape(0x22FFFFFF, 18, false));
        hours.setPadding(dp(4), dp(6), dp(4), dp(6));
        row.addView(hours, lp(0, WRAP, 1, dp(4)));
        all.addView(row);
        return all;
    }

    private void refreshWeather() {
        Location l = DriveService.last;
        long now = System.currentTimeMillis();
        if (weather != null && now - weather.at > 2 * 3600_000L) { weather = null; topWeather.setText("--°"); refreshTab(2); }
        if (l == null || weatherBusy || now - weatherTry < 60_000 || (weather != null && now - weather.at < 20 * 60_000)) return;
        weatherBusy = true;
        weatherTry = now;
        io.execute(() -> {
            Weather w = null;
            try { w = Weather.fetch(l.getLatitude(), l.getLongitude()); } catch (Exception ignored) { }
            final Weather got = w;
            ui.post(() -> {
                weatherBusy = false;
                if (got == null || isDestroyed()) return;
                weather = got;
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
        head.addView(text("Oil change", 20, Color.WHITE, true), lp(WRAP, WRAP, 0, dp(3)));
        double left = Odo.left(odo, last, every);
        String s = odo <= 0 ? "Set your odometer" : last <= 0 ? "Set the last change" : left > 0 ? miles(left) + " left" : "Due now (" + miles(-left) + " over)";
        TextView next = text((last > 0 ? "Next " + miles(last + every) : "") + (odo > 0 ? "  ·  Now about " + miles(odo) : ""), 15, DIM, false);
        next.setGravity(Gravity.CENTER);
        head.addView(next, lp(0, WRAP, 1, dp(3)));
        head.addView(text(s, 18, odo > 0 && last > 0 && left < 300 ? 0xFFFFB04A : Color.WHITE, true), lp(WRAP, WRAP, 0, dp(4)));
        all.addView(head);
        ProgressBar p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(1000);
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
                if (f > 0 && f < 2_000_000) { done.accept(f); select(3); }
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
                firstPicks();
                fillDock();
            });
        });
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
        d.setBackgroundColor(0xF512151C);
        d.setClickable(true);
        WindowInsets in = root.getRootWindowInsets();
        d.setPadding(dp(16), (in == null ? 0 : in.getSystemWindowInsetTop()) + dp(12), dp(16), in == null ? 0 : in.getSystemWindowInsetBottom());
        LinearLayout head = box(false);
        head.addView(text(name, 26, Color.WHITE, true), lp(0, WRAP, 1, dp(8)));
        head.addView(round(R.drawable.ic_close, 0x33FFFFFF, "Close", 60, v -> closeDrawer()), lp(dp(60), dp(60), 0, dp(4)));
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
                    TextView t = text("", 16, Color.WHITE, false);
                    t.setGravity(Gravity.CENTER);
                    t.setPadding(0, dp(6), 0, 0);
                    c.addView(t, new LinearLayout.LayoutParams(MATCH, WRAP));
                }
                ((ImageView) c.getChildAt(0)).setImageDrawable(list.get(i).icon);
                ((TextView) c.getChildAt(1)).setText(list.get(i).label);
                return c;
            }
        });
        g.setOnItemClickListener((p, v, i, x) -> { leaving = pick == null; closeDrawer(); if (pick == null) launch(list.get(i)); else pick.accept(list.get(i)); });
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
        root.removeView(drawer);
        drawer = null;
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
    private void settings() {
        String[] items = {"Home address", "Work address", "Music app", "OBDLink adapter", "Oil change: how often", "Oil change: miles at the last one",
                "Music permission", "Stereo settings", "Switch to another home screen"};
        show(new AlertDialog.Builder(this).setTitle("Truck Home " + BuildConfig.VERSION_NAME).setItems(items, (d, i) -> {
            switch (i) {
                case 0: askAddress("home", "Home"); break;
                case 1: askAddress("work", "Work"); break;
                case 2: pickApp("Your music app", "music"); break;
                case 3: pickObd(); break;
                case 4: askNumber("Miles between oil changes", prefs.getFloat("oilEvery", 5000), f -> prefs.edit().putFloat("oilEvery", f).apply()); break;
                case 5: askNumber("Miles at the last oil change", prefs.getFloat("oilLast", 0), f -> prefs.edit().putFloat("oilLast", f).apply()); break;
                case 6: open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); break;
                case 7: open(new Intent(Settings.ACTION_SETTINGS)); break;
                default: open(new Intent(Settings.ACTION_HOME_SETTINGS));
            }
        }));
    }

    private void ask(String q, String now, int type, Consumer<String> done) {
        EditText e = new EditText(this);
        e.setInputType(type);
        e.setText(now);
        e.setTextSize(22);
        e.setSelectAllOnFocus(true);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(22), dp(10), dp(22), 0);
        f.addView(e);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(q).setView(f).setNegativeButton("Cancel", null)
                .setPositiveButton("OK", (x, w) -> done.accept(e.getText().toString().trim())).create();
        d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        show(d);
        e.requestFocus();
    }

    private void note(String s) { show(new AlertDialog.Builder(this).setMessage(s).setPositiveButton("OK", null)); }

    // ---------- permissions and life cycle ----------
    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private void askPermissions() {
        List<String> l = new ArrayList<>();
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION)) { l.add(Manifest.permission.ACCESS_FINE_LOCATION); l.add(Manifest.permission.ACCESS_COARSE_LOCATION); }
        if (Build.VERSION.SDK_INT >= 31 && !has(Manifest.permission.BLUETOOTH_CONNECT)) l.add(Manifest.permission.BLUETOOTH_CONNECT);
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
        showClock();
        showTruck();
        showSeek();
        refreshWeather();
    }

    @Override protected void onStart() {
        super.onStart();
        DriveService.homeVisible = true;
        started = true;
        leaving = false;
        showMapSoon();
        ui.removeCallbacks(obdOff);
        startObd();
        loadApps();
    }

    @Override protected void onResume() {
        super.onResume();
        startDrive();
        refreshSessions();
        refreshTab(3);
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
        DriveService.homeVisible = false;
        started = false;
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
        obd.stop();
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
        if (!closeDrawer()) panelClosed();
    }
    @Override public void onBackPressed() { closeDrawer(); }
}

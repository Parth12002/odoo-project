package com.example.adauto;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayDeque;
import java.util.List;

/**
 * Loop: game screen -> tap SKIP -> rewarded ad plays -> close ad -> game screen -> ...
 */
public class AdAutoService extends AccessibilityService {

    static AdAutoService instance;

    private static final int GAME = 0, WAIT_AD = 1, AD = 2;
    private static final String[] AD_CLASS_HINTS = {
            "adactivity", ".ads.", "adview", "applovin", "unityads", "adunit", "ironsource",
            "vungle", "chartboost", "mbridge", "pangle", "bytedance", "inmobi", "fyber",
            "admob", "interstitial", "rewarded", "mraid"
    };
    private static final String[] CLOSE_WORDS = {
            "close", "close ad", "\u00d7", "x", "\u2715", "\u2716", "skip", "skip ad",
            "dismiss", "done"
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;
    private PowerManager.WakeLock wakeLock;

    private int state = GAME;
    private long stateSince = 0;
    private long lastAct = 0;
    private int fallbackStep = 0;
    private int leftGameCount = 0;
    private volatile boolean adClass = false;
    private volatile String curClass = null;
    private String gameClass = null;
    private final java.util.ArrayList<String> recent = new java.util.ArrayList<>();
    private String lastStatus = "";
    private long lastDump = 0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            try {
                step();
            } catch (Throwable t) {
                setStatus("Error: " + t);
            }
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        sp = Prefs.get(this);
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        handler.removeCallbacks(tick);
        releaseWake();
        return super.onUnbind(intent);
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence cn = e.getClassName();
        if (cn == null) return;
        String c = cn.toString();
        String lc = c.toLowerCase();
        if (lc.startsWith("android.") || lc.startsWith("androidx.")) return;
        String pkg = e.getPackageName() == null ? "" : e.getPackageName().toString();
        if (pkg.equals("com.android.systemui") || pkg.equals(getPackageName())) return;
        recent.add(pkg + " / " + c);
        while (recent.size() > 10) recent.remove(0);
        String target = sp == null ? "" : sp.getString(Prefs.PKG, "");
        if (!pkg.equals(target)) return;
        curClass = c;
        boolean hint = isAdClass(lc);
        if (!hint && gameClass == null) gameClass = c;
        boolean differsFromGame = gameClass != null && !c.equals(gameClass);
        adClass = hint || differsFromGame;
    }

    private boolean isAdClass(String c) {
        for (String h : AD_CLASS_HINTS) if (c.contains(h)) return true;
        return false;
    }

    // ------------------------------------------------------------------ main loop

    private void step() {
        if (sp == null) sp = Prefs.get(this);
        boolean running = sp.getBoolean(Prefs.RUNNING, false);
        if (!running) {
            state = GAME;
            adClass = false;
            releaseWake();
            return;
        }
        acquireWake();

        String target = sp.getString(Prefs.PKG, "");
        if (target.isEmpty()) {
            stop("Choose a game first");
            return;
        }
        int maxLoops = sp.getInt(Prefs.MAX_LOOPS, 0);
        int done = sp.getInt(Prefs.DONE, 0);
        if (maxLoops > 0 && done >= maxLoops) {
            stop("Finished: " + done + " ads");
            return;
        }

        long now = SystemClock.elapsedRealtime();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        String pkg = (root != null && root.getPackageName() != null) ? root.getPackageName().toString() : "";

        // An ad click may have opened Play Store / browser: go back, relaunch if that fails.
        if (!pkg.isEmpty() && !pkg.equals(target)
                && !pkg.equals("com.android.systemui")) {
            if (now - lastAct > 3000) {
                lastAct = now;
                leftGameCount++;
                if (leftGameCount >= 3) {
                    relaunch(target);
                    leftGameCount = 0;
                } else {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                }
            }
            setStatus("Left the game (" + pkg + "), returning");
            return;
        }
        leftGameCount = 0;

        switch (state) {
            case GAME:
                if (adClass) {
                    enterAd(now);
                    break;
                }
                if (now - stateSince < 2500) {
                    setStatus("Game screen, waiting...");
                    break;
                }
                if (clickExtras(root)) {
                    stateSince = now;
                    break;
                }
                clickSkip(root);
                state = WAIT_AD;
                stateSince = now;
                setStatus("Tapped Skip, waiting for ad");
                break;

            case WAIT_AD:
                if (adClass) {
                    enterAd(now);
                } else if (now - stateSince > 8000) {
                    saveDebug(root, "No ad detected after Skip tap");
                    state = GAME;
                    stateSince = now - 2500;
                    setStatus("No ad appeared, retrying");
                }
                break;

            case AD:
                if (!adClass) {
                    int n = sp.getInt(Prefs.DONE, 0) + 1;
                    sp.edit().putInt(Prefs.DONE, n).apply();
                    state = GAME;
                    stateSince = now;
                    setStatus("Ad closed. Total: " + n);
                    break;
                }
                handleAd(root, now);
                break;
            default:
                state = GAME;
        }
    }

    private void enterAd(long now) {
        state = AD;
        stateSince = now;
        fallbackStep = 0;
        setStatus("Ad playing...");
    }

    private void handleAd(AccessibilityNodeInfo root, long now) {
        long inAd = (now - stateSince) / 1000;
        if (inAd % 5 == 0 && now - lastDump > 4000) {
            lastDump = now;
            saveDebug(root, "Ad screen, " + inAd + "s");
        }
        if (now - lastAct < 1500) return;

        if (root != null && clickClose(root)) {
            lastAct = now;
            setStatus("Ad playing, pressed close (" + inAd + "s)");
            return;
        }

        int closeAfter = sp.getInt(Prefs.CLOSE_AFTER, 35);
        if (inAd >= closeAfter && now - lastAct >= 3000) {
            lastAct = now;
            int i = fallbackStep++ % 4;
            if (i == 0) tap(0.94f, 0.06f);        // top-right X
            else if (i == 1) tap(0.06f, 0.075f);  // top-left X
            else if (i == 2) performGlobalAction(GLOBAL_ACTION_BACK);
            else tap(0.94f, 0.04f);
            setStatus("Ad " + inAd + "s: trying fallback close #" + fallbackStep);
        } else {
            setStatus("Ad playing (" + inAd + "s), waiting for close button");
        }
    }

    // ------------------------------------------------------------------ actions

    private void clickSkip(AccessibilityNodeInfo root) {
        if (root != null) {
            List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByText("skip");
            if (l != null) {
                for (AccessibilityNodeInfo n : l) {
                    if (clickNode(n)) return;
                }
            }
        }
        // Games usually draw their own buttons, so fall back to the screen position.
        tap(sp.getFloat(Prefs.SKIP_X, 0.84f), sp.getFloat(Prefs.SKIP_Y, 0.94f));
    }

    private boolean clickExtras(AccessibilityNodeInfo root) {
        String extra = sp.getString(Prefs.EXTRA, "").trim();
        if (extra.isEmpty() || root == null) return false;
        for (String w : extra.split(",")) {
            w = w.trim();
            if (w.isEmpty()) continue;
            List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByText(w);
            if (l == null) continue;
            for (AccessibilityNodeInfo n : l) {
                if (clickNode(n)) return true;
            }
        }
        return false;
    }

    /** Looks for a close / X / skip-ad control in the ad window. */
    private boolean clickClose(AccessibilityNodeInfo root) {
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        int visited = 0;
        while (!q.isEmpty() && visited < 600) {
            AccessibilityNodeInfo n = q.poll();
            visited++;
            if (n == null) continue;
            if (matchesClose(n) && clickNode(n)) return true;
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) q.add(c);
            }
        }
        return false;
    }

    private boolean matchesClose(AccessibilityNodeInfo n) {
        String t = lower(n.getText());
        String d = lower(n.getContentDescription());
        String id = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName().toLowerCase();
        for (String w : CLOSE_WORDS) {
            if (t.equals(w) || d.equals(w)) return true;
        }
        if (d.contains("close") || (t.contains("close") && t.length() < 15)) return true;
        return id.contains("close") || id.contains("dismiss") || id.contains("skip");
    }

    private static String lower(CharSequence s) {
        return s == null ? "" : s.toString().trim().toLowerCase();
    }

    private boolean clickNode(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo p = n;
        for (int i = 0; i < 4 && p != null; i++) {
            if (p.isClickable() && p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            p = p.getParent();
        }
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        if (r.width() > 0 && r.height() > 0) {
            tapPx(r.centerX(), r.centerY());
            return true;
        }
        return false;
    }

    void tap(float fx, float fy) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        tapPx(fx * dm.widthPixels, fy * dm.heightPixels);
    }

    private void tapPx(float x, float y) {
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 80))
                .build();
        dispatchGesture(g, null, null);
    }

    /** Used by the "Test tap" button: taps the Skip position after a delay. */
    void testTapLater(long delayMs) {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                tap(sp.getFloat(Prefs.SKIP_X, 0.84f), sp.getFloat(Prefs.SKIP_Y, 0.94f));
            }
        }, delayMs);
    }

    private void relaunch(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }
    }

    // ------------------------------------------------------------------ helpers

    private void stop(String msg) {
        sp.edit().putBoolean(Prefs.RUNNING, false).apply();
        releaseWake();
        setStatus(msg);
    }

    private void saveDebug(AccessibilityNodeInfo root, String why) {
        StringBuilder sb = new StringBuilder();
        sb.append(why).append("\n");
        sb.append("game class: ").append(gameClass).append("\n");
        sb.append("current class: ").append(curClass).append("\n");
        sb.append("ad detected: ").append(adClass).append("\n");
        sb.append("recent windows:\n");
        for (String r : recent) sb.append("  ").append(r).append("\n");
        sb.append("screen items:\n");
        if (root == null) {
            sb.append("  (none readable)\n");
        } else {
            ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
            q.add(root);
            int seen = 0, listed = 0;
            while (!q.isEmpty() && seen < 400 && listed < 50) {
                AccessibilityNodeInfo n = q.poll();
                seen++;
                if (n == null) continue;
                String t = lower(n.getText()), d = lower(n.getContentDescription());
                String id = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName();
                if (!t.isEmpty() || !d.isEmpty() || !id.isEmpty()) {
                    Rect r = new Rect();
                    n.getBoundsInScreen(r);
                    sb.append("  text=").append(t).append(" desc=").append(d)
                            .append(" id=").append(id).append(" ")
                            .append(r.toShortString()).append("\n");
                    listed++;
                }
                for (int i = 0; i < n.getChildCount(); i++) {
                    AccessibilityNodeInfo c = n.getChild(i);
                    if (c != null) q.add(c);
                }
            }
            if (listed == 0) sb.append("  (no readable text, nodes seen: ").append(seen).append(")\n");
        }
        sp.edit().putString(Prefs.DEBUG, sb.toString()).apply();
    }

    private void setStatus(String s) {
        if (s.equals(lastStatus)) return;
        lastStatus = s;
        sp.edit().putString(Prefs.STATUS, s).apply();
    }

    @SuppressWarnings("deprecation")
    private void acquireWake() {
        if (wakeLock != null && wakeLock.isHeld()) return;
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "adauto:run");
        wakeLock.acquire(6 * 60 * 60 * 1000L);
    }

    private void releaseWake() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
    }
}

package com.example.adauto;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class MainActivity extends Activity {

    private SharedPreferences sp;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView tvGame, tvStatus, tvService;
    private EditText etX, etY, etClose, etMax, etExtra;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            updateStatus();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = Prefs.get(this);

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        sv.addView(root);

        root.addView(text("Ad Auto", 24, true));
        root.addView(text("Taps Skip in your game, waits for the ad, closes it, repeats.", 14, false));

        tvService = text("", 14, true);
        root.addView(tvService);
        root.addView(button("1. Turn on accessibility service", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                Toast.makeText(MainActivity.this, "Open Installed apps > Ad Auto > turn ON", Toast.LENGTH_LONG).show();
            }
        }));

        tvGame = text("", 14, false);
        root.addView(button("2. Choose game", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseGame();
            }
        }));
        root.addView(tvGame);

        root.addView(text("Skip button position (% of screen, from left / from top)", 13, true));
        etX = number("84", sp.getFloat(Prefs.SKIP_X, 0.84f) * 100);
        etY = number("94", sp.getFloat(Prefs.SKIP_Y, 0.94f) * 100);
        root.addView(etX);
        root.addView(etY);
        root.addView(button("Test tap (switch to game within 5s)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
                if (AdAutoService.instance == null) {
                    Toast.makeText(MainActivity.this, "Turn on the accessibility service first", Toast.LENGTH_LONG).show();
                    return;
                }
                AdAutoService.instance.testTapLater(5000);
                Toast.makeText(MainActivity.this, "Open the game now...", Toast.LENGTH_SHORT).show();
            }
        }));

        root.addView(text("Force-close ad after N seconds (if no close button is found)", 13, true));
        etClose = number("35", sp.getInt(Prefs.CLOSE_AFTER, 35));
        root.addView(etClose);

        root.addView(text("Stop after N ads (0 = never)", 13, true));
        etMax = number("0", sp.getInt(Prefs.MAX_LOOPS, 0));
        root.addView(etMax);

        root.addView(text("Extra buttons to press after an ad, comma-separated (optional, e.g. Claim,Continue)", 13, true));
        etExtra = new EditText(this);
        etExtra.setSingleLine(true);
        etExtra.setText(sp.getString(Prefs.EXTRA, ""));
        root.addView(etExtra);

        root.addView(button("START", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                start();
            }
        }));
        root.addView(button("STOP", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sp.edit().putBoolean(Prefs.RUNNING, false).putString(Prefs.STATUS, "Stopped").apply();
                updateStatus();
            }
        }));

        tvStatus = text("", 15, true);
        root.addView(tvStatus);
        root.addView(button("Show debug info (copy and send to me)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String d = sp.getString(Prefs.DEBUG, "Nothing recorded yet. Press START and let it run for a minute first.");
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Debug info")
                        .setMessage(d)
                        .setPositiveButton("Copy", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface di, int w) {
                                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("debug", d));
                                Toast.makeText(MainActivity.this, "Copied", Toast.LENGTH_SHORT).show();
                            }
                        })
                        .setNegativeButton("Close", null)
                        .show();
            }
        }));

        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresh);
        save();
    }

    // ---------------------------------------------------------------- actions

    private void start() {
        save();
        String pkg = sp.getString(Prefs.PKG, "");
        if (pkg.isEmpty()) {
            Toast.makeText(this, "Choose a game first", Toast.LENGTH_LONG).show();
            return;
        }
        if (AdAutoService.instance == null) {
            Toast.makeText(this, "Turn on the accessibility service first", Toast.LENGTH_LONG).show();
            return;
        }
        sp.edit().putInt(Prefs.DONE, 0)
                .putBoolean(Prefs.RUNNING, true)
                .putString(Prefs.STATUS, "Starting...").apply();
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) startActivity(i);
    }

    private void chooseGame() {
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
        final List<String> labels = new ArrayList<>();
        final List<String> pkgs = new ArrayList<>();
        List<String[]> rows = new ArrayList<>();
        for (ResolveInfo ri : apps) {
            ApplicationInfo ai = ri.activityInfo.applicationInfo;
            if (ai.packageName.equals(getPackageName())) continue;
            rows.add(new String[]{ri.loadLabel(pm).toString(), ai.packageName});
        }
        Collections.sort(rows, new Comparator<String[]>() {
            @Override
            public int compare(String[] a, String[] b) {
                return a[0].compareToIgnoreCase(b[0]);
            }
        });
        for (String[] r : rows) {
            labels.add(r[0]);
            pkgs.add(r[1]);
        }
        new AlertDialog.Builder(this)
                .setTitle("Choose game")
                .setItems(labels.toArray(new String[0]), new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        sp.edit().putString(Prefs.PKG, pkgs.get(which)).apply();
                        updateStatus();
                    }
                }).show();
    }

    private void save() {
        sp.edit()
                .putFloat(Prefs.SKIP_X, f(etX, 84) / 100f)
                .putFloat(Prefs.SKIP_Y, f(etY, 94) / 100f)
                .putInt(Prefs.CLOSE_AFTER, (int) f(etClose, 35))
                .putInt(Prefs.MAX_LOOPS, (int) f(etMax, 0))
                .putString(Prefs.EXTRA, etExtra.getText().toString())
                .apply();
    }

    private void updateStatus() {
        boolean on = AdAutoService.instance != null;
        tvService.setText(on ? "Accessibility service: ON" : "Accessibility service: OFF");
        String pkg = sp.getString(Prefs.PKG, "");
        tvGame.setText(pkg.isEmpty() ? "No game chosen" : "Game: " + pkg);
        boolean running = sp.getBoolean(Prefs.RUNNING, false);
        tvStatus.setText((running ? "RUNNING  " : "STOPPED  ")
                + "Ads watched: " + sp.getInt(Prefs.DONE, 0) + "\n"
                + sp.getString(Prefs.STATUS, ""));
    }

    // ---------------------------------------------------------------- UI helpers

    private float f(EditText e, float def) {
        try {
            return Float.parseFloat(e.getText().toString().trim());
        } catch (Exception ex) {
            return def;
        }
    }

    private EditText number(String hint, float value) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setHint(hint);
        e.setText(value == (int) value ? String.valueOf((int) value) : String.valueOf(value));
        return e;
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setPadding(0, dp(8), 0, dp(4));
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setOnClickListener(l);
        return b;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}

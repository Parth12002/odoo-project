package com.example.adauto;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    static final String PKG = "pkg";
    static final String SKIP_X = "skipX";
    static final String SKIP_Y = "skipY";
    static final String CLOSE_AFTER = "closeAfter";
    static final String MAX_LOOPS = "maxLoops";
    static final String EXTRA = "extra";
    static final String RUNNING = "running";
    static final String DONE = "done";
    static final String STATUS = "status";
    static final String DEBUG = "debug";

    private Prefs() {
    }

    static SharedPreferences get(Context c) {
        return c.getApplicationContext().getSharedPreferences("adauto", Context.MODE_PRIVATE);
    }
}

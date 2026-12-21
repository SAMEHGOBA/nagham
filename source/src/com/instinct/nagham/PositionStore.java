package com.instinct.nagham;

import android.content.Context;
import android.content.SharedPreferences;

/** Last playback position per track (setting: remember the position in every song). */
public class PositionStore {

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("positions", Context.MODE_PRIVATE);
    }

    public static void save(Context c, String uri, int ms) {
        if (uri == null || ms <= 0) return;
        try { p(c).edit().putLong(uri, ms).apply(); } catch (Throwable ignored) {}
    }

    public static int get(Context c, String uri) {
        if (uri == null) return 0;
        try { return (int) p(c).getLong(uri, 0); } catch (Throwable t) { return 0; }
    }

    public static void clear(Context c) {
        try { p(c).edit().clear().apply(); } catch (Throwable ignored) {}
    }
}

package com.instinct.nagham;

import android.content.Context;

/** How a track is named on screen (setting: show file names instead of titles). */
public class Names {

    public static String title(Context c, Song s) {
        if (s == null) return "";
        if (c != null && c.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean("show_filenames", false) && s.dataPath != null) {
            String n = new java.io.File(s.dataPath).getName();
            if (n != null && !n.isEmpty()) return n;
        }
        return s.title == null ? "" : s.title;
    }
}

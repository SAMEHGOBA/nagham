package com.instinct.nagham;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Backup of an app's SharedPreferences into one JSON file, and back again.
 *
 * Deliberately app-agnostic: the caller passes its application id and the names of the
 * preference files it wants saved, so the same class can be copied into the other apps
 * unchanged. No file paths, no accounts, no network: the caller decides where the file
 * goes (the system save dialog, Google Drive, a USB stick) and hands the stream back.
 */
public class PrefsBackup {

    public static final int FORMAT = 1;

    // ---------- write ----------
    public static String exportJson(Context c, String appId, String[] files) throws Exception {
        JSONObject root = new JSONObject();
        root.put("app", appId);
        root.put("format", FORMAT);
        root.put("created", System.currentTimeMillis());
        JSONObject prefs = new JSONObject();
        for (String f : files) {
            SharedPreferences sp = c.getSharedPreferences(f, Context.MODE_PRIVATE);
            JSONObject one = new JSONObject();
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                Object v = e.getValue();
                JSONObject item = new JSONObject();
                if (v instanceof Boolean) { item.put("t", "b"); item.put("v", v); }
                else if (v instanceof Integer) { item.put("t", "i"); item.put("v", v); }
                else if (v instanceof Long) { item.put("t", "l"); item.put("v", v); }
                else if (v instanceof Float) { item.put("t", "f"); item.put("v", v); }
                else if (v instanceof Set) {
                    JSONArray a = new JSONArray();
                    for (Object o : (Set<?>) v) a.put(String.valueOf(o));
                    item.put("t", "a");
                    item.put("v", a);
                } else { item.put("t", "s"); item.put("v", String.valueOf(v)); }
                one.put(e.getKey(), item);
            }
            prefs.put(f, one);
        }
        root.put("prefs", prefs);
        return root.toString(1);
    }

    // ---------- check before touching anything ----------
    /** null when the file is ours and readable, otherwise a message to show as-is. */
    public static String check(String json, String appId) {
        try {
            JSONObject root = new JSONObject(json);
            String app = root.optString("app", "");
            if (!appId.equals(app)) return "الملف ده مش نسخة من التطبيق (" + (app.isEmpty() ? "ملف مجهول" : app) + ")";
            int fmt = root.optInt("format", 0);
            if (fmt <= 0 || fmt > FORMAT) return "نسخة بإصدار مختلف (" + fmt + ") — حدّث التطبيق الأول";
            if (root.optJSONObject("prefs") == null) return "الملف ناقص أو مش مكتمل";
            return null;
        } catch (Throwable t) {
            return "الملف مش صالح: مش JSON";
        }
    }

    public static String createdText(String json) {
        try {
            long ms = new JSONObject(json).optLong("created", 0);
            if (ms <= 0) return "تاريخ غير معروف";
            return new SimpleDateFormat("d MMM yyyy - h:mm a", new Locale("ar", "EG")).format(new Date(ms));
        } catch (Throwable t) {
            return "تاريخ غير معروف";
        }
    }

    // ---------- restore ----------
    public static void importJson(Context c, String json, String appId, String[] files) throws Exception {
        JSONObject root = new JSONObject(json);
        JSONObject prefs = root.getJSONObject("prefs");
        for (String f : files) {
            JSONObject one = prefs.optJSONObject(f);
            if (one == null) continue;
            SharedPreferences.Editor ed = c.getSharedPreferences(f, Context.MODE_PRIVATE).edit();
            ed.clear();
            java.util.Iterator<String> it = one.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONObject item = one.optJSONObject(k);
                if (item == null) continue;
                String t = item.optString("t", "s");
                switch (t) {
                    case "b": ed.putBoolean(k, item.optBoolean("v")); break;
                    case "i": ed.putInt(k, item.optInt("v")); break;
                    case "l": ed.putLong(k, item.optLong("v")); break;
                    case "f": ed.putFloat(k, (float) item.optDouble("v")); break;
                    case "a": {
                        JSONArray a = item.optJSONArray("v");
                        Set<String> set = new java.util.HashSet<>();
                        if (a != null) for (int i = 0; i < a.length(); i++) set.add(a.optString(i));
                        ed.putStringSet(k, set);
                        break;
                    }
                    default: ed.putString(k, item.optString("v", ""));
                }
            }
            ed.commit();
        }
    }
}

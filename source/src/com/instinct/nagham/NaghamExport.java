package com.instinct.nagham;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import exportkit.BundleZip;
import exportkit.Counts;
import exportkit.ExportPolicy;
import exportkit.SettingsBundle;

/**
 * Builds one ZIP with Nagham's APK, its settings and the data the user made.
 *
 * The settings travel through exportkit's allow-list: a key nobody typed here never leaves the
 * phone, including keys added by a future version. Local paths and anything that looks like a
 * credential are refused by the policy's value check as well.
 */
public class NaghamExport {

    public static final String APP_ID = NaghamExportPolicy.APP_ID;

    private static ExportPolicy policy() {
        return NaghamExportPolicy.get();
    }

    public static String settingsJson(Context c, Counts counts) {
        SharedPreferences sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        return SettingsBundle.write(APP_ID, exportableMap(sp.getAll()), policy(), counts);
    }

    /**
     * Only the plain types the kit carries, and a decimal setting keeps its value as a decimal
     * string. Nothing Android here, so the rule can be run off-device.
     */
    public static Map<String, Object> exportableMap(Map<String, ?> raw) {
        Map<String, Object> prefs = new LinkedHashMap<>();
        if (raw == null) return prefs;
        for (Map.Entry<String, ?> e : raw.entrySet()) {
            Object v = e.getValue();
            if (v instanceof Boolean || v instanceof Integer || v instanceof Long || v instanceof String) {
                prefs.put(e.getKey(), v);
            } else if (v instanceof Float || v instanceof Double) {
                // the kit carries b/i/l/s only; a decimal setting keeps its value as a decimal string
                prefs.put(e.getKey(), String.valueOf(((Number) v).doubleValue()));
            }
        }
        return prefs;
    }

    /** the data he made: playlists, favourites, listening history and the queue as it stands */
    public static Map<String, byte[]> dataFiles(Context c) {
        Map<String, byte[]> out = new LinkedHashMap<>();
        SharedPreferences lib = c.getSharedPreferences("library", Context.MODE_PRIVATE);
        try {
            out.put("data/playlists.json", utf8(lib.getString("playlists", "{}")));
        } catch (Throwable ignored) {}
        try {
            JSONArray fav = new JSONArray();
            for (String u : lib.getStringSet("fav", new HashSet<String>())) fav.put(u);
            JSONObject o = new JSONObject();
            o.put("favourites", fav);
            out.put("data/favourites.json", utf8(o.toString()));
        } catch (Throwable ignored) {}
        try {
            JSONObject history = new JSONObject();
            history.put("counts", new JSONObject(lib.getString("counts", "{}")));
            JSONObject lastPlayed = new JSONObject();
            for (Map.Entry<String, ?> e : lib.getAll().entrySet()) {
                if (e.getKey().startsWith("lp_") && e.getValue() instanceof Long) {
                    lastPlayed.put(e.getKey().substring(3), e.getValue());
                }
            }
            history.put("lastPlayed", lastPlayed);
            out.put("data/history.json", utf8(history.toString()));
        } catch (Throwable ignored) {}
        try {
            JSONObject q = new JSONObject();
            q.put("uris", new JSONArray(lib.getString("last_uris", "[]")));
            q.put("index", lib.getInt("last_index", 0));
            q.put("positionMs", lib.getInt("last_pos", 0));
            q.put("current", lib.getString("last_cur", ""));
            out.put("data/queue.json", utf8(q.toString()));
        } catch (Throwable ignored) {}
        return out;
    }

    private static byte[] utf8(String s) {
        try { return s.getBytes("UTF-8"); } catch (Throwable t) { return s.getBytes(); }
    }

    /**
     * Writes the bundle into the file the user picked. The APK is the caller's job, as the kit
     * says, and it is the whole point of a "full copy", so it is added here.
     */
    public static Counts writeTo(Context c, Uri target) throws Exception {
        Counts counts = new Counts();
        String settings = settingsJson(c, counts);
        Map<String, byte[]> entries = dataFiles(c);

        // the app itself
        try {
            File apk = new File(c.getPackageCodePath());
            if (apk.exists() && apk.length() > 0 && apk.length() < 40L * 1024 * 1024) {
                byte[] buf = new byte[(int) apk.length()];
                java.io.FileInputStream in = new java.io.FileInputStream(apk);
                int off = 0;
                while (off < buf.length) {
                    int n = in.read(buf, off, buf.length - off);
                    if (n <= 0) break;
                    off += n;
                }
                in.close();
                entries.put("nagham-" + versionName(c) + ".apk", buf);
            }
        } catch (Throwable ignored) {}

        String readme = BundleZip.readme("نغم", versionName(c), apkSha(c))
                + "\nالملف فيه كمان نسخة من التطبيق نفسه (APK) جوه الـ ZIP، عشان النسخة تفضل كاملة.\n"
                + "الأغاني في data/ متسجلة بعنوانها على الجهاز (content://) مش بمسار مجلد، "
                + "ومعناها على الموبايل ده بس.\n";
        File tmp = new File(c.getCacheDir(), "nagham-export.zip");
        BundleZip.write(tmp, readme, settings, entries);

        InputStream in = new java.io.FileInputStream(tmp);
        OutputStream os = c.getContentResolver().openOutputStream(target, "wt");
        if (os == null) throw new java.io.IOException("no write access");
        byte[] b = new byte[32768];
        int n;
        while ((n = in.read(b)) > 0) os.write(b, 0, n);
        os.flush();
        os.close();
        in.close();
        try { tmp.delete(); } catch (Throwable ignored) {}
        return counts;
    }

    private static String versionName(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; }
        catch (Throwable t) { return "unknown"; }
    }

    /** the fingerprint of the installed APK, so the file says which build it came from */
    private static String apkSha(Context c) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            java.io.FileInputStream in = new java.io.FileInputStream(new File(c.getPackageCodePath()));
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) md.update(b, 0, n);
            in.close();
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }
}

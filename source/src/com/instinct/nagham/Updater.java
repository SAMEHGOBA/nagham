package com.instinct.nagham;

import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Checks the public GitHub release feed and installs a newer APK (adapted from huda 2.26). */
public class Updater {
    static final String API = "https://api.github.com/repos/SAMEHGOBA/nagham/releases/latest";
    static final String PREFS = "nagham_upd";
    static String lastUrl = "";
    static String lastVer = "";
    static String lastSha = "";
    static long lastSize = 0;
    static boolean busy = false;
    static boolean downloaded = false;
    static boolean awaitingPerm = false;

    /** the screen that shows the update card */
    public interface Listener {
        void onUpdate(String state, String version, long size);
    }

    static Listener listener;

    static void send(JSONObject o) {
        if (listener == null) return;
        final String state = o.optString("state", "");
        final String version = o.optString("version", "");
        final long size = o.optLong("size", 0);
        final Listener l = listener;
        // always answer on the main thread
        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
            public void run() { l.onUpdate(state, version, size); }
        });
    }

    static int code(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode; }
        catch (Throwable t) { return 0; }
    }

    static String vname(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; }
        catch (Throwable t) { return ""; }
    }

    static int cmp(String a, String b) {
        String[] x = a.split("[^0-9]+"), y = b.split("[^0-9]+");
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int p = i < x.length && x[i].length() > 0 ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && y[i].length() > 0 ? Integer.parseInt(y[i]) : 0;
            if (p != q) return p > q ? 1 : -1;
        }
        return 0;
    }

    public static void check(final Context ctx, final boolean manual) {
        final SharedPreferences sp = ctx.getSharedPreferences(PREFS, 0);
        long last = sp.getLong("last", 0);
        if (!manual && System.currentTimeMillis() - last < 24L * 3600L * 1000L) return;
        new Thread(new Runnable() {
            public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(API).openConnection();
                    c.setConnectTimeout(9000);
                    c.setReadTimeout(9000);
                    c.setRequestProperty("User-Agent", "nagham-android");
                    c.setRequestProperty("Accept", "application/vnd.github+json");
                    if (c.getResponseCode() != 200) { fail(manual); return; }
                    StringBuilder sb = new StringBuilder();
                    BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                    String l;
                    while ((l = r.readLine()) != null) sb.append(l);
                    r.close();
                    JSONObject o = new JSONObject(sb.toString());
                    String tag = o.optString("tag_name", "");
                    String body = o.optString("body", "");
                    String ver = tag.replaceFirst("^[vV]", "").trim();
                    int relCode = 0;
                    Matcher m = Pattern.compile("versionCode\\s*[:=]\\s*([0-9]+)").matcher(body);
                    if (m.find()) { try { relCode = Integer.parseInt(m.group(1)); } catch (Throwable t) { } }
                    String url = "";
                    long size = 0;
                    JSONArray as = o.optJSONArray("assets");
                    if (as != null) {
                        for (int i = 0; i < as.length(); i++) {
                            JSONObject x = as.getJSONObject(i);
                            if (x.optString("name", "").toLowerCase().endsWith(".apk")) {
                                url = x.optString("browser_download_url", "");
                                size = x.optLong("size", 0);
                                break;
                            }
                        }
                    }
                    lastSha = "";
                    Matcher ms = Pattern.compile("(?i)sha-?256[^0-9a-f]{0,12}([0-9a-f]{64})").matcher(body);
                    if (ms.find()) lastSha = ms.group(1).toLowerCase();
                    if (url.length() == 0) { fail(manual); return; }
                    boolean newer = relCode > 0 ? relCode > code(ctx) : cmp(ver, vname(ctx)) > 0;
                    sp.edit().putLong("last", System.currentTimeMillis()).apply();
                    if (!newer) {
                        sp.edit().remove("p_url").remove("p_ver").remove("p_sha").remove("p_size").apply();
                        JSONObject r2 = new JSONObject();
                        r2.put("state", "current");
                        r2.put("version", vname(ctx));
                        send(r2);
                        return;
                    }
                    lastUrl = url;
                    lastVer = ver;
                    lastSize = size;
                    downloaded = false;
                    sp.edit().putString("p_url", url).putString("p_ver", ver)
                            .putString("p_sha", lastSha).putLong("p_size", size).apply();
                    JSONObject r3 = new JSONObject();
                    r3.put("state", "new");
                    r3.put("version", ver);
                    r3.put("size", size);
                    send(r3);
                } catch (Throwable t) {
                    fail(manual);
                } finally {
                    try { if (c != null) c.disconnect(); } catch (Throwable t) { }
                }
            }
        }).start();
    }

    /** bring back an update we already found, even if the daily check is throttled */
    static void restorePending(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, 0);
            String url = sp.getString("p_url", "");
            String ver = sp.getString("p_ver", "");
            long size = sp.getLong("p_size", 0);
            if (url == null || url.isEmpty() || ver.isEmpty()) return;
            if (cmp(ver, vname(ctx)) <= 0) {
                sp.edit().remove("p_url").remove("p_ver").remove("p_sha").remove("p_size").apply();
                return;
            }
            lastUrl = url;
            lastVer = ver;
            lastSha = sp.getString("p_sha", "");
            lastSize = size;
            downloaded = false;
            JSONObject o = new JSONObject();
            o.put("state", "new");
            o.put("version", ver);
            o.put("size", size);
            send(o);
        } catch (Throwable ignored) {
        }
    }

    static void fail(boolean manual) {
        if (!manual) return;
        try {
            JSONObject o = new JSONObject();
            o.put("state", "error");
            send(o);
        } catch (Throwable t) { }
    }

    static String sha256(File f) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            FileInputStream in = new FileInputStream(f);
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) md.update(b, 0, n);
            in.close();
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Throwable t) { return ""; }
    }

    static byte[] ownCert(PackageManager pm, String pkg) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                PackageManager pi0 = pm;
                android.content.pm.PackageInfo pi = pi0.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
                if (pi.signingInfo == null) return null;
                android.content.pm.Signature[] sg = pi.signingInfo.getApkContentsSigners();
                return sg != null && sg.length > 0 ? sg[0].toByteArray() : null;
            }
            android.content.pm.PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
            return pi.signatures != null && pi.signatures.length > 0 ? pi.signatures[0].toByteArray() : null;
        } catch (Throwable t) { return null; }
    }

    static byte[] fileCert(PackageManager pm, String path) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                android.content.pm.PackageInfo pi = pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES);
                if (pi == null || pi.signingInfo == null) return null;
                android.content.pm.Signature[] sg = pi.signingInfo.getApkContentsSigners();
                return sg != null && sg.length > 0 ? sg[0].toByteArray() : null;
            }
            android.content.pm.PackageInfo pi = pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES);
            if (pi == null || pi.signatures == null || pi.signatures.length == 0) return null;
            return pi.signatures[0].toByteArray();
        } catch (Throwable t) { return null; }
    }

    /** Returns null when the file is safe to install, otherwise the reason code. */
    static String verify(Context c, File f) {
        try {
            PackageManager pm = c.getPackageManager();
            String pkg = c.getPackageName();
            android.content.pm.PackageInfo dl = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
            if (dl == null || dl.packageName == null || !pkg.equals(dl.packageName)) return "badpkg";
            if (dl.versionCode <= code(c)) return "oldver";
            byte[] a = ownCert(pm, pkg);
            byte[] b = fileCert(pm, f.getAbsolutePath());
            if (a == null || b == null || !java.util.Arrays.equals(a, b)) return "badsig";
            return null;
        } catch (Throwable t) { return "badpkg"; }
    }

    public static void install(final android.app.Activity a) {
        if (lastUrl.length() == 0) {
            try { JSONObject o = new JSONObject(); o.put("state", "error"); send(o); } catch (Throwable t) { }
            return;
        }
        if (busy) {
            try { JSONObject o = new JSONObject(); o.put("state", "busy"); send(o); } catch (Throwable t) { }
            return;
        }
        final File f = new File(a.getCacheDir(), ApkProvider.FILE);
        if (downloaded && f.exists() && f.length() > 0) { openInstaller(a); return; }
        busy = true;
        try { JSONObject o = new JSONObject(); o.put("state", "downloading"); send(o); } catch (Throwable t) { }
        new Thread(new Runnable() {
            public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(lastUrl).openConnection();
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(20000);
                    c.setInstanceFollowRedirects(true);
                    c.setRequestProperty("User-Agent", "nagham-android");
                    if (c.getResponseCode() != 200) throw new IOException("http " + c.getResponseCode());
                    InputStream in = c.getInputStream();
                    FileOutputStream out = new FileOutputStream(f);
                    byte[] b = new byte[32768];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                    out.flush();
                    out.close();
                    in.close();
                    downloaded = f.length() > 0;
                } catch (Throwable t) {
                    downloaded = false;
                } finally {
                    try { if (c != null) c.disconnect(); } catch (Throwable t) { }
                    busy = false;
                }
                if (!downloaded) {
                    try { JSONObject o = new JSONObject(); o.put("state", "fail"); send(o); } catch (Throwable t) { }
                    return;
                }
                String bad = null;
                if (lastSize > 0 && f.length() != lastSize) bad = "badhash";
                else if (lastSha.length() == 64 && !lastSha.equalsIgnoreCase(sha256(f))) bad = "badhash";
                if (bad == null) bad = verify(a, f);
                if (bad != null) {
                    try { f.delete(); } catch (Throwable t) { }
                    downloaded = false;
                    try { JSONObject o = new JSONObject(); o.put("state", bad); send(o); } catch (Throwable t) { }
                    return;
                }
                a.runOnUiThread(new Runnable() {
                    public void run() { openInstaller(a); }
                });
            }
        }).start();
    }

    /** Called from onResume: continues the install once the user has allowed installs from this app. */
    public static void onResume(final android.app.Activity a) {
        if (!awaitingPerm) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) return;
        } catch (Throwable t) { return; }
        File f = new File(a.getCacheDir(), ApkProvider.FILE);
        if (!f.exists() || f.length() == 0) { awaitingPerm = false; return; }
        awaitingPerm = false;
        try { JSONObject o = new JSONObject(); o.put("state", "resume"); send(o); } catch (Throwable t) { }
        a.runOnUiThread(new Runnable() { public void run() { openInstaller(a); } });
    }

    static void openInstaller(android.app.Activity a) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
                boolean opened = false;
                try {
                    Intent s = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName()));
                    s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    a.startActivity(s);
                    opened = true;
                } catch (Throwable t) {
                    try {
                        Intent s2 = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                        s2.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        a.startActivity(s2);
                        opened = true;
                    } catch (Throwable t2) { }
                }
                awaitingPerm = opened;
                JSONObject o = new JSONObject();
                o.put("state", opened ? "perm" : "permfail");
                send(o);
                return;
            }
            Uri u = Uri.parse("content://" + ApkProvider.AUTHORITY + "/" + ApkProvider.FILE);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            JSONObject o = new JSONObject();
            o.put("state", "ready");
            send(o);
        } catch (Throwable t) {
            try { JSONObject o = new JSONObject(); o.put("state", "fail"); send(o); } catch (Throwable t2) { }
        }
    }
}

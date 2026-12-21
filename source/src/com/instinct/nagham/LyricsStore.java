package com.instinct.nagham;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LyricsStore {

    public static class Lyrics {
        public boolean synced;
        public List<Long> timesMs = new ArrayList<>();   // synced only
        public List<String> lines = new ArrayList<>();
        public String source = "";
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("lyrics", Context.MODE_PRIVATE);
    }

    public static void saveManual(Context c, Song s, String raw) {
        prefs(c).edit().putString("manual:" + s.key(), raw).apply();
        prefs(c).edit().remove("net:" + s.key()).apply();
    }

    public static boolean hasAny(Context c, Song s) {
        return prefs(c).contains("manual:" + s.key()) || prefs(c).contains("net:" + s.key());
    }

    // cheap check: any stored lyrics (manual, cached online, or a .lrc next to the file)
    public static boolean hasStored(Context c, Song s) {
        if (hasAny(c, s)) return true;
        try {
            if (s.dataPath != null) {
                java.io.File f = new java.io.File(s.dataPath);
                String name = f.getName();
                int dot = name.lastIndexOf('.');
                if (dot > 0) name = name.substring(0, dot);
                return new java.io.File(f.getParentFile(), name + ".lrc").exists();
            }
        } catch (Throwable ignored) {}
        return false;
    }

    // bulk-fetch bookkeeping: which songs we already attempted (found or not)
    public static boolean isTried(Context c, Song s) {
        return prefs(c).getStringSet("tried", new java.util.HashSet<>()).contains(s.contentUri);
    }

    public static void markTried(Context c, Song s) {
        java.util.Set<String> t = new java.util.HashSet<>(prefs(c).getStringSet("tried", new java.util.HashSet<>()));
        t.add(s.contentUri);
        prefs(c).edit().putStringSet("tried", t).apply();
    }

    // Order: manual paste > local .lrc next to song > cached online > null (caller may fetch)
    public static Lyrics loadLocal(Context c, Song s) {
        String manual = prefs(c).getString("manual:" + s.key(), null);
        if (manual != null) {
            Lyrics l = parse(manual);
            l.source = "كلمات مضافة يدوي";
            return l;
        }
        Lyrics lrc = tryLrcFile(s);
        if (lrc != null) {
            lrc.source = "ملف .lrc بجانب الأغنية";
            return lrc;
        }
        String net = prefs(c).getString("net:" + s.key(), null);
        if (net != null) {
            Lyrics l = parse(net);
            l.source = "من الإنترنت (محفوظة)";
            return l;
        }
        return null;
    }

    private static Lyrics tryLrcFile(Song s) {
        try {
            if (s.dataPath == null) return null;
            File f = new File(s.dataPath);
            String name = f.getName();
            int dot = name.lastIndexOf('.');
            if (dot > 0) name = name.substring(0, dot);
            File lrc = new File(f.getParentFile(), name + ".lrc");
            if (!lrc.exists() || !lrc.canRead()) return null;
            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(new FileReader(lrc));
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            br.close();
            return parse(sb.toString());
        } catch (Throwable t) {
            return null;
        }
    }

    // Fetch from LRCLIB (free, no key). Returns null on any failure.
    public static Lyrics fetchOnline(Context c, Song s) {
        try {
            String url = "https://lrclib.net/api/get?artist_name="
                    + URLEncoder.encode(s.displayArtist(), "UTF-8")
                    + "&track_name=" + URLEncoder.encode(s.title, "UTF-8")
                    + "&duration=" + (s.durationMs / 1000);
            String body = httpGet(url);
            if (body == null) {
                // fallback: search endpoint
                String q = "https://lrclib.net/api/search?q="
                        + URLEncoder.encode(s.title + " " + s.displayArtist(), "UTF-8");
                String arr = httpGet(q);
                if (arr == null) return null;
                org.json.JSONArray a = new org.json.JSONArray(arr);
                if (a.length() == 0) return null;
                body = a.getJSONObject(0).toString();
            }
            JSONObject o = new JSONObject(body);
            String synced = o.optString("syncedLyrics", null);
            String plain = o.optString("plainLyrics", null);
            String raw = (synced != null && !synced.isEmpty() && !synced.equals("null")) ? synced : plain;
            if (raw == null || raw.isEmpty() || raw.equals("null")) return null;
            prefs(c).edit().putString("net:" + s.key(), raw).apply();
            Lyrics l = parse(raw);
            l.source = "من الإنترنت (LRCLIB)";
            return l;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String httpGet(String u) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(u).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", "Nagham/1.0");
            if (conn.getResponseCode() != 200) return null;
            InputStream in = conn.getInputStream();
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            br.close();
            return sb.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static final Pattern LRC_TIME = Pattern.compile("\\[(\\d+):(\\d+)(?:[.:](\\d+))?\\]");

    public static Lyrics parse(String raw) {
        Lyrics l = new Lyrics();
        String[] rows = raw.split("\n");
        // pass 1: does this look like a synced LRC at all?
        boolean hasStamps = false;
        for (String row : rows) { if (LRC_TIME.matcher(row).find()) { hasStamps = true; break; } }
        for (String row : rows) {
            Matcher m = LRC_TIME.matcher(row);
            List<Long> stamps = new ArrayList<>();
            while (m.find()) {
                long min = Long.parseLong(m.group(1));
                long sec = Long.parseLong(m.group(2));
                long frac = 0;
                String g3 = m.group(3);
                if (g3 != null) {
                    frac = Long.parseLong(g3);
                    if (g3.length() == 2) frac *= 10; // centiseconds -> ms
                }
                stamps.add(min * 60000 + sec * 1000 + frac);
            }
            String text = row.replaceAll("\\[\\d+:\\d+(?:[.:]\\d+)?\\]", "").trim();
            if (!stamps.isEmpty()) {
                l.synced = true;
                for (Long t : stamps) {
                    l.timesMs.add(t);
                    l.lines.add(text);
                }
            } else if (!hasStamps && !text.isEmpty()) {
                l.lines.add(text);
            }
        }
        if (l.synced) {
            // sort by time
            List<long[]> idx = new ArrayList<>();
            for (int i = 0; i < l.timesMs.size(); i++) idx.add(new long[]{l.timesMs.get(i), i});
            java.util.Collections.sort(idx, (a, b) -> Long.compare(a[0], b[0]));
            List<Long> nt = new ArrayList<>();
            List<String> nl = new ArrayList<>();
            for (long[] p : idx) { nt.add(p[0]); nl.add(l.lines.get((int) p[1])); }
            l.timesMs = nt; l.lines = nl;
        }
        return l;
    }

    // index of the line active at position ms, -1 if before first
    public static int activeLine(Lyrics l, long ms) {
        if (l == null || !l.synced) return -1;
        int idx = -1;
        for (int i = 0; i < l.timesMs.size(); i++) {
            if (l.timesMs.get(i) <= ms) idx = i; else break;
        }
        return idx;
    }
}

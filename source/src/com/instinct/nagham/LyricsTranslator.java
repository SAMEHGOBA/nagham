package com.instinct.nagham;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

// Free machine translation via the unofficial Google Translate gtx endpoint.
// No API key, but it is undocumented and can rate-limit or break — handle failures softly.
public class LyricsTranslator {

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("lyrics", Context.MODE_PRIVATE);
    }

    public static List<String> loadCached(Context c, Song s, int expectedLines) {
        String t = prefs(c).getString("ar:" + s.key(), null);
        if (t == null) return null;
        String[] parts = t.split("\n", -1);
        if (parts.length != expectedLines) return null;
        List<String> out = new ArrayList<>();
        for (String p : parts) out.add(p);
        return out;
    }

    public static boolean isCached(Context c, Song s) {
        return prefs(c).contains("ar:" + s.key());
    }

    public static void clear(Context c, Song s) {
        prefs(c).edit().remove("ar:" + s.key()).apply();
    }

    // Translates each line to Arabic, keeping line order. Returns null on failure.
    public static List<String> translate(Context c, Song s, List<String> lines) {
        List<String> cached = loadCached(c, s, lines.size());
        if (cached != null) return cached;

        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < lines.size()) {
            // chunk up to ~1200 chars
            StringBuilder sb = new StringBuilder();
            int count = 0;
            while (i < lines.size() && sb.length() + lines.get(i).length() + 1 < 1200) {
                if (count > 0) sb.append('\n');
                sb.append(lines.get(i));
                count++;
                i++;
            }
            if (count == 0) { // single huge line: skip
                out.add("");
                i++;
                continue;
            }
            List<String> part = translateChunk(sb.toString(), count);
            if (part == null) return null;
            out.addAll(part);
            try { Thread.sleep(250); } catch (InterruptedException ignored) {}
        }
        while (out.size() < lines.size()) out.add("");

        StringBuilder cache = new StringBuilder();
        for (int k = 0; k < out.size(); k++) { if (k > 0) cache.append('\n'); cache.append(out.get(k)); }
        prefs(c).edit().putString("ar:" + s.key(), cache.toString()).apply();
        return out;
    }

    private static List<String> translateChunk(String text, int expected) {
        HttpURLConnection conn = null;
        try {
            String u = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=ar&dt=t&q="
                    + URLEncoder.encode(text, "UTF-8");
            conn = (HttpURLConnection) new URL(u).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (conn.getResponseCode() != 200) return null;
            InputStream in = conn.getInputStream();
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            StringBuilder resp = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) resp.append(line);
            br.close();

            JSONArray root = new JSONArray(resp.toString());
            JSONArray segs = root.getJSONArray(0);
            StringBuilder merged = new StringBuilder();
            for (int k = 0; k < segs.length(); k++) {
                merged.append(segs.getJSONArray(k).getString(0));
            }
            String[] parts = merged.toString().split("\n", -1);
            List<String> out = new ArrayList<>();
            if (parts.length == expected) {
                for (String p : parts) out.add(p.trim());
            } else {
                // alignment fallback: distribute proportionally, pad with empty
                for (int k = 0; k < expected; k++) {
                    int idx = (int) Math.round(k * (parts.length - 1) / (double) Math.max(1, expected - 1));
                    out.add(idx < parts.length ? parts[idx].trim() : "");
                }
            }
            return out;
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}

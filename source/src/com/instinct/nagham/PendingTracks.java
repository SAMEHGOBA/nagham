package com.instinct.nagham;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Tracks a playlist import could not place on this phone, kept so the user can link
 * them to real files later, or skip them for good. Small JSON list in its own
 * preference file; nothing leaves the device.
 */
public class PendingTracks {

    public static class Item {
        public String id = "";
        public String playlist = "";
        public String display = "";
        public String raw = "";
        public boolean skipped;
        public long addedAt;
    }

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("pending", Context.MODE_PRIVATE);
    }

    public static List<Item> all(Context c) {
        List<Item> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p(c).getString("items", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Item it = new Item();
                it.id = o.optString("id", "");
                it.playlist = o.optString("playlist", "");
                it.display = o.optString("display", "");
                it.raw = o.optString("raw", "");
                it.skipped = o.optBoolean("skipped", false);
                it.addedAt = o.optLong("added", 0);
                if (!it.id.isEmpty()) out.add(it);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static void save(Context c, List<Item> items) {
        JSONArray a = new JSONArray();
        for (Item it : items) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", it.id);
                o.put("playlist", it.playlist);
                o.put("display", it.display);
                o.put("raw", it.raw);
                o.put("skipped", it.skipped);
                o.put("added", it.addedAt);
                a.put(o);
            } catch (Throwable ignored) {
            }
        }
        p(c).edit().putString("items", a.toString()).apply();
    }

    private static String idOf(String playlist, String raw) {
        String s = playlist + "\u0000" + raw;
        return Integer.toHexString(s.hashCode()) + "-" + raw.length();
    }

    /** add the misses of one import; entries already known are left as they are */
    public static int addAll(Context c, String playlist, List<String> displays, List<String> raws) {
        if (raws == null || raws.isEmpty()) return 0;
        List<Item> items = all(c);
        java.util.Set<String> have = new java.util.HashSet<>();
        for (Item it : items) have.add(it.id);
        int added = 0;
        for (int i = 0; i < raws.size(); i++) {
            String raw = raws.get(i);
            String id = idOf(playlist, raw);
            if (have.contains(id)) continue;
            Item it = new Item();
            it.id = id;
            it.playlist = playlist;
            it.raw = raw;
            it.display = displays != null && i < displays.size() ? displays.get(i) : raw;
            it.addedAt = System.currentTimeMillis();
            items.add(it);
            have.add(id);
            added++;
        }
        save(c, items);
        return added;
    }

    public static void markResolved(Context c, String id) {
        List<Item> items = all(c);
        List<Item> keep = new ArrayList<>();
        for (Item it : items) if (!it.id.equals(id)) keep.add(it);
        save(c, keep);
    }

    public static void setSkipped(Context c, String id, boolean skipped) {
        List<Item> items = all(c);
        for (Item it : items) if (it.id.equals(id)) it.skipped = skipped;
        save(c, items);
    }

    /** how many still need a decision */
    public static int openCount(Context c) {
        int n = 0;
        for (Item it : all(c)) if (!it.skipped) n++;
        return n;
    }

    public static void clear(Context c) {
        p(c).edit().remove("items").apply();
    }
}

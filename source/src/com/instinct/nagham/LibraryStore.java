package com.instinct.nagham;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

// Persistent library data: favorites, play counts, playlists, last played state.
// Song identity = contentUri string (stable across rescans).
public class LibraryStore {

    private static SharedPreferences p(Context c) { return c.getSharedPreferences("library", Context.MODE_PRIVATE); }

    // ---------- favorites ----------
    public static Set<String> getFavorites(Context c) {
        return new HashSet<>(p(c).getStringSet("fav", new HashSet<>()));
    }

    public static boolean isFavorite(Context c, String uri) {
        return p(c).getStringSet("fav", new HashSet<>()).contains(uri);
    }

    public static boolean toggleFavorite(Context c, String uri) {
        Set<String> s = getFavorites(c);
        boolean now;
        if (s.contains(uri)) { s.remove(uri); now = false; } else { s.add(uri); now = true; }
        p(c).edit().putStringSet("fav", s).apply();
        return now;
    }

    // ---------- play counts ----------
    private static JSONObject counts(Context c) {
        try { return new JSONObject(p(c).getString("counts", "{}")); } catch (Throwable t) { return new JSONObject(); }
    }

    public static int getCount(Context c, String uri) {
        return counts(c).optInt(uri, 0);
    }

    public static void bump(Context c, String uri) {
        JSONObject o = counts(c);
        try { o.put(uri, o.optInt(uri, 0) + 1); } catch (Throwable ignored) {}
        p(c).edit().putString("counts", o.toString()).apply();
    }

    // ---------- playlists ----------
    private static JSONObject playlists(Context c) {
        try { return new JSONObject(p(c).getString("playlists", "{}")); } catch (Throwable t) { return new JSONObject(); }
    }

    // last time a song actually started playing (ms), 0 = never
    public static void markPlayed(Context c, String uri) {
        p(c).edit().putLong("lp_" + uri, System.currentTimeMillis()).apply();
    }

    public static long getLastPlayed(Context c, String uri) {
        return p(c).getLong("lp_" + uri, 0L);
    }

    public static List<String> getPlaylistNames(Context c) {
        List<String> out = new ArrayList<>();
        for (Iterator<String> it = playlists(c).keys(); it.hasNext();) out.add(it.next());
        java.util.Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    public static List<String> getPlaylist(Context c, String name) {
        List<String> out = new ArrayList<>();
        JSONArray a = playlists(c).optJSONArray(name);
        if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        return out;
    }

    // every playlist that already holds this song (used by the add-to-playlist sheet + now playing)
    public static List<String> playlistsContaining(Context c, String uri) {
        List<String> out = new ArrayList<>();
        JSONObject o = playlists(c);
        for (Iterator<String> it = o.keys(); it.hasNext();) {
            String name = it.next();
            JSONArray a = o.optJSONArray(name);
            if (a == null) continue;
            for (int i = 0; i < a.length(); i++) {
                if (uri != null && uri.equals(a.optString(i))) { out.add(name); break; }
            }
        }
        java.util.Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    public static void createPlaylist(Context c, String name) {
        JSONObject o = playlists(c);
        if (o.has(name)) return;
        try { o.put(name, new JSONArray()); } catch (Throwable ignored) {}
        p(c).edit().putString("playlists", o.toString()).apply();
    }

    public static void deletePlaylist(Context c, String name) {
        JSONObject o = playlists(c);
        o.remove(name);
        p(c).edit().putString("playlists", o.toString()).remove("pl_art:" + name).apply();
    }

    public static void addToPlaylist(Context c, String name, String uri) {
        JSONObject o = playlists(c);
        try {
            JSONArray a = o.optJSONArray(name);
            if (a == null) a = new JSONArray();
            for (int i = 0; i < a.length(); i++) if (uri.equals(a.optString(i))) return; // no dupes
            a.put(uri);
            o.put(name, a);
        } catch (Throwable ignored) {}
        p(c).edit().putString("playlists", o.toString()).apply();
    }

    public static void removeFromPlaylist(Context c, String name, String uri) {
        JSONObject o = playlists(c);
        try {
            JSONArray a = o.optJSONArray(name);
            if (a == null) return;
            JSONArray n = new JSONArray();
            for (int i = 0; i < a.length(); i++) if (!uri.equals(a.optString(i))) n.put(a.optString(i));
            o.put(name, n);
        } catch (Throwable ignored) {}
        p(c).edit().putString("playlists", o.toString()).apply();
    }

    public static void moveInPlaylist(Context c, String name, int from, int to) {
        JSONObject o = playlists(c);
        try {
            JSONArray a = o.optJSONArray(name);
            if (a == null || from < 0 || from >= a.length() || to < 0 || to >= a.length() || from == to) return;
            String moved = a.getString(from);
            JSONArray n = new JSONArray();
            for (int i = 0; i < a.length(); i++) if (i != from) n.put(a.getString(i));
            JSONArray m = new JSONArray();
            for (int i = 0; i < n.length(); i++) {
                if (i == to) m.put(moved);
                m.put(n.getString(i));
            }
            if (to >= n.length()) m.put(moved);
            o.put(name, m);
        } catch (Throwable ignored) {}
        p(c).edit().putString("playlists", o.toString()).apply();
    }

    public static void replacePlaylist(Context c, String name, List<String> uris) {
        JSONObject o = playlists(c);
        try {
            JSONArray a = new JSONArray();
            for (String u : uris) a.put(u);
            o.put(name, a);
        } catch (Throwable ignored) {}
        p(c).edit().putString("playlists", o.toString()).apply();
    }

    // ---------- playlist artwork (image copied into app files) ----------
    public static void setPlaylistArt(Context c, String name, String path) {
        p(c).edit().putString("pl_art:" + name, path).apply();
    }

    public static String getPlaylistArt(Context c, String name) {
        return p(c).getString("pl_art:" + name, null);
    }

    // ---------- display overrides for song info (title/artist shown in-app) ----------
    // custom cover chosen by the user (in-app only; the audio file itself is never rewritten)
    private static JSONObject covers(Context c) {
        try { return new JSONObject(p(c).getString("covers", "{}")); } catch (Throwable t) { return new JSONObject(); }
    }

    public static void setCover(Context c, String uri, String path) {
        JSONObject o = covers(c);
        try { o.put(uri, path); } catch (Throwable ignored) {}
        p(c).edit().putString("covers", o.toString()).apply();
    }

    public static String getCover(Context c, String uri) {
        return covers(c).optString(uri, null);
    }

    public static void setMetaOverride(Context c, String uri, String title, String artist) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", title);
            o.put("a", artist);
            p(c).edit().putString("meta:" + uri, o.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public static void clearMetaOverride(Context c, String uri) {
        try { p(c).edit().remove("meta:" + uri).apply(); } catch (Throwable ignored) {}
    }

    // returns {title, artist} or null
    public static String[] getMetaOverride(Context c, String uri) {
        try {
            String s = p(c).getString("meta:" + uri, null);
            if (s == null) return null;
            JSONObject o = new JSONObject(s);
            return new String[]{o.optString("t", null), o.optString("a", null)};
        } catch (Throwable t) { return null; }
    }

    // ---------- last played ----------
    public static void saveLast(Context c, List<Song> playlist, int index, int posMs) {
        try {
            JSONArray a = new JSONArray();
            for (Song s : playlist) a.put(s.contentUri);
            String cur = (index >= 0 && index < playlist.size()) ? playlist.get(index).contentUri : "";
            p(c).edit()
                    .putString("last_uris", a.toString())
                    .putInt("last_index", index)
                    .putInt("last_pos", posMs)
                    .putString("last_cur", cur)
                    .apply();
        } catch (Throwable ignored) {}
    }

    /** the uri of the song that was playing, so the restore does not depend on index arithmetic */
    public static String getLastUri(Context c) {
        try { return p(c).getString("last_cur", ""); } catch (Throwable t) { return ""; }
    }

    // returns null if nothing saved
    public static List<String> getLastUris(Context c) {
        try {
            JSONArray a = new JSONArray(p(c).getString("last_uris", "[]"));
            List<String> out = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
            return out.isEmpty() ? null : out;
        } catch (Throwable t) { return null; }
    }

    public static int getLastIndex(Context c) { return p(c).getInt("last_index", 0); }
    public static int getLastPos(Context c) { return p(c).getInt("last_pos", 0); }
}

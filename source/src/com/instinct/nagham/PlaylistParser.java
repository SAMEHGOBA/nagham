package com.instinct.nagham;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads a playlist file (M3U / M3U8 / PLS) into playlists of raw entries.
 * Plain Java on purpose: no Android classes, so it can be compiled and tested off-device.
 */
public class PlaylistParser {

    public static class Entry {
        public String raw;        // the line as written: path, file:// URI or content:// URI
        public String titleHint;  // from #EXTINF or TitleN=
        public long durationMs = -1;
    }

    public static class Playlist {
        public String name;
        public final List<Entry> entries = new ArrayList<>();
    }

    public static class Result {
        public final List<Playlist> playlists = new ArrayList<>();
        public String encoding = "UTF-8";
        public String format = "m3u";
        public int skippedStreams;

        public int totalEntries() {
            int n = 0;
            for (Playlist p : playlists) n += p.entries.size();
            return n;
        }
    }

    public static Result parse(byte[] bytes, String nameHint) {
        Result r = new Result();
        String[] enc = new String[1];
        String text = decode(bytes, enc);
        r.encoding = enc[0];
        boolean pls = text.toLowerCase(Locale.ROOT).contains("[playlist]");
        if (pls) {
            r.format = "pls";
            parsePls(text, r, nameHint);
        } else {
            r.format = "m3u";
            parseM3u(text, r, nameHint);
        }
        return r;
    }

    // ---------- text ----------
    static String decode(byte[] b, String[] encOut) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) {
            encOut[0] = "UTF-8 (BOM)";
            return new String(b, 3, b.length - 3, StandardCharsets.UTF_8);
        }
        try {
            String s = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b)).toString();
            encOut[0] = "UTF-8";
            return s;
        } catch (CharacterCodingException ignored) {
        }
        encOut[0] = "Windows-1256";
        return Cp1256.decode(b);
    }

    private static String[] lines(String text) {
        return text.split("\r\n|\n|\r");
    }

    private static boolean isStream(String s) {
        String l = s.toLowerCase(Locale.ROOT);
        return l.startsWith("http://") || l.startsWith("https://") || l.startsWith("rtsp://")
                || l.startsWith("mms://") || l.startsWith("icy://");
    }

    // ---------- m3u ----------
    private static void parseM3u(String text, Result r, String nameHint) {
        Playlist cur = new Playlist();
        cur.name = nameHint;
        String pendingTitle = null;
        long pendingDur = -1;
        for (String line : lines(text)) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            String up = t.toUpperCase(Locale.ROOT);
            if (up.startsWith("#EXTINF")) {
                int comma = t.indexOf(',');
                if (comma >= 0) {
                    String meta = t.substring(0, comma);
                    String title = t.substring(comma + 1).trim();
                    pendingTitle = title.isEmpty() ? null : title;
                    int colon = meta.indexOf(':');
                    if (colon >= 0) {
                        String num = meta.substring(colon + 1).trim();
                        try {
                            pendingDur = (long) (Double.parseDouble(num) * 1000);
                        } catch (Exception ignored) {
                        }
                    }
                }
                continue;
            }
            if (up.startsWith("#PLAYLIST:")) {
                if (!cur.entries.isEmpty()) r.playlists.add(cur);
                cur = new Playlist();
                cur.name = t.substring(t.indexOf(':') + 1).trim();
                pendingTitle = null;
                pendingDur = -1;
                continue;
            }
            if (t.startsWith("#")) continue;
            if (isStream(t)) {
                r.skippedStreams++;
                pendingTitle = null;
                pendingDur = -1;
                continue;
            }
            Entry e = new Entry();
            e.raw = t;
            e.titleHint = pendingTitle;
            e.durationMs = pendingDur;
            cur.entries.add(e);
            pendingTitle = null;
            pendingDur = -1;
        }
        if (!cur.entries.isEmpty()) r.playlists.add(cur);
    }

    // ---------- pls ----------
    private static void parsePls(String text, Result r, String nameHint) {
        TreeMap<Integer, Entry> files = new TreeMap<>();
        TreeMap<Integer, String> titles = new TreeMap<>();
        TreeMap<Integer, Long> durs = new TreeMap<>();
        Playlist cur = new Playlist();
        cur.name = nameHint;
        boolean sawHeader = false;
        for (String line : lines(text)) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            String low = t.toLowerCase(Locale.ROOT);
            if (low.equals("[playlist]")) {
                if (sawHeader) {
                    cur = flushPls(r, cur, files, titles, durs);
                    files.clear();
                    titles.clear();
                    durs.clear();
                }
                sawHeader = true;
                continue;
            }
            int eq = t.indexOf('=');
            if (eq <= 0) continue;
            String key = t.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String val = t.substring(eq + 1).trim();
            if (val.isEmpty()) continue;
            if (key.startsWith("file")) {
                int n = num(key.substring(4));
                if (n > 0) {
                    Entry e = new Entry();
                    e.raw = val;
                    files.put(n, e);
                }
            } else if (key.startsWith("title")) {
                int n = num(key.substring(5));
                if (n > 0) titles.put(n, val);
            } else if (key.startsWith("length")) {
                int n = num(key.substring(6));
                if (n > 0) {
                    try {
                        durs.put(n, (long) (Double.parseDouble(val) * 1000));
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        flushPls(r, cur, files, titles, durs);
    }

    private static Playlist flushPls(Result r, Playlist cur, TreeMap<Integer, Entry> files,
                                     TreeMap<Integer, String> titles, TreeMap<Integer, Long> durs) {
        for (Map.Entry<Integer, Entry> me : files.entrySet()) {
            Entry e = me.getValue();
            String ti = titles.get(me.getKey());
            if (ti != null && !ti.isEmpty()) e.titleHint = ti;
            Long d = durs.get(me.getKey());
            if (d != null) e.durationMs = d;
            if (isStream(e.raw)) {
                r.skippedStreams++;
                continue;
            }
            cur.entries.add(e);
        }
        if (!cur.entries.isEmpty()) r.playlists.add(cur);
        return new Playlist();
    }

    private static int num(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) if (Character.isDigit(s.charAt(i))) sb.append(s.charAt(i));
        if (sb.length() == 0) return -1;
        try {
            return Integer.parseInt(sb.toString());
        } catch (Exception e) {
            return -1;
        }
    }
}

package com.instinct.nagham;

import java.util.List;
import java.util.Locale;

/**
 * Matches a playlist entry (a path or URI written by another app, maybe on another
 * computer) to a song that is actually in this library. Three levels of confidence so
 * the caller can keep exact hits apart from guesses. Plain Java, no Android classes.
 */
public class PlaylistMatcher {

    public static final int NONE = 0, LOOSE = 1, STRICT = 2;

    public static class Cand {
        public final String uri, path, title, artist;

        public Cand(String uri, String path, String title, String artist) {
            this.uri = uri;
            this.path = path;
            this.title = title;
            this.artist = artist;
        }
    }

    public static class Hit {
        public int index = -1;
        public int confidence = NONE;
    }

    public static Hit match(String raw, String titleHint, List<Cand> lib) {
        Hit h = new Hit();
        if (raw == null) return h;
        String entry = raw.trim();
        if (entry.isEmpty()) return h;
        String clean = clean(entry);

        // 1) exact uri as written
        for (int i = 0; i < lib.size(); i++) {
            Cand c = lib.get(i);
            if (c.uri != null && c.uri.equals(entry)) return hit(h, i, STRICT);
        }
        // 2) exact path, after cleaning (percent-decoding, slashes, scheme)
        for (int i = 0; i < lib.size(); i++) {
            Cand c = lib.get(i);
            if (c.path != null && eq(c.path, clean)) return hit(h, i, STRICT);
        }
        // 3) the tail of the path: what survives a Windows path or another music folder
        String[] segs = clean.split("/");
        if (segs.length >= 2) {
            String tail2 = segs[segs.length - 2] + "/" + segs[segs.length - 1];
            for (int i = 0; i < lib.size(); i++) {
                Cand c = lib.get(i);
                if (c.path != null && pathEndsWith(c.path, tail2)) return hit(h, i, STRICT);
            }
        }
        if (segs.length >= 3) {
            String tail3 = segs[segs.length - 3] + "/" + segs[segs.length - 2] + "/" + segs[segs.length - 1];
            for (int i = 0; i < lib.size(); i++) {
                Cand c = lib.get(i);
                if (c.path != null && pathEndsWith(c.path, tail3)) return hit(h, i, STRICT);
            }
        }
        // 4) file name, then file name without extension
        String base = baseName(clean);
        if (base != null) {
            for (int i = 0; i < lib.size(); i++) {
                Cand c = lib.get(i);
                if (c.path != null && eq(base, baseName(c.path))) return hit(h, i, STRICT);
            }
            String noExt = stripExt(base);
            for (int i = 0; i < lib.size(); i++) {
                Cand c = lib.get(i);
                if (c.path != null && eq(noExt, stripExt(baseName(c.path)))) return hit(h, i, STRICT);
            }
            // 5) file name against the title
            String n = norm(noExt);
            if (n.length() >= 2) {
                for (int i = 0; i < lib.size(); i++) {
                    Cand c = lib.get(i);
                    if (n.equals(norm(c.title))) return hit(h, i, LOOSE);
                }
            }
        }
        // 6) the title the other app wrote (#EXTINF / TitleN)
        if (titleHint != null && !titleHint.trim().isEmpty()) {
            String hint = titleHint.trim();
            int dash = hint.lastIndexOf(" - ");
            String t = dash > 0 ? hint.substring(dash + 3).trim() : hint;
            String n = norm(t);
            if (n.length() >= 2) {
                for (int i = 0; i < lib.size(); i++) {
                    Cand c = lib.get(i);
                    if (n.equals(norm(c.title))) return hit(h, i, LOOSE);
                }
                if (n.length() >= 4) {
                    for (int i = 0; i < lib.size(); i++) {
                        Cand c = lib.get(i);
                        String ct = norm(c.title);
                        if (ct.length() >= 4 && (ct.contains(n) || n.contains(ct))) return hit(h, i, LOOSE);
                    }
                }
            }
        }
        return h;
    }

    private static Hit hit(Hit h, int i, int conf) {
        h.index = i;
        h.confidence = conf;
        return h;
    }

    /** percent-decode, unify slashes, drop the scheme and a Windows drive's leading slash */
    public static String clean(String raw) {
        String s = raw.trim();
        String low = s.toLowerCase(Locale.ROOT);
        if (low.startsWith("file://")) {
            s = s.substring("file://".length());
            s = pct(s);
            if (s.startsWith("/") && s.length() > 2 && s.charAt(2) == ':') s = s.substring(1);
        } else if (low.startsWith("file:")) {
            s = pct(s.substring("file:".length()));
            if (s.startsWith("//")) s = s.substring(2);
            if (s.startsWith("/") && s.length() > 2 && s.charAt(2) == ':') s = s.substring(1);
        } else {
            s = pct(s);
        }
        s = s.replace('\\', '/');
        while (s.startsWith("./")) s = s.substring(2);
        return s;
    }

    /** %XX -> bytes -> UTF-8 text (Arabic names in file:// URIs are UTF-8 percent-encoded) */
    static String pct(String s) {
        if (s.indexOf('%') < 0) return s;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) + lo);
                    i += 2;
                    continue;
                }
            }
            byte[] b = String.valueOf(ch).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            out.write(b, 0, b.length);
        }
        return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
    }

    static String baseName(String p) {
        if (p == null) return null;
        int i = p.lastIndexOf('/');
        String b = i >= 0 ? p.substring(i + 1) : p;
        return b.isEmpty() ? null : b;
    }

    static String stripExt(String n) {
        if (n == null) return null;
        int d = n.lastIndexOf('.');
        return d > 0 ? n.substring(0, d) : n;
    }

    private static boolean pathEndsWith(String path, String tail) {
        String p = path.replace('\\', '/');
        return eq(p, tail) || p.toLowerCase(Locale.ROOT).endsWith("/" + tail.toLowerCase(Locale.ROOT));
    }

    private static boolean eq(String a, String b) {
        return a != null && b != null && a.equalsIgnoreCase(b);
    }

    /** lowercase, no extension, no Arabic diacritics, letters and digits only */
    static String norm(String s) {
        if (s == null) return "";
        String t = stripExt(s.trim()).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= 0x064B && c <= 0x0652) continue;   // Arabic diacritics
            if (c == 0x0640) continue;                  // tatweel
            if (Character.isLetterOrDigit(c)) sb.append(c);
        }
        return sb.toString();
    }
}

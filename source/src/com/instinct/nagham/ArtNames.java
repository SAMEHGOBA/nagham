package com.instinct.nagham;

import java.util.Locale;

/**
 * Name handling for artist artwork lookups: cleaning an artist tag, comparing two
 * names across scripts, and a rough Arabic-to-Latin transliteration for a retry.
 * Plain Java, no Android classes, so it can be tested off-device.
 */
public class ArtNames {

    /** drop "feat./ft./&/with" tails and the " - Topic" suffix, keep the main artist */
    public static String coreArtist(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.isEmpty()) return "";
        String low = t.toLowerCase(Locale.ROOT);
        int cut = -1;
        String[] marks = {" feat.", " feat ", " ft.", " ft ", " featuring ", " & ", " and ", " with ", ",", "؛", "|"};
        for (String m : marks) {
            int i = low.indexOf(m);
            if (i > 0 && (cut < 0 || i < cut)) cut = i;
        }
        if (cut > 0) t = t.substring(0, cut);
        if (t.toLowerCase(Locale.ROOT).endsWith(" - topic")) t = t.substring(0, t.length() - 8);
        return t.trim();
    }

    /** lowercase, no diacritics, unified letter shapes, letters and digits only */
    public static String normalize(String s) {
        if (s == null) return "";
        String t = s.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= 0x064B && c <= 0x0652) continue;   // Arabic diacritics
            if (c == 0x0670) continue;                  // superscript alef
            if (c == 0x0640) continue;                  // tatweel
            if (c == 0x0623 || c == 0x0625 || c == 0x0622 || c == 0x0671) c = 0x0627; // أ إ آ ٱ -> ا
            else if (c == 0x0649) c = 0x064A;           // ى -> ي
            else if (c == 0x0629) c = 0x0647;           // ة -> ه
            else if (c == 0x0624) c = 0x0648;           // ؤ -> و
            else if (c == 0x0626) c = 0x064A;           // ئ -> ي
            if (Character.isLetterOrDigit(c)) sb.append(c);
        }
        return sb.toString();
    }

    /** how many Arabic letters the string has */
    public static int arabicLetters(String s) {
        if (s == null) return 0;
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x0600 && c <= 0x06FF) n++;
        }
        return n;
    }

    /** rough Arabic -> Latin, enough to retry a search in the other script */
    public static String translit(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x064B && c <= 0x0652) continue;
            switch (c) {
                case 0x0627: sb.append('a'); break;   // ا
                case 0x0623: case 0x0625: case 0x0622: sb.append('a'); break;
                case 0x0628: sb.append('b'); break;
                case 0x062A: sb.append('t'); break;
                case 0x062B: sb.append("th"); break;
                case 0x062C: sb.append('g'); break;
                case 0x062D: sb.append('h'); break;
                case 0x062E: sb.append("kh"); break;
                case 0x062F: sb.append('d'); break;
                case 0x0630: sb.append("dh"); break;
                case 0x0631: sb.append('r'); break;
                case 0x0632: sb.append('z'); break;
                case 0x0633: sb.append('s'); break;
                case 0x0634: sb.append("sh"); break;
                case 0x0635: sb.append('s'); break;
                case 0x0636: sb.append('d'); break;
                case 0x0637: sb.append('t'); break;
                case 0x0638: sb.append('z'); break;
                case 0x0639: sb.append('a'); break;
                case 0x063A: sb.append("gh"); break;
                case 0x0641: sb.append('f'); break;
                case 0x0642: sb.append('q'); break;
                case 0x0643: sb.append('k'); break;
                case 0x0644: sb.append('l'); break;
                case 0x0645: sb.append('m'); break;
                case 0x0646: sb.append('n'); break;
                case 0x0647: sb.append('h'); break;
                case 0x0648: sb.append('w'); break;
                case 0x0649: sb.append('a'); break;
                case 0x064A: sb.append('y'); break;
                case 0x0629: sb.append('a'); break;
                case 0x0621: break;
                default:
                    if (c < 0x0600) sb.append(c);
            }
        }
        String out = sb.toString().replaceAll("\\s+", " ").trim();
        return out.isEmpty() ? "" : out;
    }

    /** 0..1, 1 = identical after normalising */
    public static double similarity(String a, String b) {
        String x = normalize(a), y = normalize(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        if (x.equals(y)) return 1.0;
        int n = x.length(), m = y.length();
        int[] prev = new int[m + 1], cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            for (int j = 1; j <= m; j++) {
                int cost = x.charAt(i - 1) == y.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev; prev = cur; cur = t;
        }
        int dist = prev[m];
        return 1.0 - ((double) dist / Math.max(n, m));
    }
}

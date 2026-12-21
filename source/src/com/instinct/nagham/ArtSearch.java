package com.instinct.nagham;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads the artist list out of a Deezer search response without a JSON library,
 * so the whole search-and-score path can be tested off-device.
 * Tolerates anything: a Deezer error body, an empty body or junk returns an empty list.
 */
public class ArtSearch {

    public static class Cand {
        public String name = "";
        public String picture = "";
        public int fans;
    }

    public static List<Cand> parseDeezer(String json) {
        List<Cand> out = new ArrayList<>();
        if (json == null) return out;
        int dataAt = json.indexOf("\"data\"");
        if (dataAt < 0) return out;                 // error body or not a search response
        int arr = json.indexOf('[', dataAt);
        if (arr < 0) return out;

        int depth = 0;
        boolean inStr = false, esc = false;
        Cand cur = null;
        String lastKey = null;
        StringBuilder tok = new StringBuilder();

        for (int i = arr + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inStr) {
                if (esc) { tok.append(c); esc = false; }
                else if (c == '\\') esc = true;
                else if (c == '"') {
                    inStr = false;
                    if (depth == 1 && lastKey == null) {
                        lastKey = tok.toString();   // this string is a key
                        tok.setLength(0);
                        continue;
                    }
                    if (depth == 1 && cur != null && lastKey != null) {
                        String v = tok.toString();
                        if (lastKey.equals("name")) cur.name = v;
                        else if (lastKey.equals("picture_xl")) cur.picture = v;
                        lastKey = null;
                        tok.setLength(0);
                        continue;
                    }
                    tok.setLength(0);
                } else tok.append(c);
                continue;
            }
            if (c == '"') { inStr = true; tok.setLength(0); continue; }
            if (c == '{') {
                depth++;
                if (depth == 1) { cur = new Cand(); lastKey = null; }
                continue;
            }
            if (c == '}') {
                if (depth == 1 && cur != null) {
                    if (cur.picture == null || cur.picture.isEmpty()) {
                        // no xl art: skip
                    } else out.add(cur);
                    cur = null;
                }
                depth--;
                if (depth < 0) break;
                continue;
            }
            if (c == ']' && depth == 0) break;
            if (depth == 1 && Character.isDigit(c)) {
                int j = i;
                StringBuilder num = new StringBuilder();
                while (j < json.length() && (Character.isDigit(json.charAt(j)) || json.charAt(j) == '-')) {
                    num.append(json.charAt(j));
                    j++;
                }
                if ("nb_fan".equals(lastKey) && cur != null) {
                    try { cur.fans = Integer.parseInt(num.toString()); } catch (Exception ignored) {}
                    lastKey = null;
                }
                i = j - 1;
                continue;
            }
            if (c == ',' && depth == 1) { lastKey = null; }
        }
        return out;
    }

    /** "https://api.deezer.com/search/artist?q=..." for a query */
    public static String searchUrl(String query) {
        try {
            return "https://api.deezer.com/search/artist?limit=10&q="
                    + java.net.URLEncoder.encode(query, "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    /** first artist name out of a Deezer track search: {"data":[{"artist":{"name":"..."} */
    public static String firstArtistNameFromTrackSearch(String json) {
        if (json == null) return "";
        int at = json.indexOf("\"artist\":{");
        if (at < 0) return "";
        int nameAt = json.indexOf("\"name\":\"", at);
        if (nameAt < 0) return "";
        int start = nameAt + 8;
        int end = json.indexOf('"', start);
        if (end <= start) return "";
        return json.substring(start, end);
    }

    /** album artwork out of an iTunes search response, at the size we want */
    public static String itunesArtwork(String json, int size) {
        if (json == null) return "";
        int at = json.indexOf("\"artworkUrl100\":\"");
        if (at < 0) return "";
        int start = at + 17;
        int end = json.indexOf('"', start);
        if (end <= start) return "";
        String url = json.substring(start, end).replace("\\/", "/");
        return url.replace("100x100bb", size + "x" + size + "bb");
    }

    public static String trackSearchUrl(String artist, String title) {
        try {
            String q = (artist == null ? "" : artist) + " " + (title == null ? "" : title);
            return "https://api.deezer.com/search?limit=5&q="
                    + java.net.URLEncoder.encode(q.trim(), "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    public static String itunesAlbumUrl(String artist, String title) {
        try {
            String q = (artist == null ? "" : artist) + " " + (title == null ? "" : title);
            return "https://itunes.apple.com/search?entity=album&limit=1&term="
                    + java.net.URLEncoder.encode(q.trim(), "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }
}

package com.instinct.nagham;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.List;

/**
 * Artist artwork from Deezer: search, pick, download, and a local cache so the same
 * artist is fetched once. Every method that touches the network is blocking and must
 * be called off the UI thread. Nothing here throws: a failure comes back as found=false
 * with a short reason, so the app can say "no picture" and carry on.
 */
public class ArtistArt {

    public static class Result {
        public boolean found;
        public String pictureUrl = "";
        public String matchedName = "";
        public String reason = "";
        public int fans;
        public boolean fromCache;
        public String source = "";
    }

    private static final String UA = "Nagham/2.19 (Android)";
    private static final int MAX_JSON = 512 * 1024;
    private static final int MAX_IMAGE = 6 * 1024 * 1024;

    // ---------- cache ----------
    public static File cacheDir(Context c) {
        File d = new File(c.getFilesDir(), "artcache");
        if (!d.exists()) {
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
        }
        return d;
    }

    public static String cacheKey(String artist) {
        String n = ArtNames.normalize(ArtNames.coreArtist(artist));
        if (n.isEmpty()) n = "unknown";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] h = md.digest(n.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", h[i]));
            return sb.toString();
        } catch (Exception e) {
            return "k" + Math.abs(n.hashCode());
        }
    }

    public static File cached(Context c, String artist) {
        File f = new File(cacheDir(c), cacheKey(artist) + ".jpg");
        return f.exists() && f.length() > 0 ? f : null;
    }

    // ---------- search ----------
    public static Result search(String artistTag) {
        Result r = new Result();
        String query = ArtNames.coreArtist(artistTag);
        if (query == null || query.trim().length() < 2) {
            r.reason = "اسم الفنان قصير أوي";
            return r;
        }
        r = searchOnce(query);
        if (!r.found && ArtNames.arabicLetters(query) >= 2) {
            String latin = ArtNames.translit(query);
            if (latin.length() >= 3) {
                Result r2 = searchOnce(latin);
                if (r2.found) {
                    r2.reason = "بعد ما دوّرنا بالحروف اللاتينية";
                    return r2;
                }
            }
        }
        return r;
    }

    private static Result searchOnce(String query) {
        Result r = new Result();
        String url = ArtSearch.searchUrl(query);
        if (url == null) { r.reason = "مش قادر أبني البحث"; return r; }
        String json;
        try {
            json = get(url, MAX_JSON);
        } catch (Throwable t) {
            r.reason = "مفيش اتصال بالإنترنت";
            return r;
        }
        List<ArtSearch.Cand> cands = ArtSearch.parseDeezer(json);
        if (cands.isEmpty()) {
            r.reason = "مفيش نتايج للاسم ده";
            return r;
        }
        String[] names = new String[cands.size()];
        int[] fans = new int[cands.size()];
        for (int i = 0; i < cands.size(); i++) {
            names[i] = cands.get(i).name;
            fans[i] = cands.get(i).fans;
        }
        ArtMatch.Pick p = ArtMatch.pick(query, names, fans);
        if (p.index < 0) {
            r.reason = p.reason.isEmpty() ? "مفيش تطابق واثق" : p.reason;
            return r;
        }
        ArtSearch.Cand hit = cands.get(p.index);
        r.found = true;
        r.matchedName = hit.name;
        r.pictureUrl = hit.picture;
        r.fans = hit.fans;
        r.reason = p.reason;
        return r;
    }

    /**
     * Wider search, for the artists the plain artist search misses: the artist name,
     * then the artist name found through a track search by song title, then an album
     * cover from iTunes. Every step is optional and a failure just moves on.
     */
    public static Result searchDeep(String artistTag, String songTitle) {
        Result r = search(artistTag);
        if (r.found) {
            r.source = "Deezer — صورة الفنان";
            return r;
        }
        String title = songTitle == null ? "" : songTitle.trim();
        if (!title.isEmpty()) {
            String url = ArtSearch.trackSearchUrl(ArtNames.coreArtist(artistTag), title);
            if (url != null) {
                try {
                    String json = get(url, MAX_JSON);
                    String found = ArtSearch.firstArtistNameFromTrackSearch(json);
                    if (found != null && !found.trim().isEmpty()) {
                        Result r2 = search(found);
                        if (r2.found) {
                            r2.source = "Deezer — عن طريق اسم الأغنية («" + found + "»)";
                            return r2;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            String iu = ArtSearch.itunesAlbumUrl(ArtNames.coreArtist(artistTag), title);
            if (iu != null) {
                try {
                    String json = get(iu, MAX_JSON);
                    String art = ArtSearch.itunesArtwork(json, 600);
                    if (art != null && !art.isEmpty()) {
                        Result r3 = new Result();
                        r3.found = true;
                        r3.pictureUrl = art;
                        r3.matchedName = title;
                        r3.reason = "غلاف الألبوم من iTunes";
                        r3.source = "iTunes — غلاف الألبوم";
                        return r3;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        r.source = "";
        return r;
    }

    // ---------- download ----------
    public static byte[] download(String url) {
        if (url == null || !url.startsWith("http")) return null;
        try {
            byte[] b = getBytes(url, MAX_IMAGE);
            if (b == null || b.length < 1000) return null;
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    /** decode, shrink to 500px, save as jpg in the cache; null on failure */
    public static String save(Context c, String artist, byte[] bytes) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= 500 && o.outHeight / (sample * 2) >= 500) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o2);
            if (bmp == null) return null;
            int max = Math.max(bmp.getWidth(), bmp.getHeight());
            if (max > 500) {
                float sc = 500f / max;
                Bitmap small = Bitmap.createScaledBitmap(bmp,
                        Math.max(1, Math.round(bmp.getWidth() * sc)),
                        Math.max(1, Math.round(bmp.getHeight() * sc)), true);
                if (small != bmp) bmp.recycle();
                bmp = small;
            }
            File out = new File(cacheDir(c), cacheKey(artist) + ".jpg");
            FileOutputStream fos = new FileOutputStream(out);
            try {
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos);
                fos.flush();
            } finally {
                fos.close();
            }
            bmp.recycle();
            return out.getAbsolutePath();
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------- tiny http ----------
    private static String get(String url, int max) throws Exception {
        byte[] b = getBytes(url, max);
        return b == null ? "" : new String(b, "UTF-8");
    }

    private static byte[] getBytes(String url, int max) throws Exception {
        HttpURLConnection cn = (HttpURLConnection) new URL(url).openConnection();
        cn.setConnectTimeout(8000);
        cn.setReadTimeout(10000);
        cn.setRequestProperty("User-Agent", UA);
        cn.setInstanceFollowRedirects(true);
        try {
            int code = cn.getResponseCode();
            if (code < 200 || code >= 300) throw new java.io.IOException("HTTP " + code);
            InputStream in = cn.getInputStream();
            try {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n, total = 0;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    total += n;
                    if (total > max) break;
                }
                return bo.toByteArray();
            } finally {
                in.close();
            }
        } finally {
            cn.disconnect();
        }
    }
}

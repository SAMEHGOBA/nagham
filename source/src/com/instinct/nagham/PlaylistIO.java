package com.instinct.nagham;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// Playlist export (M3U) and import (M3U / M3U8 / PLS via PlaylistParser + PlaylistMatcher).
public class PlaylistIO {

    // ---------- export ----------
    public static String exportM3u(Context c, String name, List<Song> songs, List<String> uris) {
        try {
            StringBuilder sb = new StringBuilder("#EXTM3U\n");
            for (String u : uris) {
                Song s = null;
                for (Song x : songs) if (x.contentUri.equals(u)) { s = x; break; }
                if (s != null) {
                    sb.append("#EXTINF:").append(s.durationMs / 1000).append(',')
                            .append(s.displayArtist()).append(" - ").append(s.title).append('\n');
                    sb.append(s.dataPath != null ? s.dataPath : s.contentUri).append('\n');
                } else {
                    sb.append(u).append('\n');
                }
            }
            byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
            String fileName = LyricsExporter.sanitize(name) + ".m3u";

            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                v.put(MediaStore.Downloads.MIME_TYPE, "audio/x-mpegurl");
                v.put(MediaStore.Downloads.RELATIVE_PATH, "Download/Nagham Playlists");
                v.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri item = c.getContentResolver().insert(
                        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
                if (item == null) return null;
                try (OutputStream os = c.getContentResolver().openOutputStream(item)) {
                    if (os == null) return null;
                    os.write(bytes);
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.Downloads.IS_PENDING, 0);
                c.getContentResolver().update(item, done, null, null);
                return "Download/Nagham Playlists/" + fileName;
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "Nagham Playlists");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                File f = new File(dir, fileName);
                try (FileOutputStream fos = new FileOutputStream(f)) { fos.write(bytes); }
                return f.getAbsolutePath();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------- import ----------
    public static class ImportResult {
        public int total;                 // entries in the file
        public int strict;                // matched on path or file name
        public int loose;                 // matched on the title only
        public final java.util.List<String> uris = new ArrayList<>();       // strict, in file order
        public final java.util.List<String> looseUris = new ArrayList<>();
        public final java.util.List<String> missing = new ArrayList<>();    // entries we could not place
        public final java.util.List<String> missingRaw = new ArrayList<>();
        public String encoding = "";
        public String format = "";
        public int skippedStreams;
    }

    /** read and parse a playlist file; null when it cannot be read at all */
    public static PlaylistParser.Result readPlaylists(Context c, Uri uri) {
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int guard = 0;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                guard += n;
                if (guard > 8 * 1024 * 1024) break;   // 8 MB is far beyond any playlist
            }
            return PlaylistParser.parse(bo.toByteArray(), null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** match one parsed playlist against the library */
    public static ImportResult matchPlaylist(PlaylistParser.Playlist p, List<Song> library) {
        ImportResult r = new ImportResult();
        if (p == null) return r;
        List<PlaylistMatcher.Cand> cands = new ArrayList<>();
        for (Song s : library) cands.add(new PlaylistMatcher.Cand(s.contentUri, s.dataPath, s.title, s.displayArtist()));
        r.total = p.entries.size();
        for (PlaylistParser.Entry e : p.entries) {
            PlaylistMatcher.Hit h = PlaylistMatcher.match(e.raw, e.titleHint, cands);
            if (h.confidence == PlaylistMatcher.NONE) {
                r.missing.add(display(e));
                r.missingRaw.add(e.raw);
                continue;
            }
            String uri = library.get(h.index).contentUri;
            if (r.uris.contains(uri) || r.looseUris.contains(uri)) continue;
            if (h.confidence == PlaylistMatcher.STRICT) {
                r.uris.add(uri);
                r.strict++;
            } else {
                r.looseUris.add(uri);
                r.loose++;
            }
        }
        return r;
    }

    private static String display(PlaylistParser.Entry e) {
        if (e.titleHint != null && !e.titleHint.trim().isEmpty()) return e.titleHint.trim();
        String b = PlaylistMatcher.baseName(PlaylistMatcher.clean(e.raw));
        return b != null ? b : e.raw;
    }
}

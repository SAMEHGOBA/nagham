package com.instinct.nagham;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

// Saves a plain-text copy of a song's lyrics into a device folder.
// Format: one lyric line per line, no timestamps. Folder: Downloads/Nagham Lyrics.
public class LyricsExporter {

    public static String FOLDER_LABEL = "Downloads/Nagham Lyrics";

    // Returns a human-readable location on success, null on failure.
    public static String export(Context c, Song s, LyricsStore.Lyrics l) {
        try {
            String base = sanitize(s.title + " - " + s.displayArtist());
            String fileName = base + ".txt";
            StringBuilder sb = new StringBuilder();
            for (String line : l.lines) {
                String t = line == null ? "" : line.trim();
                if (!t.isEmpty()) sb.append(t).append('\n');
            }
            byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);

            if (Build.VERSION.SDK_INT >= 29) {
                Uri existing = findDownload(c, fileName);
                if (existing != null) {
                    try (OutputStream os = c.getContentResolver().openOutputStream(existing, "wt")) {
                        if (os == null) return null;
                        os.write(bytes);
                    }
                } else {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                    v.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
                    v.put(MediaStore.Downloads.RELATIVE_PATH, "Download/Nagham Lyrics");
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
                }
                return FOLDER_LABEL + "/" + fileName;
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "Nagham Lyrics");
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

    private static Uri findDownload(Context c, String fileName) {
        try {
            Uri coll = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            try (Cursor cur = c.getContentResolver().query(coll,
                    new String[]{MediaStore.Downloads._ID},
                    MediaStore.Downloads.DISPLAY_NAME + "=? AND " + MediaStore.Downloads.RELATIVE_PATH + "=?",
                    new String[]{fileName, "Download/Nagham Lyrics/"}, null)) {
                if (cur != null && cur.moveToFirst()) {
                    return Uri.withAppendedPath(coll, String.valueOf(cur.getLong(0)));
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    static String sanitize(String n) {
        String s = n.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        return s.isEmpty() ? "lyrics" : s;
    }
}

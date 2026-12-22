package com.instinct.nagham;

import android.content.ContentUris;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.List;

public class MusicLibrary {

    public static List<Song> scan(Context ctx) {
        List<Song> out = new ArrayList<>();
        Uri collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] proj = new String[]{
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.ALBUM_ARTIST,
                MediaStore.Audio.Media.COMPOSER,
                MediaStore.Audio.Media.YEAR,
                MediaStore.Audio.Media.ALBUM_ID
        };
        String sel = MediaStore.Audio.Media.IS_MUSIC + " != 0";
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(collection, proj, sel, null,
                    MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC");
            if (c != null) {
                while (c.moveToNext()) {
                    Song s = new Song();
                    s.id = c.getLong(0);
                    s.title = c.getString(1);
                    s.artist = c.getString(2);
                    s.durationMs = c.getLong(3);
                    s.dataPath = c.getString(4);
                    s.dateAddedSec = c.getLong(5);
                    s.album = c.getString(6);
                    s.albumArtist = c.getString(7);
                    s.composer = c.getString(8);
                    try { s.year = c.getInt(9); } catch (Throwable ignored) {}
                    try { s.albumId = c.getLong(10); } catch (Throwable ignored) {}
                    s.contentUri = ContentUris.withAppendedId(collection, s.id).toString();
                    if (s.title == null || s.title.trim().isEmpty()) continue;
                    if (s.durationMs < 10000) continue; // skip ringtones/short clips
                    out.add(s);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    // Load bitrate + embedded album art from the file's tags (lazy, per song).
    /** album art the system already indexed for this album, if any */
    private static Bitmap albumArt(Context ctx, long albumId) {
        try {
            Uri u = android.content.ContentUris.withAppendedId(
                    Uri.parse("content://media/external/audio/albumart"), albumId);
            java.io.InputStream in = ctx.getContentResolver().openInputStream(u);
            if (in == null) return null;
            Bitmap b = BitmapFactory.decodeStream(in);
            try { in.close(); } catch (Throwable ignored) {}
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    public static void loadDetails(Context ctx, Song s) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            AssetFileDescriptor afd = null;
            try {
                afd = ctx.getContentResolver().openAssetFileDescriptor(Uri.parse(s.contentUri), "r");
            } catch (Throwable ignored) {}
            if (afd != null) {
                r.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                afd.close();
            } else if (s.dataPath != null) {
                r.setDataSource(s.dataPath);
            } else {
                return;
            }
            String br = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);
            if (br != null) {
                try { s.bitrateKbps = Integer.parseInt(br) / 1000; } catch (NumberFormatException ignored) {}
            }
            String cov = LibraryStore.getCover(ctx, s.contentUri);
            if (cov != null && !cov.isEmpty()) {
                Bitmap cb = BitmapFactory.decodeFile(cov);
                if (cb != null) {
                    s.art = Bitmap.createScaledBitmap(cb, 300, 300, true);
                    Bitmap c1 = Bitmap.createScaledBitmap(s.art, 1, 1, true);
                    if (c1 != null) { s.artColor = c1.getPixel(0, 0); c1.recycle(); }
                    if (s.art != cb) cb.recycle();
                    return;
                }
            }
            byte[] pic = r.getEmbeddedPicture();
            if (pic != null) {
                Bitmap full = BitmapFactory.decodeByteArray(pic, 0, pic.length);
                if (full != null) {
                    s.art = Bitmap.createScaledBitmap(full, 300, 300, true);
                    Bitmap one = Bitmap.createScaledBitmap(s.art, 1, 1, true);
                    if (one != null) { s.artColor = one.getPixel(0, 0); one.recycle(); }
                    if (s.art != full) full.recycle();
                }
            }
            // many local files carry no embedded picture, but the system already has album art
            if (s.art == null && s.albumId > 0) {
                Bitmap ab = albumArt(ctx, s.albumId);
                if (ab != null) {
                    s.art = Bitmap.createScaledBitmap(ab, 300, 300, true);
                    Bitmap a1 = Bitmap.createScaledBitmap(s.art, 1, 1, true);
                    if (a1 != null) { s.artColor = a1.getPixel(0, 0); a1.recycle(); }
                    if (s.art != ab) ab.recycle();
                }
            }
            // and finally the folder.jpg / cover.jpg / AlbumArt.jpg next to the file
            if (s.art == null && s.dataPath != null
                    && ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
                    .getBoolean("folder_art", true)) {
                Bitmap fa = FolderArt.load(s.dataPath);
                if (fa != null) {
                    s.art = Bitmap.createScaledBitmap(fa, 300, 300, true);
                    Bitmap f1 = Bitmap.createScaledBitmap(s.art, 1, 1, true);
                    if (f1 != null) { s.artColor = f1.getPixel(0, 0); f1.recycle(); }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try { r.release(); } catch (Throwable ignored) {}
        }
    }
}

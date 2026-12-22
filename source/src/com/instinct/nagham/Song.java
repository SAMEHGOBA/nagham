package com.instinct.nagham;

import android.graphics.Bitmap;

public class Song {
    public long id;
    public String title;
    public String artist;
    public String album;
    public String albumArtist;
    public String composer;
    public int year;
    public long albumId;
    public long durationMs;
    public String dataPath;   // may be null / inaccessible on Android 10+
    public String contentUri; // content:// uri for playback + metadata
    public int bitrateKbps = -1;
    public Bitmap art;        // lazily loaded
    public long dateAddedSec = 0;
    public int artColor = 0;  // dominant color of art, 0 = unknown

    public String displayArtist() {
        if (artist == null || artist.trim().isEmpty() || artist.equals("<unknown>")) return "فنان غير معروف";
        return artist;
    }

    public String key() { return title + "|" + displayArtist(); }
}

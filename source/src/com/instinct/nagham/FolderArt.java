package com.instinct.nagham;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** Looks for folder.jpg / cover.jpg / AlbumArt.jpg next to a track when it has no embedded art. */
public class FolderArt {

    private static final String[] NAMES = {"folder.jpg", "cover.jpg", "albumart.jpg", "folder.jpeg", "cover.jpeg"};
    private static final Map<String, Bitmap> cache = new HashMap<>();
    private static final Map<String, Boolean> empty = new HashMap<>();

    public static synchronized Bitmap load(String dataPath) {
        if (dataPath == null) return null;
        File dir = new File(dataPath).getParentFile();
        if (dir == null) return null;
        String key = dir.getAbsolutePath();
        if (cache.containsKey(key)) return cache.get(key);
        if (empty.containsKey(key)) return null;
        Bitmap found = null;
        try {
            File[] kids = dir.listFiles();
            if (kids != null) {
                for (String want : NAMES) {
                    for (File f : kids) {
                        if (f.isFile() && f.getName().equalsIgnoreCase(want)) {
                            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
                            if (b != null) { found = b; break; }
                        }
                    }
                    if (found != null) break;
                }
            }
        } catch (Throwable ignored) {
        }
        if (found == null) {
            if (empty.size() > 400) empty.clear();
            empty.put(key, Boolean.TRUE);
            return null;
        }
        if (cache.size() > 60) cache.clear();
        cache.put(key, found);
        return found;
    }

    public static synchronized void clear() {
        cache.clear();
        empty.clear();
    }
}

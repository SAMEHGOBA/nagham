package com.instinct.nagham;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Loads album art for list rows in the background, one at a time, and never twice for
 * the same song. Keeps the scrolling smooth and the memory small: only songs that are
 * actually asked for get their tags read.
 */
public class ArtLoader {

    private static final ExecutorService EX = Executors.newSingleThreadExecutor();
    private static final Set<String> inflight = Collections.synchronizedSet(new HashSet<String>());
    private static final Set<String> done = Collections.synchronizedSet(new HashSet<String>());
    private static final Handler UI = new Handler(Looper.getMainLooper());

    public static void request(final Context c, final Song s, final Runnable onLoaded) {
        if (s == null || s.art != null) return;
        final String key = s.contentUri;
        if (key == null || done.contains(key) || inflight.contains(key)) return;
        inflight.add(key);
        EX.execute(() -> {
            try {
                MusicLibrary.loadDetails(c.getApplicationContext(), s);
            } catch (Throwable ignored) {
            }
            inflight.remove(key);
            done.add(key);
            if (s.art != null && onLoaded != null) UI.post(onLoaded);
        });
    }

    public static void forget(String uri) {
        if (uri != null) done.remove(uri);
    }

    /**
     * A rescan builds brand new Song objects with no art, so the "already tried" memory has to
     * be dropped too, otherwise every row stays on the placeholder for the rest of the session.
     */
    public static void clear() {
        done.clear();
        inflight.clear();
        FolderArt.clear();
    }
}

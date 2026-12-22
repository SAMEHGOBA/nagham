package com.instinct.nagham;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.widget.RemoteViews;

import java.util.List;

public class PlayerService extends Service {

    public static final String A_PLAY_INDEX = "com.instinct.nagham.PLAY_INDEX";
    public static final String A_TOGGLE = "com.instinct.nagham.TOGGLE";
    public static final String A_NEXT = "com.instinct.nagham.NEXT";
    public static final String A_PREV = "com.instinct.nagham.PREV";
    public static final String A_REFRESH_NOTIF = "com.instinct.nagham.REFRESH_NOTIF";
    public static final String A_RESTORE = "com.instinct.nagham.RESTORE";
    public static final String A_QUIT = "com.instinct.nagham.QUIT";

    // session custom actions other apps / devices may call when "external control" is on
    public static final String ACT_REPEAT = "com.instinct.nagham.ACT_REPEAT";
    public static final String ACT_SHUFFLE = "com.instinct.nagham.ACT_SHUFFLE";
    public static final String ACT_FAV = "com.instinct.nagham.ACT_FAV";
    public static final String ACTION_CLOSED = "com.instinct.nagham.CLOSED";
    // custom action shown in slot 4 of the Android 13+ system media card
    public static final String CLOSE_ACTION = "com.instinct.nagham.CLOSE";

    // v2: a fresh channel with sound and vibration off. Channel sound cannot be changed after
    // creation, so a new id is the only way to guarantee the player never beeps.
    private static final String CH = "playback_v2";
    private static final int NOTIF_ID = 42;

    public static List<Song> playlist;
    public static int pendingIndex = -1;

    private MediaPlayer mp;
    private int audioSessionId = 0;
    private boolean startPaused = false;
    private int startPausedPos = 0;
    private android.os.Handler sleepHandler;
    private Runnable sleepRun;
    private MediaSession session;
    private AudioManager am;
    private int index = -1;
    private boolean prepared = false;
    private boolean focusGranted = false;
    private Equalizer eq;
    private BassBoost bass;

    private final IBinder binder = new LocalBinder();

    public class LocalBinder extends Binder {
        public PlayerService svc() { return PlayerService.this; }
    }

    @Override public IBinder onBind(Intent i) { return binder; }

    private SharedPreferences prefs() { return getSharedPreferences("settings", MODE_PRIVATE); }

    @Override
    public void onCreate() {
        super.onCreate();
        am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH, "التشغيل", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.enableLights(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
            try { nm.deleteNotificationChannel("playback_v1"); } catch (Throwable ignored) {}
        }
        try { am.registerAudioDeviceCallback(deviceCallback, fxHandler); } catch (Throwable ignored) {}
        fxHandler.postDelayed(stateSaver, 5000);
        session = new MediaSession(this, "nagham");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() {
                // a play command can only be honoured once the user has started something:
                // a restored, paused queue ignores it completely
                if (restoredPaused) return;
                if (mp != null && prepared && !mp.isPlaying()) {
                    requestFocus();
                    mp.start();
                    playingSince = System.currentTimeMillis();
                    pushState();
                    updateNotification();
                    saveLastState();
                }
            }

            @Override public void onPause() {
                if (mp != null && prepared && mp.isPlaying()) {
                    mp.pause();
                    saveCurrentPosition();
                    saveLastState();
                    pushState();
                    updateNotification();
                }
            }
            @Override public void onSkipToNext() {
                if (prefs().getBoolean("nextprev_ffrw", false)) seekBy(ffrwSecs());
                else next();
            }
            @Override public void onSkipToPrevious() {
                if (prefs().getBoolean("nextprev_ffrw", false)) seekBy(-ffrwSecs());
                else prev();
            }
            @Override public void onSeekTo(long pos) { seekTo((int) pos); }

            private int presses = 0;
            private final Runnable flush = () -> { int c = presses; presses = 0; onPressCount(c); };

            @Override public boolean onMediaButtonEvent(Intent intent) {
                if (intent != null && Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) {
                    android.view.KeyEvent ke = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                    if (ke != null && ke.getAction() == android.view.KeyEvent.ACTION_DOWN
                            && (ke.getKeyCode() == android.view.KeyEvent.KEYCODE_HEADSETHOOK
                            || ke.getKeyCode() == android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) {
                        presses++;
                        fxHandler.removeCallbacks(flush);
                        fxHandler.postDelayed(flush, 480);
                        return true;
                    }
                }
                return super.onMediaButtonEvent(intent);
            }
            @Override public void onCustomAction(String action, android.os.Bundle extras) {
                if (ACT_REPEAT.equals(action)) { cycleRepeat(); return; }
                if (ACT_SHUFFLE.equals(action)) {
                    String pm = prefs().getString("playmode", "folder");
                    applyOrderMode("shuffle".equals(pm) ? "folder" : "shuffle");
                    prefs().edit().putString("playmode", "shuffle".equals(pm) ? "folder" : "shuffle").apply();
                    updateNotification();
                    return;
                }
                if (ACT_FAV.equals(action)) {
                    Song s = current();
                    if (s != null) {
                        LibraryStore.toggleFavorite(PlayerService.this, s.contentUri);
                        updateNotification();
                    }
                    return;
                }
                if (CLOSE_ACTION.equals(action)) quit();
            }
            @Override public void onStop() {
                // The X on the lock-screen media card must not kill the music.
                if (prefs().getBoolean("keep_on_dismiss", true)) {
                    pushState();
                    updateNotification();
                } else if (mp != null && mp.isPlaying()) {
                    toggle();
                }
            }
        });
        // Deliberately NOT activated here. An active session with a prepared-but-paused track
        // invites the system to send a play command on its own (MIUI/HyperOS does exactly that).
        // It is activated the moment the user actually starts playback.
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            registerReceiver(screenOff, f);
        } catch (Throwable ignored) {}
    }

    // optional: show Nagham's own lock-screen player over the device keyguard while music plays
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (!Intent.ACTION_SCREEN_OFF.equals(i.getAction())) return;
            if (!prefs().getBoolean("lock_player", false)) return;
            if (!isPlaying()) return;
            Intent li = new Intent(PlayerService.this, LockPlayerActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try { startActivity(li); } catch (Throwable ignored) {}
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // nothing may bring this service back on its own: a resurrected service with a stale
        // state is exactly where a system play command lands
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY;
        switch (intent.getAction()) {
            case A_PLAY_INDEX: {
                int i = intent.getIntExtra("i", -1);
                if (i >= 0) playIndex(i);
                break;
            }
            case A_TOGGLE: toggle(); break;
            case A_NEXT: next(); break;
            case A_PREV: prev(); break;
            case A_REFRESH_NOTIF: updateNotification(); break;
            case A_QUIT: quit(); break;
            case A_RESTORE: {
                int i = intent.getIntExtra("i", -1);
                // Restore the queue and the saved second WITHOUT creating a MediaPlayer and
                // without a media session. Nothing exists that could be started by anyone:
                // playback begins only when the user taps play, and only then is a player built.
                if (playlist == null || playlist.isEmpty()) { startFg(); break; }
                if (i >= 0 && i < playlist.size()) index = i;
                restorePos = Math.max(0, intent.getIntExtra("pos", 0));
                restoredPaused = true;
                restoredAtMs = System.currentTimeMillis();
                prepared = false;
                if (mp != null) { try { mp.release(); } catch (Throwable ignored) {} mp = null; }
                pushState();
                updateNotification();
                saveLastState();
                startFg();
                break;
            }
        }
        return START_NOT_STICKY;
    }

    private void requestFocus() {
        if (focusGranted) return;
        if (Build.VERSION.SDK_INT >= 26) {
            android.media.AudioFocusRequest req = new android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setOnAudioFocusChangeListener(focusListener).build();
            focusGranted = am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } else {
            focusGranted = am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        }
    }

    private boolean fx8d;
    private boolean ducked;
    private float fxPhase;

    private final AudioManager.OnAudioFocusChangeListener focusListener = focus -> {
        if (focus == AudioManager.AUDIOFOCUS_LOSS || focus == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (isPlaying()) toggle();
            focusGranted = false;
        } else if (focus == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            ducked = true;
            if (mp != null) mp.setVolume(0.3f, 0.3f);
        } else if (focus == AudioManager.AUDIOFOCUS_GAIN) {
            ducked = false;
            if (mp != null && !fx8d) mp.setVolume(1f, 1f);
        }
    };

    // play history: previous() always returns to what actually played before
    private final java.util.Deque<Integer> history = new java.util.ArrayDeque<>();
    private List<Song> historyPlaylist;

    private long restoredAtMs = 0;
    private int restorePos = 0;   // saved second of a restored, not-yet-started track
    private boolean sessionActive = false;
    private boolean restoredPaused = false;   // a restored queue that nobody has started yet

    private void ensureSessionActive() {
        if (sessionActive || session == null) return;
        try { session.setActive(true); sessionActive = true; } catch (Throwable ignored) {}
    }

    private void deactivateSession() {
        if (session == null) return;
        try { session.setActive(false); } catch (Throwable ignored) {}
        sessionActive = false;
    }

    public void playIndex(int i) { playIndex(i, true, true); }

    private void playIndex(int i, boolean pushHistory) { playIndex(i, pushHistory, true); }

    private void playIndex(int i, boolean pushHistory, boolean startPlaying) {
        startPaused = !startPlaying;
        if (startPlaying) {
            // a song the user picked starts from its own beginning, not from a restored second
            restoredPaused = false;
            restorePos = 0;
        }
        if (playlist == null || i < 0 || i >= playlist.size()) { startFg(); return; }
        saveCurrentPosition();
        commitPlayed();
        if (playlist != historyPlaylist) { history.clear(); historyPlaylist = playlist; }
        if (pushHistory && index >= 0 && index < playlist.size() && index != i) history.push(index);
        index = i;
        prepared = false;
        if (startPlaying) requestFocus();
        try {
            if (mp != null) mp.release();
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            mp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            Song s = playlist.get(i);
            mp.setDataSource(this, Uri.parse(s.contentUri));
            mp.setOnCompletionListener(p -> onCompletion());
            mp.setOnErrorListener((p, what, extra) -> { next(); return true; });
            mp.prepareAsync();
            mp.setOnPreparedListener(p -> {
                prepared = true;
                audioSessionId = p.getAudioSessionId();
                attachEffects(audioSessionId);
                applySpeed();
                startEffectsFromPrefs();
                applySpeed();
                LibraryStore.markPlayed(this, playlist.get(index).contentUri);
                playingSince = System.currentTimeMillis();
                if (prefs().getBoolean("remember_position", true)) {
                    int saved = PositionStore.get(this, playlist.get(index).contentUri);
                    if (saved > 1500 && saved < p.getDuration() - 2000) p.seekTo(saved);
                }
                boolean startNow = !startPaused;
                if (!startNow) restoredPaused = true;
                int restoreSeek = restorePos > 0 ? restorePos : (startPaused ? startPausedPos : 0);
                restorePos = 0;
                startPaused = false;
                startPausedPos = 0;
                if (restoreSeek > 0) p.seekTo(restoreSeek);
                if (startNow) {
                    restoredPaused = false;
                    ensureSessionActive();
                    p.start();
                } else {
                    deactivateSession();
                }
                // otherwise the track is loaded and paused at the saved second: only a real
                // play action (button, notification, media control) starts it
                pushState();
                updateNotification();
            });
        } catch (Throwable t) {
            mp = null;
            startFg(); // satisfy startForegroundService contract even on failure
            return;
        }
        pushState();
        updateNotification();
        saveLastState();
        startFg();
    }

    public void toggle() {
        restoredAtMs = 0;
        restoredPaused = false;
        if (mp == null || !prepared) {
            // a restored queue has no player yet: build it now, because the user asked
            if (playlist != null && index >= 0 && index < playlist.size()) playIndex(index, false, true);
            return;
        }
        if (mp.isPlaying()) {
            mp.pause();
            saveCurrentPosition();
            armIdleClose();
        } else {
            requestFocus();
            ensureSessionActive();
            mp.start();
            playingSince = System.currentTimeMillis();
            cancelIdleClose();
        }
        pushState();
        updateNotification();
        saveLastState();
    }

    /** double / triple / four-plus presses on the headset button */
    private void onPressCount(int c) {
        if (c <= 0) return;
        if (c == 1) { toggle(); return; }
        String which = c == 2 ? prefs().getString("headset_double", "next")
                : c == 3 ? prefs().getString("headset_triple", "prev")
                : "ff";
        if ("next".equals(which)) next();
        else if ("prev".equals(which)) prev();
        else if ("ff".equals(which)) seekBy(ffrwSecs());
        else if (c >= 4) seekBy(ffrwSecs());
    }

    private boolean pausedByDisconnect = false;
    private boolean stopAfterCurrent = false;

    /** stop at the end of the current song instead of moving on */
    public void stopAfterCurrent() { stopAfterCurrent = true; }

    /** play one song for 30 seconds, then pause (menu: preview) */
    public void previewSong(Song s) {
        java.util.List<Song> one = new java.util.ArrayList<>();
        one.add(s);
        playlist = one;
        index = 0;
        playIndex(0, false);
        fxHandler.postDelayed(() -> { if (isPlaying()) toggle(); }, 30000);
    }

    /** shuffle the live queue, optionally keeping album or artist blocks together */
    public void reshuffle(String mode) {
        if (playlist == null || playlist.isEmpty() || index < 0 || index >= playlist.size()) return;
        Song cur = playlist.get(index);
        java.util.List<Song> rest = new java.util.ArrayList<>(playlist);
        rest.remove(cur);
        if ("albums".equals(mode) || "artists".equals(mode)) {
            java.util.LinkedHashMap<String, java.util.List<Song>> groups = new java.util.LinkedHashMap<>();
            for (Song s : rest) {
                String key = "albums".equals(mode)
                        ? (s.album == null ? "" : s.album) + "|" + (s.albumArtist == null ? s.displayArtist() : s.albumArtist)
                        : s.displayArtist();
                java.util.List<Song> l = groups.get(key);
                if (l == null) { l = new java.util.ArrayList<>(); groups.put(key, l); }
                l.add(s);
            }
            java.util.List<java.util.List<Song>> blocks = new java.util.ArrayList<>(groups.values());
            java.util.Collections.shuffle(blocks);
            rest.clear();
            for (java.util.List<Song> b : blocks) rest.addAll(b);
        } else {
            java.util.Collections.shuffle(rest);
        }
        java.util.List<Song> nl = new java.util.ArrayList<>();
        nl.add(cur);
        nl.addAll(rest);
        playlist = nl;
        index = 0;
        history.clear();
        historyPlaylist = nl;
        pushState();
        updateNotification();
    }

    private final android.media.AudioDeviceCallback deviceCallback = new android.media.AudioDeviceCallback() {
        @Override public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] removed) {
            if (!prefs().getBoolean("pause_on_disconnect", true)) return;
            if (isPlaying()) {
                pausedByDisconnect = true;
                toggle();
            }
        }

        @Override public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] added) {
            if (!prefs().getBoolean("resume_on_connect", true)) return;
            if (prefs().getBoolean("block_autoplay", true) && !pausedByDisconnect) return;
            if (prefs().getBoolean("exception_own_pause", true) && !pausedByDisconnect) return;
            if (pausedByDisconnect && prepared && !isPlaying()) {
                pausedByDisconnect = false;
                toggle();
            }
        }
    };

    private final Runnable idleClose = () -> { if (!isPlaying()) quit(); };

    /** close the player by itself after N minutes of silence (setting: auto_close_idle) */
    private void armIdleClose() {
        int mins = 0;
        try { mins = Integer.parseInt(prefs().getString("auto_close_idle", "0")); } catch (Throwable ignored) {}
        fxHandler.removeCallbacks(idleClose);
        if (mins > 0) fxHandler.postDelayed(idleClose, mins * 60000L);
    }

    private void cancelIdleClose() {
        fxHandler.removeCallbacks(idleClose);
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        saveCurrentPosition();
        saveLastState();
        commitPlayed();
        if (prefs().getBoolean("stop_on_swipe_away", false)) { quit(); return; }
        super.onTaskRemoved(rootIntent);
    }

    private void onCompletion() {
        commitPlayed();
        saveLastState();
        if (stopAfterCurrent) {
            stopAfterCurrent = false;
            try {
                if (mp != null) {
                    mp.seekTo(0);
                    if (mp.isPlaying()) mp.pause();
                }
            } catch (Throwable ignored) {}
            pushState();
            updateNotification();
            return;
        }
        String rep = prefs().getString("repeat", "all");
        if ("one".equals(rep)) {
            try { if (mp != null) { mp.seekTo(0); mp.start(); pushState(); } } catch (Throwable ignored) {}
        } else if ("off".equals(rep) && playlist != null && index >= playlist.size() - 1) {
            pushState();
            updateNotification();
        } else {
            next();
        }
    }

    // queue edits from the song menu
    public boolean addToQueue(Song s) {
        if (playlist == null) return false;
        playlist.add(s);
        return true;
    }

    public boolean playNext(Song s) {
        if (playlist == null || index < 0 || index >= playlist.size()) return false;
        playlist.add(index + 1, s);
        return true;
    }

    public void next() {
        if (playlist == null || playlist.isEmpty()) return;
        if (playlist.size() > 1 && prefs().getBoolean("random_shuffle", false)
                && "shuffle".equals(prefs().getString("playmode", "folder"))) {
            int pick = index;
            for (int t = 0; t < 12 && pick == index; t++)
                pick = (int) (Math.random() * playlist.size());
            playIndex(pick);
            return;
        }
        playIndex((index + 1) % playlist.size());
    }

    private int ffrwSecs() {
        try { return Integer.parseInt(prefs().getString("ffrw_secs", "30")); } catch (Throwable t) { return 30; }
    }

    /** seek relative to where we are, clamped inside the track */
    public void seekBy(int deltaSecs) {
        if (mp == null) return;
        int target = Math.max(0, Math.min(duration(), position() + deltaSecs * 1000));
        seekTo(target);
    }

    private void cycleRepeat() {
        String cur = prefs().getString("repeat", "all");
        String next = "all".equals(cur) ? "one" : "one".equals(cur) ? "off" : "all";
        prefs().edit().putString("repeat", next).apply();
        updateNotification();
    }

    // Reorder the ACTIVE queue around the current song (shuffle/name applied immediately).
    public void applyOrderMode(String mode) {
        if (playlist == null || playlist.isEmpty() || index < 0 || index >= playlist.size()) return;
        Song cur = playlist.get(index);
        java.util.List<Song> rest = new java.util.ArrayList<>(playlist);
        rest.remove(cur);
        if ("shuffle".equals(mode)) {
            java.util.Collections.shuffle(rest);
        } else if ("name".equals(mode)) {
            rest.sort((x, y) -> x.title.toLowerCase().compareTo(y.title.toLowerCase()));
        } else {
            return; // folder order applies to the next pick, not the active queue
        }
        java.util.List<Song> nl = new java.util.ArrayList<>();
        nl.add(cur);
        nl.addAll(rest);
        playlist = nl;
        index = 0;
        history.clear();
        historyPlaylist = nl;
        pushState();
    }

    // ---------- speed ----------
    public void setSpeed(float sp) {
        prefs().edit().putFloat("speed", sp).apply();
        applySpeed();
    }

    public float getSpeed() { return prefs().getFloat("speed", 1f); }

    private void applySpeed() {
        try {
            if (mp != null && prepared) {
                boolean nc = isNightcore();
                android.media.PlaybackParams pp = mp.getPlaybackParams();
                pp.setSpeed(getSpeed() * (nc ? 1.25f : 1f));
                pp.setPitch(nc ? 1.25f : 1f);
                mp.setPlaybackParams(pp);
            }
        } catch (Throwable ignored) {}
    }

    // ---------- nightcore: faster and higher, together ----------
    public boolean isNightcore() { return prefs().getBoolean("fx_nightcore", false); }

    public void setNightcore(boolean on) {
        prefs().edit().putBoolean("fx_nightcore", on).apply();
        applySpeed();
    }

    // ---------- 8D: the sound walks around the head ----------
    private final android.os.Handler fxHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());

    private final Runnable fxTick = new Runnable() {
        @Override public void run() {
            if (!fx8d) return;
            if (mp != null && isPlaying() && !ducked) {
                fxPhase += 0.09f;
                if (fxPhase > 6.2831855f) fxPhase -= 6.2831855f;
                float s = (float) Math.sin(fxPhase);
                float l = 0.5f + 0.5f * s;
                float r = 0.5f - 0.5f * s;
                try { mp.setVolume(l, r); } catch (Throwable ignored) {}
            }
            fxHandler.postDelayed(this, 60);
        }
    };

    public boolean is8D() { return prefs().getBoolean("fx_8d", false); }

    public void set8D(boolean on) {
        prefs().edit().putBoolean("fx_8d", on).apply();
        fx8d = on;
        fxHandler.removeCallbacks(fxTick);
        if (on) {
            fxHandler.post(fxTick);
        } else if (mp != null) {
            try { mp.setVolume(ducked ? 0.3f : 1f, ducked ? 0.3f : 1f); } catch (Throwable ignored) {}
        }
    }

    private void startEffectsFromPrefs() {
        fx8d = is8D();
        fxHandler.removeCallbacks(fxTick);
        if (fx8d) fxHandler.post(fxTick);
    }

    // ---------- sleep timer ----------
    public void setSleepTimer(int minutes) {
        cancelSleepTimer();
        if (sleepHandler == null) sleepHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        long end = System.currentTimeMillis() + minutes * 60000L;
        prefs().edit().putLong("sleep_end", end).apply();
        sleepRun = () -> {
            if (isPlaying()) toggle();
            cancelSleepTimer();
        };
        sleepHandler.postDelayed(sleepRun, minutes * 60000L);
    }

    public void cancelSleepTimer() {
        if (sleepHandler != null && sleepRun != null) sleepHandler.removeCallbacks(sleepRun);
        sleepRun = null;
        prefs().edit().remove("sleep_end").apply();
    }

    public long sleepRemainingMs() {
        long end = prefs().getLong("sleep_end", 0);
        return Math.max(0, end - System.currentTimeMillis());
    }

    public void prev() {
        if (playlist == null || playlist.isEmpty()) return;
        String mode = prefs().getString("prev_behavior", "prev");
        if ("restart".equals(mode)) { seekTo(0); return; }
        if ("restart_then_prev".equals(mode) && position() > 3000) { seekTo(0); return; }
        if (!history.isEmpty()) { playIndex(history.pop(), false); return; }
        playIndex((index - 1 + playlist.size()) % playlist.size(), false);
    }

    public void seekTo(int ms) {
        if (mp != null && prepared) { mp.seekTo(ms); pushState(); }
        else { restorePos = Math.max(0, ms); pushState(); }
        saveLastState();
    }

    public boolean isPlaying() {
        try { return mp != null && prepared && mp.isPlaying(); } catch (Throwable t) { return false; }
    }

    public int position() {
        try {
            if (mp != null && prepared) return mp.getCurrentPosition();
            return restorePos > 0 ? restorePos : 0;
        } catch (Throwable t) { return 0; }
    }

    public int duration() {
        try {
            if (mp != null && prepared) return mp.getDuration();
            Song s = current();
            return s != null ? (int) s.durationMs : 0;
        } catch (Throwable t) { return 0; }
    }

    public Song current() {
        if (playlist == null || index < 0 || index >= playlist.size()) return null;
        return playlist.get(index);
    }

    private long playingSince = 0;

    /** write the queue, the index and the exact position the moment they change */
    private void saveLastState() {
        try {
            if (playlist == null || playlist.isEmpty() || index < 0 || index >= playlist.size()) return;
            LibraryStore.saveLast(this, playlist, index, position());
        } catch (Throwable ignored) {}
    }

    private final Runnable stateSaver = new Runnable() {
        @Override public void run() {
            if (isPlaying()) saveLastState();
            fxHandler.postDelayed(this, 5000);
        }
    };

    private void saveCurrentPosition() {
        if (!prefs().getBoolean("remember_position", true)) return;
        Song s = current();
        if (s == null) return;
        int pos = position();
        int dur = duration();
        // finishing a track should not "remember" its last second
        if (dur > 0 && pos > dur - 3000) { PositionStore.save(this, s.contentUri, 0); return; }
        if (pos > 1500) PositionStore.save(this, s.contentUri, pos);
    }

    /** count a play only if the track was actually listened to for the minimum duration */
    private void commitPlayed() {
        Song s = current();
        if (s == null || playingSince <= 0) return;
        int need = prefs().getInt("min_play_secs", 20);
        long listened = System.currentTimeMillis() - playingSince;
        playingSince = 0;
        if (need <= 0 || listened >= need * 1000L) LibraryStore.bump(this, s.contentUri);
    }

    public int getIndex() { return index; }

    /** re-publish playback state (used when a session-related setting changes) */
    public void refreshSessionState() {
        pushState();
        updateNotification();
    }

    /** take one row out of the live queue without breaking the current track */
    public void removeFromQueue(int i) {
        if (playlist == null || i < 0 || i >= playlist.size()) return;
        boolean wasCurrent = i == index;
        playlist.remove(i);
        if (playlist.isEmpty()) {
            index = -1;
            quit();
            return;
        }
        if (i < index) index--;
        else if (wasCurrent) {
            if (index >= playlist.size()) index = 0;
            playIndex(index, false);
            return;
        }
        pushState();
        updateNotification();
    }

    /** empty the queue and stop playback */
    public void clearQueue() {
        if (playlist != null) playlist.clear();
        index = -1;
        quit();
    }
    public int getAudioSessionId() { return audioSessionId; }

    private void pushState() {
        if (session == null) return;
        Song s = current();
        long pos = position();
        if (restoredPaused && !isPlaying()) {
            // nothing is playing and nobody has asked for playback yet: advertise nothing, so
            // the system has no playing state to "reconcile" by sending us a play command
            try {
                session.setPlaybackState(new PlaybackState.Builder()
                        .setState(PlaybackState.STATE_NONE, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
                        .build());
            } catch (Throwable ignored) {}
            return;
        }
        int st = isPlaying() ? PlaybackState.STATE_PLAYING : (prepared ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_BUFFERING);
        PlaybackState.Builder psb = new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
                        | PlaybackState.ACTION_STOP)
                .setState(st, pos, 1f)
                // some OEM media cards (MIUI/HyperOS, Samsung) show session custom actions
                .addCustomAction(new PlaybackState.CustomAction.Builder(
                        CLOSE_ACTION, "إغلاق", R.drawable.ic_close).build());
        if (prefs().getBoolean("external_control", false)) {
            psb.addCustomAction(new PlaybackState.CustomAction.Builder(
                    ACT_REPEAT, "تكرار", R.drawable.ic_repeat).build());
            psb.addCustomAction(new PlaybackState.CustomAction.Builder(
                    ACT_SHUFFLE, "خلط", R.drawable.ic_shuffle).build());
            psb.addCustomAction(new PlaybackState.CustomAction.Builder(
                    ACT_FAV, "مفضلة", R.drawable.ic_heart).build());
        }
        PlaybackState ps = psb.build();
        session.setPlaybackState(ps);
        if (s != null) {
            MediaMetadata md = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, Names.title(this, s))
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, s.displayArtist())
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, s.durationMs)
                    .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, s.art != null ? s.art : defaultArt())
                    .build();
            session.setMetadata(md);
        }
    }

    private Bitmap defaultArt() {
        try {
            return ((BitmapDrawable) getResources().getDrawable(R.drawable.default_art)).getBitmap();
        } catch (Throwable t) { return null; }
    }

    private PendingIntent act(String action) {
        Intent i = new Intent(this, PlayerService.class).setAction(action);
        int f = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) f |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, action.hashCode(), i, f);
    }

    private void startFg() {
        Notification n = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable t) {
            try { startForeground(NOTIF_ID, n); } catch (Throwable ignored) {}
        }
    }

    public void updateNotification() {
        if (current() == null) return;
        Notification n = buildNotification();
        NotificationManager nm = getSystemService(NotificationManager.class);
        try { nm.notify(NOTIF_ID, n); } catch (Throwable ignored) {}
        startFg();
        pushState();
    }

    private Notification buildNotification() {
        Song s = current();
        String style = prefs().getString("notif_style", "system"); // system | custom
        Intent open = new Intent(this, MainActivity.class);
        int f = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) f |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent content = PendingIntent.getActivity(this, 1, open, f);

        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(s != null ? Names.title(this, s) : "نغم")
                .setContentText(s != null ? s.displayArtist() : "")
                .setContentIntent(content)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                // ongoing again: with a real X in the card, a stray swipe should not stop the music
                .setOngoing(isPlaying())
                .setOnlyAlertOnce(true)
                .setSound(null)
                .setVibrate(null)
                .setDefaults(0);

        Bitmap art = s != null && s.art != null ? s.art : defaultArt();

        if ("system".equals(style)) {
            Notification.MediaStyle ms = new Notification.MediaStyle()
                    .setMediaSession(session.getSessionToken())
                    .setShowActionsInCompactView(0, 1, 2);
            b.setStyle(ms)
             .setLargeIcon(art)
             .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_previous, "السابق", act(A_PREV)).build())
             .addAction(new Notification.Action.Builder(isPlaying() ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, "تشغيل", act(A_TOGGLE)).build())
             .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_next, "التالي", act(A_NEXT)).build())
             .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "إغلاق نغم", act(A_QUIT)).build());
        } else {
            boolean dark = "dark".equals(prefs().getString("notif_bg", "dark"));
            boolean big = "big".equals(prefs().getString("notif_size", "big"));
            int accent = prefs().getInt("notif_accent", 0xFF7C4DFF);
            int bg = dark ? 0xFF1E1E2E : 0xFFFFFFFF;
            int mainText = dark ? 0xFFFFFFFF : 0xFF202028;
            int dimText = dark ? 0xFFB0B0C0 : 0xFF606070;

            RemoteViews small = new RemoteViews(getPackageName(), R.layout.notif_small);
            fillRv(small, s, art, false, bg, mainText, dimText, accent);

            b.setCustomContentView(small);
            if (big) {
                RemoteViews bigRv = new RemoteViews(getPackageName(), R.layout.notif_big);
                fillRv(bigRv, s, art, true, bg, mainText, dimText, accent);
                b.setCustomBigContentView(bigRv);
            }
            if (Build.VERSION.SDK_INT >= 24) {
                b.setStyle(new Notification.DecoratedCustomViewStyle());
            }
        }
        return b.build();
    }

    private void fillRv(RemoteViews rv, Song s, Bitmap art, boolean big,
                        int bg, int mainText, int dimText, int accent) {
        rv.setInt(R.id.notif_root, "setBackgroundColor", bg);
        rv.setTextColor(R.id.notif_title, accent);
        rv.setTextColor(R.id.notif_artist, dimText);
        if (big) rv.setTextColor(R.id.notif_quality, dimText);
        rv.setTextViewText(R.id.notif_title, s != null ? s.title : "نغم");
        rv.setTextViewText(R.id.notif_artist, s != null ? s.displayArtist() : "");
        if (big) {
            String q = (s != null && s.bitrateKbps > 0) ? ("الجودة: " + s.bitrateKbps + " ك.ب/ث") : "";
            rv.setTextViewText(R.id.notif_quality, q);
        }
        if (art != null) rv.setImageViewBitmap(R.id.notif_art, art);
        rv.setImageViewResource(R.id.notif_play, isPlaying() ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
        rv.setOnClickPendingIntent(R.id.notif_play, act(A_TOGGLE));
        rv.setOnClickPendingIntent(R.id.notif_next, act(A_NEXT));
        rv.setOnClickPendingIntent(R.id.notif_prev, act(A_PREV));
        rv.setOnClickPendingIntent(R.id.notif_close, act(A_QUIT));
        rv.setTextColor(R.id.notif_close, dimText);
    }

    // ---------- audio effects ----------
    private void attachEffects(int sessionId) {
        releaseEffects();
        try {
            eq = new Equalizer(0, sessionId);
            eq.setEnabled(true);
            int preset = prefs().getInt("eq_preset", -1);
            if (preset >= 0 && preset < eq.getNumberOfPresets()) {
                eq.usePreset((short) preset);
            }
        } catch (Throwable t) { eq = null; }
        try {
            bass = new BassBoost(0, sessionId);
            bass.setEnabled(true);
            int level = prefs().getInt("bass_level", 0); // 0..1000
            bass.setStrength((short) Math.max(0, Math.min(1000, level)));
        } catch (Throwable t) { bass = null; }
    }

    private void releaseEffects() {
        try { if (eq != null) eq.release(); } catch (Throwable ignored) {}
        try { if (bass != null) bass.release(); } catch (Throwable ignored) {}
        eq = null; bass = null;
    }

    public String[] getEqPresets() {
        if (eq == null) return new String[0];
        try {
            int n = eq.getNumberOfPresets();
            String[] names = new String[n];
            for (int i = 0; i < n; i++) names[i] = eq.getPresetName((short) i);
            return names;
        } catch (Throwable t) { return new String[0]; }
    }

    public void setEqPreset(int preset) {
        prefs().edit().putInt("eq_preset", preset).apply();
        try { if (eq != null && preset >= 0 && preset < eq.getNumberOfPresets()) eq.usePreset((short) preset); } catch (Throwable ignored) {}
    }

    public void setBassLevel(int level) {
        prefs().edit().putInt("bass_level", level).apply();
        try { if (bass != null) bass.setStrength((short) Math.max(0, Math.min(1000, level))); } catch (Throwable ignored) {}
    }

    // explicit X from the notification / lock screen: stop playback and shut the service down
    public void quit() {
        saveCurrentPosition();
        saveLastState();
        commitPlayed();
        cancelIdleClose();
        try {
            if (mp != null) {
                if (mp.isPlaying()) mp.pause();
                mp.release();
            }
        } catch (Throwable ignored) {}
        mp = null;
        prepared = false;
        deactivateSession();
        try { stopForeground(true); } catch (Throwable ignored) {}
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.cancel(NOTIF_ID);
        } catch (Throwable ignored) {}
        try { sendBroadcast(new Intent(ACTION_CLOSED).setPackage(getPackageName())); } catch (Throwable ignored) {}
        stopSelf();
    }

    @Override
    public void onDestroy() {
        try { fxHandler.removeCallbacks(fxTick); } catch (Throwable ignored) {}
        try { unregisterReceiver(screenOff); } catch (Throwable ignored) {}
        try { am.unregisterAudioDeviceCallback(deviceCallback); } catch (Throwable ignored) {}
        releaseEffects();
        try { stopForeground(true); } catch (Throwable ignored) {}
        try { if (mp != null) mp.release(); } catch (Throwable ignored) {}
        try { if (session != null) session.release(); } catch (Throwable ignored) {}
        super.onDestroy();
    }
}

package com.instinct.nagham;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * Optional lock-screen player shown over the device keyguard while music plays.
 * It never dismisses or replaces the system lock: finishing it just reveals the normal lock screen.
 */
public class LockPlayerActivity extends Activity {

    private PlayerService svc;
    private boolean bound;
    private boolean dragging;
    private Bitmap defaultArt;
    private final Handler h = new Handler(Looper.getMainLooper());

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {
            svc = ((PlayerService.LocalBinder) b).svc();
            bound = true;
            refresh();
        }
        @Override public void onServiceDisconnected(ComponentName n) {
            bound = false;
            svc = null;
            finish(); // playback service was shut down (e.g. the X action)
        }
    };

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            h.postDelayed(this, 500);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(false);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        setContentView(R.layout.activity_lock_player);
        try {
            defaultArt = BitmapFactory.decodeResource(getResources(), R.drawable.default_art);
        } catch (Throwable ignored) {}

        findViewById(R.id.lock_close).setOnClickListener(v -> finish());
        findViewById(R.id.lock_dismiss).setOnClickListener(v -> finish());
        findViewById(R.id.lock_open).setOnClickListener(v -> {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
        });
        findViewById(R.id.lock_play).setOnClickListener(v -> { if (bound && svc != null) svc.toggle(); });
        findViewById(R.id.lock_next).setOnClickListener(v -> { if (bound && svc != null) svc.next(); });
        findViewById(R.id.lock_prev).setOnClickListener(v -> { if (bound && svc != null) svc.prev(); });

        SeekBar sk = findViewById(R.id.lock_seek);
        sk.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser) ((TextView) findViewById(R.id.lock_time_cur)).setText(fmt(p));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                dragging = false;
                if (bound && svc != null) svc.seekTo(sb.getProgress());
            }
        });

        bindService(new Intent(this, PlayerService.class), conn, Context.BIND_AUTO_CREATE);
    }

    private void refresh() {
        if (!bound || svc == null) return;
        Song s = svc.current();
        if (s == null) { finish(); return; }
        ((TextView) findViewById(R.id.lock_title)).setText(s.title);
        ((TextView) findViewById(R.id.lock_artist)).setText(s.displayArtist());
        ImageView art = findViewById(R.id.lock_art);
        Bitmap bmp = s.art != null ? s.art : defaultArt;
        art.setImageBitmap(bmp);
        ImageView bg = findViewById(R.id.lock_bg);
        if (bg != null) bg.setImageBitmap(bmp);

        int dur = svc.duration();
        int pos = svc.position();
        SeekBar sk = findViewById(R.id.lock_seek);
        if (!dragging && dur > 0) {
            if (sk.getMax() != dur) sk.setMax(dur);
            sk.setProgress(pos);
        }
        ((TextView) findViewById(R.id.lock_time_cur)).setText(fmt(pos));
        ((TextView) findViewById(R.id.lock_time_total)).setText(fmt(dur));
        ((ImageButton) findViewById(R.id.lock_play)).setImageResource(
                svc.isPlaying() ? R.drawable.ic_pause_big : R.drawable.ic_play_big);
    }

    private String fmt(int ms) {
        int s = Math.max(0, ms) / 1000;
        return (s / 60) + ":" + String.format(java.util.Locale.US, "%02d", s % 60);
    }

    @Override protected void onResume() {
        super.onResume();
        h.post(tick);
    }

    @Override protected void onPause() {
        super.onPause();
        h.removeCallbacks(tick);
    }

    @Override protected void onDestroy() {
        h.removeCallbacks(tick);
        if (bound) {
            try { unbindService(conn); } catch (Throwable ignored) {}
            bound = false;
        }
        super.onDestroy();
    }
}

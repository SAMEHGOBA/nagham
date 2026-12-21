package com.instinct.nagham;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.media.audiofx.Visualizer;
import android.util.AttributeSet;
import android.view.View;

// Vinyl-style album art: circular, optionally rotating, surrounded by one of several
// audio-reactive animations (rays, bars, rings, dots). Real Visualizer data when
// RECORD_AUDIO is granted, otherwise a light synthetic fallback.
public class ArtView extends View {

    public static final String MOTION_NONE = "none";
    public static final String MOTION_WAVES = "waves";
    public static final String MOTION_BARS = "bars";
    public static final String MOTION_RINGS = "rings";
    public static final String MOTION_DOTS = "dots";

    private Bitmap art;
    private float angle = 0f;
    private float motionPhase = 0f;
    private boolean playing = false;
    private boolean spin = true;
    private boolean square = false;
    private String motion = MOTION_WAVES;
    private byte[] wave;           // real waveform from Visualizer, null = synthetic
    private long lastFrame = 0;
    private int waveColor = 0xFF7C4DFF;

    private final Paint pArt = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint pRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pWave = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF tmp = new RectF();
    private final android.graphics.Rect srcRect = new android.graphics.Rect();

    private Visualizer visualizer;

    public ArtView(Context c) { super(c); init(); }
    public ArtView(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        pRing.setStyle(Paint.Style.STROKE);
        pRing.setStrokeWidth(6f);
        pRing.setColor(0xFF2A2A3E);
        pWave.setStyle(Paint.Style.STROKE);
        pWave.setStrokeWidth(4f);
        pWave.setStrokeCap(Paint.Cap.ROUND);
        pDot.setStyle(Paint.Style.FILL);
    }

    public void setArt(Bitmap b) { art = b; invalidate(); }
    public void setPlaying(boolean p) { playing = p; kick(); invalidate(); }
    public void setSpin(boolean s) { spin = s; kick(); invalidate(); }
    public void setSquare(boolean b) { square = b; invalidate(); }
    public void setMotion(String m) { motion = (m == null ? MOTION_WAVES : m); kick(); invalidate(); }
    public void setWaveColor(int c) { waveColor = c; }

    public boolean wantsWaves() { return !MOTION_NONE.equals(motion); }

    // ---------- Visualizer (real audio data; needs RECORD_AUDIO) ----------
    public void attachVisualizer(int audioSessionId) {
        releaseVisualizer();
        if (audioSessionId <= 0) return;
        try {
            visualizer = new Visualizer(audioSessionId);
            visualizer.setCaptureSize(Visualizer.getCaptureSizeRange()[1]);
            visualizer.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override public void onWaveFormDataCapture(Visualizer v, byte[] w, int rate) {
                    wave = w;
                }
                @Override public void onFftDataCapture(Visualizer v, byte[] fft, int rate) {}
            }, Visualizer.getMaxCaptureRate() / 2, true, false);
            visualizer.setEnabled(true);
        } catch (Throwable t) {
            visualizer = null;
            wave = null; // synthetic fallback
        }
    }

    public void releaseVisualizer() {
        try { if (visualizer != null) { visualizer.setEnabled(false); visualizer.release(); } } catch (Throwable ignored) {}
        visualizer = null;
        wave = null;
    }

    // ---------- animation loop (only while playing: stays light on battery) ----------
    private boolean animating = false;
    private final Runnable anim = new Runnable() {
        @Override public void run() {
            animating = false;
            long now = System.currentTimeMillis();
            long dt = lastFrame == 0 ? 50 : Math.min(100, now - lastFrame);
            lastFrame = now;
            if (playing) {
                if (spin) angle = (angle + dt * 360f / 20000f) % 360f; // one turn per 20s
                motionPhase += dt / 1000f;
            }
            invalidate();
            kick();
        }
    };

    private void kick() {
        boolean wants = playing && (spin || !MOTION_NONE.equals(motion));
        if (!animating && isAttachedToWindow() && wants) {
            animating = true;
            postDelayed(anim, 50); // ~20 fps, cheap
        }
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); kick(); }
    @Override protected void onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(anim); animating = false; }

    // ---------- audio level helpers ----------
    private float level() {
        if (wave != null && wave.length > 0) {
            long sum = 0;
            int n = 0;
            for (int i = 0; i < wave.length; i += 8) { sum += Math.abs(wave[i]); n++; }
            if (n > 0) return Math.min(1f, (sum / (float) n) / 95f);
        }
        if (!playing) return 0.18f;
        return (float) (0.45 + 0.25 * Math.sin(motionPhase * 2.4));
    }

    private float magAt(int i, int bars) {
        if (wave != null && wave.length > 0) {
            int idx = (int) ((i / (double) bars) * wave.length);
            if (idx < 0) idx = 0;
            if (idx >= wave.length) idx = wave.length - 1;
            return Math.min(1f, Math.abs(wave[idx]) / 128f);
        }
        double t = motionPhase * 2.2;
        float mag = (float) (0.30 + 0.22 * Math.sin(t + i * 0.55) + 0.14 * Math.sin(t * 1.7 + i * 1.3));
        return Math.max(0f, mag) * (playing ? 1f : 0.35f);
    }

    // ---------- motion styles ----------
    // distance from the centre to the view edge along this angle (uses the corners too)
    private float roomAt(double a, float cx, float cy) {
        double ca = Math.cos(a), sa = Math.sin(a);
        float rx = (float) (Math.abs(ca) < 1e-4 ? 1e5 : cx / Math.abs(ca));
        float ry = (float) (Math.abs(sa) < 1e-4 ? 1e5 : cy / Math.abs(sa));
        return Math.min(rx, ry) - 10f;
    }

    private void drawRays(Canvas c, float cx, float cy, float artR, float maxR) {
        pWave.setColor(waveColor);
        pWave.setStrokeWidth(4f);
        int bars = 48;
        for (int i = 0; i < bars; i++) {
            double a = (i / (double) bars) * Math.PI * 2 - Math.PI / 2;
            float mag = magAt(i, bars);
            float room = Math.max(10f, roomAt(a, cx, cy) - artR);
            float len = room * Math.min(1f, mag);
            float x1 = cx + (float) Math.cos(a) * (artR + 8f);
            float y1 = cy + (float) Math.sin(a) * (artR + 8f);
            float x2 = cx + (float) Math.cos(a) * (artR + 8f + len);
            float y2 = cy + (float) Math.sin(a) * (artR + 8f + len);
            c.drawLine(x1, y1, x2, y2, pWave);
        }
    }

    private void drawBars(Canvas c, float cx, float cy, float artR, float maxR) {
        pWave.setColor(waveColor);
        pWave.setStrokeWidth(7f);
        int bars = 64;
        for (int i = 0; i < bars; i++) {
            double a = (i / (double) bars) * Math.PI * 2 - Math.PI / 2;
            float mag = magAt(i, bars);
            float room = Math.max(10f, roomAt(a, cx, cy) - artR);
            float len = room * (0.15f + 0.85f * Math.min(1f, mag));
            float x1 = cx + (float) Math.cos(a) * (artR + 8f);
            float y1 = cy + (float) Math.sin(a) * (artR + 8f);
            float x2 = cx + (float) Math.cos(a) * (artR + 8f + len);
            float y2 = cy + (float) Math.sin(a) * (artR + 8f + len);
            c.drawLine(x1, y1, x2, y2, pWave);
        }
    }

    private void drawRings(Canvas c, float cx, float cy, float artR, float maxR) {
        pWave.setStrokeWidth(3f);
        float room = Math.max(8f, maxR - artR - 10f);
        for (int i = 0; i < 3; i++) {
            float t = (motionPhase * 0.45f + i / 3f) % 1f;
            float r = artR + 8f + room * t;
            int alpha = (int) ((1f - t) * (80 + 150 * level()));
            alpha = Math.max(0, Math.min(255, alpha));
            pWave.setColor((waveColor & 0x00FFFFFF) | (alpha << 24));
            c.drawCircle(cx, cy, r, pWave);
        }
    }

    private void drawDots(Canvas c, float cx, float cy, float artR, float maxR) {
        int n = 28;
        float base = maxR * 0.99f;
        double rot = Math.toRadians(angle * 0.6f);
        float lvl = level();
        for (int i = 0; i < n; i++) {
            double a = (i / (double) n) * Math.PI * 2 + rot;
            float pulse = 0.5f + 0.5f * (float) Math.sin(motionPhase * 3.0 + i * 0.6);
            float rad = 2.2f + 3.6f * lvl * pulse;
            int alpha = (int) (110 + 120 * pulse);
            pDot.setColor((waveColor & 0x00FFFFFF) | (Math.min(255, alpha) << 24));
            c.drawCircle(cx + (float) Math.cos(a) * base, cy + (float) Math.sin(a) * base, rad, pDot);
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), hh = getHeight();
        float cx = w / 2f, cy = hh / 2f;
        float maxR = Math.min(w, hh) / 2f - 8f;
        boolean hasMotion = !MOTION_NONE.equals(motion);
        float artR = square ? maxR * 0.93f : (hasMotion ? maxR * 0.86f : maxR * 0.97f);

        if (hasMotion) {
            if (MOTION_BARS.equals(motion)) drawBars(c, cx, cy, artR, maxR);
            else if (MOTION_RINGS.equals(motion)) drawRings(c, cx, cy, artR, maxR);
            else if (MOTION_DOTS.equals(motion)) drawDots(c, cx, cy, artR, maxR);
            else drawRays(c, cx, cy, artR, maxR);
        }

        // the cover itself (rounded square or vinyl disc)
        c.save();
        c.rotate(angle, cx, cy);
        clip.reset();
        if (square) {
            float rad = artR * 0.16f;
            clip.addRoundRect(new RectF(cx - artR, cy - artR, cx + artR, cy + artR), rad, rad, Path.Direction.CW);
        } else {
            clip.addCircle(cx, cy, artR, Path.Direction.CW);
        }
        c.clipPath(clip);
        if (art != null) {
            int sw = Math.min(art.getWidth(), art.getHeight());
            srcRect.set((art.getWidth() - sw) / 2, (art.getHeight() - sw) / 2,
                    (art.getWidth() + sw) / 2, (art.getHeight() + sw) / 2);
            tmp.set(cx - artR, cy - artR, cx + artR, cy + artR);
            c.drawBitmap(art, srcRect, tmp, pArt);
        } else {
            c.drawColor(0xFF1E1E2E);
        }
        c.restore();

        if (square) {
            pRing.setStrokeWidth(2f);
            pRing.setColor(0x33FFFFFF);
            float rad = artR * 0.16f;
            tmp.set(cx - artR, cy - artR, cx + artR, cy + artR);
            c.drawRoundRect(tmp, rad, rad, pRing);
            pRing.setStrokeWidth(6f);
            pRing.setColor(0xFF2A2A3E);
        } else {
            c.drawCircle(cx, cy, artR, pRing);
            c.drawCircle(cx, cy, artR * 0.16f, pRing);
            c.drawCircle(cx, cy, artR * 0.05f, pRing);
        }
    }
}

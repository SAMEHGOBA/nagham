package com.instinct.nagham;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

// Wavy playback progress: the played part is a soft animated wave, the rest a thin line.
public class WaveProgress extends View {

    public interface Listener {
        void onSeek(float fraction);
        void onScrub(boolean scrubbing);
    }

    private float progress = 0f;
    private float wavePhase = 0f;
    private boolean playing = false;
    private boolean dragging = false;
    private boolean animating = false;
    private int playedColor = 0xFFD9C2FF;
    private int restColor = 0x55FFFFFF;
    private Listener listener;

    private final Paint pPlayed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pRest = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pThumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public WaveProgress(Context c) { super(c); init(); }
    public WaveProgress(Context c, android.util.AttributeSet a) { super(c, a); init(); }

    private void init() {
        pPlayed.setStyle(Paint.Style.STROKE);
        pPlayed.setStrokeWidth(6f);
        pPlayed.setStrokeCap(Paint.Cap.ROUND);
        pRest.setStyle(Paint.Style.STROKE);
        pRest.setStrokeWidth(4f);
        pRest.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setListener(Listener l) { listener = l; }
    public void setColors(int played, int rest) { playedColor = played; restColor = rest; invalidate(); }
    public void setProgress(float p) {
        if (!dragging) { progress = Math.max(0f, Math.min(1f, p)); invalidate(); }
    }
    public float progress() { return progress; }
    public void setPlaying(boolean b) { playing = b; kick(); }

    private final Runnable anim = new Runnable() {
        @Override public void run() {
            animating = false;
            wavePhase += 0.45f;
            invalidate();
            kick();
        }
    };

    private void kick() {
        if (!animating && isAttachedToWindow() && playing) {
            animating = true;
            postDelayed(anim, 60);
        }
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(anim);
        animating = false;
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), h = getHeight();
        float cy = h / 2f;
        float pad = 9f;
        float x0 = pad, x1 = Math.max(pad + 2f, w - pad);
        float px = x0 + (x1 - x0) * progress;

        pRest.setColor(restColor);
        if (px < x1) c.drawLine(px, cy, x1, cy, pRest);

        pPlayed.setColor(playedColor);
        path.reset();
        path.moveTo(x0, cy);
        float amp = Math.min(6f, h * 0.22f);
        float wl = 26f;
        for (float x = x0; x <= px; x += 2f) {
            float y = cy + (float) Math.sin((x / wl) * Math.PI * 2 + wavePhase) * amp;
            path.lineTo(x, y);
        }
        if (px > x0) c.drawPath(path, pPlayed);

        pThumb.setColor(playedColor);
        float th = Math.min(h * 0.55f, 18f);
        c.drawRoundRect(px - 1.5f, cy - th / 2f, px + 1.5f, cy + th / 2f, 2f, 2f, pThumb);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                if (listener != null) listener.onScrub(true);
                update(e);
                return true;
            case MotionEvent.ACTION_MOVE:
                update(e);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                update(e);
                dragging = false;
                if (listener != null) {
                    listener.onSeek(progress);
                    listener.onScrub(false);
                }
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void update(MotionEvent e) {
        float pad = 9f;
        float span = Math.max(1f, getWidth() - 2 * pad);
        progress = Math.max(0f, Math.min(1f, (e.getX() - pad) / span));
        invalidate();
    }
}

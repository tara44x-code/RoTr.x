package com.rottr.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

import java.util.Random;

/**
 * RoTr.x ambient-v1: looping launcher atmosphere over the owner's key art.
 * Soft snow falling with wind sway, crimson embers rising from the castle,
 * a slow moon-light pulse. Runs only while the launcher is visible.
 */
final class AmbientView extends View {
    private static final int SNOW = 140, EMBERS = 36;
    private final float[] sx = new float[SNOW], sy = new float[SNOW], sr = new float[SNOW], sv = new float[SNOW], sp = new float[SNOW];
    private final float[] ex = new float[EMBERS], ey = new float[EMBERS], er = new float[EMBERS], ev = new float[EMBERS], ep = new float[EMBERS];
    private final Random rnd = new Random(11);
    private final Paint snow = new Paint(Paint.ANTI_ALIAS_FLAG), ember = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean running, seeded;
    private long last;
    private float t;

    AmbientView(Context c) {
        super(c);
        setClickable(false);
        setFocusable(false);
        snow.setColor(Color.WHITE);
    }

    private void seed(int w, int h) {
        for (int i = 0; i < SNOW; i++) resetSnow(i, w, h, true);
        for (int i = 0; i < EMBERS; i++) resetEmber(i, w, h, true);
        seeded = true;
    }

    private void resetSnow(int i, int w, int h, boolean anywhere) {
        float d = getResources().getDisplayMetrics().density;
        sx[i] = rnd.nextFloat() * w;
        sy[i] = anywhere ? rnd.nextFloat() * h : -10 * d;
        float depth = rnd.nextFloat();
        sr[i] = (0.8f + depth * 2.2f) * d;
        sv[i] = (25 + depth * 70) * d;          // px/s, near flakes fall faster
        sp[i] = rnd.nextFloat() * 6.28f;
    }

    private void resetEmber(int i, int w, int h, boolean anywhere) {
        float d = getResources().getDisplayMetrics().density;
        ex[i] = w * (0.05f + rnd.nextFloat() * 0.6f);   // from the burning castle side
        ey[i] = anywhere ? h * (0.3f + rnd.nextFloat() * 0.7f) : h + 6 * d;
        er[i] = (1.0f + rnd.nextFloat() * 1.8f) * d;
        ev[i] = (18 + rnd.nextFloat() * 40) * d;
        ep[i] = rnd.nextFloat() * 6.28f;
    }

    void start() { if (!running) { running = true; last = 0; postInvalidateOnAnimation(); } }
    void stop() { running = false; }

    @Override protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        if (!seeded) seed(w, h);
        long now = System.nanoTime();
        float dt = last == 0 ? 0 : Math.min(0.05f, (now - last) / 1e9f);
        last = now;
        t += dt;
        float d = getResources().getDisplayMetrics().density;

        // moon-light pulse (the moon sits top-centre-left in the key art)
        float pulse = 0.5f + 0.5f * (float) Math.sin(t * 0.9f);
        float mx = w * 0.30f, my = h * 0.12f, mr = h * (0.22f + 0.03f * pulse);
        glow.setShader(new RadialGradient(mx, my, mr,
                Color.argb((int) (40 + 35 * pulse), 230, 235, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        cv.drawCircle(mx, my, mr, glow);

        float wind = (float) Math.sin(t * 0.35f) * 18 * d;  // slow gusts
        for (int i = 0; i < SNOW; i++) {
            sy[i] += sv[i] * dt;
            sx[i] += (wind + (float) Math.sin(t * 1.3f + sp[i]) * 10 * d) * dt;
            if (sy[i] > h + 10 * d || sx[i] < -20 * d || sx[i] > w + 20 * d) resetSnow(i, w, h, false);
            snow.setAlpha((int) (110 + 120 * (sr[i] / (3f * d))));
            cv.drawCircle(sx[i], sy[i], sr[i], snow);
        }
        for (int i = 0; i < EMBERS; i++) {
            ey[i] -= ev[i] * dt;
            ex[i] += (float) Math.sin(t * 2.1f + ep[i]) * 14 * d * dt;
            if (ey[i] < h * 0.15f) resetEmber(i, w, h, false);
            float life = Math.max(0f, Math.min(1f, (ey[i] - h * 0.15f) / (h * 0.5f)));
            float flick = 0.6f + 0.4f * (float) Math.sin(t * 9f + ep[i] * 3f);
            ember.setColor(Color.argb((int) (220 * life * flick), 255, 70 + (int) (60 * flick), 40));
            ember.setShadowLayer(er[i] * 3, 0, 0, Color.argb((int) (180 * life), 255, 40, 30));
            cv.drawCircle(ex[i], ey[i], er[i], ember);
        }
        if (running) postInvalidateOnAnimation();
    }
}

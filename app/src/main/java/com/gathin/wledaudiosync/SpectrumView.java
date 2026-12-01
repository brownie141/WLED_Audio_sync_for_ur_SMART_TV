package com.gathin.wledaudiosync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * Real-time 16-band FFT spectrum and beat visualizer for TV screen feedback.
 */
public class SpectrumView extends View {
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final int[] bands = new int[16];
    private float energyLevel = 0f;
    private float peakFlash = 0f;
    private float majorPeakHz = 0f;

    public SpectrumView(Context context) {
        super(context);
        init();
    }

    public SpectrumView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public SpectrumView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        bgPaint.setColor(0xFF0E1520);
        textPaint.setColor(0xFF9AA8BC);
        textPaint.setTextSize(22f);
    }

    public void updateAudio(AudioAnalysisResult audio) {
        if (audio == null) return;
        System.arraycopy(audio.fftResult, 0, bands, 0, 16);
        energyLevel = Math.max(0f, Math.min(1f, audio.sampleSmth / 255f));
        majorPeakHz = audio.fftMajorPeakHz;
        if (audio.samplePeak) {
            peakFlash = 1f;
        } else {
            peakFlash *= 0.78f;
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        rect.set(0, 0, w, h);
        canvas.drawRoundRect(rect, 14f, 14f, bgPaint);

        float padX = 16f;
        float padTop = 32f;
        float padBottom = 14f;
        float usableW = w - padX * 2f;
        float usableH = h - padTop - padBottom;
        float slotW = usableW / 16f;
        float barW = slotW * 0.68f;

        for (int i = 0; i < 16; i++) {
            float norm = bands[i] / 255f;
            float barH = Math.max(4f, norm * usableH);
            float left = padX + i * slotW + (slotW - barW) * 0.5f;
            float top = h - padBottom - barH;
            float right = left + barW;
            float bottom = h - padBottom;

            float hue = (i / 15f) * 260f;
            barPaint.setColor(Color.HSVToColor(new float[]{hue, 0.85f, 0.35f + 0.65f * norm}));
            rect.set(left, top, right, bottom);
            canvas.drawRoundRect(rect, 6f, 6f, barPaint);
        }

        // Top HUD line: Energy meter + Beat LED + Dominant Hz
        String hud = String.format("Energy: %d%%   |   Peak Freq: %d Hz",
                Math.round(energyLevel * 100f), Math.round(majorPeakHz));
        canvas.drawText(hud, padX, 22f, textPaint);

        // Beat indicator dot on right
        int beatAlpha = Math.round(60 + peakFlash * 195);
        barPaint.setColor(Color.argb(beatAlpha, 0, 212, 170));
        canvas.drawCircle(w - 26f, 16f, 7f + peakFlash * 3f, barPaint);
    }
}

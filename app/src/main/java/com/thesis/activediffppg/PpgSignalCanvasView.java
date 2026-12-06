package com.thesis.activediffppg;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PpgSignalCanvasView - Komponen visualisasi sinyal cPPG multi-kanal berkecepatan tinggi berbasis Canvas.
 * Mampu merender 4 panel sinyal sesuai standar evaluasi universal:
 * 1. Butterworth PPG Waveform dengan systolic beat markers (Valid vs Rejected).
 * 2. Orthogonal Scaled Chrominance (Scaled U, Scaled V) & Noise Score dengan batas threshold 6.0.
 * 3. Heart Rate Trajectory (BPM step line).
 * Mendukung interaksi touch scrubbing untuk inspeksi instan tiap frame.
 */
public class PpgSignalCanvasView extends View {

    public static final int MODE_MULTI_PANEL = 0;
    public static final int MODE_PPG_ONLY = 1;
    public static final int MODE_NOISE_ONLY = 2;
    public static final int MODE_BPM_ONLY = 3;

    public static class SignalPoint {
        public double timeSec;
        public int sector;
        public boolean isLedOn;
        public double rawY;
        public double butterworthPpg;
        public double scaledU;
        public double scaledV;
        public boolean isBeat;
        public boolean isQcPass;
        public double beatPeak;
        public double bpm;
        public double noiseScore;

        public SignalPoint(double timeSec, int sector, boolean isLedOn, double rawY,
                           double butterworthPpg, double scaledU, double scaledV,
                           boolean isBeat, boolean isQcPass, double beatPeak, double bpm, double noiseScore) {
            this.timeSec = timeSec;
            this.sector = sector;
            this.isLedOn = isLedOn;
            this.rawY = rawY;
            this.butterworthPpg = butterworthPpg;
            this.scaledU = scaledU;
            this.scaledV = scaledV;
            this.isBeat = isBeat;
            this.isQcPass = isQcPass;
            this.beatPeak = beatPeak;
            this.bpm = bpm;
            this.noiseScore = noiseScore;
        }
    }

    private final List<SignalPoint> dataPoints = new ArrayList<>();
    private int displayMode = MODE_MULTI_PANEL;

    // Paints
    private final Paint paintGrid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintPpg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintScaledU = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintScaledV = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintBpm = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintValidBeat = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintRejectBeat = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintThreshold = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintSectorBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintCursor = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintTooltipBg = new Paint(Paint.ANTI_ALIAS_FLAG);

    // Interactive Touch Scrubbing
    private boolean isTouching = false;
    private float touchX = -1;
    private int selectedIndex = -1;

    // Paths
    private final Path pathPpg = new Path();
    private final Path pathU = new Path();
    private final Path pathV = new Path();
    private final Path pathBpm = new Path();

    public PpgSignalCanvasView(Context context) {
        super(context);
        init();
    }

    public PpgSignalCanvasView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public PpgSignalCanvasView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        paintGrid.setColor(Color.parseColor("#1E293B"));
        paintGrid.setStrokeWidth(1.5f);
        paintGrid.setStyle(Paint.Style.STROKE);

        paintText.setColor(Color.parseColor("#94A3B8"));
        paintText.setTextSize(spToPx(10));

        paintPpg.setColor(Color.parseColor("#38BDF8")); // Sky blue
        paintPpg.setStrokeWidth(2.5f);
        paintPpg.setStyle(Paint.Style.STROKE);

        paintScaledU.setColor(Color.parseColor("#818CF8")); // Indigo/Cyan
        paintScaledU.setStrokeWidth(1.8f);
        paintScaledU.setStyle(Paint.Style.STROKE);

        paintScaledV.setColor(Color.parseColor("#F43F5E")); // Rose/Red
        paintScaledV.setStrokeWidth(1.8f);
        paintScaledV.setStyle(Paint.Style.STROKE);

        paintBpm.setColor(Color.parseColor("#A855F7")); // Purple
        paintBpm.setStrokeWidth(2.2f);
        paintBpm.setStyle(Paint.Style.STROKE);

        paintValidBeat.setColor(Color.parseColor("#10B981")); // Emerald Green
        paintValidBeat.setStyle(Paint.Style.FILL);

        paintRejectBeat.setColor(Color.parseColor("#EF4444")); // Red
        paintRejectBeat.setStyle(Paint.Style.STROKE);
        paintRejectBeat.setStrokeWidth(2.5f);

        paintThreshold.setColor(Color.parseColor("#F59E0B")); // Amber
        paintThreshold.setStrokeWidth(2f);
        paintThreshold.setStyle(Paint.Style.STROKE);
        paintThreshold.setPathEffect(new DashPathEffect(new float[]{10, 8}, 0));

        paintSectorBg.setColor(Color.parseColor("#0F766E")); // Dark Teal
        paintSectorBg.setAlpha(20);
        paintSectorBg.setStyle(Paint.Style.FILL);

        paintCursor.setColor(Color.parseColor("#F8FAFC"));
        paintCursor.setStrokeWidth(2f);
        paintCursor.setStyle(Paint.Style.STROKE);
        paintCursor.setPathEffect(new DashPathEffect(new float[]{6, 6}, 0));

        paintTooltipBg.setColor(Color.parseColor("#0F172A"));
        paintTooltipBg.setStyle(Paint.Style.FILL);
    }

    public void setSignalData(List<SignalPoint> points) {
        dataPoints.clear();
        if (points != null) {
            dataPoints.addAll(points);
        }
        selectedIndex = -1;
        isTouching = false;
        invalidate();
    }

    public void setDisplayMode(int mode) {
        this.displayMode = mode;
        invalidate();
    }

    public int getDisplayMode() {
        return displayMode;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        int width = getWidth();
        int height = getHeight();

        if (width <= 0 || height <= 0) return;

        // Background
        canvas.drawColor(Color.parseColor("#0B132B"));

        if (dataPoints.isEmpty()) {
            paintText.setTextAlign(Paint.Align.CENTER);
            paintText.setTextSize(spToPx(13));
            canvas.drawText("Memuat data sinyal cPPG...", width / 2.0f, height / 2.0f, paintText);
            return;
        }

        float padLeft = dpToPx(38);
        float padRight = dpToPx(16);
        float padTop = dpToPx(20);
        float padBottom = dpToPx(26);

        float plotW = width - padLeft - padRight;
        float plotH = height - padTop - padBottom;

        double maxTime = dataPoints.get(dataPoints.size() - 1).timeSec;
        if (maxTime <= 0) maxTime = 1.0;

        // Draw Sector backgrounds (LED ON vs LED OFF alternating bands)
        drawSectorBands(canvas, padLeft, padTop, plotW, plotH, maxTime);

        // Draw Time Grid and X Labels
        drawTimeGrid(canvas, padLeft, padTop, plotW, plotH, maxTime, padBottom);

        switch (displayMode) {
            case MODE_MULTI_PANEL:
                drawMultiPanel(canvas, padLeft, padTop, plotW, plotH, maxTime);
                break;
            case MODE_PPG_ONLY:
                drawPpgPanel(canvas, padLeft, padTop, plotW, plotH, maxTime, true);
                break;
            case MODE_NOISE_ONLY:
                drawNoisePanel(canvas, padLeft, padTop, plotW, plotH, maxTime, true);
                break;
            case MODE_BPM_ONLY:
                drawBpmPanel(canvas, padLeft, padTop, plotW, plotH, maxTime, true);
                break;
        }

        // Touch Scrubbing Cursor & Tooltip
        if (isTouching && selectedIndex >= 0 && selectedIndex < dataPoints.size()) {
            drawScrubbingTooltip(canvas, padLeft, padTop, plotW, plotH, maxTime);
        }
    }

    private void drawSectorBands(Canvas canvas, float left, float top, float w, float h, double maxTime) {
        int currentSector = -1;
        boolean currentLed = false;
        double segStartSec = 0;

        for (int i = 0; i < dataPoints.size(); i++) {
            SignalPoint p = dataPoints.get(i);
            if (i == 0) {
                currentSector = p.sector;
                currentLed = p.isLedOn;
                segStartSec = p.timeSec;
            } else if (p.sector != currentSector || p.isLedOn != currentLed || i == dataPoints.size() - 1) {
                double segEndSec = p.timeSec;
                float x1 = left + (float) ((segStartSec / maxTime) * w);
                float x2 = left + (float) ((segEndSec / maxTime) * w);

                if (currentLed) {
                    // Sektor LED ON diberi shading hangat / teal lembut
                    paintSectorBg.setColor(Color.parseColor("#0D9488"));
                    paintSectorBg.setAlpha(28);
                    canvas.drawRect(x1, top, x2, top + h, paintSectorBg);
                }

                currentSector = p.sector;
                currentLed = p.isLedOn;
                segStartSec = segEndSec;
            }
        }
    }

    private void drawTimeGrid(Canvas canvas, float left, float top, float w, float h, double maxTime, float padBottom) {
        paintGrid.setColor(Color.parseColor("#1E293B"));
        paintGrid.setStrokeWidth(1.2f);

        paintText.setTextAlign(Paint.Align.CENTER);
        paintText.setTextSize(spToPx(9.5f));
        paintText.setColor(Color.parseColor("#64748B"));

        double stepSec = (maxTime > 30) ? 5.0 : 2.0;
        for (double t = 0; t <= maxTime; t += stepSec) {
            float x = left + (float) ((t / maxTime) * w);
            canvas.drawLine(x, top, x, top + h, paintGrid);
            canvas.drawText(String.format(Locale.US, "%.0fs", t), x, top + h + padBottom - dpToPx(8), paintText);
        }
    }

    private void drawMultiPanel(Canvas canvas, float left, float top, float w, float h, double maxTime) {
        // 3 Stacked Panels: PPG (50%), Noise U/V (28%), BPM (22%)
        float hPpg = h * 0.48f;
        float hNoise = h * 0.28f;
        float hBpm = h * 0.24f;

        float topPpg = top;
        float topNoise = topPpg + hPpg;
        float topBpm = topNoise + hNoise;

        // Separator lines
        paintGrid.setColor(Color.parseColor("#334155"));
        paintGrid.setStrokeWidth(1.5f);
        canvas.drawLine(left, topNoise, left + w, topNoise, paintGrid);
        canvas.drawLine(left, topBpm, left + w, topBpm, paintGrid);

        // Sub-drawers
        drawPpgSegment(canvas, left, topPpg, w, hPpg, maxTime, false);
        drawNoiseSegment(canvas, left, topNoise, w, hNoise, maxTime, false);
        drawBpmSegment(canvas, left, topBpm, w, hBpm, maxTime, false);
    }

    private void drawPpgPanel(Canvas canvas, float left, float top, float w, float h, double maxTime, boolean showTitle) {
        drawPpgSegment(canvas, left, top, w, h, maxTime, showTitle);
    }

    private void drawNoisePanel(Canvas canvas, float left, float top, float w, float h, double maxTime, boolean showTitle) {
        drawNoiseSegment(canvas, left, top, w, h, maxTime, showTitle);
    }

    private void drawBpmPanel(Canvas canvas, float left, float top, float w, float h, double maxTime, boolean showTitle) {
        drawBpmSegment(canvas, left, top, w, h, maxTime, showTitle);
    }

    private void drawPpgSegment(Canvas canvas, float left, float top, float w, float h, double maxTime, boolean full) {
        // Label panel
        paintText.setTextAlign(Paint.Align.LEFT);
        paintText.setTextSize(spToPx(9.5f));
        paintText.setColor(Color.parseColor("#38BDF8"));
        canvas.drawText("PPG Terfilter (Butterworth DF-II-T 0.5-4.0 Hz)", left + dpToPx(6), top + dpToPx(13), paintText);

        // Find min/max amplitude
        double minAmp = -1.0;
        double maxAmp = 1.0;
        for (SignalPoint p : dataPoints) {
            if (p.butterworthPpg < minAmp) minAmp = p.butterworthPpg;
            if (p.butterworthPpg > maxAmp) maxAmp = p.butterworthPpg;
        }
        if (Math.abs(maxAmp - minAmp) < 0.1) {
            maxAmp = 1.0;
            minAmp = -1.0;
        }
        double ampRange = maxAmp - minAmp;

        // Zero baseline line
        float zeroY = top + h - (float) (((0 - minAmp) / ampRange) * h);
        paintGrid.setColor(Color.parseColor("#24324D"));
        canvas.drawLine(left, zeroY, left + w, zeroY, paintGrid);

        // Waveform Path
        pathPpg.reset();
        boolean first = true;
        for (SignalPoint p : dataPoints) {
            float x = left + (float) ((p.timeSec / maxTime) * w);
            float y = top + h - (float) (((p.butterworthPpg - minAmp) / ampRange) * h);
            if (first) {
                pathPpg.moveTo(x, y);
                first = false;
            } else {
                pathPpg.lineTo(x, y);
            }
        }
        canvas.drawPath(pathPpg, paintPpg);

        // Draw Beat Markers
        for (SignalPoint p : dataPoints) {
            if (p.isBeat) {
                float bx = left + (float) ((p.timeSec / maxTime) * w);
                double targetAmp = (p.beatPeak != 0) ? p.beatPeak : p.butterworthPpg;
                float by = top + h - (float) (((targetAmp - minAmp) / ampRange) * h);

                if (p.isQcPass) {
                    // Green circular dot
                    paintValidBeat.setColor(Color.parseColor("#10B981"));
                    canvas.drawCircle(bx, by, dpToPx(4.5f), paintValidBeat);
                    // Dark stroke for contrast
                    paintRejectBeat.setColor(Color.parseColor("#064E3B"));
                    paintRejectBeat.setStrokeWidth(1.2f);
                    canvas.drawCircle(bx, by, dpToPx(4.5f), paintRejectBeat);
                } else {
                    // Red 'X' marker for rejected beat
                    paintRejectBeat.setColor(Color.parseColor("#EF4444"));
                    paintRejectBeat.setStrokeWidth(2.2f);
                    float r = dpToPx(4f);
                    canvas.drawLine(bx - r, by - r, bx + r, by + r, paintRejectBeat);
                    canvas.drawLine(bx - r, by + r, bx + r, by - r, paintRejectBeat);
                }
            }
        }
    }

    private void drawNoiseSegment(Canvas canvas, float left, float top, float w, float h, double maxTime, boolean full) {
        paintText.setTextAlign(Paint.Align.LEFT);
        paintText.setTextSize(spToPx(9.5f));
        paintText.setColor(Color.parseColor("#F43F5E"));
        canvas.drawText("Derau Ortogonal (Scaled U/V x10) & Batas QC", left + dpToPx(6), top + dpToPx(13), paintText);

        double minVal = -12.0;
        double maxVal = 14.0;
        double valRange = maxVal - minVal;

        // Batas Threshold 6.0 line
        float threshY = top + h - (float) (((6.0 - minVal) / valRange) * h);
        canvas.drawLine(left, threshY, left + w, threshY, paintThreshold);

        paintText.setTextAlign(Paint.Align.RIGHT);
        paintText.setColor(Color.parseColor("#F59E0B"));
        paintText.setTextSize(spToPx(8.5f));
        canvas.drawText("Batas Derau 6.0", left + w - dpToPx(6), threshY - dpToPx(2), paintText);

        // Scaled U & Scaled V paths
        pathU.reset();
        pathV.reset();
        boolean firstU = true, firstV = true;

        for (SignalPoint p : dataPoints) {
            float x = left + (float) ((p.timeSec / maxTime) * w);
            float yu = top + h - (float) (((p.scaledU * 10.0 - minVal) / valRange) * h);
            float yv = top + h - (float) (((p.scaledV * 10.0 - minVal) / valRange) * h);

            if (firstU) { pathU.moveTo(x, yu); firstU = false; } else { pathU.lineTo(x, yu); }
            if (firstV) { pathV.moveTo(x, yv); firstV = false; } else { pathV.lineTo(x, yv); }
        }
        canvas.drawPath(pathU, paintScaledU);
        canvas.drawPath(pathV, paintScaledV);

        // Noise score dots at beat locations
        for (SignalPoint p : dataPoints) {
            if (p.isBeat && p.noiseScore > 0) {
                float bx = left + (float) ((p.timeSec / maxTime) * w);
                float by = top + h - (float) (((p.noiseScore - minVal) / valRange) * h);

                Paint dotPaint = p.isQcPass ? paintValidBeat : paintRejectBeat;
                if (p.isQcPass) {
                    dotPaint.setColor(Color.parseColor("#10B981"));
                    canvas.drawCircle(bx, by, dpToPx(3.5f), dotPaint);
                } else {
                    dotPaint.setColor(Color.parseColor("#EF4444"));
                    canvas.drawCircle(bx, by, dpToPx(3.5f), dotPaint);
                }
            }
        }
    }

    private void drawBpmSegment(Canvas canvas, float left, float top, float w, float h, double maxTime, boolean full) {
        paintText.setTextAlign(Paint.Align.LEFT);
        paintText.setTextSize(spToPx(9.5f));
        paintText.setColor(Color.parseColor("#A855F7"));
        canvas.drawText("Trajektori Denyut Jantung (BPM)", left + dpToPx(6), top + dpToPx(13), paintText);

        double minBpm = 45.0;
        double maxBpm = 140.0;
        double rangeBpm = maxBpm - minBpm;

        // Normal BPM Zone (60-100 BPM) Shading
        float y60 = top + h - (float) (((60.0 - minBpm) / rangeBpm) * h);
        float y100 = top + h - (float) (((100.0 - minBpm) / rangeBpm) * h);
        paintSectorBg.setColor(Color.parseColor("#10B981"));
        paintSectorBg.setAlpha(16);
        canvas.drawRect(left, y100, left + w, y60, paintSectorBg);

        // Step Curve BPM
        pathBpm.reset();
        boolean first = true;
        float lastX = left;
        float lastY = top + h / 2.0f;

        for (SignalPoint p : dataPoints) {
            if (p.bpm > 30 && p.bpm < 200) {
                float x = left + (float) ((p.timeSec / maxTime) * w);
                float y = top + h - (float) (((p.bpm - minBpm) / rangeBpm) * h);

                if (first) {
                    pathBpm.moveTo(x, y);
                    first = false;
                } else {
                    pathBpm.lineTo(x, lastY); // Horizontal step
                    pathBpm.lineTo(x, y);     // Vertical step
                }
                lastX = x;
                lastY = y;
            }
        }
        canvas.drawPath(pathBpm, paintBpm);
    }

    private void drawScrubbingTooltip(Canvas canvas, float left, float top, float w, float h, double maxTime) {
        SignalPoint p = dataPoints.get(selectedIndex);

        float x = left + (float) ((p.timeSec / maxTime) * w);
        canvas.drawLine(x, top, x, top + h, paintCursor);

        // Tooltip Text & Card
        String line1 = String.format(Locale.US, "t = %.2fs • Sektor %d (%s)",
                p.timeSec, p.sector, p.isLedOn ? "LED ON" : "LED OFF");
        String line2 = String.format(Locale.US, "PPG: %.3f • BPM: %.1f • Noise: %.2f",
                p.butterworthPpg, p.bpm, p.noiseScore);

        float tooltipW = dpToPx(190);
        float tooltipH = dpToPx(42);
        float ttX = x + dpToPx(8);
        if (ttX + tooltipW > left + w) {
            ttX = x - tooltipW - dpToPx(8);
        }
        float ttY = top + dpToPx(16);

        RectF cardRect = new RectF(ttX, ttY, ttX + tooltipW, ttY + tooltipH);
        canvas.drawRoundRect(cardRect, dpToPx(8), dpToPx(8), paintTooltipBg);

        paintGrid.setColor(Color.parseColor("#38BDF8"));
        paintGrid.setStrokeWidth(1.2f);
        canvas.drawRoundRect(cardRect, dpToPx(8), dpToPx(8), paintGrid);

        paintText.setTextAlign(Paint.Align.LEFT);
        paintText.setColor(Color.parseColor("#F8FAFC"));
        paintText.setTextSize(spToPx(10));
        canvas.drawText(line1, ttX + dpToPx(8), ttY + dpToPx(16), paintText);

        paintText.setColor(Color.parseColor("#38BDF8"));
        paintText.setTextSize(spToPx(9.5f));
        canvas.drawText(line2, ttX + dpToPx(8), ttY + dpToPx(32), paintText);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (dataPoints.isEmpty()) return super.onTouchEvent(event);

        float padLeft = dpToPx(38);
        float padRight = dpToPx(16);
        float plotW = getWidth() - padLeft - padRight;

        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                isTouching = true;
                touchX = event.getX();
                double relRatio = (touchX - padLeft) / (double) plotW;
                if (relRatio < 0) relRatio = 0;
                if (relRatio > 1) relRatio = 1;
                selectedIndex = (int) Math.round(relRatio * (dataPoints.size() - 1));
                if (selectedIndex < 0) selectedIndex = 0;
                if (selectedIndex >= dataPoints.size()) selectedIndex = dataPoints.size() - 1;
                invalidate();
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                isTouching = false;
                invalidate();
                return true;
        }
        return super.onTouchEvent(event);
    }

    private float dpToPx(float dp) {
        return dp * getResources().getDisplayMetrics().density;
    }

    private float spToPx(float sp) {
        return sp * getResources().getDisplayMetrics().scaledDensity;
    }
}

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
 * LongitudinalTrendCanvasView - Komponen grafik Canvas untuk visualisasi tren longitudinal
 * tekanan darah (SBP & DBP) dan frekuensi denyut (BPM) antar sesi pengukuran dari waktu ke waktu.
 */
public class LongitudinalTrendCanvasView extends View {

    public static final int MODE_ALL = 0;
    public static final int MODE_BP_ONLY = 1;
    public static final int MODE_BPM_ONLY = 2;

    public static class TrendPoint {
        public String dateLabel;
        public String recordId;
        public double sbp;
        public double dbp;
        public double bpm;
        public double map;
        public String category;

        public TrendPoint(String dateLabel, String recordId, double sbp, double dbp, double bpm, double map, String category) {
            this.dateLabel = dateLabel;
            this.recordId = recordId;
            this.sbp = sbp;
            this.dbp = dbp;
            this.bpm = bpm;
            this.map = map;
            this.category = category;
        }
    }

    private final List<TrendPoint> trendPoints = new ArrayList<>();
    private int displayMode = MODE_ALL;

    // Paints
    private final Paint paintGrid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintSbp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintDbp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintBpm = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintNormalBand = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintRefLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintCursor = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paintTooltipBg = new Paint(Paint.ANTI_ALIAS_FLAG);

    // Paths
    private final Path pathSbp = new Path();
    private final Path pathDbp = new Path();
    private final Path pathBpm = new Path();

    // Touch interaction
    private boolean isTouching = false;
    private int selectedIndex = -1;

    public LongitudinalTrendCanvasView(Context context) {
        super(context);
        init();
    }

    public LongitudinalTrendCanvasView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public LongitudinalTrendCanvasView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        paintGrid.setColor(Color.parseColor("#1E293B"));
        paintGrid.setStrokeWidth(1.2f);
        paintGrid.setStyle(Paint.Style.STROKE);

        paintText.setColor(Color.parseColor("#94A3B8"));
        paintText.setTextSize(spToPx(10));

        paintSbp.setColor(Color.parseColor("#38BDF8")); // Sky blue
        paintSbp.setStrokeWidth(2.8f);
        paintSbp.setStyle(Paint.Style.STROKE);

        paintDbp.setColor(Color.parseColor("#0D9488")); // Teal
        paintDbp.setStrokeWidth(2.8f);
        paintDbp.setStyle(Paint.Style.STROKE);

        paintBpm.setColor(Color.parseColor("#F59E0B")); // Amber
        paintBpm.setStrokeWidth(2.2f);
        paintBpm.setStyle(Paint.Style.STROKE);

        paintNormalBand.setColor(Color.parseColor("#10B981")); // Normal band green
        paintNormalBand.setAlpha(18);
        paintNormalBand.setStyle(Paint.Style.FILL);

        paintRefLine.setColor(Color.parseColor("#10B981"));
        paintRefLine.setStrokeWidth(1.5f);
        paintRefLine.setStyle(Paint.Style.STROKE);
        paintRefLine.setPathEffect(new DashPathEffect(new float[]{8, 6}, 0));

        paintCursor.setColor(Color.parseColor("#F8FAFC"));
        paintCursor.setStrokeWidth(1.8f);
        paintCursor.setStyle(Paint.Style.STROKE);
        paintCursor.setPathEffect(new DashPathEffect(new float[]{6, 6}, 0));

        paintTooltipBg.setColor(Color.parseColor("#0F172A"));
        paintTooltipBg.setStyle(Paint.Style.FILL);
    }

    public void setTrendData(List<TrendPoint> points) {
        trendPoints.clear();
        if (points != null) {
            trendPoints.addAll(points);
        }
        selectedIndex = -1;
        isTouching = false;
        invalidate();
    }

    public void setDisplayMode(int mode) {
        this.displayMode = mode;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;

        canvas.drawColor(Color.parseColor("#0B132B"));

        if (trendPoints.isEmpty()) {
            paintText.setTextAlign(Paint.Align.CENTER);
            paintText.setTextSize(spToPx(12.5f));
            paintText.setColor(Color.parseColor("#64748B"));
            canvas.drawText("Belum ada riwayat rekaman untuk subjek ini", width / 2.0f, height / 2.0f, paintText);
            return;
        }

        float padLeft = dpToPx(38);
        float padRight = dpToPx(20);
        float padTop = dpToPx(22);
        float padBottom = dpToPx(30);

        float plotW = width - padLeft - padRight;
        float plotH = height - padTop - padBottom;

        double minY = 40.0;
        double maxY = 170.0;
        double yRange = maxY - minY;

        // Normal Blood Pressure Zone (60 - 80 DBP, 90 - 120 SBP)
        float y120 = padTop + plotH - (float) (((120.0 - minY) / yRange) * plotH);
        float y80 = padTop + plotH - (float) (((80.0 - minY) / yRange) * plotH);
        canvas.drawRect(padLeft, y120, padLeft + plotW, y80, paintNormalBand);

        // Reference Dashed Lines at 120 and 80 mmHg
        canvas.drawLine(padLeft, y120, padLeft + plotW, y120, paintRefLine);
        canvas.drawLine(padLeft, y80, padLeft + plotW, y80, paintRefLine);

        paintText.setTextAlign(Paint.Align.RIGHT);
        paintText.setTextSize(spToPx(8.5f));
        paintText.setColor(Color.parseColor("#10B981"));
        canvas.drawText("120 mmHg (Normal SBP)", padLeft + plotW - dpToPx(4), y120 - dpToPx(3), paintText);
        canvas.drawText("80 mmHg (Normal DBP)", padLeft + plotW - dpToPx(4), y80 + dpToPx(10), paintText);

        // Y-axis grid & labels
        paintText.setTextAlign(Paint.Align.RIGHT);
        paintText.setColor(Color.parseColor("#64748B"));
        paintText.setTextSize(spToPx(9.5f));

        for (int yVal = 50; yVal <= 160; yVal += 25) {
            float y = padTop + plotH - (float) (((yVal - minY) / yRange) * plotH);
            canvas.drawLine(padLeft, y, padLeft + plotW, y, paintGrid);
            canvas.drawText(String.valueOf(yVal), padLeft - dpToPx(6), y + dpToPx(3.5f), paintText);
        }

        int n = trendPoints.size();
        float stepX = (n > 1) ? (plotW / (n - 1)) : (plotW / 2.0f);

        // Draw points and curves
        pathSbp.reset();
        pathDbp.reset();
        pathBpm.reset();

        for (int i = 0; i < n; i++) {
            TrendPoint p = trendPoints.get(i);
            float x = (n > 1) ? (padLeft + i * stepX) : (padLeft + plotW / 2.0f);

            float yS = padTop + plotH - (float) (((p.sbp - minY) / yRange) * plotH);
            float yD = padTop + plotH - (float) (((p.dbp - minY) / yRange) * plotH);
            float yB = padTop + plotH - (float) (((p.bpm - minY) / yRange) * plotH);

            if (i == 0) {
                pathSbp.moveTo(x, yS);
                pathDbp.moveTo(x, yD);
                pathBpm.moveTo(x, yB);
            } else {
                pathSbp.lineTo(x, yS);
                pathDbp.lineTo(x, yD);
                pathBpm.lineTo(x, yB);
            }

            // X-axis date labels
            paintText.setTextAlign(Paint.Align.CENTER);
            paintText.setColor(Color.parseColor("#94A3B8"));
            paintText.setTextSize(spToPx(9f));
            String lbl = p.dateLabel;
            if (lbl.length() > 8) lbl = lbl.substring(0, 6) + "..";
            canvas.drawText(lbl, x, padTop + plotH + padBottom - dpToPx(10), paintText);
        }

        // Render Curves according to displayMode
        if (displayMode == MODE_ALL || displayMode == MODE_BP_ONLY) {
            canvas.drawPath(pathSbp, paintSbp);
            canvas.drawPath(pathDbp, paintDbp);

            // Draw Point Markers
            Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            for (int i = 0; i < n; i++) {
                TrendPoint p = trendPoints.get(i);
                float x = (n > 1) ? (padLeft + i * stepX) : (padLeft + plotW / 2.0f);
                float yS = padTop + plotH - (float) (((p.sbp - minY) / yRange) * plotH);
                float yD = padTop + plotH - (float) (((p.dbp - minY) / yRange) * plotH);

                dotPaint.setColor(Color.parseColor("#38BDF8"));
                dotPaint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(x, yS, dpToPx(4.5f), dotPaint);

                dotPaint.setColor(Color.parseColor("#0D9488"));
                canvas.drawCircle(x, yD, dpToPx(4.5f), dotPaint);
            }
        }

        if (displayMode == MODE_ALL || displayMode == MODE_BPM_ONLY) {
            canvas.drawPath(pathBpm, paintBpm);

            Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            dotPaint.setColor(Color.parseColor("#F59E0B"));
            dotPaint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < n; i++) {
                TrendPoint p = trendPoints.get(i);
                float x = (n > 1) ? (padLeft + i * stepX) : (padLeft + plotW / 2.0f);
                float yB = padTop + plotH - (float) (((p.bpm - minY) / yRange) * plotH);
                canvas.drawCircle(x, yB, dpToPx(3.8f), dotPaint);
            }
        }

        // Legend at Top Left
        float legX = padLeft + dpToPx(6);
        float legY = padTop - dpToPx(8);
        paintText.setTextAlign(Paint.Align.LEFT);
        paintText.setTextSize(spToPx(9.5f));

        if (displayMode != MODE_BPM_ONLY) {
            paintText.setColor(Color.parseColor("#38BDF8"));
            canvas.drawText("● SBP (Sistolik)", legX, legY, paintText);
            legX += dpToPx(85);

            paintText.setColor(Color.parseColor("#0D9488"));
            canvas.drawText("● DBP (Diastolik)", legX, legY, paintText);
            legX += dpToPx(90);
        }

        if (displayMode != MODE_BP_ONLY) {
            paintText.setColor(Color.parseColor("#F59E0B"));
            canvas.drawText("● BPM (Nadi)", legX, legY, paintText);
        }

        // Tooltip Scrubbing
        if (isTouching && selectedIndex >= 0 && selectedIndex < n) {
            TrendPoint p = trendPoints.get(selectedIndex);
            float curX = (n > 1) ? (padLeft + selectedIndex * stepX) : (padLeft + plotW / 2.0f);
            canvas.drawLine(curX, padTop, curX, padTop + plotH, paintCursor);

            String line1 = String.format(Locale.US, "%s • %s", p.dateLabel, p.recordId);
            String line2 = String.format(Locale.US, "BP: %.0f/%.0f mmHg (%s) • HR: %.0f BPM",
                    p.sbp, p.dbp, p.category, p.bpm);

            float ttW = dpToPx(200);
            float ttH = dpToPx(42);
            float ttX = curX + dpToPx(8);
            if (ttX + ttW > padLeft + plotW) {
                ttX = curX - ttW - dpToPx(8);
            }
            float ttY = padTop + dpToPx(14);

            RectF cardRect = new RectF(ttX, ttY, ttX + ttW, ttY + ttH);
            canvas.drawRoundRect(cardRect, dpToPx(8), dpToPx(8), paintTooltipBg);

            paintGrid.setColor(Color.parseColor("#0D9488"));
            canvas.drawRoundRect(cardRect, dpToPx(8), dpToPx(8), paintGrid);

            paintText.setTextAlign(Paint.Align.LEFT);
            paintText.setColor(Color.parseColor("#F8FAFC"));
            paintText.setTextSize(spToPx(10));
            canvas.drawText(line1, ttX + dpToPx(8), ttY + dpToPx(16), paintText);

            paintText.setColor(Color.parseColor("#38BDF8"));
            paintText.setTextSize(spToPx(9.5f));
            canvas.drawText(line2, ttX + dpToPx(8), ttY + dpToPx(32), paintText);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (trendPoints.isEmpty()) return super.onTouchEvent(event);

        float padLeft = dpToPx(38);
        float padRight = dpToPx(20);
        float plotW = getWidth() - padLeft - padRight;
        int n = trendPoints.size();

        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                isTouching = true;
                float tx = event.getX() - padLeft;
                if (tx < 0) tx = 0;
                if (tx > plotW) tx = plotW;
                float stepX = (n > 1) ? (plotW / (n - 1)) : plotW;
                selectedIndex = Math.round(tx / stepX);
                if (selectedIndex < 0) selectedIndex = 0;
                if (selectedIndex >= n) selectedIndex = n - 1;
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

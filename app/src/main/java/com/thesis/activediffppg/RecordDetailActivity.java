package com.thesis.activediffppg;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * RecordDetailActivity - Halaman inspeksi detail riwayat rekaman sinyal cPPG.
 * Menyajikan visualisasi sinyal interaktif (Butterworth PPG, systolic beat markers,
 * derau ortogonal U/V, trajektori BPM, dan estimasi BP berbasis ML SVR RBF).
 */
public class RecordDetailActivity extends AppCompatActivity {

    private static final String TAG = "RecordDetail";
    public static final String EXTRA_CSV_PATH = "EXTRA_CSV_PATH";

    private File csvFile;
    private String serverUrl = "http://192.168.1.15:8000";

    // Views
    private TextView tvDetailTitle, tvDetailSubtitle;
    private TextView tvDetailCategoryBadge, tvDetailBpReading, tvDetailDeltaDisplay;
    private TextView tvDetailHorizonPositionLabel;
    private TextView tvDetailDeltaT0, tvDetailDeltaT1, tvDetailDeltaT3, tvDetailDeltaT7;
    private TextView tvDetailMap, tvDetailPp, tvDetailCleanBeatsCount;
    private TextView tvDetailBpm, tvDetailQcRate, tvDetailDuration, tvDetailSubjectInfo;
    private PpgSignalCanvasView canvasSignalView;
    private RadioGroup rgGraphMode;
    private MaterialButton btnBack, btnUploadToPc, btnSendRecordToPc, btnDeleteRecord;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_record_detail);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.recordDetailRootLayout), (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return windowInsets;
        });

        SharedPreferences prefs = getSharedPreferences("ActiveDiffPrefs", Context.MODE_PRIVATE);
        serverUrl = prefs.getString("server_ip", "http://192.168.1.41:8000");

        String path = getIntent().getStringExtra(EXTRA_CSV_PATH);
        if (path == null || path.isEmpty()) {
            Toast.makeText(this, "Path berkas CSV tidak valid!", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        csvFile = new File(path);
        if (!csvFile.exists()) {
            Toast.makeText(this, "Berkas CSV tidak ditemukan!", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        initViews();
        setupListeners();
        loadCsvDataAsync();
    }

    private void initViews() {
        btnBack = findViewById(R.id.btnBack);
        btnUploadToPc = findViewById(R.id.btnUploadToPc);
        tvDetailTitle = findViewById(R.id.tvDetailTitle);
        tvDetailSubtitle = findViewById(R.id.tvDetailSubtitle);

        tvDetailCategoryBadge = findViewById(R.id.tvDetailCategoryBadge);
        tvDetailBpReading = findViewById(R.id.tvDetailBpReading);
        tvDetailDeltaDisplay = findViewById(R.id.tvDetailDeltaDisplay);
        tvDetailHorizonPositionLabel = findViewById(R.id.tvDetailHorizonPositionLabel);
        tvDetailDeltaT0 = findViewById(R.id.tvDetailDeltaT0);
        tvDetailDeltaT1 = findViewById(R.id.tvDetailDeltaT1);
        tvDetailDeltaT3 = findViewById(R.id.tvDetailDeltaT3);
        tvDetailDeltaT7 = findViewById(R.id.tvDetailDeltaT7);

        tvDetailMap = findViewById(R.id.tvDetailMap);
        tvDetailPp = findViewById(R.id.tvDetailPp);
        tvDetailCleanBeatsCount = findViewById(R.id.tvDetailCleanBeatsCount);

        tvDetailBpm = findViewById(R.id.tvDetailBpm);
        tvDetailQcRate = findViewById(R.id.tvDetailQcRate);
        tvDetailDuration = findViewById(R.id.tvDetailDuration);
        tvDetailSubjectInfo = findViewById(R.id.tvDetailSubjectInfo);

        canvasSignalView = findViewById(R.id.canvasSignalView);
        rgGraphMode = findViewById(R.id.rgGraphMode);

        btnDeleteRecord = findViewById(R.id.btnDeleteRecord);
        btnSendRecordToPc = findViewById(R.id.btnSendRecordToPc);

        tvDetailTitle.setText(csvFile.getName());
    }

    private void setupListeners() {
        btnBack.setOnClickListener(v -> finish());

        rgGraphMode.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.rbModeMulti) {
                canvasSignalView.setDisplayMode(PpgSignalCanvasView.MODE_MULTI_PANEL);
            } else if (checkedId == R.id.rbModePpg) {
                canvasSignalView.setDisplayMode(PpgSignalCanvasView.MODE_PPG_ONLY);
            } else if (checkedId == R.id.rbModeNoise) {
                canvasSignalView.setDisplayMode(PpgSignalCanvasView.MODE_NOISE_ONLY);
            } else if (checkedId == R.id.rbModeBpm) {
                canvasSignalView.setDisplayMode(PpgSignalCanvasView.MODE_BPM_ONLY);
            }
        });

        btnUploadToPc.setOnClickListener(v -> uploadFileToPc());
        btnSendRecordToPc.setOnClickListener(v -> uploadFileToPc());

        btnDeleteRecord.setOnClickListener(v -> promptDeleteRecord());
    }

    private void loadCsvDataAsync() {
        new Thread(() -> {
            List<PpgSignalCanvasView.SignalPoint> points = new ArrayList<>();
            List<MainActivity.SignalSample> sampleList = new ArrayList<>();

            String subjectId = "Subject";
            String gender = "Male";
            int age = 24;
            double heightCm = 170.0;
            double weightKg = 65.0;
            double bmi = 22.5;
            String protocolMode = "Baseline";
            String dateFormatted = "";

            // Parse Date & Mode from filename if standard format: ppg_session_YYYYMMDD_HHMMSS_SUBJ_MODE.csv
            String fname = csvFile.getName().replace(".csv", "");
            String[] parts = fname.split("_");
            try {
                if (parts.length >= 4) {
                    SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
                    Date d = sdf.parse(parts[2] + "_" + parts[3]);
                    if (d != null) {
                        dateFormatted = new SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(d);
                    }
                }
                if (parts.length >= 6) {
                    protocolMode = parts[parts.length - 1];
                    subjectId = parts[4];
                }
            } catch (Exception ignored) {}

            int totalBeats = 0;
            int validBeats = 0;
            double bpmSum = 0;
            int bpmCount = 0;
            long t0Ms = -1;

            try (BufferedReader br = new BufferedReader(new FileReader(csvFile))) {
                String headerLine = br.readLine();
                if (headerLine != null) {
                    String[] headers = headerLine.split(",");
                    int colTime = -1, colFrame = -1, colSector = -1, colLed = -1;
                    int colRawY = -1, colPpg = -1, colU = -1, colV = -1;
                    int colIsBeat = -1, colIsQc = -1, colPeak = -1, colBpm = -1, colNoise = -1;
                    int colSub = -1, colGen = -1, colAge = -1, colH = -1, colW = -1, colBmi = -1;

                    for (int i = 0; i < headers.length; i++) {
                        String h = headers[i].trim().toLowerCase(Locale.US);
                        switch (h) {
                            case "timestamp_ms": colTime = i; break;
                            case "frame_index": colFrame = i; break;
                            case "sector": colSector = i; break;
                            case "is_led_on": colLed = i; break;
                            case "raw_y": colRawY = i; break;
                            case "butterworth_ppg": colPpg = i; break;
                            case "scaled_u": colU = i; break;
                            case "scaled_v": colV = i; break;
                            case "is_beat": colIsBeat = i; break;
                            case "is_qc_pass": colIsQc = i; break;
                            case "beat_peak": colPeak = i; break;
                            case "bpm": colBpm = i; break;
                            case "noise_score": colNoise = i; break;
                            case "subject_id": colSub = i; break;
                            case "gender": colGen = i; break;
                            case "age": colAge = i; break;
                            case "height_cm": colH = i; break;
                            case "weight_kg": colW = i; break;
                            case "bmi": colBmi = i; break;
                        }
                    }

                    String line;
                    while ((line = br.readLine()) != null) {
                        String[] cols = line.split(",");
                        if (cols.length < 10) continue;

                        long ts = 0;
                        if (colTime != -1 && colTime < cols.length) {
                            try { ts = Long.parseLong(cols[colTime].trim()); } catch (Exception ignored) {}
                        }
                        if (t0Ms == -1 && ts > 0) t0Ms = ts;
                        double timeSec = (t0Ms > 0 && ts >= t0Ms) ? (ts - t0Ms) / 1000.0 : (points.size() / 27.0);

                        int frame = points.size();
                        if (colFrame != -1 && colFrame < cols.length) {
                            try { frame = Integer.parseInt(cols[colFrame].trim()); } catch (Exception ignored) {}
                        }

                        int sector = 1;
                        if (colSector != -1 && colSector < cols.length) {
                            try { sector = Integer.parseInt(cols[colSector].trim()); } catch (Exception ignored) {}
                        }

                        boolean isLed = true;
                        if (colLed != -1 && colLed < cols.length) {
                            try { isLed = cols[colLed].trim().equals("1"); } catch (Exception ignored) {}
                        }

                        double rawY = 0;
                        if (colRawY != -1 && colRawY < cols.length) {
                            try { rawY = Double.parseDouble(cols[colRawY].trim()); } catch (Exception ignored) {}
                        }

                        double ppg = 0;
                        if (colPpg != -1 && colPpg < cols.length) {
                            try { ppg = Double.parseDouble(cols[colPpg].trim()); } catch (Exception ignored) {}
                        }

                        double scU = 0, scV = 0;
                        if (colU != -1 && colU < cols.length) {
                            try { scU = Double.parseDouble(cols[colU].trim()); } catch (Exception ignored) {}
                        }
                        if (colV != -1 && colV < cols.length) {
                            try { scV = Double.parseDouble(cols[colV].trim()); } catch (Exception ignored) {}
                        }

                        boolean isBeat = false, isQc = false;
                        double peak = 0, bpm = 0, noise = 0;

                        if (colIsBeat != -1 && colIsBeat < cols.length) {
                            isBeat = cols[colIsBeat].trim().equals("1");
                        }
                        if (colIsQc != -1 && colIsQc < cols.length) {
                            isQc = cols[colIsQc].trim().equals("1");
                        }
                        if (colPeak != -1 && colPeak < cols.length) {
                            try { peak = Double.parseDouble(cols[colPeak].trim()); } catch (Exception ignored) {}
                        }
                        if (colBpm != -1 && colBpm < cols.length) {
                            try { bpm = Double.parseDouble(cols[colBpm].trim()); } catch (Exception ignored) {}
                        }
                        if (colNoise != -1 && colNoise < cols.length) {
                            try { noise = Double.parseDouble(cols[colNoise].trim()); } catch (Exception ignored) {}
                        }

                        if (colSub != -1 && colSub < cols.length && !cols[colSub].trim().isEmpty()) {
                            subjectId = cols[colSub].trim();
                        }
                        if (colGen != -1 && colGen < cols.length && !cols[colGen].trim().isEmpty()) {
                            gender = cols[colGen].trim();
                        }
                        if (colAge != -1 && colAge < cols.length) {
                            try { age = Integer.parseInt(cols[colAge].trim()); } catch (Exception ignored) {}
                        }
                        if (colH != -1 && colH < cols.length) {
                            try { heightCm = Double.parseDouble(cols[colH].trim()); } catch (Exception ignored) {}
                        }
                        if (colW != -1 && colW < cols.length) {
                            try { weightKg = Double.parseDouble(cols[colW].trim()); } catch (Exception ignored) {}
                        }
                        if (colBmi != -1 && colBmi < cols.length) {
                            try { bmi = Double.parseDouble(cols[colBmi].trim()); } catch (Exception ignored) {}
                        }

                        if (isBeat) {
                            totalBeats++;
                            if (isQc) validBeats++;
                        }
                        if (bpm > 40 && bpm < 190) {
                            bpmSum += bpm;
                            bpmCount++;
                        }

                        PpgSignalCanvasView.SignalPoint pt = new PpgSignalCanvasView.SignalPoint(
                                timeSec, sector, isLed, rawY, ppg, scU, scV, isBeat, isQc, peak, bpm, noise);
                        points.add(pt);

                        // SignalSample for Morphology Extraction
                        MainActivity.SignalSample s = new MainActivity.SignalSample(
                                ts, frame, sector, isLed ? 1 : 0,
                                rawY, 0, 0,
                                0, rawY,
                                ppg, ppg,
                                scU, scV,
                                isBeat ? 1 : 0, isQc ? 1 : 0, peak,
                                bpm, noise);
                        sampleList.add(s);
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "Error parsing CSV: " + e.getMessage());
            }

            // Fallback stats
            double meanBpm = (bpmCount > 0) ? (bpmSum / bpmCount) : 72.0;
            double totalSec = (points.size() > 0) ? points.get(points.size() - 1).timeSec : 0;
            double fps = (totalSec > 0) ? points.size() / totalSec : 27.0;
            int qcRate = (totalBeats > 0) ? (int) Math.round((double) validBeats / totalBeats * 100.0) : 100;

            // Run morphology extraction & ML inference
            SubjectManager subMgr = SubjectManager.getInstance(RecordDetailActivity.this);
            SubjectProfile profile = subMgr.getSubjectById(subjectId);
            double baseSbp = (profile != null) ? profile.baselineSbp : 0.0;
            double baseDbp = (profile != null) ? profile.baselineDbp : 0.0;

            PPGMorphologyExtractor.ExtractionResult extResult = PPGMorphologyExtractor.extract(sampleList, heightCm, fps);
            BPEstimator.BPResult bpResult;
            BPEstimator estimator = BPEstimator.getInstance(RecordDetailActivity.this);

            if (extResult.isSuccess) {
                double effectiveBpm = (extResult.meanBpm > 0) ? extResult.meanBpm : meanBpm;
                bpResult = estimator.predictWithDemographics(
                        extResult.medianFeatures, age, gender, heightCm, weightKg, bmi,
                        baseSbp, baseDbp, effectiveBpm, extResult.cleanBeatsPassed);
            } else {
                bpResult = new BPEstimator.BPResult("Ekstraksi morfologi denyut: " + extResult.errorMessage);
            }

            // Load all chronological records of this subject to compute multi-horizon delta
            List<SubjectHealthDashboardActivity.RecordSummary> chronList =
                    SubjectHealthDashboardActivity.loadChronologicalRecords(RecordDetailActivity.this, subjectId);

            int targetIndex = -1;
            for (int i = 0; i < chronList.size(); i++) {
                SubjectHealthDashboardActivity.RecordSummary item = chronList.get(i);
                if (item.file != null && item.file.getAbsolutePath().equals(csvFile.getAbsolutePath())) {
                    targetIndex = i;
                    break;
                }
            }

            // Update target entry with fresh prediction from this detail screen
            if (targetIndex >= 0 && bpResult.isValid) {
                chronList.get(targetIndex).sbp = bpResult.sbp;
                chronList.get(targetIndex).dbp = bpResult.dbp;
            }

            final SubjectHealthDashboardActivity.ConsolidatedBaseline consBase =
                    SubjectHealthDashboardActivity.computeConsolidatedBaseline(chronList, 5);
            final SubjectHealthDashboardActivity.MultiHorizonDelta horizonDelta =
                    (targetIndex >= 0) ? SubjectHealthDashboardActivity.computeMultiHorizonDelta(chronList, targetIndex, consBase)
                                       : new SubjectHealthDashboardActivity.MultiHorizonDelta();
            final int fTargetIndex = targetIndex;
            final int fTotalSessions = chronList.size();

            final String fSubj = subjectId;
            final String fGen = gender;
            final int fAge = age;
            final double fH = heightCm;
            final double fW = weightKg;
            final double fBmi = bmi;
            final String fMode = protocolMode;
            final String fDate = dateFormatted;
            final int fTotalBeats = totalBeats;
            final int fValidBeats = validBeats;
            final double fMeanBpm = meanBpm;
            final double fTotalSec = totalSec;
            final double fFps = fps;
            final int fQcRate = qcRate;
            final BPEstimator.BPResult fBp = bpResult;
            final PPGMorphologyExtractor.ExtractionResult fExt = extResult;

            mainHandler.post(() -> {
                bindDataToUi(points, fSubj, fGen, fAge, fH, fW, fBmi, fMode, fDate,
                        fTotalBeats, fValidBeats, fMeanBpm, fTotalSec, fFps, fQcRate, fBp, fExt,
                        horizonDelta, consBase, fTargetIndex, fTotalSessions);
            });
        }).start();
    }

    private void bindDataToUi(List<PpgSignalCanvasView.SignalPoint> points,
                              String subj, String gen, int age, double hCm, double wKg, double bmi,
                              String mode, String dateStr, int totalBeats, int validBeats,
                              double meanBpm, double totalSec, double fps, int qcRate,
                              BPEstimator.BPResult bpResult, PPGMorphologyExtractor.ExtractionResult ext,
                              SubjectHealthDashboardActivity.MultiHorizonDelta horizonDelta,
                              SubjectHealthDashboardActivity.ConsolidatedBaseline consBase,
                              int targetIndex, int totalSessions) {

        canvasSignalView.setSignalData(points);

        String subtitleText = String.format(Locale.US, "%s • Subjek %s (%s)",
                dateStr.isEmpty() ? "Rekaman Sinyal" : dateStr, subj, mode);
        tvDetailSubtitle.setText(subtitleText);

        if (tvDetailHorizonPositionLabel != null) {
            if (targetIndex >= 0) {
                if (consBase != null && targetIndex < consBase.windowSize) {
                    tvDetailHorizonPositionLabel.setText(String.format(Locale.US, "Sesi #%d dari %d • Pembentuk Baseline", targetIndex + 1, totalSessions));
                } else {
                    tvDetailHorizonPositionLabel.setText(String.format(Locale.US, "Sesi #%d dari %d • vs Baseline Konsolidasi", targetIndex + 1, totalSessions));
                }
            } else {
                tvDetailHorizonPositionLabel.setText("Sesi Riwayat");
            }
        }

        if (horizonDelta != null) {
            SubjectHealthDashboardActivity.bindDeltaBox(tvDetailDeltaT0, horizonDelta.hasT0, horizonDelta.deltaT0, horizonDelta.sbpT0);
            SubjectHealthDashboardActivity.bindDeltaBox(tvDetailDeltaT1, horizonDelta.hasT1, horizonDelta.deltaT1, horizonDelta.sbpT1);
            SubjectHealthDashboardActivity.bindDeltaBox(tvDetailDeltaT3, horizonDelta.hasT3, horizonDelta.deltaT3, horizonDelta.sbpT3);
            SubjectHealthDashboardActivity.bindDeltaBox(tvDetailDeltaT7, horizonDelta.hasT7, horizonDelta.deltaT7, horizonDelta.sbpT7);
        }

        // Card 1: Estimasi BP
        if (bpResult != null && bpResult.isValid) {
            tvDetailBpReading.setText(bpResult.getBpDisplay());
            tvDetailCategoryBadge.setText("● " + bpResult.category);
            try {
                tvDetailCategoryBadge.setTextColor(Color.parseColor(bpResult.categoryColorHex));
            } catch (Exception ignored) {}

            if (targetIndex == 0 && Math.abs(horizonDelta != null ? horizonDelta.sbpT0 : 0) < 0.5) {
                String lbl = (consBase != null) ? consBase.statusLabel : "Provisional";
                tvDetailDeltaDisplay.setText(String.format(Locale.US, "Baseline Acuan (t₀) • %s", lbl));
            } else if (horizonDelta != null && horizonDelta.hasT0) {
                String signS = horizonDelta.sbpT0 >= 0 ? "+" : "";
                String signD = horizonDelta.dbpT0 >= 0 ? "+" : "";
                if (consBase != null && consBase.sbp > 0) {
                    tvDetailDeltaDisplay.setText(String.format(Locale.US, "Δ t₀: %s%.1f • %s%.1f mmHg (vs %.0f/%.0f)",
                            signS, horizonDelta.sbpT0, signD, horizonDelta.dbpT0, consBase.sbp, consBase.dbp));
                } else {
                    tvDetailDeltaDisplay.setText(String.format(Locale.US, "Δ t₀: %s%.1f • %s%.1f mmHg", signS, horizonDelta.sbpT0, signD, horizonDelta.dbpT0));
                }
            } else {
                tvDetailDeltaDisplay.setText("Baseline Acuan (t₀)");
            }
            tvDetailMap.setText(String.format(Locale.US, "MAP: %.0f mmHg", bpResult.map));
            tvDetailPp.setText(String.format(Locale.US, "PP: %.0f mmHg", bpResult.pp));
            int passed = (ext != null && ext.isSuccess) ? ext.cleanBeatsPassed : validBeats;
            tvDetailCleanBeatsCount.setText(String.format(Locale.US, "%d Denyut Bersih (29 Fitur)", passed));
        } else {
            tvDetailBpReading.setText("-- / --");
            tvDetailCategoryBadge.setText("● Belum Terestimasi");
            tvDetailDeltaDisplay.setText("Data denyut tidak mencukupi");
            tvDetailMap.setText("MAP: -- mmHg");
            tvDetailPp.setText("PP: -- mmHg");
            tvDetailCleanBeatsCount.setText(String.format(Locale.US, "%d Denyut", validBeats));
        }

        // Card 3: Metrik
        tvDetailBpm.setText(String.format(Locale.US, "%.1f BPM", meanBpm));
        tvDetailQcRate.setText(String.format(Locale.US, "%d%% (%d/%d denyut)", qcRate, validBeats, totalBeats));
        tvDetailDuration.setText(String.format(Locale.US, "%.1f detik (%d frame @ %.1f FPS)", totalSec, points.size(), fps));
        tvDetailSubjectInfo.setText(String.format(Locale.US, "%s • %s, %d thn (%.0fcm / %.1fkg, BMI: %.1f)",
                subj, "Female".equalsIgnoreCase(gen) ? "Wanita" : "Pria", age, hCm, wKg, bmi));
    }

    private void uploadFileToPc() {
        Toast.makeText(this, "Mengirim " + csvFile.getName() + " ke PC...", Toast.LENGTH_SHORT).show();

        new Thread(() -> {
            boolean ok = sendFileToServer(csvFile);
            mainHandler.post(() -> {
                if (ok) {
                    Toast.makeText(this, "✅ Berhasil dikirim ke PC: " + csvFile.getName(), Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "⚠️ Gagal kirim ke PC. Pastikan server receiver aktif di PC.", Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    private boolean sendFileToServer(File file) {
        String cleanServerUrl = serverUrl.replaceAll("/+$", "");
        String[] candidateUrls = {
                cleanServerUrl + "/upload",
                "http://127.0.0.1:8000/upload",
                "http://10.0.2.2:8000/upload"
        };

        for (String targetUrl : candidateUrls) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(targetUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(3000);
                conn.setReadTimeout(10000);
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(file.length());
                conn.setRequestProperty("Content-Type", "text/csv");
                conn.setRequestProperty("X-Filename", file.getName());

                try (FileInputStream fis = new FileInputStream(file);
                     OutputStream os = conn.getOutputStream()) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = fis.read(buf)) != -1) {
                        os.write(buf, 0, len);
                    }
                    os.flush();
                }

                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    return true;
                }
            } catch (Exception e) {
                Log.w(TAG, "Gagal upload ke " + targetUrl + ": " + e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return false;
    }

    private void promptDeleteRecord() {
        new AlertDialog.Builder(this)
                .setTitle("🗑️ Hapus Record Ini?")
                .setMessage("Apakah Anda yakin ingin menghapus file CSV rekaman ini dari penyimpanan HP?\n\n" + csvFile.getName())
                .setPositiveButton("Hapus", (dialog, which) -> {
                    if (csvFile.delete()) {
                        Toast.makeText(this, "File berhasil dihapus", Toast.LENGTH_SHORT).show();
                        setResult(RESULT_OK);
                        finish();
                    } else {
                        Toast.makeText(this, "Gagal menghapus file", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }
}

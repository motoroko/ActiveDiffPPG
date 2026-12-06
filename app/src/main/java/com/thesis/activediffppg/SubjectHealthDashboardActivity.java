package com.thesis.activediffppg;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * SubjectHealthDashboardActivity - Halaman sistem monitoring profil lengkap subjek,
 * analisis fluktuasi/variabilitas tekanan darah longitudinal, dan Sistem Peringatan Dini Dinamis (Early Warning System).
 */
public class SubjectHealthDashboardActivity extends AppCompatActivity {

    private static final String TAG = "SubjectHealthDashboard";
    public static final String EXTRA_SUBJECT_ID = "EXTRA_SUBJECT_ID";

    private String subjectId = "S01";
    private SubjectProfile currentProfile;
    private SubjectManager subjectManager;

    // Views
    private TextView tvDashboardSubjectName, tvDashboardSubtitle;
    private TextView tvProfileIdBadge, tvProfileFullName, tvProfileBmiBadge, tvProfileDemographics, tvProfileBaselineBp, tvProfileNotes;
    private TextView tvProfileLatestSessionLabel, tvProfileDeltaT0, tvProfileDeltaT1, tvProfileDeltaT3, tvProfileDeltaT7;
    private TextView tvGlobalStatusBadge, tvStatMeanBp, tvStatSbpStd, tvStatBpRange, tvStatMeanBpm;
    private LongitudinalTrendCanvasView canvasTrendView;
    private RadioGroup rgTrendMode;
    private TextView tvAlertsCountBadge, tvEmptyAlerts;
    private RecyclerView rvHealthAlerts;
    private TextView tvTotalRecordsBadge, tvEmptyRecords;
    private RecyclerView rvSubjectRecords;
    private MaterialButton btnBack, btnEditProfile;

    private final List<RecordSummary> subjectRecordList = new ArrayList<>();
    private final List<HealthAlert> alertList = new ArrayList<>();
    private HealthAlertAdapter alertAdapter;
    private SubjectRecordAdapter recordAdapter;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public static class MultiHorizonDelta {
        public String deltaT0 = "-";
        public String deltaT1 = "-";
        public String deltaT3 = "-";
        public String deltaT7 = "-";

        public double sbpT0 = 0, dbpT0 = 0;
        public double sbpT1 = 0, dbpT1 = 0;
        public double sbpT3 = 0, dbpT3 = 0;
        public double sbpT7 = 0, dbpT7 = 0;

        public boolean hasT0 = false;
        public boolean hasT1 = false;
        public boolean hasT3 = false;
        public boolean hasT7 = false;
    }

    public static class RecordSummary {
        public File file;
        public String filename;
        public String shortId;
        public Date date;
        public String dateStr;
        public String mode;
        public double sbp;
        public double dbp;
        public double map;
        public double pp;
        public double bpm;
        public int validBeats;
        public int totalBeats;
        public int qcRate;
        public String category;
        public String categoryColorHex;
        public int sessionIndex;
        public MultiHorizonDelta horizonDelta;
    }

    public static String formatDelta(double dSbp, double dDbp) {
        long rS = Math.round(dSbp);
        long rD = Math.round(dDbp);
        String sS = rS > 0 ? "+" + rS : String.valueOf(rS);
        String sD = rD > 0 ? "+" + rD : String.valueOf(rD);
        return sS + " / " + sD;
    }

    public static class ConsolidatedBaseline {
        public double sbp = 0;
        public double dbp = 0;
        public int windowSize = 0;
        public boolean isFullyConsolidated = false;
        public String statusLabel = "Belum Terkalibrasi";

        public ConsolidatedBaseline() {}

        public ConsolidatedBaseline(double sbp, double dbp, int windowSize, boolean isFullyConsolidated, String statusLabel) {
            this.sbp = sbp;
            this.dbp = dbp;
            this.windowSize = windowSize;
            this.isFullyConsolidated = isFullyConsolidated;
            this.statusLabel = statusLabel;
        }
    }

    public static ConsolidatedBaseline computeConsolidatedBaseline(List<RecordSummary> chronList, int maxWindow) {
        ConsolidatedBaseline b = new ConsolidatedBaseline();
        if (chronList == null || chronList.isEmpty()) {
            return b;
        }
        int limit = Math.min(chronList.size(), maxWindow > 0 ? maxWindow : 5);
        double sumSbp = 0, sumDbp = 0;
        int count = 0;

        for (int i = 0; i < limit; i++) {
            RecordSummary r = chronList.get(i);
            if (r.sbp > 50 && r.dbp > 30) {
                sumSbp += r.sbp;
                sumDbp += r.dbp;
                count++;
            }
        }

        if (count == 0) {
            RecordSummary r0 = chronList.get(0);
            b.sbp = r0.sbp > 0 ? r0.sbp : 120.0;
            b.dbp = r0.dbp > 0 ? r0.dbp : 80.0;
            b.windowSize = 1;
            b.isFullyConsolidated = false;
            b.statusLabel = "Provisional (1 Sesi)";
            return b;
        }

        b.sbp = sumSbp / count;
        b.dbp = sumDbp / count;
        b.windowSize = count;
        b.isFullyConsolidated = (count >= (maxWindow > 0 ? maxWindow : 5));

        if (count == 1) {
            b.statusLabel = "Provisional (1 Sesi)";
        } else if (count < 5) {
            b.statusLabel = String.format(Locale.US, "Konsolidasi (%d Sesi)", count);
        } else {
            b.statusLabel = "Terkonsolidasi (5 Sesi)";
        }
        return b;
    }

    public static MultiHorizonDelta computeMultiHorizonDelta(List<RecordSummary> chronList, int k, ConsolidatedBaseline base) {
        MultiHorizonDelta d = new MultiHorizonDelta();
        if (chronList == null || chronList.isEmpty() || k < 0 || k >= chronList.size()) {
            return d;
        }

        RecordSummary target = chronList.get(k);
        if (target.sbp <= 0 || target.dbp <= 0) {
            return d;
        }

        if (base == null) {
            base = computeConsolidatedBaseline(chronList, 5);
        }

        // 1. vs t0 (Baseline Acuan Konsolidasi M=5)
        if (base.sbp > 0 && base.dbp > 0) {
            d.hasT0 = true;
            d.sbpT0 = target.sbp - base.sbp;
            d.dbpT0 = target.dbp - base.dbp;
            if (k == 0 && base.windowSize == 1) {
                d.deltaT0 = "0 / 0";
            } else {
                long rS = Math.round(d.sbpT0);
                long rD = Math.round(d.dbpT0);
                if (rS == 0 && rD == 0) {
                    d.deltaT0 = "0 / 0";
                } else {
                    d.deltaT0 = formatDelta(d.sbpT0, d.dbpT0);
                }
            }
        }

        // 2. vs t-1 (1 sesi sebelumnya)
        if (k - 1 >= 0) {
            RecordSummary r1 = chronList.get(k - 1);
            if (r1.sbp > 0 && r1.dbp > 0) {
                d.hasT1 = true;
                d.sbpT1 = target.sbp - r1.sbp;
                d.dbpT1 = target.dbp - r1.dbp;
                d.deltaT1 = formatDelta(d.sbpT1, d.dbpT1);
            }
        }

        // 3. vs t-3 (3 sesi sebelumnya)
        if (k - 3 >= 0) {
            RecordSummary r3 = chronList.get(k - 3);
            if (r3.sbp > 0 && r3.dbp > 0) {
                d.hasT3 = true;
                d.sbpT3 = target.sbp - r3.sbp;
                d.dbpT3 = target.dbp - r3.dbp;
                d.deltaT3 = formatDelta(d.sbpT3, d.dbpT3);
            }
        }

        // 4. vs t-7 (7 sesi sebelumnya)
        if (k - 7 >= 0) {
            RecordSummary r7 = chronList.get(k - 7);
            if (r7.sbp > 0 && r7.dbp > 0) {
                d.hasT7 = true;
                d.sbpT7 = target.sbp - r7.sbp;
                d.dbpT7 = target.dbp - r7.dbp;
                d.deltaT7 = formatDelta(d.sbpT7, d.dbpT7);
            }
        }

        return d;
    }

    public static MultiHorizonDelta computeMultiHorizonDelta(List<RecordSummary> chronList, int k) {
        ConsolidatedBaseline base = computeConsolidatedBaseline(chronList, 5);
        return computeMultiHorizonDelta(chronList, k, base);
    }

    public static void bindDeltaBox(TextView tv, boolean hasDelta, String text, double sbpDelta) {
        if (tv == null) return;
        tv.setText(text != null ? text : "-");
        if (!hasDelta || "-".equals(text)) {
            tv.setTextColor(Color.parseColor("#64748B")); // Muted slate
        } else if ("0 / 0".equals(text) || Math.abs(sbpDelta) <= 5.0) {
            tv.setTextColor(Color.parseColor("#10B981")); // Hijau stabil
        } else if (Math.abs(sbpDelta) <= 10.0) {
            tv.setTextColor(Color.parseColor("#F59E0B")); // Amber waspada
        } else {
            tv.setTextColor(Color.parseColor("#EF4444")); // Merah fluktuatif
        }
    }

    public static class HealthAlert {
        public static final int SEVERITY_NORMAL = 0;
        public static final int SEVERITY_INFO = 1;
        public static final int SEVERITY_WARNING = 2;
        public static final int SEVERITY_DANGER = 3;

        public int severity;
        public String icon;
        public String title;
        public String metaBadge;
        public String description;
        public String recommendation;

        public HealthAlert(int severity, String icon, String title, String metaBadge, String description, String recommendation) {
            this.severity = severity;
            this.icon = icon;
            this.title = title;
            this.metaBadge = metaBadge;
            this.description = description;
            this.recommendation = recommendation;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_subject_health_dashboard);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.healthDashboardRootLayout), (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return windowInsets;
        });

        subjectManager = SubjectManager.getInstance(this);

        String idParam = getIntent().getStringExtra(EXTRA_SUBJECT_ID);
        if (idParam != null && !idParam.trim().isEmpty()) {
            subjectId = idParam.trim();
        } else {
            subjectId = subjectManager.getActiveSubjectId();
        }

        initViews();
        setupListeners();
        setupRecyclerViews();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadSubjectProfile();
        loadRecordsAndAnalyzeAsync();
    }

    private void initViews() {
        btnBack = findViewById(R.id.btnBack);
        btnEditProfile = findViewById(R.id.btnEditProfile);

        tvDashboardSubjectName = findViewById(R.id.tvDashboardSubjectName);
        tvDashboardSubtitle = findViewById(R.id.tvDashboardSubtitle);

        tvProfileIdBadge = findViewById(R.id.tvProfileIdBadge);
        tvProfileFullName = findViewById(R.id.tvProfileFullName);
        tvProfileBmiBadge = findViewById(R.id.tvProfileBmiBadge);
        tvProfileDemographics = findViewById(R.id.tvProfileDemographics);
        tvProfileBaselineBp = findViewById(R.id.tvProfileBaselineBp);
        tvProfileNotes = findViewById(R.id.tvProfileNotes);

        tvProfileLatestSessionLabel = findViewById(R.id.tvProfileLatestSessionLabel);
        tvProfileDeltaT0 = findViewById(R.id.tvProfileDeltaT0);
        tvProfileDeltaT1 = findViewById(R.id.tvProfileDeltaT1);
        tvProfileDeltaT3 = findViewById(R.id.tvProfileDeltaT3);
        tvProfileDeltaT7 = findViewById(R.id.tvProfileDeltaT7);

        tvGlobalStatusBadge = findViewById(R.id.tvGlobalStatusBadge);
        tvStatMeanBp = findViewById(R.id.tvStatMeanBp);
        tvStatSbpStd = findViewById(R.id.tvStatSbpStd);
        tvStatBpRange = findViewById(R.id.tvStatBpRange);
        tvStatMeanBpm = findViewById(R.id.tvStatMeanBpm);

        canvasTrendView = findViewById(R.id.canvasTrendView);
        rgTrendMode = findViewById(R.id.rgTrendMode);

        tvAlertsCountBadge = findViewById(R.id.tvAlertsCountBadge);
        rvHealthAlerts = findViewById(R.id.rvHealthAlerts);
        tvEmptyAlerts = findViewById(R.id.tvEmptyAlerts);

        tvTotalRecordsBadge = findViewById(R.id.tvTotalRecordsBadge);
        rvSubjectRecords = findViewById(R.id.rvSubjectRecords);
        tvEmptyRecords = findViewById(R.id.tvEmptyRecords);
    }

    private void setupListeners() {
        btnBack.setOnClickListener(v -> finish());

        btnEditProfile.setOnClickListener(v -> {
            Intent intent = new Intent(SubjectHealthDashboardActivity.this, SubjectManagementActivity.class);
            startActivity(intent);
        });

        rgTrendMode.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.rbTrendAll) {
                canvasTrendView.setDisplayMode(LongitudinalTrendCanvasView.MODE_ALL);
            } else if (checkedId == R.id.rbTrendBp) {
                canvasTrendView.setDisplayMode(LongitudinalTrendCanvasView.MODE_BP_ONLY);
            } else if (checkedId == R.id.rbTrendBpm) {
                canvasTrendView.setDisplayMode(LongitudinalTrendCanvasView.MODE_BPM_ONLY);
            }
        });
    }

    private void setupRecyclerViews() {
        alertAdapter = new HealthAlertAdapter(alertList);
        rvHealthAlerts.setLayoutManager(new LinearLayoutManager(this));
        rvHealthAlerts.setAdapter(alertAdapter);

        recordAdapter = new SubjectRecordAdapter(subjectRecordList, record -> {
            Intent intent = new Intent(SubjectHealthDashboardActivity.this, RecordDetailActivity.class);
            intent.putExtra(RecordDetailActivity.EXTRA_CSV_PATH, record.file.getAbsolutePath());
            startActivity(intent);
        });
        rvSubjectRecords.setLayoutManager(new LinearLayoutManager(this));
        rvSubjectRecords.setAdapter(recordAdapter);
    }

    private void loadSubjectProfile() {
        currentProfile = subjectManager.getSubjectById(subjectId);
        if (currentProfile == null) {
            currentProfile = new SubjectProfile(subjectId, "Subjek " + subjectId, "Male", 24, 170.0, 65.0, "-");
        }

        tvDashboardSubjectName.setText(String.format(Locale.US, "%s • %s", currentProfile.id, currentProfile.name));
        tvProfileIdBadge.setText(currentProfile.id);
        tvProfileFullName.setText(currentProfile.name);
        tvProfileBmiBadge.setText(String.format(Locale.US, "BMI: %.1f (%s)", currentProfile.getBmi(), currentProfile.getBmiCategory()));
        try {
            tvProfileBmiBadge.setTextColor(Color.parseColor(currentProfile.getBmiColorHex()));
        } catch (Exception ignored) {}

        String genderIndo = "Female".equalsIgnoreCase(currentProfile.gender) ? "Wanita" : "Pria";
        tvProfileDemographics.setText(String.format(Locale.US, "%s • %d thn • Tinggi: %.0f cm • Berat: %.1f kg",
                genderIndo, currentProfile.age, currentProfile.heightCm, currentProfile.weightKg));

        if (currentProfile.baselineSbp > 0 && currentProfile.baselineDbp > 0) {
            tvProfileBaselineBp.setText(String.format(Locale.US, "Baseline Acuan (t₀): %.0f / %.0f mmHg",
                    currentProfile.baselineSbp, currentProfile.baselineDbp));
        } else {
            tvProfileBaselineBp.setText("Baseline Acuan (t₀): Belum Terkalibrasi");
        }

        String note = (currentProfile.notes != null && !currentProfile.notes.trim().isEmpty()) ? currentProfile.notes.trim() : "-";
        tvProfileNotes.setText("Catatan: " + note);
    }

    public static List<RecordSummary> loadChronologicalRecords(Context context, String targetSubjectId) {
        List<RecordSummary> list = new ArrayList<>();
        File signalsDir = context.getExternalFilesDir("signals");
        if (signalsDir != null && signalsDir.exists()) {
            File[] files = signalsDir.listFiles((dir, name) -> name.endsWith(".csv"));
            if (files != null) {
                SubjectManager sm = SubjectManager.getInstance(context);
                SubjectProfile profile = sm.getSubjectById(targetSubjectId);
                for (File f : files) {
                    RecordSummary r = parseRecordFile(context, f, targetSubjectId, profile);
                    if (r != null && r.file != null) {
                        list.add(r);
                    }
                }
            }
        }
        Collections.sort(list, (a, b) -> a.date.compareTo(b.date));

        ConsolidatedBaseline base = computeConsolidatedBaseline(list, 5);

        for (int i = 0; i < list.size(); i++) {
            list.get(i).sessionIndex = i + 1;
            list.get(i).horizonDelta = computeMultiHorizonDelta(list, i, base);
        }
        return list;
    }

    private void loadRecordsAndAnalyzeAsync() {
        new Thread(() -> {
            List<RecordSummary> rawList = loadChronologicalRecords(SubjectHealthDashboardActivity.this, subjectId);

            // Progressive Consolidated Baseline (M=5)
            final ConsolidatedBaseline consBase = computeConsolidatedBaseline(rawList, 5);
            if (consBase.sbp > 50 && consBase.dbp > 30) {
                if (Math.abs(currentProfile.baselineSbp - consBase.sbp) > 0.5 || Math.abs(currentProfile.baselineDbp - consBase.dbp) > 0.5) {
                    currentProfile.updateBaseline(consBase.sbp, consBase.dbp);
                    subjectManager.updateSubjectBaseline(subjectId, consBase.sbp, consBase.dbp);
                }
            }

            // Generate Longitudinal Points for Canvas
            List<LongitudinalTrendCanvasView.TrendPoint> trendPoints = new ArrayList<>();
            double sumSbp = 0, sumDbp = 0, sumBpm = 0;
            double minSbp = 999, maxSbp = 0, minDbp = 999, maxDbp = 0;
            int validCount = 0;

            for (RecordSummary r : rawList) {
                trendPoints.add(new LongitudinalTrendCanvasView.TrendPoint(
                        r.dateStr, r.shortId, r.sbp, r.dbp, r.bpm, r.map, r.category));

                if (r.sbp > 50 && r.dbp > 30) {
                    sumSbp += r.sbp;
                    sumDbp += r.dbp;
                    sumBpm += r.bpm;
                    if (r.sbp < minSbp) minSbp = r.sbp;
                    if (r.sbp > maxSbp) maxSbp = r.sbp;
                    if (r.dbp < minDbp) minDbp = r.dbp;
                    if (r.dbp > maxDbp) maxDbp = r.dbp;
                    validCount++;
                }
            }

            double meanSbp = validCount > 0 ? (sumSbp / validCount) : 120.0;
            double meanDbp = validCount > 0 ? (sumDbp / validCount) : 80.0;
            double meanBpm = validCount > 0 ? (sumBpm / validCount) : 72.0;

            // Hitung Standar Deviasi SBP (Fluktuasi)
            double varianceSum = 0;
            for (RecordSummary r : rawList) {
                if (r.sbp > 50) {
                    varianceSum += Math.pow(r.sbp - meanSbp, 2);
                }
            }
            double stdSbp = validCount > 1 ? Math.sqrt(varianceSum / (validCount - 1)) : 0.0;

            // Evaluasi Dynamic Early Warning Alerts
            List<HealthAlert> dynamicAlerts = generateDynamicEarlyWarningAlerts(rawList, meanSbp, meanDbp, stdSbp);

            // List untuk RecyclerView (urutkan terbaru di atas untuk kemudahan user)
            List<RecordSummary> displayList = new ArrayList<>(rawList);
            Collections.reverse(displayList);

            final MultiHorizonDelta fLatestDelta = !rawList.isEmpty()
                    ? rawList.get(rawList.size() - 1).horizonDelta
                    : new MultiHorizonDelta();
            final String fLatestShortId = !rawList.isEmpty()
                    ? rawList.get(rawList.size() - 1).shortId
                    : "";

            final double fMeanSbp = meanSbp;
            final double fMeanDbp = meanDbp;
            final double fMeanBpm = meanBpm;
            final double fMinSbp = (minSbp == 999) ? 120 : minSbp;
            final double fMaxSbp = (maxSbp == 0) ? 120 : maxSbp;
            final double fMinDbp = (minDbp == 999) ? 80 : minDbp;
            final double fMaxDbp = (maxDbp == 0) ? 80 : maxDbp;
            final double fStdSbp = stdSbp;
            final int fTotal = rawList.size();

            mainHandler.post(() -> {
                bindAggregatedStatsToUi(fMeanSbp, fMeanDbp, fMeanBpm, fMinSbp, fMaxSbp, fMinDbp, fMaxDbp, fStdSbp, fTotal);
                canvasTrendView.setTrendData(trendPoints);

                if (tvProfileBaselineBp != null) {
                    if (currentProfile.baselineSbp > 0 && currentProfile.baselineDbp > 0) {
                        tvProfileBaselineBp.setText(String.format(Locale.US, "Baseline Acuan (t₀): %.0f / %.0f mmHg • %s",
                                currentProfile.baselineSbp, currentProfile.baselineDbp, consBase.statusLabel));
                    } else {
                        tvProfileBaselineBp.setText("Baseline Acuan (t₀): Belum Terkalibrasi");
                    }
                }

                if (tvProfileLatestSessionLabel != null) {
                    if (fTotal > 0) {
                        tvProfileLatestSessionLabel.setText(String.format(Locale.US, "Sesi Terkini #%d (%s)", fTotal, fLatestShortId));
                    } else {
                        tvProfileLatestSessionLabel.setText("Belum Ada Sesi");
                    }
                }

                bindDeltaBox(tvProfileDeltaT0, fLatestDelta.hasT0, fLatestDelta.deltaT0, fLatestDelta.sbpT0);
                bindDeltaBox(tvProfileDeltaT1, fLatestDelta.hasT1, fLatestDelta.deltaT1, fLatestDelta.sbpT1);
                bindDeltaBox(tvProfileDeltaT3, fLatestDelta.hasT3, fLatestDelta.deltaT3, fLatestDelta.sbpT3);
                bindDeltaBox(tvProfileDeltaT7, fLatestDelta.hasT7, fLatestDelta.deltaT7, fLatestDelta.sbpT7);

                alertList.clear();
                alertList.addAll(dynamicAlerts);
                alertAdapter.notifyDataSetChanged();

                tvAlertsCountBadge.setText(String.format(Locale.US, "%d Peringatan", alertList.size()));
                tvEmptyAlerts.setVisibility(alertList.isEmpty() ? View.VISIBLE : View.GONE);

                subjectRecordList.clear();
                subjectRecordList.addAll(displayList);
                recordAdapter.notifyDataSetChanged();

                tvTotalRecordsBadge.setText(String.format(Locale.US, "%d Sesi Terdata", fTotal));
                tvEmptyRecords.setVisibility(displayList.isEmpty() ? View.VISIBLE : View.GONE);
            });
        }).start();
    }

    public static RecordSummary parseRecordFile(Context context, File f, String targetSubjectId, SubjectProfile currentProfile) {
        String fname = f.getName().replace(".csv", "");
        String[] parts = fname.split("_");

        String fileSubj = "Subject";
        String fileMode = "Baseline";
        Date date = new Date(f.lastModified());
        String dateStr = new SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(date);
        String shortId = "REC";

        try {
            if (parts.length >= 4) {
                SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
                Date parsed = sdf.parse(parts[2] + "_" + parts[3]);
                if (parsed != null) {
                    date = parsed;
                    dateStr = new SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(date);
                }
                shortId = parts[2].substring(parts[2].length() - 4) + "_" + parts[3].substring(0, 4);
            }
            if (parts.length >= 6) {
                fileSubj = parts[4];
                fileMode = parts[parts.length - 1];
            } else if (parts.length == 5) {
                fileSubj = parts[4];
            }
        } catch (Exception ignored) {}

        // Filter: Hanya berkas yang sesuai dengan subjek yang sedang diinspeksi
        if (!fileSubj.equalsIgnoreCase(targetSubjectId)) {
            // Cek apakah kolom internal subject_id di CSV sesuai
            boolean match = checkSubjectIdInCsv(f, targetSubjectId);
            if (!match) return null;
        }

        RecordSummary r = new RecordSummary();
        r.file = f;
        r.filename = f.getName();
        r.shortId = shortId;
        r.date = date;
        r.dateStr = dateStr;
        r.mode = fileMode;

        // Ekstraksi ringkas baris sinyal untuk kalkulasi SBP/DBP/BPM
        List<MainActivity.SignalSample> samples = new ArrayList<>();
        double bpmSum = 0;
        int bpmCount = 0;
        int totalBeats = 0;
        int validBeats = 0;

        int csvAge = -1;
        String csvGender = null;
        double csvHeight = -1;
        double csvWeight = -1;
        double csvBmi = -1;

        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String headerLine = br.readLine();
            if (headerLine != null) {
                String[] headers = headerLine.split(",");
                int colTs = -1, colFrame = -1, colSector = -1, colLed = -1, colRawY = -1;
                int colPpg = -1, colU = -1, colV = -1, colBeat = -1, colQc = -1, colBpm = -1, colNoise = -1;
                int colGen = -1, colAge = -1, colH = -1, colW = -1, colBmi = -1;

                for (int i = 0; i < headers.length; i++) {
                    String h = headers[i].trim().toLowerCase(Locale.US);
                    if (h.equals("timestamp_ms")) colTs = i;
                    if (h.equals("frame_index")) colFrame = i;
                    if (h.equals("sector")) colSector = i;
                    if (h.equals("is_led_on")) colLed = i;
                    if (h.equals("raw_y")) colRawY = i;
                    if (h.equals("butterworth_ppg")) colPpg = i;
                    if (h.equals("scaled_u")) colU = i;
                    if (h.equals("scaled_v")) colV = i;
                    if (h.equals("is_beat")) colBeat = i;
                    if (h.equals("is_qc_pass")) colQc = i;
                    if (h.equals("bpm")) colBpm = i;
                    if (h.equals("noise_score")) colNoise = i;
                    if (h.equals("gender")) colGen = i;
                    if (h.equals("age")) colAge = i;
                    if (h.equals("height_cm")) colH = i;
                    if (h.equals("weight_kg")) colW = i;
                    if (h.equals("bmi")) colBmi = i;
                }

                String line;
                int frame = 0;
                while ((line = br.readLine()) != null) {
                    String[] cols = line.split(",");
                    if (cols.length < 8) continue;
                    long ts = frame * 37L;
                    int frameIdx = frame;
                    int sector = 1;
                    int isLed = 1;
                    double rawY = 50.0;
                    double ppg = 0, u = 0, v = 0, bpm = 0, noise = 0;
                    boolean isBeat = false, isQc = false;

                    if (colTs != -1 && colTs < cols.length) {
                        try { ts = Long.parseLong(cols[colTs].trim()); } catch (Exception ignored) {}
                    }
                    if (colFrame != -1 && colFrame < cols.length) {
                        try { frameIdx = Integer.parseInt(cols[colFrame].trim()); } catch (Exception ignored) {}
                    }
                    if (colSector != -1 && colSector < cols.length) {
                        try { sector = Integer.parseInt(cols[colSector].trim()); } catch (Exception ignored) {}
                    }
                    if (colLed != -1 && colLed < cols.length) {
                        try { isLed = Integer.parseInt(cols[colLed].trim()); } catch (Exception ignored) {}
                    }
                    if (colRawY != -1 && colRawY < cols.length) {
                        try { rawY = Double.parseDouble(cols[colRawY].trim()); } catch (Exception ignored) {}
                    }
                    if (colPpg != -1 && colPpg < cols.length) {
                        try { ppg = Double.parseDouble(cols[colPpg].trim()); } catch (Exception ignored) {}
                    }
                    if (colU != -1 && colU < cols.length) {
                        try { u = Double.parseDouble(cols[colU].trim()); } catch (Exception ignored) {}
                    }
                    if (colV != -1 && colV < cols.length) {
                        try { v = Double.parseDouble(cols[colV].trim()); } catch (Exception ignored) {}
                    }
                    if (colBeat != -1 && colBeat < cols.length) {
                        isBeat = cols[colBeat].trim().equals("1");
                    }
                    if (colQc != -1 && colQc < cols.length) {
                        isQc = cols[colQc].trim().equals("1");
                    }
                    if (colBpm != -1 && colBpm < cols.length) {
                        try { bpm = Double.parseDouble(cols[colBpm].trim()); } catch (Exception ignored) {}
                    }
                    if (colNoise != -1 && colNoise < cols.length) {
                        try { noise = Double.parseDouble(cols[colNoise].trim()); } catch (Exception ignored) {}
                    }

                    if (frame == 0) {
                        if (colGen != -1 && colGen < cols.length) csvGender = cols[colGen].trim();
                        if (colAge != -1 && colAge < cols.length) {
                            try { csvAge = Integer.parseInt(cols[colAge].trim()); } catch (Exception ignored) {}
                        }
                        if (colH != -1 && colH < cols.length) {
                            try { csvHeight = Double.parseDouble(cols[colH].trim()); } catch (Exception ignored) {}
                        }
                        if (colW != -1 && colW < cols.length) {
                            try { csvWeight = Double.parseDouble(cols[colW].trim()); } catch (Exception ignored) {}
                        }
                        if (colBmi != -1 && colBmi < cols.length) {
                            try { csvBmi = Double.parseDouble(cols[colBmi].trim()); } catch (Exception ignored) {}
                        }
                    }

                    if (isBeat) {
                        totalBeats++;
                        if (isQc) validBeats++;
                    }
                    if (bpm > 40 && bpm < 190) {
                        bpmSum += bpm;
                        bpmCount++;
                    }

                    MainActivity.SignalSample s = new MainActivity.SignalSample(
                            ts, frameIdx, sector, isLed,
                            rawY, 0, 0,
                            0, rawY,
                            ppg, ppg,
                            u, v,
                            isBeat ? 1 : 0, isQc ? 1 : 0, 0,
                            bpm, noise);
                    samples.add(s);
                    frame++;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error fast parse: " + e.getMessage());
        }

        r.totalBeats = totalBeats;
        r.validBeats = validBeats;
        r.qcRate = (totalBeats > 0) ? (int) Math.round((double) validBeats / totalBeats * 100.0) : 100;
        r.bpm = (bpmCount > 0) ? (bpmSum / bpmCount) : 72.0;

        // Tentukan demografi subjek (prioritaskan data CSV per sesi, fallback profile aktif)
        int subAge = (csvAge > 0) ? csvAge : ((currentProfile != null) ? currentProfile.age : 24);
        String subGender = (csvGender != null && !csvGender.isEmpty()) ? csvGender : ((currentProfile != null) ? currentProfile.gender : "Male");
        double subHeight = (csvHeight > 0) ? csvHeight : ((currentProfile != null) ? currentProfile.heightCm : 170.0);
        double subWeight = (csvWeight > 0) ? csvWeight : ((currentProfile != null) ? currentProfile.weightKg : 65.0);
        double subBmi = (csvBmi > 0) ? csvBmi : ((currentProfile != null) ? currentProfile.getBmi() : (subWeight / Math.pow(subHeight / 100.0, 2)));

        // Model ML Inference
        PPGMorphologyExtractor.ExtractionResult ext = PPGMorphologyExtractor.extract(samples, subHeight, 27.0);
        BPEstimator estimator = BPEstimator.getInstance(context);
        double baseSbp = (currentProfile != null) ? currentProfile.baselineSbp : 0.0;
        double baseDbp = (currentProfile != null) ? currentProfile.baselineDbp : 0.0;

        BPEstimator.BPResult bp = null;
        if (ext.isSuccess) {
            double effectiveBpm = (ext.meanBpm > 0) ? ext.meanBpm : r.bpm;
            bp = estimator.predictWithDemographics(
                    ext.medianFeatures, subAge, subGender, subHeight, subWeight, subBmi,
                    baseSbp, baseDbp, effectiveBpm, ext.cleanBeatsPassed);
        }

        if (bp != null && bp.isValid) {
            r.sbp = bp.sbp;
            r.dbp = bp.dbp;
            r.map = bp.map;
            r.pp = bp.pp;
            r.category = bp.category;
            r.categoryColorHex = bp.categoryColorHex;
        } else {
            r.sbp = 0;
            r.dbp = 0;
            r.map = 0;
            r.pp = 0;
            r.category = "Data Kurang";
            r.categoryColorHex = "#888888";
        }

        return r;
    }

    public static boolean checkSubjectIdInCsv(File file, String targetId) {
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String header = br.readLine();
            if (header != null) {
                String[] h = header.split(",");
                int subCol = -1;
                for (int i = 0; i < h.length; i++) {
                    if (h[i].trim().equalsIgnoreCase("subject_id")) {
                        subCol = i;
                        break;
                    }
                }
                if (subCol != -1) {
                    String row = br.readLine();
                    if (row != null) {
                        String[] c = row.split(",");
                        if (subCol < c.length && c[subCol].trim().equalsIgnoreCase(targetId)) {
                            return true;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    private void bindAggregatedStatsToUi(double meanSbp, double meanDbp, double meanBpm,
                                         double minSbp, double maxSbp, double minDbp, double maxDbp,
                                         double stdSbp, int total) {

        tvStatMeanBp.setText(String.format(Locale.US, "%.0f / %.0f mmHg", meanSbp, meanDbp));
        tvStatMeanBpm.setText(String.format(Locale.US, "%.1f BPM", meanBpm));
        tvStatBpRange.setText(String.format(Locale.US, "%.0f/%.0f - %.0f/%.0f mmHg", minSbp, minDbp, maxSbp, maxDbp));

        if (stdSbp > 8.5) {
            tvStatSbpStd.setText(String.format(Locale.US, "± %.1f mmHg (Tinggi)", stdSbp));
            tvStatSbpStd.setTextColor(Color.parseColor("#F59E0B"));
        } else {
            tvStatSbpStd.setText(String.format(Locale.US, "± %.1f mmHg (Stabil)", stdSbp));
            tvStatSbpStd.setTextColor(Color.parseColor("#10B981"));
        }

        // Global status badge
        if (meanSbp >= 140 || meanDbp >= 90) {
            tvGlobalStatusBadge.setText("● Hipertensi Tahap 2");
            tvGlobalStatusBadge.setTextColor(Color.parseColor("#EF4444"));
        } else if (meanSbp >= 130 || meanDbp >= 80) {
            tvGlobalStatusBadge.setText("● Hipertensi Tahap 1");
            tvGlobalStatusBadge.setTextColor(Color.parseColor("#F97316"));
        } else if (meanSbp >= 120 && meanDbp < 80) {
            tvGlobalStatusBadge.setText("● Elevated (Peningkatan)");
            tvGlobalStatusBadge.setTextColor(Color.parseColor("#F59E0B"));
        } else {
            tvGlobalStatusBadge.setText("● Stabil Normal");
            tvGlobalStatusBadge.setTextColor(Color.parseColor("#10B981"));
        }
    }

    private List<HealthAlert> generateDynamicEarlyWarningAlerts(List<RecordSummary> rawList,
                                                               double meanSbp, double meanDbp, double stdSbp) {
        List<HealthAlert> alerts = new ArrayList<>();
        if (rawList.isEmpty()) return alerts;

        double baselineSbp = (currentProfile != null && currentProfile.baselineSbp > 0) ? currentProfile.baselineSbp : 120.0;
        long nowMs = System.currentTimeMillis();
        long threeDaysMs = 3L * 24 * 60 * 60 * 1000;

        // 1. Deteksi Lonjakan (Spike Alert)
        for (int i = rawList.size() - 1; i >= 0; i--) {
            RecordSummary r = rawList.get(i);
            double deltaFromBase = r.sbp - baselineSbp;
            if (deltaFromBase >= 14.0) {
                alerts.add(new HealthAlert(
                        HealthAlert.SEVERITY_DANGER,
                        "🚨",
                        "Terdeteksi Lonjakan Tekanan Darah (Spike)",
                        String.format("%s • REC #%s", r.dateStr, r.shortId),
                        String.format(Locale.US, "Pada tanggal %s, record ID %s, terindikasi lonjakan sistolik (+%.1f mmHg di atas baseline) mencapai %.0f mmHg.",
                                r.dateStr, r.shortId, deltaFromBase, r.sbp),
                        "Disarankan istirahat 10-15 menit di tempat tenang, hindari konsumsi kafein/rokok, dan lakukan pengukuran ulang saat rileks."
                ));
                break; // Ambil lonjakan paling signifikan/terkini
            }
        }

        // 2. Deteksi Elevated dalam 3 Hari Terakhir
        List<RecordSummary> recent3Days = new ArrayList<>();
        for (RecordSummary r : rawList) {
            if ((nowMs - r.date.getTime()) <= threeDaysMs || recent3Days.size() < 3) {
                recent3Days.add(r);
            }
        }

        if (!recent3Days.isEmpty()) {
            double recentSbpSum = 0;
            for (RecordSummary r : recent3Days) recentSbpSum += r.sbp;
            double recentMeanSbp = recentSbpSum / recent3Days.size();

            if (recentMeanSbp >= 120.0 && recentMeanSbp < 130.0) {
                RecordSummary latest = recent3Days.get(recent3Days.size() - 1);
                alerts.add(new HealthAlert(
                        HealthAlert.SEVERITY_WARNING,
                        "⚡",
                        "Terindikasi Lonjakan (Elevated) dalam 3 Hari Terakhir",
                        String.format("%s • REC #%s", latest.dateStr, latest.shortId),
                        String.format(Locale.US, "Pada tanggal %s, record ID %s, terindikasi peningkatan sistolik (rata-rata %.0f mmHg) dalam 3 hari terakhir.",
                                latest.dateStr, latest.shortId, recentMeanSbp),
                        "Pertahankan hidrasi harian, batasi konsumsi natrium/garam, dan lakukan evaluasi pola tidur teratur."
                ));
            } else if (recentMeanSbp >= 130.0) {
                RecordSummary latest = recent3Days.get(recent3Days.size() - 1);
                alerts.add(new HealthAlert(
                        HealthAlert.SEVERITY_DANGER,
                        "🟠",
                        "Indikasi Hipertensi Tahap 1 Menetap",
                        String.format("%s • REC #%s", latest.dateStr, latest.shortId),
                        String.format(Locale.US, "Pada tanggal %s, record ID %s, rata-rata tekanan darah sistolik berada pada kisaran %.0f mmHg.",
                                latest.dateStr, latest.shortId, recentMeanSbp),
                        "Konsultasikan hasil pemantauan ini dengan dokter atau fasilitas kesehatan untuk pemeriksaan klinis terpadu."
                ));
            }
        }

        // 3. Deteksi Fluktuasi Labil (Variabilitas Vaskular)
        if (stdSbp >= 9.0) {
            alerts.add(new HealthAlert(
                    HealthAlert.SEVERITY_WARNING,
                    "📊",
                    "Fluktuasi Tekanan Darah Labil",
                    String.format(Locale.US, "Variabilitas: ±%.1f mmHg", stdSbp),
                    String.format(Locale.US, "Fluktuasi tekanan darah antar sesi tercatat sebesar ±%.1f mmHg. Menunjukkan reaktivitas vasomotorik dinamis terhadap stres atau aktivitas.", stdSbp),
                    "Lakukan pengukuran rutin pada jam yang sama setiap hari (misal jam 08:00 pagi dalam keadaan istirahat bersandar)."
            ));
        }

        // 4. Deteksi Pelebaran Pulse Pressure (PP > 60 mmHg)
        for (int i = rawList.size() - 1; i >= 0; i--) {
            RecordSummary r = rawList.get(i);
            if (r.pp > 58.0) {
                alerts.add(new HealthAlert(
                        HealthAlert.SEVERITY_INFO,
                        "💡",
                        "Pulse Pressure Melebar (> 60 mmHg)",
                        String.format("%s • REC #%s", r.dateStr, r.shortId),
                        String.format(Locale.US, "Pada sesi %s, selisih tekanan nadi (Pulse Pressure) mencapai %.0f mmHg (Sistolik %.0f / Diastolik %.0f mmHg).",
                                r.dateStr, r.pp, r.sbp, r.dbp),
                        "Pelebaran tekanan nadi dapat mencerminkan penurunan compliance atau kekakuan dinding vaskular arterial."
                ));
                break;
            }
        }

        // 5. Deteksi Anomali Denyut Jantung (BPM)
        for (int i = rawList.size() - 1; i >= 0; i--) {
            RecordSummary r = rawList.get(i);
            if (r.bpm > 100 || (r.bpm < 52 && r.bpm > 30)) {
                String type = r.bpm > 100 ? "Takikardia (> 100 BPM)" : "Bradikardia (< 52 BPM)";
                alerts.add(new HealthAlert(
                        HealthAlert.SEVERITY_WARNING,
                        "❤️",
                        "Frekuensi Denyut Nadi Diluar Batas Normal: " + type,
                        String.format("%s • REC #%s", r.dateStr, r.shortId),
                        String.format(Locale.US, "Denyut jantung tercatat %.0f BPM pada sesi %s. Berada di luar rentang fisiologis istirahat ideal (60-100 BPM).",
                                r.bpm, r.dateStr),
                        "Pastikan subjek duduk tenang tanpa berbicara atau bergerak selama proses akuisisi sinyal kamera."
                ));
                break;
            }
        }

        // 6. Jika semua terkontrol baik
        if (alerts.isEmpty()) {
            RecordSummary latest = rawList.get(rawList.size() - 1);
            alerts.add(new HealthAlert(
                    HealthAlert.SEVERITY_NORMAL,
                    "✅",
                    "Kondisi Hemodinamik Normal & Terkontrol",
                    String.format("%s • REC #%s", latest.dateStr, latest.shortId),
                    "Seluruh data pengukuran berada dalam rentang tekanan darah dan denyut nadi optimal (<120 / <80 mmHg) dengan variabilitas stabil.",
                    "Pertahankan gaya hidup sehat, aktivitas fisik teratur, serta nutrisi seimbang."
            ));
        }

        return alerts;
    }

    // --- RECYCLER VIEW ADAPTERS ---

    public static class HealthAlertAdapter extends RecyclerView.Adapter<HealthAlertAdapter.ViewHolder> {
        private final List<HealthAlert> list;

        public HealthAlertAdapter(List<HealthAlert> list) {
            this.list = list;
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_health_alert, parent, false);
            return new ViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            HealthAlert item = list.get(position);
            holder.tvAlertIcon.setText(item.icon);
            holder.tvAlertTitle.setText(item.title);
            holder.tvAlertMetaBadge.setText(item.metaBadge);
            holder.tvAlertDescription.setText(item.description);
            holder.tvAlertRecommendation.setText(item.recommendation);

            int strokeColor;
            switch (item.severity) {
                case HealthAlert.SEVERITY_DANGER:
                    strokeColor = Color.parseColor("#EF4444");
                    break;
                case HealthAlert.SEVERITY_WARNING:
                    strokeColor = Color.parseColor("#F59E0B");
                    break;
                case HealthAlert.SEVERITY_INFO:
                    strokeColor = Color.parseColor("#38BDF8");
                    break;
                default:
                    strokeColor = Color.parseColor("#10B981");
                    break;
            }
            holder.cardAlert.setStrokeColor(strokeColor);
        }

        @Override
        public int getItemCount() {
            return list.size();
        }

        public static class ViewHolder extends RecyclerView.ViewHolder {
            MaterialCardView cardAlert;
            TextView tvAlertIcon, tvAlertTitle, tvAlertMetaBadge, tvAlertDescription, tvAlertRecommendation;

            public ViewHolder(@NonNull View itemView) {
                super(itemView);
                cardAlert = itemView.findViewById(R.id.cardAlert);
                tvAlertIcon = itemView.findViewById(R.id.tvAlertIcon);
                tvAlertTitle = itemView.findViewById(R.id.tvAlertTitle);
                tvAlertMetaBadge = itemView.findViewById(R.id.tvAlertMetaBadge);
                tvAlertDescription = itemView.findViewById(R.id.tvAlertDescription);
                tvAlertRecommendation = itemView.findViewById(R.id.tvAlertRecommendation);
            }
        }
    }

    public static class SubjectRecordAdapter extends RecyclerView.Adapter<SubjectRecordAdapter.ViewHolder> {
        public interface OnItemClickListener {
            void onItemClick(RecordSummary record);
        }

        private final List<RecordSummary> list;
        private final OnItemClickListener listener;

        public SubjectRecordAdapter(List<RecordSummary> list, OnItemClickListener listener) {
            this.list = list;
            this.listener = listener;
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_subject_record, parent, false);
            return new ViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            RecordSummary item = list.get(position);
            if (item.sbp > 0 && item.dbp > 0) {
                holder.tvRecordBp.setText(String.format(Locale.US, "%.0f/%.0f", item.sbp, item.dbp));
            } else {
                holder.tvRecordBp.setText("--/--");
            }
            holder.tvRecordCategoryBadge.setText("● " + item.category);
            try {
                holder.tvRecordCategoryBadge.setTextColor(Color.parseColor(item.categoryColorHex));
            } catch (Exception ignored) {}

            holder.tvRecordDate.setText(item.dateStr);
            String deltaDesc;
            if (item.horizonDelta != null && item.horizonDelta.hasT0) {
                if (item.sessionIndex == 1 && "0 / 0".equals(item.horizonDelta.deltaT0)) {
                    deltaDesc = "Acuan (t₀)";
                } else {
                    deltaDesc = "Δ(t₀): " + item.horizonDelta.deltaT0;
                }
            } else {
                deltaDesc = "-";
            }
            holder.tvRecordMeta.setText(String.format(Locale.US, "Sesi #%d • Mode: %s • HR: %.0f BPM • %s",
                    item.sessionIndex, item.mode, item.bpm, deltaDesc));

            holder.itemView.setOnClickListener(v -> {
                if (listener != null) listener.onItemClick(item);
            });
        }

        @Override
        public int getItemCount() {
            return list.size();
        }

        public static class ViewHolder extends RecyclerView.ViewHolder {
            TextView tvRecordBp, tvRecordCategoryBadge, tvRecordDate, tvRecordMeta;

            public ViewHolder(@NonNull View itemView) {
                super(itemView);
                tvRecordBp = itemView.findViewById(R.id.tvRecordBp);
                tvRecordCategoryBadge = itemView.findViewById(R.id.tvRecordCategoryBadge);
                tvRecordDate = itemView.findViewById(R.id.tvRecordDate);
                tvRecordMeta = itemView.findViewById(R.id.tvRecordMeta);
            }
        }
    }
}

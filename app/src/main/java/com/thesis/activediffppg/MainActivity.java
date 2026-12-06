package com.thesis.activediffppg;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.util.Size;
import android.view.LayoutInflater;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.app.ActivityCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.snackbar.Snackbar;
import com.jjoe64.graphview.DefaultLabelFormatter;
import com.jjoe64.graphview.GraphView;
import com.jjoe64.graphview.series.DataPoint;
import com.jjoe64.graphview.series.LineGraphSeries;
import com.jjoe64.graphview.series.PointsGraphSeries;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final int CAMERA_PERMISSION_REQUEST = 100;
    private static final String TAG = "ActiveDiffPPG";
    private static final String PREFS_NAME = "ActiveDiffPrefs";
    private static final String KEY_SERVER_IP = "server_ip";

    // Timing Sesuai Protokol Klinis 60 Detik (Tabel 2 Proposal)
    private static final int CALIBRATION_DURATION_MS = 2000; // 2 Detik LED OFF (Kalibrasi Kamera & Baseline Gelap)
    private static final int SECTOR_RECORDING_MS = 8000; // 8 Detik LED ON (1.2s Settling + 6.8s Perekaman Sinyal Bersih)
    private static final int TOTAL_SECTORS = 6; // 6 Sektor x 10 Detik = 60 Detik (1 Menit Penuh)
    private static final int TOTAL_WINDOW_MS = TOTAL_SECTORS * (CALIBRATION_DURATION_MS + SECTOR_RECORDING_MS);

    // UI Components
    private ConstraintLayout rootLayout;
    private ScrollView scrollViewContent;
    private TextureView textureView;
    private MaterialButton btnHistoryLogs, btnServerConfig, btnSmartAction;
    private MaterialButton btnToggleTorch;
    private MaterialButton btnSubjectHealthTrend;
    private Spinner spinnerSubject;
    private MaterialButton btnManageSubjects;
    private TextView tvSubjectSpecsDisplay;
    private TextView tvBmiBadge;
    private TextView tvSubjectNotesDisplay;
    private TextView tvServerStatusBadge;
    private SubjectProfile currentSelectedProfile;
    private RadioGroup rgProtocolMode, rgSignalChannel;
    private RadioButton rbChannelY, rbChannelUV, rbChannelProcessed;
    private TextView tvFingerStatus, tvCameraStats;
    private ProgressBar pbContactQuality;
    private TextView tvSectorTitle, tvSectorBadge, tvPhaseLabel, tvTotalCountdown;
    private ProgressBar pbSectorProgress, pbTotalProgress;

    // Subject Management
    private SubjectManager subjectManager;
    private final List<SubjectProfile> registeredSubjectList = new ArrayList<>();
    private ArrayAdapter<SubjectProfile> subjectSpinnerAdapter;
    private boolean isProgrammaticSubjectSelection = false;
    private TextView tvBpmBadge, tvQualityBadge;
    private GraphView graphPPG;

    // Card 5: On-Device ML Blood Pressure Estimation Views
    private MaterialCardView cardBpResult;
    private TextView tvBpCategoryBadge;
    private TextView tvBpReadingDisplay;
    private TextView tvBpDeltaDisplay;
    private TextView tvBpMapDisplay;
    private TextView tvBpPpDisplay;
    private TextView tvBpBeatsCountDisplay;
    private TextView tvBpQcStatsDisplay;
    private TextView tvBpSavedFileDisplay;
    private MaterialButton btnViewLogDetailFromCard;

    // State & Cache Variables
    private boolean isTorchManualOn = false;
    private File lastSavedCsvFile = null;

    // Graph Series
    private LineGraphSeries<DataPoint> seriesY;
    private LineGraphSeries<DataPoint> seriesU;
    private LineGraphSeries<DataPoint> seriesV;
    private LineGraphSeries<DataPoint> seriesProcessedY;
    private PointsGraphSeries<DataPoint> seriesQCPass;
    private PointsGraphSeries<DataPoint> seriesQCReject;
    private int graphIndex = 0;

    // Camera Components
    private CameraManager cameraManager;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private String cameraId;
    private Size previewSize;
    private ImageReader imageReader;
    private Surface previewSurface;
    private final Object cameraLock = new Object();
    private volatile boolean isActivityResumed = false;
    private volatile boolean isCameraOpening = false;

    // Threading
    private HandlerThread backgroundThread;
    private Handler backgroundHandler;
    private Handler mainHandler;

    // Logic & State
    private boolean isRecording = false;
    private int currentSector = 0;
    private boolean isLedOnPhase = false;
    private boolean isSectorPhaseSettled = false;
    private long phaseStartTime = 0;
    private long measurementStartTime = 0;

    // Signal Processor & BPM
    private final SignalProcessor signalProcessor = new SignalProcessor();
    private double currentY = 0, currentU = 0, currentV = 0;
    private double ambientBaseline = 0;
    private double bpm = 0;
    private long lastBeatTime = 0;
    private boolean isPeakArmed = false;

    // Optical RGB & Relative Calibration Tracking Variables
    private double prevY = 0, prevU = 0, prevV = 0;
    private double calibRefY = 0, calibRefU = 0, calibRefV = 0;
    private double calibAccumY = 0, calibAccumU = 0, calibAccumV = 0;
    private int calibFrameCount = 0;
    private boolean isBaselineCalibrated = false;
    private double smoothStabilityScore = 0.0;
    private int outOfBoundsFrames = 0;

    // Server Config
    private SharedPreferences prefs;
    private String serverUrl = "http://192.168.1.15:8000";

    // Session Signal Data Logging (Untuk Ekspor & Analisis Komparatif di PC)
    public static class SignalSample {
        public final long timestamp;
        public final int frameIndex;
        public final int sector;
        public final int isLedOn;
        public final double rawY;
        public final double rawU;
        public final double rawV;
        public final double ambientBaseline;
        public final double cleanY;
        public final double basicPpg;
        public final double butterworthPpg;
        public final double scaledU;
        public final double scaledV;
        public final int isBeat;
        public final int isQCPass;
        public final double beatPeak;
        public final double bpm;
        public final double noiseScore;

        public SignalSample(long timestamp, int frameIndex, int sector, int isLedOn,
                double rawY, double rawU, double rawV,
                double ambientBaseline, double cleanY,
                double basicPpg, double butterworthPpg,
                double scaledU, double scaledV,
                int isBeat, int isQCPass, double beatPeak,
                double bpm, double noiseScore) {
            this.timestamp = timestamp;
            this.frameIndex = frameIndex;
            this.sector = sector;
            this.isLedOn = isLedOn;
            this.rawY = rawY;
            this.rawU = rawU;
            this.rawV = rawV;
            this.ambientBaseline = ambientBaseline;
            this.cleanY = cleanY;
            this.basicPpg = basicPpg;
            this.butterworthPpg = butterworthPpg;
            this.scaledU = scaledU;
            this.scaledV = scaledV;
            this.isBeat = isBeat;
            this.isQCPass = isQCPass;
            this.beatPeak = beatPeak;
            this.bpm = bpm;
            this.noiseScore = noiseScore;
        }

        public String toCsvRow() {
            return String.format(Locale.US,
                    "%d,%d,%d,%d,%.2f,%.2f,%.2f,%.2f,%.2f,%.4f,%.4f,%.4f,%.4f,%d,%d,%.4f,%.1f,%.4f\n",
                    timestamp, frameIndex, sector, isLedOn,
                    rawY, rawU, rawV,
                    ambientBaseline, cleanY,
                    basicPpg, butterworthPpg,
                    scaledU, scaledV,
                    isBeat, isQCPass, beatPeak,
                    bpm, noiseScore);
        }

        public String toCsvRow(String subjectId, String gender, int age, double heightCm, double weightKg, double bmi) {
            return String.format(Locale.US,
                    "%d,%d,%d,%d,%.2f,%.2f,%.2f,%.2f,%.2f,%.4f,%.4f,%.4f,%.4f,%d,%d,%.4f,%.1f,%.4f,%s,%s,%d,%.1f,%.1f,%.2f\n",
                    timestamp, frameIndex, sector, isLedOn,
                    rawY, rawU, rawV,
                    ambientBaseline, cleanY,
                    basicPpg, butterworthPpg,
                    scaledU, scaledV,
                    isBeat, isQCPass, beatPeak,
                    bpm, noiseScore,
                    subjectId, gender, age, heightCm, weightKg, bmi);
        }
    }

    private final List<SignalSample> recordedSessionData = new ArrayList<>();
    private int sessionSampleIndex = 0;

    // Ticker untuk UI Countdown & Progress Bar (setiap 100ms)
    private final Runnable tickerRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isRecording)
                return;

            long now = System.currentTimeMillis();
            long totalElapsed = now - measurementStartTime;
            long totalRemaining = Math.max(0, TOTAL_WINDOW_MS - totalElapsed);

            // Update Total Progress & Countdown
            int totalSecondsRemaining = (int) (totalRemaining / 1000);
            int totalSecondsElapsed = (int) (totalElapsed / 1000);
            pbTotalProgress.setProgress(Math.min(60, totalSecondsElapsed));
            tvTotalCountdown
                    .setText(String.format("%02d:%02d", totalSecondsRemaining / 60, totalSecondsRemaining % 60));

            // Update Sektor Phase Progress
            long phaseElapsed = now - phaseStartTime;
            long targetPhaseDuration = isLedOnPhase ? SECTOR_RECORDING_MS : CALIBRATION_DURATION_MS;
            int phaseProgressPct = (int) Math.min(100, (phaseElapsed * 100) / targetPhaseDuration);
            pbSectorProgress.setProgress(phaseProgressPct);

            btnSmartAction.setText(String.format("■ BATALKAN PENGUKURAN (%ds)", totalSecondsRemaining));

            mainHandler.postDelayed(this, 100);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // Auto-adjust padding agar tidak overlap dengan status bar / notch
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.rootLayout), (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return windowInsets;
        });

        mainHandler = new Handler(Looper.getMainLooper());
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        serverUrl = prefs.getString(KEY_SERVER_IP, "http://192.168.1.41:8000");

        initViews();
        setupGraph();
        setupListeners();

        cameraManager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);

        // Pre-warm model BPEstimator dual-pipeline di background thread
        new Thread(() -> BPEstimator.getInstance(this)).start();
    }

    private void initViews() {
        rootLayout = findViewById(R.id.rootLayout);
        scrollViewContent = findViewById(R.id.scrollViewContent);
        textureView = findViewById(R.id.textureView);
        btnHistoryLogs = findViewById(R.id.btnHistoryLogs);
        btnServerConfig = findViewById(R.id.btnServerConfig);
        btnSmartAction = findViewById(R.id.btnSmartAction);
        btnToggleTorch = findViewById(R.id.btnToggleTorch);
        btnSubjectHealthTrend = findViewById(R.id.btnSubjectHealthTrend);
        spinnerSubject = findViewById(R.id.spinnerSubject);
        btnManageSubjects = findViewById(R.id.btnManageSubjects);
        tvSubjectSpecsDisplay = findViewById(R.id.tvSubjectSpecsDisplay);
        tvBmiBadge = findViewById(R.id.tvBmiBadge);
        tvSubjectNotesDisplay = findViewById(R.id.tvSubjectNotesDisplay);
        tvServerStatusBadge = findViewById(R.id.tvServerStatusBadge);
        rgProtocolMode = findViewById(R.id.rgProtocolMode);
        rgSignalChannel = findViewById(R.id.rgSignalChannel);
        rbChannelY = findViewById(R.id.rbChannelY);
        rbChannelUV = findViewById(R.id.rbChannelUV);
        rbChannelProcessed = findViewById(R.id.rbChannelProcessed);
        tvFingerStatus = findViewById(R.id.tvFingerStatus);
        tvCameraStats = findViewById(R.id.tvCameraStats);
        pbContactQuality = findViewById(R.id.pbContactQuality);
        tvSectorTitle = findViewById(R.id.tvSectorTitle);
        tvSectorBadge = findViewById(R.id.tvSectorBadge);
        tvPhaseLabel = findViewById(R.id.tvPhaseLabel);
        tvTotalCountdown = findViewById(R.id.tvTotalCountdown);
        pbSectorProgress = findViewById(R.id.pbSectorProgress);
        pbTotalProgress = findViewById(R.id.pbTotalProgress);
        tvBpmBadge = findViewById(R.id.tvBpmBadge);
        tvQualityBadge = findViewById(R.id.tvQualityBadge);
        graphPPG = findViewById(R.id.graphPPG);

        // Card 5: Estimasi Tekanan Darah Views
        cardBpResult = findViewById(R.id.cardBpResult);
        tvBpCategoryBadge = findViewById(R.id.tvBpCategoryBadge);
        tvBpReadingDisplay = findViewById(R.id.tvBpReadingDisplay);
        tvBpDeltaDisplay = findViewById(R.id.tvBpDeltaDisplay);
        tvBpMapDisplay = findViewById(R.id.tvBpMapDisplay);
        tvBpPpDisplay = findViewById(R.id.tvBpPpDisplay);
        tvBpBeatsCountDisplay = findViewById(R.id.tvBpBeatsCountDisplay);
        tvBpQcStatsDisplay = findViewById(R.id.tvBpQcStatsDisplay);
        tvBpSavedFileDisplay = findViewById(R.id.tvBpSavedFileDisplay);
        btnViewLogDetailFromCard = findViewById(R.id.btnViewLogDetailFromCard);

        updateTorchButtonUi(false);

        tvServerStatusBadge.setText("● Server: " + serverUrl.replace("http://", ""));

        // Inisialisasi SubjectManager & Setup Dropdown Spinner Subjek
        subjectManager = SubjectManager.getInstance(this);
        setupSubjectSpinner();
        refreshSubjectDropdown();
    }

    private void setupGraph() {
        seriesY = new LineGraphSeries<>();
        seriesY.setColor(Color.parseColor("#10B981")); // Emerald Green
        seriesY.setThickness(4);

        seriesU = new LineGraphSeries<>();
        seriesU.setColor(Color.parseColor("#38BDF8")); // Sky Blue
        seriesU.setThickness(3);

        seriesV = new LineGraphSeries<>();
        seriesV.setColor(Color.parseColor("#F43F5E")); // Rose Red
        seriesV.setThickness(3);

        // Fase 2: Processed & QC Beat Series
        seriesProcessedY = new LineGraphSeries<>();
        seriesProcessedY.setColor(Color.parseColor("#06B6D4")); // Cyan
        seriesProcessedY.setThickness(4);

        seriesQCPass = new PointsGraphSeries<>();
        seriesQCPass.setColor(Color.parseColor("#10B981")); // Green for Valid Beat
        seriesQCPass.setShape(PointsGraphSeries.Shape.POINT);
        seriesQCPass.setSize(8f);

        seriesQCReject = new PointsGraphSeries<>();
        seriesQCReject.setColor(Color.parseColor("#EF4444")); // Red for Rejected Beat
        seriesQCReject.setShape(PointsGraphSeries.Shape.POINT);
        seriesQCReject.setSize(10f);

        graphPPG.addSeries(seriesY);
        graphPPG.getViewport().setXAxisBoundsManual(true);
        graphPPG.getViewport().setMinX(0);
        graphPPG.getViewport().setMaxX(150); // Jendela awal 150 frame (~5 detik)
        graphPPG.getViewport().setScalable(true);
        graphPPG.getViewport().setScrollable(true);

        graphPPG.getGridLabelRenderer().setGridColor(Color.parseColor("#1E293B"));
        graphPPG.getGridLabelRenderer().setLabelVerticalWidth(70);

        // Aktifkan Sumbu X dalam Satuan Waktu (Detik: 0s, 5s, 10s, ...)
        graphPPG.getGridLabelRenderer().setHorizontalLabelsVisible(true);
        graphPPG.getGridLabelRenderer().setNumHorizontalLabels(5);
        graphPPG.getGridLabelRenderer().setHorizontalLabelsColor(Color.parseColor("#94A3B8"));
        graphPPG.getGridLabelRenderer().setVerticalLabelsColor(Color.parseColor("#94A3B8"));
        graphPPG.getGridLabelRenderer().setTextSize(22f);

        graphPPG.getGridLabelRenderer().setLabelFormatter(new DefaultLabelFormatter() {
            @Override
            public String formatLabel(double value, boolean isValueX) {
                if (isValueX) {
                    return String.format(java.util.Locale.US, "%.1fs", value / 27.0);
                } else {
                    return String.format(java.util.Locale.US, "%.1f", value);
                }
            }
        });
    }

    private void setupListeners() {
        btnSmartAction.setOnClickListener(v -> {
            if (!isRecording) {
                if (!isTorchManualOn) {
                    showEnableTorchPromptDialog();
                    return;
                }
                startActiveDiffMeasurement();
            } else {
                stopMeasurement("Pengukuran Dibatalkan");
            }
        });

        if (btnToggleTorch != null) {
            btnToggleTorch.setOnClickListener(v -> {
                if (isRecording) {
                    Toast.makeText(this, "LED dikendalikan otomatis selama siklus AD-cPPG", Toast.LENGTH_SHORT).show();
                    return;
                }
                setTorchManual(!isTorchManualOn);
            });
        }

        if (btnSubjectHealthTrend != null) {
            btnSubjectHealthTrend.setOnClickListener(v -> openSubjectHealthDashboard());
        }

        if (tvSubjectSpecsDisplay != null) {
            tvSubjectSpecsDisplay.setOnClickListener(v -> openSubjectHealthDashboard());
        }

        btnServerConfig.setOnClickListener(v -> showServerConfigDialog());

        btnHistoryLogs.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, DataHistoryActivity.class);
            startActivity(intent);
        });

        rgSignalChannel.setOnCheckedChangeListener((group, checkedId) -> {
            graphPPG.removeAllSeries();
            if (checkedId == R.id.rbChannelY) {
                graphPPG.getViewport().setYAxisBoundsManual(false);
                graphPPG.addSeries(seriesY);
            } else if (checkedId == R.id.rbChannelUV) {
                // Skala simetris [-1.2, 1.2] dengan baseline netral tepat di 0.0
                graphPPG.getViewport().setYAxisBoundsManual(true);
                graphPPG.getViewport().setMinY(-1.2);
                graphPPG.getViewport().setMaxY(1.2);
                graphPPG.addSeries(seriesU);
                graphPPG.addSeries(seriesV);
            } else if (checkedId == R.id.rbChannelProcessed) {
                graphPPG.getViewport().setYAxisBoundsManual(false);
                graphPPG.addSeries(seriesProcessedY);
                graphPPG.addSeries(seriesQCPass);
                graphPPG.addSeries(seriesQCReject);
            }
        });

        btnManageSubjects.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, SubjectManagementActivity.class);
            startActivity(intent);
        });
    }

    private void setupSubjectSpinner() {
        subjectSpinnerAdapter = new ArrayAdapter<SubjectProfile>(this,
                R.layout.item_spinner_selected, R.id.tvSpinnerSelected, registeredSubjectList) {
            @NonNull
            @Override
            public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                TextView tv = v.findViewById(R.id.tvSpinnerSelected);
                if (tv != null && position < registeredSubjectList.size()) {
                    tv.setText(registeredSubjectList.get(position).getDropdownSummary());
                }
                return v;
            }

            @NonNull
            @Override
            public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                View v = convertView;
                if (v == null) {
                    v = LayoutInflater.from(getContext()).inflate(R.layout.item_subject_spinner_dropdown, parent,
                            false);
                }
                if (position < registeredSubjectList.size()) {
                    SubjectProfile p = registeredSubjectList.get(position);
                    TextView tvTitle = v.findViewById(R.id.tvSubjectDropdownTitle);
                    TextView tvSub = v.findViewById(R.id.tvSubjectDropdownSubtitle);
                    if (tvTitle != null) {
                        String nameStr = (p.name != null && !p.name.isEmpty()) ? " - " + p.name : "";
                        tvTitle.setText(String.format("👤 %s%s", p.id, nameStr));
                    }
                    if (tvSub != null) {
                        tvSub.setText(p.getDetailedSpecs());
                    }
                }
                return v;
            }
        };

        spinnerSubject.setAdapter(subjectSpinnerAdapter);

        spinnerSubject.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (isProgrammaticSubjectSelection)
                    return;
                if (position >= 0 && position < registeredSubjectList.size()) {
                    SubjectProfile selected = registeredSubjectList.get(position);
                    applySubjectProfileToUi(selected);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void applySubjectProfileToUi(SubjectProfile p) {
        if (p == null)
            return;
        currentSelectedProfile = p;
        if (subjectManager != null) {
            subjectManager.setActiveSubjectId(p.id);
        }

        if (tvSubjectSpecsDisplay != null) {
            tvSubjectSpecsDisplay.setText(String.format(Locale.US, "%s • %d thn • %s cm • %s kg",
                    p.getGenderDisplay(),
                    p.age,
                    p.stripTrailingZero(p.heightCm),
                    p.stripTrailingZero(p.weightKg)));
        }

        if (tvBmiBadge != null) {
            tvBmiBadge.setText(String.format(Locale.US, "BMI: %.1f (%s)", p.getBmi(), p.getBmiCategory()));
            try {
                tvBmiBadge.setTextColor(Color.parseColor(p.getBmiColorHex()));
            } catch (Exception e) {
                tvBmiBadge.setTextColor(Color.parseColor("#10B981"));
            }
        }

        if (tvSubjectNotesDisplay != null) {
            String noteStr = (p.notes != null && !p.notes.trim().isEmpty()) ? p.notes.trim() : "-";
            tvSubjectNotesDisplay.setText("Catatan: " + noteStr);
        }
    }

    private void refreshSubjectDropdown() {
        if (subjectManager == null)
            return;
        registeredSubjectList.clear();
        registeredSubjectList.addAll(subjectManager.getAllSubjects());
        if (subjectSpinnerAdapter != null) {
            subjectSpinnerAdapter.notifyDataSetChanged();
        }

        String activeId = subjectManager.getActiveSubjectId();
        int activeIndex = 0;
        for (int i = 0; i < registeredSubjectList.size(); i++) {
            if (registeredSubjectList.get(i).id.equalsIgnoreCase(activeId)) {
                activeIndex = i;
                break;
            }
        }

        isProgrammaticSubjectSelection = true;
        if (spinnerSubject != null) {
            spinnerSubject.setSelection(activeIndex, false);
        }
        isProgrammaticSubjectSelection = false;

        if (activeIndex < registeredSubjectList.size()) {
            applySubjectProfileToUi(registeredSubjectList.get(activeIndex));
        }
    }

    private void showServerConfigDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Konfigurasi Server Laptop");

        final EditText input = new EditText(this);
        input.setText(serverUrl);
        input.setHint("http://192.168.1.41:8000");
        input.setPadding(40, 30, 40, 30);
        builder.setView(input);

        builder.setPositiveButton("Simpan", (dialog, which) -> {
            serverUrl = input.getText().toString().trim();
            prefs.edit().putString(KEY_SERVER_IP, serverUrl).apply();
            tvServerStatusBadge.setText("● Server: " + serverUrl.replace("http://", ""));
            Toast.makeText(this, "IP Server Diperbarui", Toast.LENGTH_SHORT).show();
        });
        builder.setNegativeButton("Batal", null);
        builder.show();
    }

    private void setTorchManual(boolean enable) {
        isTorchManualOn = enable;
        updateTorchButtonUi(enable);
        if (!isRecording) {
            applyPreviewTorchMode();
        }
    }

    private void updateTorchButtonUi(boolean enable) {
        if (btnToggleTorch == null) return;
        if (enable) {
            btnToggleTorch.setText("💡 LED: ON");
            btnToggleTorch.setTextColor(Color.parseColor("#10B981"));
            btnToggleTorch.setStrokeColor(ColorStateList.valueOf(Color.parseColor("#10B981")));
        } else {
            btnToggleTorch.setText("💡 LED: OFF");
            btnToggleTorch.setTextColor(Color.parseColor("#94A3B8"));
            btnToggleTorch.setStrokeColor(ColorStateList.valueOf(Color.parseColor("#475569")));
        }
    }

    private void applyPreviewTorchMode() {
        Handler handler = backgroundHandler;
        if (handler == null) return;
        handler.post(() -> {
            synchronized (cameraLock) {
                if (cameraDevice == null || captureSession == null || previewSurface == null || imageReader == null) {
                    return;
                }
                try {
                    CaptureRequest.Builder builder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                    builder.addTarget(previewSurface);
                    builder.addTarget(imageReader.getSurface());

                    builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
                    builder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
                    builder.set(CaptureRequest.FLASH_MODE, isTorchManualOn ? CameraMetadata.FLASH_MODE_TORCH : CameraMetadata.FLASH_MODE_OFF);

                    captureSession.setRepeatingRequest(builder.build(), null, backgroundHandler);
                } catch (Exception e) {
                    Log.e(TAG, "Apply preview torch mode error: " + e.getMessage());
                }
            }
        });
    }

    private void showEnableTorchPromptDialog() {
        new AlertDialog.Builder(this)
                .setTitle("💡 Hidupkan LED Flash Terlebih Dahulu")
                .setMessage("Metode Active Differential cPPG memerlukan pencahayaan LED kamera aktif untuk transiluminasi mikrovaskular jari.\n\nSilakan tekan tombol 'Nyalakan LED' agar tombol Mulai Pengukuran aktif.")
                .setIcon(android.R.drawable.ic_dialog_alert)
                .setPositiveButton("Nyalakan LED", (dialog, which) -> {
                    setTorchManual(true);
                    Toast.makeText(this, "LED telah dinyalakan. Silakan tempelkan jari pada kamera lalu tekan Mulai Pengukuran.", Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void openSubjectHealthDashboard() {
        SubjectProfile p = currentSelectedProfile != null ? currentSelectedProfile
                : (subjectManager != null ? subjectManager.getActiveSubject() : null);
        if (p == null) {
            Toast.makeText(this, "Pilih subjek terlebih dahulu", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(MainActivity.this, SubjectHealthDashboardActivity.class);
        intent.putExtra(SubjectHealthDashboardActivity.EXTRA_SUBJECT_ID, p.id);
        startActivity(intent);
    }

    private void openLastRecordDetail() {
        if (lastSavedCsvFile != null && lastSavedCsvFile.exists()) {
            Intent intent = new Intent(MainActivity.this, RecordDetailActivity.class);
            intent.putExtra(RecordDetailActivity.EXTRA_CSV_PATH, lastSavedCsvFile.getAbsolutePath());
            startActivity(intent);
        } else {
            Toast.makeText(this, "File record tidak ditemukan", Toast.LENGTH_SHORT).show();
        }
    }

    // --- ALUR AKTIF AD-cPPG (SECTOR TIMELINE) ---

    private void startActiveDiffMeasurement() {
        if (cameraDevice == null || captureSession == null) {
            Toast.makeText(this, "Kamera belum siap", Toast.LENGTH_SHORT).show();
            return;
        }

        isRecording = true;
        currentSector = 1;
        graphIndex = 0;
        seriesY.resetData(new DataPoint[] {});
        seriesU.resetData(new DataPoint[] {});
        seriesV.resetData(new DataPoint[] {});
        seriesProcessedY.resetData(new DataPoint[] {});
        seriesQCPass.resetData(new DataPoint[] {});
        seriesQCReject.resetData(new DataPoint[] {});
        graphPPG.getViewport().setMinX(0);
        graphPPG.getViewport().setMaxX(150);
        signalProcessor.reset();
        bpm = 0;
        recordedSessionData.clear();
        sessionSampleIndex = 0;

        if (cardBpResult != null) {
            cardBpResult.setVisibility(View.GONE);
        }

        measurementStartTime = System.currentTimeMillis();
        mainHandler.post(tickerRunnable);

        btnSmartAction.setBackgroundColor(Color.parseColor("#EF4444")); // Red button for stop
        btnSmartAction.setText("■ BATALKAN PENGUKURAN (60s)");

        // Mulai Sektor 1 dengan Fase LED OFF (2 Detik Kalibrasi Kamera)
        executeSectorPhase(1, false);
    }

    private void executeSectorPhase(int sector, boolean isLedOn) {
        if (!isRecording)
            return;

        this.currentSector = sector;
        this.isLedOnPhase = isLedOn;
        this.isSectorPhaseSettled = false;
        this.phaseStartTime = System.currentTimeMillis();
        this.prevY = 0; // Reset prevY agar transisi LED tidak menimbulkan lonjakan delta semu

        runOnUiThread(() -> {
            tvSectorTitle.setText(String.format("SEKTOR %d / %d", sector, TOTAL_SECTORS));
            if (isLedOn) {
                tvSectorBadge.setText("🟢 RECORDING (5s)");
                tvSectorBadge.setBackgroundResource(R.drawable.bg_pill_green);
                tvSectorBadge.setTextColor(Color.parseColor("#10B981"));
                tvPhaseLabel.setText("Merekam Nadi:");
            } else {
                tvSectorBadge.setText("⚪ KALIBRASI (2s)");
                tvSectorBadge.setBackgroundResource(R.drawable.bg_pill_orange);
                tvSectorBadge.setTextColor(Color.parseColor("#F59E0B"));
                tvPhaseLabel.setText("Kalibrasi Kamera:");
            }
        });

        try {
            CaptureRequest.Builder builder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            builder.addTarget(imageReader.getSurface());

            // Locking Kamera Manual
            builder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, 800);
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, 10000000L); // 10ms
            builder.set(CaptureRequest.SENSOR_FRAME_DURATION, 33333333L); // 30 FPS

            if (isLedOn) {
                builder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH);
            } else {
                builder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);
            }

            captureSession.setRepeatingRequest(builder.build(), null, backgroundHandler);

            // Jadwalkan Fase Berikutnya
            int delayMs = isLedOn ? SECTOR_RECORDING_MS : CALIBRATION_DURATION_MS;
            mainHandler.postDelayed(() -> {
                if (!isRecording)
                    return;

                if (!isLedOn) {
                    // Selesai Kalibrasi (2s) -> Masuk Perekaman LED ON (5s) di Sektor yang Sama
                    executeSectorPhase(sector, true);
                } else {
                    // Selesai Perekaman (5s) -> Cek apakah masih ada sektor berikutnya
                    if (sector < TOTAL_SECTORS) {
                        executeSectorPhase(sector + 1, false);
                    } else {
                        // Selesai 6 Sektor Penuh (42 Detik)!
                        finishMeasurementSession();
                    }
                }
            }, delayMs);

        } catch (CameraAccessException e) {
            Log.e(TAG, "Error executing sector phase: " + e.getMessage());
        }
    }

    private String getSelectedProtocolMode() {
        int selectedId = rgProtocolMode.getCheckedRadioButtonId();
        if (selectedId == R.id.rbValsalva)
            return "Valsalva";
        if (selectedId == R.id.rbDeepBreathing)
            return "DeepBreathing";
        return "Baseline";
    }

    private void finishMeasurementSession() {
        // Otomatis nonaktifkan LED setelah pengukuran selesai agar tidak terus menyala
        isTorchManualOn = false;
        runOnUiThread(() -> updateTorchButtonUi(false));

        stopMeasurement("Pengukuran 60 Detik Selesai!");

        if (recordedSessionData.isEmpty()) {
            Toast.makeText(this, "Tidak ada data sinyal terekam", Toast.LENGTH_SHORT).show();
            return;
        }

        saveRecordedDataToCsvAndPrompt();
    }

    private void saveRecordedDataToCsvAndPrompt() {
        final List<SignalSample> dataCopy = new ArrayList<>(recordedSessionData);
        SubjectProfile p = currentSelectedProfile != null ? currentSelectedProfile
                : (subjectManager != null ? subjectManager.getActiveSubject() : null);
        final String rawSubject = (p != null && p.id != null) ? p.id : "Subject";
        final String cleanSubject = rawSubject.replaceAll("[^a-zA-Z0-9_-]", "");
        final String gender = (p != null && p.gender != null) ? p.gender : "Male";
        final int age = (p != null) ? p.age : 24;
        final double heightCm = (p != null) ? p.heightCm : 170.0;
        final double weightKg = (p != null) ? p.weightKg : 65.0;
        final double bmi = (p != null) ? p.getBmi() : 22.49;

        final String mode = getSelectedProtocolMode();
        final String timeStamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        final String fileName = String.format("ppg_session_%s_%s_%s.csv", timeStamp, cleanSubject, mode);

        new Thread(() -> {
            File signalsDir = getExternalFilesDir("signals");
            if (signalsDir != null && !signalsDir.exists()) {
                signalsDir.mkdirs();
            }

            File csvFile = new File(signalsDir, fileName);
            try (FileWriter writer = new FileWriter(csvFile)) {
                // Header CSV lengkap 24 kolom: 18 variabel sinyal DSP + 6 variabel profil
                // subjek
                writer.write(
                        "timestamp_ms,frame_index,sector,is_led_on,raw_y,raw_u,raw_v,ambient_baseline,clean_y,basic_ppg,butterworth_ppg,scaled_u,scaled_v,is_beat,is_qc_pass,beat_peak,bpm,noise_score,subject_id,gender,age,height_cm,weight_kg,bmi\n");
                for (SignalSample s : dataCopy) {
                    writer.write(s.toCsvRow(cleanSubject, gender, age, heightCm, weightKg, bmi));
                }
                writer.flush();
                Log.i(TAG, "CSV saved successfully: " + csvFile.getAbsolutePath() + " (" + dataCopy.size() + " rows)");

                // --- ON-DEVICE ML EXTRACTION & INFERENCE (21 FITUR MORFOLOGI) ---
                PPGMorphologyExtractor.ExtractionResult extResult = PPGMorphologyExtractor.extract(dataCopy, heightCm, 27.0);

                double baselineSbp = (p != null) ? p.baselineSbp : 0.0;
                double baselineDbp = (p != null) ? p.baselineDbp : 0.0;

                BPEstimator estimator = BPEstimator.getInstance(MainActivity.this);
                BPEstimator.BPResult bpResult;

                if (extResult.isSuccess) {
                    double effectiveBpm = extResult.meanBpm > 0 ? extResult.meanBpm : bpm;
                    bpResult = estimator.predictWithDemographics(
                            extResult.medianFeatures, age, gender, heightCm, weightKg, bmi,
                            baselineSbp, baselineDbp, effectiveBpm, extResult.cleanBeatsPassed);

                    // Jika protokol berjenis Baseline dan hasil estimasi valid, perbarui acuan subjek
                    if ("Baseline".equalsIgnoreCase(mode) && bpResult.isValid) {
                        subjectManager.updateSubjectBaseline(cleanSubject, bpResult.sbp, bpResult.dbp);
                        if (currentSelectedProfile != null && currentSelectedProfile.id.equalsIgnoreCase(cleanSubject)) {
                            currentSelectedProfile.updateBaseline(bpResult.sbp, bpResult.dbp);
                        }
                    }
                } else {
                    bpResult = new BPEstimator.BPResult("Ekstraksi morfologi denyut: " + extResult.errorMessage);
                }

                final BPEstimator.BPResult finalBpResult = bpResult;
                final PPGMorphologyExtractor.ExtractionResult finalExtResult = extResult;

                runOnUiThread(() -> {
                    lastSavedCsvFile = csvFile;
                    updateBpResultCard(finalBpResult, finalExtResult);

                    if (cardBpResult != null && scrollViewContent != null) {
                        scrollViewContent.post(() -> scrollViewContent.smoothScrollTo(0, cardBpResult.getTop()));
                    }

                    View anchorView = rootLayout != null ? rootLayout : cardBpResult;
                    if (anchorView != null) {
                        Snackbar.make(anchorView, "✅ Pengukuran 60s Selesai & Tersimpan di HP", 5000)
                                .setAction("LIHAT GRAFIK", v -> openLastRecordDetail())
                                .show();
                    }
                });
            } catch (IOException e) {
                Log.e(TAG, "Gagal menulis file CSV: " + e.getMessage());
                runOnUiThread(() -> Toast
                        .makeText(this, "Gagal menyimpan CSV lokal: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void updateBpResultCard(BPEstimator.BPResult bpResult, PPGMorphologyExtractor.ExtractionResult ext) {
        if (bpResult == null || !bpResult.isValid) {
            if (cardBpResult != null) cardBpResult.setVisibility(View.GONE);
            return;
        }

        if (cardBpResult != null) {
            cardBpResult.setVisibility(View.VISIBLE);
        }
        if (tvBpReadingDisplay != null) {
            tvBpReadingDisplay.setText(bpResult.getBpDisplay());
        }
        if (tvBpCategoryBadge != null) {
            tvBpCategoryBadge.setText("● " + bpResult.category);
            try {
                tvBpCategoryBadge.setTextColor(Color.parseColor(bpResult.categoryColorHex));
            } catch (Exception ignored) {}
        }
        if (tvBpDeltaDisplay != null) {
            if (bpResult.deltaSbp != 0.0 || bpResult.deltaDbp != 0.0) {
                String signS = bpResult.deltaSbp >= 0 ? "+" : "";
                String signD = bpResult.deltaDbp >= 0 ? "+" : "";
                tvBpDeltaDisplay.setText(String.format(Locale.US, "Δ SBP: %s%.1f • Δ DBP: %s%.1f", signS, bpResult.deltaSbp, signD, bpResult.deltaDbp));
            } else {
                tvBpDeltaDisplay.setText("Baseline Acuan (t₀)");
            }
        }
        if (tvBpMapDisplay != null) {
            tvBpMapDisplay.setText(String.format(Locale.US, "MAP: %.0f mmHg", bpResult.map));
        }
        if (tvBpPpDisplay != null) {
            tvBpPpDisplay.setText(String.format(Locale.US, "PP: %.0f mmHg", bpResult.pp));
        }
        if (tvBpBeatsCountDisplay != null) {
            int cleanCount = (ext != null) ? ext.cleanBeatsPassed : bpResult.validBeats;
            tvBpBeatsCountDisplay.setText(String.format(Locale.US, "%d Denyut Bersih (29 Fitur)", cleanCount));
        }
        if (tvBpQcStatsDisplay != null) {
            int validBeats = signalProcessor.getValidBeats();
            int totalBeats = signalProcessor.getTotalBeats();
            int qcScore = (int) signalProcessor.getQualityScore();
            int effectiveBpm = (int) (bpResult.bpm > 0 ? bpResult.bpm : bpm);
            tvBpQcStatsDisplay.setText(String.format(Locale.US, "QC Pass: %d%% (%d/%d denyut) • Detak: %d BPM", qcScore, validBeats, totalBeats, effectiveBpm));
        }
        if (tvBpSavedFileDisplay != null && lastSavedCsvFile != null) {
            tvBpSavedFileDisplay.setText("📁 " + lastSavedCsvFile.getName());
        }
        if (btnViewLogDetailFromCard != null) {
            btnViewLogDetailFromCard.setOnClickListener(v -> openLastRecordDetail());
        }
    }

    private void sendSignalLogToPc(File csvFile) {
        Toast.makeText(this, "Mengirim data ke PC...", Toast.LENGTH_SHORT).show();

        new Thread(() -> {
            boolean success = false;
            String endpointSuccess = "";
            String lastError = "";

            // Coba serverUrl yang dikonfigurasi, lalu fallback ke localhost via USB reverse
            String cleanServerUrl = serverUrl.replaceAll("/+$", "");
            String[] targetUrls = {
                    cleanServerUrl + "/upload",
                    "http://127.0.0.1:8000/upload"
            };

            for (String targetUrl : targetUrls) {
                HttpURLConnection conn = null;
                try {
                    URL url = new URL(targetUrl);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("POST");
                    conn.setConnectTimeout(4000);
                    conn.setReadTimeout(7000);
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "text/csv");
                    conn.setRequestProperty("X-Filename", csvFile.getName());

                    try (FileInputStream fis = new FileInputStream(csvFile);
                            OutputStream os = conn.getOutputStream()) {
                        byte[] buffer = new byte[4096];
                        int read;
                        while ((read = fis.read(buffer)) != -1) {
                            os.write(buffer, 0, read);
                        }
                        os.flush();
                    }

                    int code = conn.getResponseCode();
                    if (code >= 200 && code < 300) {
                        success = true;
                        endpointSuccess = targetUrl;
                        break;
                    } else {
                        lastError = "HTTP " + code;
                    }
                } catch (Exception e) {
                    lastError = e.getMessage();
                } finally {
                    if (conn != null)
                        conn.disconnect();
                }
            }

            final boolean finalSuccess = success;
            final String finalEndpoint = endpointSuccess;
            final String finalError = lastError;

            runOnUiThread(() -> {
                if (finalSuccess) {
                    Toast.makeText(this, "✅ Berhasil dikirim ke PC (" + finalEndpoint + ")", Toast.LENGTH_LONG).show();
                    Log.i(TAG, "File sent successfully: " + csvFile.getName() + " to " + finalEndpoint);
                } else {
                    Toast.makeText(this, "⚠️ Gagal kirim ke PC (" + finalError + "). File aman di HP.",
                            Toast.LENGTH_LONG).show();
                    Log.w(TAG, "Failed sending to PC: " + finalError);
                }
            });
        }).start();
    }

    private void stopMeasurement(String reason) {
        isRecording = false;
        mainHandler.removeCallbacks(tickerRunnable);

        runOnUiThread(() -> {
            btnSmartAction.setBackgroundColor(Color.parseColor("#0D9488"));
            btnSmartAction.setText("▶ MULAI PENGUKURAN (60 DETIK)");
            tvSectorTitle.setText("SEKTOR 0 / 6 (STANDBY)");
            tvSectorBadge.setText("STANDBY");
            tvSectorBadge.setBackgroundResource(R.drawable.bg_pill_dark);
            tvSectorBadge.setTextColor(Color.parseColor("#64748B"));
            pbSectorProgress.setProgress(0);
            pbTotalProgress.setProgress(0);
            tvTotalCountdown.setText("01:00");
            Toast.makeText(this, reason, Toast.LENGTH_SHORT).show();
        });

        startPreviewMode();
    }

    // --- CAMERA2 SETUP & PREVIEW MODE ---

    @Override
    protected void onResume() {
        super.onResume();
        isActivityResumed = true;
        if (subjectManager != null && !subjectManager.hasSubjects()) {
            Intent intent = new Intent(MainActivity.this, SubjectManagementActivity.class);
            intent.putExtra(SubjectManagementActivity.EXTRA_ONBOARDING, true);
            startActivity(intent);
            return;
        }
        refreshSubjectDropdown();
        startBackgroundThread();
        if (textureView.isAvailable()) {
            if (backgroundHandler != null) {
                backgroundHandler.post(this::openCamera);
            }
        } else {
            textureView.setSurfaceTextureListener(surfaceTextureListener);
        }
    }

    @Override
    protected void onPause() {
        isActivityResumed = false;
        stopMeasurement("Aplikasi dijeda");
        closeCamera();
        stopBackgroundThread();
        super.onPause();
    }

    private void openCamera() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            runOnUiThread(() -> ActivityCompat.requestPermissions(this, new String[] { Manifest.permission.CAMERA },
                    CAMERA_PERMISSION_REQUEST));
            return;
        }
        synchronized (cameraLock) {
            if (!isActivityResumed || cameraDevice != null || isCameraOpening) {
                return;
            }
            isCameraOpening = true;
            try {
                for (String id : cameraManager.getCameraIdList()) {
                    CameraCharacteristics characteristics = cameraManager.getCameraCharacteristics(id);
                    Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                    if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                        cameraId = id;
                        StreamConfigurationMap map = characteristics
                                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                        previewSize = map.getOutputSizes(SurfaceTexture.class)[0];

                        if (imageReader != null) {
                            imageReader.close();
                        }
                        imageReader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2);
                        imageReader.setOnImageAvailableListener(onImageAvailableListener, backgroundHandler);

                        cameraManager.openCamera(cameraId, stateCallback, backgroundHandler);
                        return;
                    }
                }
                isCameraOpening = false;
            } catch (Exception e) {
                isCameraOpening = false;
                Log.e(TAG, "Open camera error: " + e.getMessage());
            }
        }
    }

    private final CameraDevice.StateCallback stateCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(@NonNull CameraDevice camera) {
            synchronized (cameraLock) {
                isCameraOpening = false;
                if (!isActivityResumed) {
                    camera.close();
                    return;
                }
                cameraDevice = camera;
            }
            createCameraSession();
        }

        @Override
        public void onDisconnected(@NonNull CameraDevice camera) {
            synchronized (cameraLock) {
                isCameraOpening = false;
                camera.close();
                if (cameraDevice == camera) {
                    cameraDevice = null;
                    captureSession = null;
                }
            }
        }

        @Override
        public void onError(@NonNull CameraDevice camera, int error) {
            synchronized (cameraLock) {
                isCameraOpening = false;
                camera.close();
                if (cameraDevice == camera) {
                    cameraDevice = null;
                    captureSession = null;
                }
            }
        }
    };

    private void createCameraSession() {
        synchronized (cameraLock) {
            if (!isActivityResumed || cameraDevice == null || previewSize == null || imageReader == null) {
                return;
            }
            try {
                SurfaceTexture texture = textureView.getSurfaceTexture();
                if (texture == null) return;
                texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                if (previewSurface != null) {
                    previewSurface.release();
                }
                previewSurface = new Surface(texture);
                Surface readerSurface = imageReader.getSurface();

                cameraDevice.createCaptureSession(
                        java.util.Arrays.asList(previewSurface, readerSurface),
                        new CameraCaptureSession.StateCallback() {
                            @Override
                            public void onConfigured(@NonNull CameraCaptureSession session) {
                                synchronized (cameraLock) {
                                    if (!isActivityResumed || cameraDevice == null) {
                                        session.close();
                                        return;
                                    }
                                    captureSession = session;
                                }
                                startPreviewMode();
                            }

                            @Override
                            public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                            }
                        },
                        backgroundHandler);
            } catch (Exception e) {
                Log.e(TAG, "Session creation error: " + e.getMessage());
            }
        }
    }

    private void startPreviewMode() {
        synchronized (cameraLock) {
            if (cameraDevice == null || captureSession == null || previewSurface == null || imageReader == null)
                return;
            try {
                CaptureRequest.Builder builder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                builder.addTarget(previewSurface);
                builder.addTarget(imageReader.getSurface());

                builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
                builder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
                // Gunakan status manual torch saat di mode preview
                builder.set(CaptureRequest.FLASH_MODE, isTorchManualOn ? CameraMetadata.FLASH_MODE_TORCH : CameraMetadata.FLASH_MODE_OFF);

                captureSession.setRepeatingRequest(builder.build(), null, backgroundHandler);
            } catch (Exception e) {
                Log.e(TAG, "Preview mode error: " + e.getMessage());
            }
        }
    }

    // --- PENGOLAHAN CITRA & EXTRAKSI TRIPLE KANAL (Y, U, V) ---

    private final ImageReader.OnImageAvailableListener onImageAvailableListener = new ImageReader.OnImageAvailableListener() {
        @Override
        public void onImageAvailable(ImageReader reader) {
            Image image = null;
            try {
                image = reader.acquireLatestImage();
                if (image == null)
                    return;

                // Ekstraksi Nilai Rata-rata ROI Kanal Y, U, V
                double[] yuvMeans = calculateYuvRoiMeans(image);
                currentY = yuvMeans[0];
                currentU = yuvMeans[1];
                currentV = yuvMeans[2];

                long now = System.currentTimeMillis();

                // Evaluasi Real-Time Kualitas Kontak Jari
                runOnUiThread(() -> updateFingerContactFeedback(currentY, currentU, currentV));

                // Logika Saat Pengukuran Berjalan
                if (isRecording) {
                    if (!isLedOnPhase) {
                        // Fase LED OFF: Simpan nilai ambient baseline jika sudah lewat masa settling
                        if (now - phaseStartTime > 1200) {
                            if (ambientBaseline == 0)
                                ambientBaseline = currentY;
                            else
                                ambientBaseline = (0.9 * ambientBaseline) + (0.1 * currentY);
                        }

                        // Catat frame fase LED OFF ke buffer data
                        recordedSessionData.add(new SignalSample(
                                now, sessionSampleIndex++, currentSector, 0,
                                currentY, currentU, currentV,
                                ambientBaseline, 0.0,
                                0.0, 0.0,
                                0.0, 0.0,
                                0, 0, 0.0,
                                bpm, 0.0));
                    } else {
                        // Fase LED ON
                        if (now - phaseStartTime > 1200) {
                            // Pada frame stabil pertama, lakukan pre-seeding sektor baru
                            double cleanSignal = currentY - ambientBaseline;
                            if (!isSectorPhaseSettled) {
                                isSectorPhaseSettled = true;
                                signalProcessor.prepareNewSector(cleanSignal);
                                calibRefY = currentY;
                                calibRefU = currentU;
                                calibRefV = currentV;
                                prevY = currentY;
                                prevU = currentU;
                                prevV = currentV;
                                isBaselineCalibrated = true;
                                smoothStabilityScore = 95.0;
                            }

                            double basicFilteredPpg = signalProcessor.applyBasicFilter(cleanSignal);
                            double butterworthPpg = signalProcessor.applyButterworth(cleanSignal);

                            // Min-Max Scaled Noise Ref (U & V) dinormalisasikan ke rentang [-1.0, 1.0]
                            double[] scaledNoise = signalProcessor.getScaledNoiseRef(currentU, currentV);
                            double uScaled = scaledNoise[0];
                            double vScaled = scaledNoise[1];

                            // Deteksi Denyut Sistolik & QC Beat Rejection (AD-cPPG)
                            SignalProcessor.BeatEvent beatEvent = signalProcessor.processBeatQC(butterworthPpg,
                                    currentU, currentV, now);

                            // Catat frame aktif LED ON ke buffer data
                            recordedSessionData.add(new SignalSample(
                                    now, sessionSampleIndex++, currentSector, 1,
                                    currentY, currentU, currentV,
                                    ambientBaseline, cleanSignal,
                                    basicFilteredPpg, butterworthPpg,
                                    uScaled, vScaled,
                                    beatEvent.isBeat ? 1 : 0,
                                    (beatEvent.isBeat && beatEvent.isQualityPass) ? 1 : 0,
                                    beatEvent.isBeat ? beatEvent.peakValue : 0.0,
                                    beatEvent.bpm,
                                    beatEvent.noiseScore));

                            // Update Grafik Real-Time
                            runOnUiThread(() -> {
                                // Kapasitas 2000 titik menampung seluruh 60 detik (6 sektor x 8s data = ~1300 frame aktif)
                                seriesY.appendData(new DataPoint(graphIndex, basicFilteredPpg), true, 2000);
                                seriesU.appendData(new DataPoint(graphIndex, uScaled), true, 2000);
                                seriesV.appendData(new DataPoint(graphIndex, vScaled), true, 2000);
                                seriesProcessedY.appendData(new DataPoint(graphIndex, butterworthPpg), true, 2000);

                                if (beatEvent.isBeat) {
                                    if (beatEvent.isQualityPass) {
                                        seriesQCPass.appendData(new DataPoint(graphIndex, beatEvent.peakValue), true,
                                                800);
                                    } else {
                                        seriesQCReject.appendData(new DataPoint(graphIndex, beatEvent.peakValue), true,
                                                800);
                                    }
                                }

                                // Auto-scroll jendela 150 frame (5 detik) agar bergerak live mengikuti
                                // streaming
                                if (graphIndex > 150) {
                                    graphPPG.getViewport().setMinX(graphIndex - 150);
                                    graphPPG.getViewport().setMaxX(graphIndex);
                                }

                                graphIndex++;

                                // Update Badge BPM
                                double liveBpm = signalProcessor.getCurrentBpm();
                                if (liveBpm > 0) {
                                    bpm = liveBpm;
                                    tvBpmBadge.setText(String.format("%d BPM ❤️", (int) liveBpm));
                                }

                                // Update Badge QC
                                int totalBeats = signalProcessor.getTotalBeats();
                                if (totalBeats > 0) {
                                    double qcScore = signalProcessor.getQualityScore();
                                    int validBeats = signalProcessor.getValidBeats();
                                    tvQualityBadge.setText(
                                            String.format("QC: %d%% (%d/%d)", (int) qcScore, validBeats, totalBeats));
                                    if (qcScore >= 80) {
                                        tvQualityBadge.setTextColor(Color.parseColor("#10B981"));
                                    } else if (qcScore >= 60) {
                                        tvQualityBadge.setTextColor(Color.parseColor("#F59E0B"));
                                    } else {
                                        tvQualityBadge.setTextColor(Color.parseColor("#EF4444"));
                                    }
                                }
                            });
                        } else {
                            // Frame transisi awal LED ON (settling 0 - 1200 ms)
                            recordedSessionData.add(new SignalSample(
                                    now, sessionSampleIndex++, currentSector, 1,
                                    currentY, currentU, currentV,
                                    ambientBaseline, currentY - ambientBaseline,
                                    0.0, 0.0,
                                    0.0, 0.0,
                                    0, 0, 0.0,
                                    bpm, 0.0));
                        }
                    }
                }

                image.close();
            } catch (Exception e) {
                if (image != null)
                    image.close();
            }
        }
    };

    private void updateFingerContactFeedback(double y, double u, double v) {
        // Konversi YUV ke RGB (Standar ITU-R BT.601)
        double r = Math.min(255.0, Math.max(0.0, y + 1.402 * (v - 128.0)));
        double g = Math.min(255.0, Math.max(0.0, y - 0.344136 * (u - 128.0) - 0.714136 * (v - 128.0)));
        double b = Math.min(255.0, Math.max(0.0, y + 1.772 * (u - 128.0)));

        tvCameraStats.setText(String.format("Y:%.0f U:%.0f V:%.0f | R:%.0f G:%.0f B:%.0f", y, u, v, r, g, b));

        // Jika LED sedang dimatikan secara manual saat standby/preview
        if (!isRecording && !isTorchManualOn) {
            tvFingerStatus.setText("💡 LED Mati (Ketuk 'LED: OFF' untuk hidupkan)");
            tvFingerStatus.setBackgroundResource(R.drawable.bg_pill_dark);
            tvFingerStatus.setTextColor(Color.parseColor("#94A3B8"));
            pbContactQuality.setProgress(0);
            return;
        }

        // Jika sedang dalam fase pengukuran kalibrasi LED OFF, beri tahu user bahwa ini
        // normal
        if (isRecording && !isLedOnPhase) {
            tvFingerStatus.setText("⚪ Kalibrasi Ambient (Tahan Posisi Jari)");
            tvFingerStatus.setBackgroundResource(R.drawable.bg_pill_dark);
            tvFingerStatus.setTextColor(Color.parseColor("#94A3B8"));
            return;
        }

        // --- LAPISAN 1: PENGECEKAN DOMINAN MERAH (RGB & YUV TISSUE SIGNATURE) ---
        // Saat jari menempel pada kamera dan teriluminasi oleh LED flash
        // (transiluminasi jaringan):
        // Hemoglobin menyerap kuat spektrum hijau dan biru, sehingga kanal Merah (R)
        // sangat dominan.
        // Jika kamera hanya melihat lampu ruangan, kertas putih, atau tembok, R ≈ G ≈ B
        // (fraksi R ≈ 33%).
        double rgbSum = r + g + b + 0.001;
        double rRatio = r / rgbSum;

        boolean isRgbRedDominant = (r >= 65.0) &&
                (r > 1.30 * g) &&
                (r > 1.60 * b) &&
                (rRatio >= 0.46) &&
                (v >= 144.0) &&
                ((v - u) >= 15.0);

        if (!isRgbRedDominant) {
            // Jari tidak terdeteksi menempel sempurna pada kamera + LED
            isBaselineCalibrated = false;
            calibFrameCount = 0;
            calibAccumY = 0;
            calibAccumU = 0;
            calibAccumV = 0;
            smoothStabilityScore = 0.0;

            pbContactQuality.setProgress(0);
            pbContactQuality.setProgressTintList(ColorStateList.valueOf(Color.parseColor("#EF4444")));

            if (y < 35) {
                tvFingerStatus.setText("● Tempelkan Jari Menutupi Kamera & LED");
            } else if (y > 220) {
                tvFingerStatus.setText("● Cahaya Terlalu Terang (Bukan Jari)");
            } else {
                tvFingerStatus.setText("● Posisikan Jari Menutupi Lensa & Flash");
            }
            tvFingerStatus.setBackgroundResource(R.drawable.bg_pill_red);
            tvFingerStatus.setTextColor(Color.parseColor("#EF4444"));

            prevY = y;
            prevU = u;
            prevV = v;
            return;
        }

        // --- LAPISAN 2: PENGUNCIAN KALIBRASI AWAL RELATIF (USER-ADAPTIVE BASELINE) ---
        // Variasi anatomis antar pengguna (ketebalan kulit, pigmentasi, tekanan awal)
        // menghasilkan
        // nilai baseline istirahat yang berbeda. Penguncian stabilitas relatif terhadap
        // nilai kalibrasi pertama.
        if (!isBaselineCalibrated) {
            calibFrameCount++;
            calibAccumY += y;
            calibAccumU += u;
            calibAccumV += v;

            int lockProgress = Math.min(70, (calibFrameCount * 70) / 20);
            pbContactQuality.setProgress(lockProgress);
            pbContactQuality.setProgressTintList(ColorStateList.valueOf(Color.parseColor("#F59E0B")));

            tvFingerStatus.setText(String.format("⚪ Mengunci Kalibrasi Kontak (%d%%)...", lockProgress));
            tvFingerStatus.setBackgroundResource(R.drawable.bg_pill_orange);
            tvFingerStatus.setTextColor(Color.parseColor("#F59E0B"));

            if (calibFrameCount >= 20) {
                calibRefY = calibAccumY / calibFrameCount;
                calibRefU = calibAccumU / calibFrameCount;
                calibRefV = calibAccumV / calibFrameCount;
                isBaselineCalibrated = true;
                smoothStabilityScore = 95.0;
            }

            prevY = y;
            prevU = u;
            prevV = v;
            return;
        }

        // --- LAPISAN 3: MONITORING TEKANAN KONTAK JARI & PROTOKOL STABILITAS SEKTOR ---
        // Sinyal denyut fisiologis alami memodulasi nilai YUV sebesar Δ ≈ 3 - 5 unit.
        // Deadzone fisiologis diset ke 5.5 unit agar denyut alami tidak memicu penalti.
        // Penalti aktif jika terjadi pergeseran posisi, jitter berlebih, atau anomali tekanan kontak.

        // 1. Inisialisasi frame sebelumnya jika baru berganti fase
        if (prevY == 0) {
            prevY = y;
            prevU = u;
            prevV = v;
        }

        // 2. Jitter instan frame-ke-frame (fluktuasi getaran mikro)
        double dY = Math.abs(y - prevY);
        double dU = Math.abs(u - prevU);
        double dV = Math.abs(v - prevV);
        double instantJitter = Math.max(0.0, (dY * 1.5) + (dU + dV) - 1.5);
        double jitterPenalty = instantJitter * 4.0;

        // 3. Drift Relatif dari Baseline Sektor Aktif
        double driftY = Math.abs(y - calibRefY);
        double driftU = Math.abs(u - calibRefU);
        double driftV = Math.abs(v - calibRefV);

        double effectiveDriftY = Math.max(0.0, driftY - 5.5);
        double effectiveDriftUV = Math.max(0.0, (driftU + driftV) - 5.0);
        double driftPenalty = (effectiveDriftY * 8.5) + (effectiveDriftUV * 5.0);

        // 4. Inspeksi Tekanan Kontak Jari (Contact Pressure Effect)
        // Berdasarkan prinsip biofisika optik compliance vaskular kapiler:
        // - Over-pressure: kapiler terjepit (blanching) -> Y tinggi (>90) atau pulsasi AC tertekan (<0.12).
        // - Under-pressure: jari mengambang bebas -> pulsasi AC meluap abnormal (>0.58) atau Y terlalu gelap (<36).
        double livePpgStd = (signalProcessor != null) ? signalProcessor.getLivePpgStd() : 0.35;
        double pressurePenalty = 0.0;
        String pressureWarning = null;
        int warningColor = Color.parseColor("#10B981");
        int bgDrawable = R.drawable.bg_pill_green;

        if (y > 90.0) {
            // Over-pressure berat: jaringan memucat dan cahaya LED saturasi
            pressurePenalty += (y - 90.0) * 4.5;
            pressureWarning = "⚠️ Tekanan Terlalu Keras (Kurangi Tekanan Jari)";
            warningColor = Color.parseColor("#EF4444");
            bgDrawable = R.drawable.bg_pill_red;
        } else if (isRecording && isSectorPhaseSettled && livePpgStd < 0.12 && y > 42.0) {
            // Over-pressure: sinyal pulsasi kapiler tertekan pipih/hilang
            pressurePenalty += 35.0;
            pressureWarning = String.format(Locale.US, "⚠️ S%d: Tekanan Terlalu Kuat (Sinyal Terhimpit)", currentSector);
            warningColor = Color.parseColor("#EF4444");
            bgDrawable = R.drawable.bg_pill_red;
        } else if (isRecording && isSectorPhaseSettled && livePpgStd > 0.58) {
            // Under-pressure: jari mengambang / longgar sehingga amplitudo AC meluap abnormal
            pressurePenalty += (livePpgStd - 0.58) * 85.0;
            pressureWarning = String.format(Locale.US, "⚠️ S%d: Tekan Sedikit Rapat (Pulsasi Longgar)", currentSector);
            warningColor = Color.parseColor("#F59E0B");
            bgDrawable = R.drawable.bg_pill_orange;
        } else if (y < 36.0) {
            // Under-pressure: jari tidak menempel penuh
            pressurePenalty += (36.0 - y) * 3.0;
            pressureWarning = "⚠️ Tempelkan Lebih Rapat ke Lensa";
            warningColor = Color.parseColor("#F59E0B");
            bgDrawable = R.drawable.bg_pill_orange;
        }

        // Toleransi kalibrasi ulang jika drift sangat jauh (> 35 unit secara persisten)
        if (driftY > 35.0) {
            outOfBoundsFrames++;
            if (outOfBoundsFrames > 30) {
                isBaselineCalibrated = false;
                calibFrameCount = 0;
                calibAccumY = 0;
                calibAccumU = 0;
                calibAccumV = 0;
                outOfBoundsFrames = 0;
            }
        } else {
            outOfBoundsFrames = 0;
        }

        double totalPenalty = jitterPenalty + driftPenalty + pressurePenalty;
        double rawStabilityScore = Math.max(0.0, Math.min(100.0, 100.0 - totalPenalty));

        // Filter Exponential Moving Average (EMA) untuk pergerakan bar yang mulus dan responsif (30 FPS)
        smoothStabilityScore = (0.75 * smoothStabilityScore) + (0.25 * rawStabilityScore);
        int finalScore = (int) Math.round(smoothStabilityScore);

        pbContactQuality.setProgress(finalScore);

        if (pressureWarning != null) {
            pbContactQuality.setProgressTintList(ColorStateList.valueOf(warningColor));
            tvFingerStatus.setText(pressureWarning);
            tvFingerStatus.setBackgroundResource(bgDrawable);
            tvFingerStatus.setTextColor(warningColor);
        } else if (finalScore >= 75) {
            pbContactQuality.setProgressTintList(ColorStateList.valueOf(Color.parseColor("#10B981")));
            if (isRecording) {
                tvFingerStatus.setText(String.format(Locale.US, "● Sektor %d: Tekanan Pas & Stabil (%d%%)", currentSector, finalScore));
            } else {
                tvFingerStatus.setText(String.format(Locale.US, "● Tekanan Pas & Stabil (Terkunci %d%%)", finalScore));
            }
            tvFingerStatus.setBackgroundResource(R.drawable.bg_pill_green);
            tvFingerStatus.setTextColor(Color.parseColor("#10B981"));
        } else if (finalScore >= 40) {
            pbContactQuality.setProgressTintList(ColorStateList.valueOf(Color.parseColor("#F59E0B")));
            if (isRecording) {
                tvFingerStatus.setText(String.format(Locale.US, "● S%d: Jari Bergeser (Δ:%.1f | %d%%)", currentSector, driftY, finalScore));
            } else {
                tvFingerStatus.setText(String.format(Locale.US, "● Jari Bergeser (Δ:%.1f | %d%%)", driftY, finalScore));
            }
            tvFingerStatus.setBackgroundResource(R.drawable.bg_pill_orange);
            tvFingerStatus.setTextColor(Color.parseColor("#F59E0B"));
        } else {
            pbContactQuality.setProgressTintList(ColorStateList.valueOf(Color.parseColor("#EF4444")));
            tvFingerStatus.setText(String.format(Locale.US, "● Tekanan Berubah / Tidak Stabil (%d%%)", finalScore));
            tvFingerStatus.setBackgroundResource(R.drawable.bg_pill_red);
            tvFingerStatus.setTextColor(Color.parseColor("#EF4444"));
        }

        prevY = y;
        prevU = u;
        prevV = v;
    }

    private void detectHeartBeat(double filteredPpg, long now) {
        double upperThreshold = 0.2;
        double lowerThreshold = -0.1;

        if (filteredPpg > upperThreshold)
            isPeakArmed = true;

        if (isPeakArmed && filteredPpg < lowerThreshold) {
            if ((now - lastBeatTime) > 300) {
                if (lastBeatTime != 0) {
                    double instantBpm = 60000.0 / (now - lastBeatTime);
                    if (instantBpm > 40 && instantBpm < 180) {
                        if (bpm == 0)
                            bpm = instantBpm;
                        else
                            bpm = (0.8 * bpm) + (0.2 * instantBpm);
                    }
                }
                lastBeatTime = now;
            }
            isPeakArmed = false;
        }
    }

    /**
     * Mengekstrak rata-rata Y, U, dan V secara simultan pada ROI 20% di tengah
     * layar.
     */
    private double[] calculateYuvRoiMeans(Image image) {
        Image.Plane yPlane = image.getPlanes()[0];
        Image.Plane uPlane = image.getPlanes()[1];
        Image.Plane vPlane = image.getPlanes()[2];

        ByteBuffer yBuffer = yPlane.getBuffer();
        ByteBuffer uBuffer = uPlane.getBuffer();
        ByteBuffer vBuffer = vPlane.getBuffer();

        int width = image.getWidth();
        int height = image.getHeight();

        int yRowStride = yPlane.getRowStride();
        int yPixelStride = yPlane.getPixelStride();

        int uRowStride = uPlane.getRowStride();
        int uPixelStride = uPlane.getPixelStride();

        int vRowStride = vPlane.getRowStride();
        int vPixelStride = vPlane.getPixelStride();

        // ROI Tengah 20%
        int roiW = width / 5;
        int roiH = height / 5;
        int startX = (width - roiW) / 2;
        int startY = (height - roiH) / 2;

        long sumY = 0, sumU = 0, sumV = 0;
        int count = 0;
        int step = 4; // Sub-sampling pixel agar super cepat & irit CPU

        for (int row = startY; row < startY + roiH; row += step) {
            int yRowOffset = row * yRowStride;
            int uvRow = row / 2; // YUV420 subsampling 2x2
            int uRowOffset = uvRow * uRowStride;
            int vRowOffset = uvRow * vRowStride;

            for (int col = startX; col < startX + roiW; col += step) {
                // Ekstraksi Y
                int yVal = yBuffer.get(yRowOffset + (col * yPixelStride)) & 0xFF;
                sumY += yVal;

                // Ekstraksi U & V
                int uvCol = col / 2;
                int uVal = uBuffer.get(uRowOffset + (uvCol * uPixelStride)) & 0xFF;
                int vVal = vBuffer.get(vRowOffset + (uvCol * vPixelStride)) & 0xFF;

                sumU += uVal;
                sumV += vVal;

                count++;
            }
        }

        if (count == 0)
            return new double[] { 0, 0, 0 };
        return new double[] {
                (double) sumY / count,
                (double) sumU / count,
                (double) sumV / count
        };
    }

    private void closeCamera() {
        synchronized (cameraLock) {
            isCameraOpening = false;
            if (captureSession != null) {
                try {
                    captureSession.close();
                } catch (Exception ignored) {
                }
                captureSession = null;
            }
            if (cameraDevice != null) {
                try {
                    cameraDevice.close();
                } catch (Exception ignored) {
                }
                cameraDevice = null;
            }
            if (imageReader != null) {
                try {
                    imageReader.close();
                } catch (Exception ignored) {
                }
                imageReader = null;
            }
            if (previewSurface != null) {
                try {
                    previewSurface.release();
                } catch (Exception ignored) {
                }
                previewSurface = null;
            }
        }
    }

    private void startBackgroundThread() {
        backgroundThread = new HandlerThread("CameraBackground");
        backgroundThread.start();
        backgroundHandler = new Handler(backgroundThread.getLooper());
    }

    private void stopBackgroundThread() {
        if (backgroundThread != null) {
            backgroundThread.quitSafely();
            try {
                backgroundThread.join(150);
            } catch (InterruptedException e) {
                e.printStackTrace();
            } finally {
                backgroundThread = null;
                backgroundHandler = null;
            }
        }
    }

    private final TextureView.SurfaceTextureListener surfaceTextureListener = new TextureView.SurfaceTextureListener() {
        @Override
        public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surface, int width, int height) {
            if (backgroundHandler != null) {
                backgroundHandler.post(MainActivity.this::openCamera);
            } else {
                openCamera();
            }
        }

        @Override
        public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surface, int width, int height) {
        }

        @Override
        public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surface) {
            return true;
        }

        @Override
        public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surface) {
        }
    };
}
package com.thesis.activediffppg;

import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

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
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

public class DataHistoryActivity extends AppCompatActivity {

    private static final String TAG = "DataHistoryActivity";
    private static final String PREFS_NAME = "ActiveDiffPrefs";
    private static final String KEY_SERVER_IP = "server_ip";

    private String serverUrl = "http://192.168.1.41:8000";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private MaterialButton btnBack;
    private TextView tvHistorySummary;
    private Spinner spinnerSubjectFilter;
    private TextView tvServerTargetBadge;
    private MaterialButton btnConfigServerHistory;
    private MaterialButton btnUploadAll;
    private MaterialButton btnDeleteAll;
    private RecyclerView rvSignalLogs;
    private View layoutEmptyState;
    private TextView tvEmptyTitle;
    private TextView tvEmptyDesc;

    private final List<CsvFileInfo> masterFileList = new ArrayList<>();
    private final List<CsvFileInfo> displayedFileList = new ArrayList<>();
    private final List<String> subjectFilterKeys = new ArrayList<>();
    private final List<String> subjectFilterLabels = new ArrayList<>();
    private String currentSelectedSubject = "ALL";
    private LogAdapter adapter;

    // --- DATA MODEL CSV INFO ---
    public static class CsvFileInfo {
        public final File file;
        public final String filename;
        public final String subject;
        public final String mode;
        public final String formattedDate;
        public final double sizeKb;
        public final int rowCount;
        public final String gender;
        public final int age;
        public final double bmi;

        public CsvFileInfo(File file, String filename, String subject, String mode,
                           String formattedDate, double sizeKb, int rowCount,
                           String gender, int age, double bmi) {
            this.file = file;
            this.filename = filename;
            this.subject = subject;
            this.mode = mode;
            this.formattedDate = formattedDate;
            this.sizeKb = sizeKb;
            this.rowCount = rowCount;
            this.gender = gender;
            this.age = age;
            this.bmi = bmi;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_data_history);

        // Auto-adjust padding agar tidak overlap dengan status bar
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.historyRootLayout), (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return windowInsets;
        });

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        serverUrl = prefs.getString(KEY_SERVER_IP, "http://192.168.1.41:8000");

        initViews();
        setupRecyclerView();
        loadSignalFiles();
    }

    private void initViews() {
        btnBack = findViewById(R.id.btnBack);
        tvHistorySummary = findViewById(R.id.tvHistorySummary);
        spinnerSubjectFilter = findViewById(R.id.spinnerSubjectFilter);
        tvServerTargetBadge = findViewById(R.id.tvServerTargetBadge);
        btnConfigServerHistory = findViewById(R.id.btnConfigServerHistory);
        btnUploadAll = findViewById(R.id.btnUploadAll);
        btnDeleteAll = findViewById(R.id.btnDeleteAll);
        rvSignalLogs = findViewById(R.id.rvSignalLogs);
        layoutEmptyState = findViewById(R.id.layoutEmptyState);
        tvEmptyTitle = findViewById(R.id.tvEmptyTitle);
        tvEmptyDesc = findViewById(R.id.tvEmptyDesc);

        btnBack.setOnClickListener(v -> finish());
        btnConfigServerHistory.setOnClickListener(v -> showServerConfigDialog());
        btnUploadAll.setOnClickListener(v -> promptUploadFilteredFiles());
        btnDeleteAll.setOnClickListener(v -> promptDeleteFilteredFiles());
        updateServerTargetBadge();

        spinnerSubjectFilter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < subjectFilterKeys.size()) {
                    String selectedKey = subjectFilterKeys.get(position);
                    if (!selectedKey.equalsIgnoreCase(currentSelectedSubject)) {
                        currentSelectedSubject = selectedKey;
                        applyCurrentSubjectFilter();
                    }
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    private void setupRecyclerView() {
        adapter = new LogAdapter(displayedFileList, new LogAdapter.OnItemActionListener() {
            @Override
            public void onUpload(CsvFileInfo item) {
                uploadSingleFile(item.file);
            }

            @Override
            public void onPreview(CsvFileInfo item) {
                Intent intent = new Intent(DataHistoryActivity.this, RecordDetailActivity.class);
                intent.putExtra(RecordDetailActivity.EXTRA_CSV_PATH, item.file.getAbsolutePath());
                startActivity(intent);
            }

            @Override
            public void onDelete(CsvFileInfo item) {
                promptDeleteSingleFile(item);
            }
        });
        rvSignalLogs.setLayoutManager(new LinearLayoutManager(this));
        rvSignalLogs.setAdapter(adapter);
    }

    @Override
    protected void onResume() {
        super.onResume();
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        serverUrl = prefs.getString(KEY_SERVER_IP, "http://192.168.1.41:8000");
        updateServerTargetBadge();
        loadSignalFiles();
    }

    private void loadSignalFiles() {
        masterFileList.clear();
        File signalsDir = getExternalFilesDir("signals");

        if (signalsDir != null && signalsDir.exists()) {
            File[] files = signalsDir.listFiles((dir, name) -> name.endsWith(".csv"));
            if (files != null && files.length > 0) {
                // Urutkan berkas secara kronologis berdasarkan timestamp nama berkas (terbaru di paling atas)
                Arrays.sort(files, (f1, f2) -> f2.getName().compareTo(f1.getName()));

                for (File f : files) {
                    masterFileList.add(parseCsvInfo(f));
                }
            }
        }

        updateSubjectFilterDropdown();
        applyCurrentSubjectFilter();
    }

    private void updateSubjectFilterDropdown() {
        // Hitung frekuensi per subject ID
        Map<String, Integer> subjectCountMap = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (CsvFileInfo info : masterFileList) {
            String s = info.subject;
            if (s == null || s.trim().isEmpty()) s = "Subject";
            subjectCountMap.put(s, subjectCountMap.getOrDefault(s, 0) + 1);
        }

        subjectFilterKeys.clear();
        subjectFilterLabels.clear();

        // Opsi 1: Semua Subjek
        subjectFilterKeys.add("ALL");
        subjectFilterLabels.add(String.format(Locale.US, "🏷️ Semua Subjek (%d file)", masterFileList.size()));

        // Opsi berikutnya: Per Subjek ID yang terdata
        SubjectManager subMgr = SubjectManager.getInstance(this);
        for (Map.Entry<String, Integer> entry : subjectCountMap.entrySet()) {
            subjectFilterKeys.add(entry.getKey());
            SubjectProfile p = subMgr.getSubjectById(entry.getKey());
            String nameDisp = (p != null && p.name != null && !p.name.trim().isEmpty()) ? " (" + p.name.trim() + ")" : "";
            subjectFilterLabels.add(String.format(Locale.US, "👤 Subjek %s%s [%d file]", entry.getKey(), nameDisp, entry.getValue()));
        }

        ArrayAdapter<String> spinnerAdapter = new ArrayAdapter<String>(this,
                R.layout.item_spinner_selected, R.id.tvSpinnerSelected, subjectFilterLabels) {
            @NonNull
            @Override
            public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                View v = convertView;
                if (v == null) {
                    v = LayoutInflater.from(getContext()).inflate(R.layout.item_spinner_dropdown, parent, false);
                }
                TextView tv = v.findViewById(R.id.tvSpinnerDropdown);
                if (tv != null) {
                    tv.setText(getItem(position));
                }
                return v;
            }
        };

        spinnerSubjectFilter.setAdapter(spinnerAdapter);

        // Pertahankan posisi seleksi jika subjek masih ada dalam daftar
        int selectedIndex = 0;
        for (int i = 0; i < subjectFilterKeys.size(); i++) {
            if (subjectFilterKeys.get(i).equalsIgnoreCase(currentSelectedSubject)) {
                selectedIndex = i;
                break;
            }
        }
        currentSelectedSubject = subjectFilterKeys.get(selectedIndex);
        spinnerSubjectFilter.setSelection(selectedIndex, false);
    }

    private void applyCurrentSubjectFilter() {
        displayedFileList.clear();

        double totalFilteredBytes = 0;
        if ("ALL".equalsIgnoreCase(currentSelectedSubject)) {
            displayedFileList.addAll(masterFileList);
            for (CsvFileInfo info : displayedFileList) {
                totalFilteredBytes += info.file.length();
            }
            btnUploadAll.setText("📤 Kirim Semua ke PC");
            btnDeleteAll.setText("🗑️ Hapus Semua");
        } else {
            for (CsvFileInfo info : masterFileList) {
                if (info.subject.equalsIgnoreCase(currentSelectedSubject)) {
                    displayedFileList.add(info);
                    totalFilteredBytes += info.file.length();
                }
            }
            btnUploadAll.setText(String.format(Locale.US, "📤 Kirim %s (%d)", currentSelectedSubject, displayedFileList.size()));
            btnDeleteAll.setText(String.format(Locale.US, "🗑️ Hapus %s", currentSelectedSubject));
        }

        if (displayedFileList.isEmpty()) {
            if (masterFileList.isEmpty()) {
                showEmptyState("Belum Ada File Log Sinyal", "File CSV hasil akuisisi 42 detik akan otomatis tersimpan dan terdaftar di halaman ini.");
            } else {
                showEmptyState("Tidak Ada File untuk Subjek " + currentSelectedSubject, "Belum ada rekaman log sinyal untuk subjek ini.");
            }
            tvHistorySummary.setText("0 file");
            btnUploadAll.setEnabled(false);
            btnDeleteAll.setEnabled(false);
        } else {
            layoutEmptyState.setVisibility(View.GONE);
            rvSignalLogs.setVisibility(View.VISIBLE);
            btnUploadAll.setEnabled(true);
            btnDeleteAll.setEnabled(true);

            if ("ALL".equalsIgnoreCase(currentSelectedSubject)) {
                tvHistorySummary.setText(String.format(Locale.US, "%d file tersimpan • Total %.1f KB",
                        displayedFileList.size(), totalFilteredBytes / 1024.0));
            } else {
                tvHistorySummary.setText(String.format(Locale.US, "Subjek %s: %d file • Total %.1f KB",
                        currentSelectedSubject, displayedFileList.size(), totalFilteredBytes / 1024.0));
            }
        }

        adapter.notifyDataSetChanged();
    }

    private void showEmptyState(String title, String desc) {
        if (tvEmptyTitle != null) tvEmptyTitle.setText(title);
        if (tvEmptyDesc != null) tvEmptyDesc.setText(desc);
        layoutEmptyState.setVisibility(View.VISIBLE);
        rvSignalLogs.setVisibility(View.GONE);
    }

    private CsvFileInfo parseCsvInfo(File file) {
        String filename = file.getName();
        String subject = "Subject";
        String mode = "Baseline";
        String gender = "";
        int age = 0;
        double bmi = 0.0;
        String dateStr = new SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(new Date(file.lastModified()));

        // Ekstrak timestamp presisi dan metadata dari nama file: ppg_session_YYYYMMDD_HHMMSS_<Subject>_<Mode>.csv
        // parts[0]="ppg", parts[1]="session", parts[2]=YYYYMMDD, parts[3]=HHMMSS, parts[4]=Subject, parts[5]=Mode
        try {
            String nameNoExt = filename.replace(".csv", "");
            String[] parts = nameNoExt.split("_");
            if (parts.length >= 4 && parts[2].length() == 8 && parts[3].length() == 6) {
                SimpleDateFormat sdfName = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
                Date parsedDate = sdfName.parse(parts[2] + "_" + parts[3]);
                if (parsedDate != null) {
                    dateStr = new SimpleDateFormat("dd MMM yyyy, HH:mm:ss", Locale.getDefault()).format(parsedDate);
                }
            }
            if (parts.length >= 6) {
                mode = parts[parts.length - 1];
                StringBuilder sb = new StringBuilder();
                for (int p = 4; p < parts.length - 1; p++) {
                    if (sb.length() > 0) sb.append("_");
                    sb.append(parts[p]);
                }
                subject = sb.toString();
            } else if (parts.length == 5) {
                subject = parts[4];
                mode = "Baseline";
            } else if (parts.length == 4) {
                subject = "Subject";
                mode = "Baseline";
            }
        } catch (Exception ignored) {}

        // Baca isi file untuk hitung baris dan ekstrak metadata kolom jika tersedia
        int lines = 0;
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String headerLine = br.readLine();
            if (headerLine != null) {
                lines++;
                String[] headers = headerLine.split(",");
                int subCol = -1, genderCol = -1, ageCol = -1, bmiCol = -1;
                for (int i = 0; i < headers.length; i++) {
                    String h = headers[i].trim().toLowerCase(Locale.US);
                    if (h.equals("subject_id")) subCol = i;
                    else if (h.equals("gender")) genderCol = i;
                    else if (h.equals("age")) ageCol = i;
                    else if (h.equals("bmi")) bmiCol = i;
                }

                String firstDataLine = br.readLine();
                if (firstDataLine != null) {
                    lines++;
                    String[] cols = firstDataLine.split(",");
                    if (subCol != -1 && subCol < cols.length && !cols[subCol].trim().isEmpty()) {
                        subject = cols[subCol].trim();
                    }
                    if (genderCol != -1 && genderCol < cols.length) {
                        gender = cols[genderCol].trim();
                    }
                    if (ageCol != -1 && ageCol < cols.length) {
                        try { age = Integer.parseInt(cols[ageCol].trim()); } catch (Exception ignored) {}
                    }
                    if (bmiCol != -1 && bmiCol < cols.length) {
                        try { bmi = Double.parseDouble(cols[bmiCol].trim()); } catch (Exception ignored) {}
                    }
                    while (br.readLine() != null) {
                        lines++;
                    }
                }
            }
        } catch (Exception ignored) {}

        double sizeKb = file.length() / 1024.0;
        int rowCount = Math.max(0, lines - 1); // Kurangi header

        return new CsvFileInfo(file, filename, subject, mode, dateStr, sizeKb, rowCount, gender, age, bmi);
    }

    // --- AKSI PENGHAPUSAN FILE ---

    private void promptDeleteSingleFile(CsvFileInfo item) {
        new AlertDialog.Builder(this)
                .setTitle("🗑️ Hapus File CSV")
                .setMessage(String.format("Apakah Anda yakin ingin menghapus file ini dari HP?\n\n%s\n(%d baris sinyal)",
                        item.filename, item.rowCount))
                .setPositiveButton("Hapus", (dialog, which) -> {
                    if (item.file.delete()) {
                        Toast.makeText(this, "File dihapus", Toast.LENGTH_SHORT).show();
                        loadSignalFiles();
                    } else {
                        Toast.makeText(this, "Gagal menghapus file", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void promptDeleteFilteredFiles() {
        if (displayedFileList.isEmpty()) return;

        String scopeTitle = "ALL".equalsIgnoreCase(currentSelectedSubject)
                ? "⚠️ Hapus Seluruh File CSV?"
                : String.format("⚠️ Hapus File Subjek %s?", currentSelectedSubject);

        String scopeMsg = "ALL".equalsIgnoreCase(currentSelectedSubject)
                ? String.format("Tindakan ini akan menghapus permanen seluruh %d file log sinyal CSV dari penyimpanan HP.\n\nPastikan data yang dibutuhkan sudah terkirim ke PC.",
                displayedFileList.size())
                : String.format("Tindakan ini akan menghapus permanen %d file log sinyal milik Subjek %s dari penyimpanan HP.\n\nPastikan data yang dibutuhkan sudah terkirim ke PC.",
                displayedFileList.size(), currentSelectedSubject);

        new AlertDialog.Builder(this)
                .setTitle(scopeTitle)
                .setMessage(scopeMsg)
                .setPositiveButton("Hapus", (dialog, which) -> {
                    int deleted = 0;
                    List<CsvFileInfo> toDelete = new ArrayList<>(displayedFileList);
                    for (CsvFileInfo info : toDelete) {
                        if (info.file.delete()) deleted++;
                    }
                    Toast.makeText(this, String.format("%d file berhasil dihapus", deleted), Toast.LENGTH_SHORT).show();
                    loadSignalFiles();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    // --- AKSI PENGIRIMAN FILE KE PC ---

    private void updateServerTargetBadge() {
        if (tvServerTargetBadge != null) {
            tvServerTargetBadge.setText("🌐 Target PC: " + serverUrl.replace("http://", ""));
        }
    }

    private void showServerConfigDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Konfigurasi IP Server Laptop");

        final EditText input = new EditText(this);
        input.setText(serverUrl);
        input.setHint("http://192.168.1.41:8000");
        input.setPadding(40, 30, 40, 30);
        builder.setView(input);

        builder.setPositiveButton("Simpan", (dialog, which) -> {
            String newIp = input.getText().toString().trim();
            if (!newIp.isEmpty()) {
                if (!newIp.startsWith("http://") && !newIp.startsWith("https://")) {
                    newIp = "http://" + newIp;
                }
                if (!newIp.matches(".+:\\d+.*")) {
                    newIp = newIp + ":8000";
                }
                serverUrl = newIp;
                SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                prefs.edit().putString(KEY_SERVER_IP, serverUrl).apply();
                updateServerTargetBadge();
                Toast.makeText(this, "IP Server Diperbarui: " + serverUrl, Toast.LENGTH_SHORT).show();
            }
        });
        builder.setNegativeButton("Batal", null);
        builder.show();
    }

    private void showServerUnreachableDialog() {
        new AlertDialog.Builder(this)
                .setTitle("❌ Server PC Tidak Merespons")
                .setMessage(String.format(Locale.US,
                        "Aplikasi tidak dapat menghubungi server laptop/PC di:\n• %s (Wi-Fi)\n• http://127.0.0.1:8000 (USB ADB)\n\nPastikan:\n1. Server PC sedang aktif (jalankan skrip python scripts/server_receiver.py di PC).\n2. HP dan PC terhubung di jaringan Wi-Fi yang sama.\n3. Alamat IP laptop sudah sesuai.",
                        serverUrl))
                .setPositiveButton("⚙️ Atur IP Server", (dialog, which) -> showServerConfigDialog())
                .setNegativeButton("Tutup", null)
                .show();
    }

    private String findWorkingServerUrl() {
        String cleanServerUrl = serverUrl.replaceAll("/+$", "");
        String[] candidateUrls = {
                cleanServerUrl,
                "http://127.0.0.1:8000",
                "http://10.0.2.2:8000"
        };

        for (String base : candidateUrls) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(base + "/status");
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(2000);
                conn.setReadTimeout(2000);
                int code = conn.getResponseCode();
                if (code == 200) {
                    return base + "/upload";
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    private boolean sendFileToEndpoint(File file, String endpointUrl) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(endpointUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(12000);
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
            return (code >= 200 && code < 300);
        } catch (Exception e) {
            Log.w(TAG, "Gagal upload " + file.getName() + " ke " + endpointUrl + ": " + e.getMessage());
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private boolean sendFileToServer(File file) {
        String workingUrl = findWorkingServerUrl();
        if (workingUrl != null) {
            return sendFileToEndpoint(file, workingUrl);
        }
        return false;
    }

    private void uploadSingleFile(File file) {
        Toast.makeText(this, "Mengirim " + file.getName() + "...", Toast.LENGTH_SHORT).show();

        new Thread(() -> {
            boolean ok = sendFileToServer(file);
            mainHandler.post(() -> {
                if (ok) {
                    Toast.makeText(this, "✅ Berhasil dikirim ke PC: " + file.getName(), Toast.LENGTH_SHORT).show();
                } else {
                    showServerUnreachableDialog();
                }
            });
        }).start();
    }

    private void promptUploadFilteredFiles() {
        if (displayedFileList.isEmpty()) return;

        String scopeMsg = "ALL".equalsIgnoreCase(currentSelectedSubject)
                ? String.format("seluruh %d file CSV log sinyal", displayedFileList.size())
                : String.format("%d file CSV log sinyal milik Subjek %s", displayedFileList.size(), currentSelectedSubject);

        new AlertDialog.Builder(this)
                .setTitle("📤 Kirim ke PC")
                .setMessage(String.format("Kirim %s ke folder data_logs di PC sekarang?\n\nTarget Server PC:\n%s\n(Fallback: USB 127.0.0.1:8000)", scopeMsg, serverUrl))
                .setPositiveButton("Kirim Sekarang", (dialog, which) -> {
                    startBatchUpload(new ArrayList<>(displayedFileList));
                })
                .setNeutralButton("⚙️ Ganti IP", (dialog, which) -> showServerConfigDialog())
                .setNegativeButton("Batal", null)
                .show();
    }

    private void startBatchUpload(List<CsvFileInfo> targetUpload) {
        if (targetUpload.isEmpty()) return;

        ProgressDialog progressDialog = new ProgressDialog(this);
        progressDialog.setTitle("📤 Mengirim ke PC");
        progressDialog.setMessage("Memeriksa konektivitas server...");
        progressDialog.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progressDialog.setMax(targetUpload.size());
        progressDialog.setProgress(0);
        progressDialog.setCancelable(false);
        progressDialog.show();

        new Thread(() -> {
            String workingUrl = findWorkingServerUrl();
            if (workingUrl == null) {
                mainHandler.post(() -> {
                    if (progressDialog.isShowing()) progressDialog.dismiss();
                    showServerUnreachableDialog();
                });
                return;
            }

            int successCount = 0;
            for (int i = 0; i < targetUpload.size(); i++) {
                final int currentIndex = i + 1;
                final CsvFileInfo info = targetUpload.get(i);

                mainHandler.post(() -> {
                    progressDialog.setProgress(currentIndex);
                    progressDialog.setMessage(String.format(Locale.US, "Mengirim (%d/%d):\n%s",
                            currentIndex, targetUpload.size(), info.filename));
                });

                if (sendFileToEndpoint(info.file, workingUrl)) {
                    successCount++;
                }
            }

            final int finalSuccess = successCount;
            mainHandler.post(() -> {
                if (progressDialog.isShowing()) progressDialog.dismiss();
                new AlertDialog.Builder(this)
                        .setTitle(finalSuccess == targetUpload.size() ? "✅ Pengiriman Berhasil" : "⚠️ Pengiriman Sebagian")
                        .setMessage(String.format(Locale.US,
                                "Selesai: %d dari %d file CSV berhasil disimpan ke PC.\n\nEndpoint: %s\nFolder: data_logs/",
                                finalSuccess, targetUpload.size(), workingUrl))
                        .setPositiveButton("OK", null)
                        .show();
            });
        }).start();
    }

    // --- DETAIL & STATISTIK FILE DIALOG ---

    private void showFileDetailsDialog(CsvFileInfo item) {
        // Parse cepat untuk statistik denyut & BPM
        int validBeats = 0;
        int totalBeats = 0;
        double sumBpm = 0;
        int bpmCount = 0;

        try (BufferedReader br = new BufferedReader(new FileReader(item.file))) {
            String headerLine = br.readLine();
            if (headerLine != null) {
                String[] headers = headerLine.split(",");
                int isBeatCol = -1, isQcPassCol = -1, bpmCol = -1;
                for (int i = 0; i < headers.length; i++) {
                    String h = headers[i].trim();
                    if (h.equals("is_beat")) isBeatCol = i;
                    if (h.equals("is_qc_pass")) isQcPassCol = i;
                    if (h.equals("bpm")) bpmCol = i;
                }

                String line;
                while ((line = br.readLine()) != null) {
                    String[] cols = line.split(",");
                    if (isBeatCol != -1 && isBeatCol < cols.length && cols[isBeatCol].trim().equals("1")) {
                        totalBeats++;
                        if (isQcPassCol != -1 && isQcPassCol < cols.length && cols[isQcPassCol].trim().equals("1")) {
                            validBeats++;
                        }
                    }
                    if (bpmCol != -1 && bpmCol < cols.length) {
                        try {
                            double b = Double.parseDouble(cols[bpmCol].trim());
                            if (b > 40 && b < 180) {
                                sumBpm += b;
                                bpmCount++;
                            }
                        } catch (NumberFormatException ignored) {}
                    }
                }
            }
        } catch (Exception ignored) {}

        double avgBpm = bpmCount > 0 ? (sumBpm / bpmCount) : 0;
        double durationSec = item.rowCount / 27.0; // Fs empiris 27 FPS
        int qcPct = totalBeats > 0 ? Math.round((float) validBeats / totalBeats * 100) : 100;

        String demoDetails = "";
        if (item.age > 0 || item.bmi > 0) {
            demoDetails = String.format(Locale.US,
                    "• Profil: %s, %d tahun (BMI: %.1f)\n",
                    "Female".equalsIgnoreCase(item.gender) ? "Wanita" : "Pria", item.age, item.bmi);
        }

        String msg = String.format(Locale.US,
                "📄 File: %s\n\n" +
                "• Subjek: %s\n" +
                "%s" +
                "• Mode: %s\n" +
                "• Tanggal: %s\n" +
                "• Ukuran: %.1f KB (%d baris frame)\n" +
                "• Durasi: %.1f detik (pada 27 FPS)\n" +
                "• Rata-rata BPM: %.1f BPM ❤️\n" +
                "• Valid Beats: %d / %d (QC: %d%%)\n\n" +
                "Lokasi di HP:\n%s",
                item.filename, item.subject, demoDetails, item.mode, item.formattedDate,
                item.sizeKb, item.rowCount, durationSec, avgBpm,
                validBeats, totalBeats, qcPct,
                item.file.getAbsolutePath());

        new AlertDialog.Builder(this)
                .setTitle("📊 Ringkasan Data Sinyal")
                .setMessage(msg)
                .setPositiveButton("Tutup", null)
                .setNeutralButton("Kirim ke PC", (dialog, which) -> uploadSingleFile(item.file))
                .show();
    }

    // --- RECYCLERVIEW ADAPTER ---

    public static class LogAdapter extends RecyclerView.Adapter<LogAdapter.ViewHolder> {

        public interface OnItemActionListener {
            void onUpload(CsvFileInfo item);
            void onPreview(CsvFileInfo item);
            void onDelete(CsvFileInfo item);
        }

        private final List<CsvFileInfo> list;
        private final OnItemActionListener listener;

        public LogAdapter(List<CsvFileInfo> list, OnItemActionListener listener) {
            this.list = list;
            this.listener = listener;
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_signal_log, parent, false);
            return new ViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder h, int pos) {
            CsvFileInfo item = list.get(pos);
            String demoInfo = "";
            if (item.age > 0 && item.bmi > 0) {
                demoInfo = String.format(Locale.US, " (%s, %d th, BMI: %.1f)",
                        "Female".equalsIgnoreCase(item.gender) ? "Wanita" : "Pria", item.age, item.bmi);
            }
            h.tvItemSubjectMode.setText(String.format("👤 Subjek: %s%s | %s", item.subject, demoInfo, item.mode));
            h.tvItemSizeRows.setText(String.format(Locale.US, "%.1f KB • %d baris", item.sizeKb, item.rowCount));
            h.tvItemFilename.setText(item.filename);
            h.tvItemDate.setText("📅 " + item.formattedDate);

            h.btnItemUpload.setOnClickListener(v -> listener.onUpload(item));
            h.btnItemPreview.setOnClickListener(v -> listener.onPreview(item));
            h.btnItemDelete.setOnClickListener(v -> listener.onDelete(item));
        }

        @Override
        public int getItemCount() {
            return list.size();
        }

        public static class ViewHolder extends RecyclerView.ViewHolder {
            final TextView tvItemSubjectMode;
            final TextView tvItemSizeRows;
            final TextView tvItemFilename;
            final TextView tvItemDate;
            final MaterialButton btnItemDelete;
            final MaterialButton btnItemPreview;
            final MaterialButton btnItemUpload;

            public ViewHolder(@NonNull View v) {
                super(v);
                tvItemSubjectMode = v.findViewById(R.id.tvItemSubjectMode);
                tvItemSizeRows = v.findViewById(R.id.tvItemSizeRows);
                tvItemFilename = v.findViewById(R.id.tvItemFilename);
                tvItemDate = v.findViewById(R.id.tvItemDate);
                btnItemDelete = v.findViewById(R.id.btnItemDelete);
                btnItemPreview = v.findViewById(R.id.btnItemPreview);
                btnItemUpload = v.findViewById(R.id.btnItemUpload);
            }
        }
    }
}

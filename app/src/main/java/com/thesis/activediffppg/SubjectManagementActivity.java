package com.thesis.activediffppg;

import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Activity untuk Pendaftaran dan Manajemen Profil Subjek Riset.
 * Memungkinkan penambahan subjek baru, pembaruan data pasien, pemilihan subjek aktif,
 * dan penghapusan subjek terdaftar.
 */
public class SubjectManagementActivity extends AppCompatActivity {

    public static final String EXTRA_ONBOARDING = "EXTRA_ONBOARDING";

    private MaterialButton btnBack;
    private TextView tvHeaderSubtitle;

    // Form Input
    private TextView tvFormTitle, tvFormSubtitle;
    private EditText etInputSubjectId, etInputSubjectName;
    private RadioGroup rgInputGender;
    private RadioButton rbInputMale, rbInputFemale;
    private EditText etInputAge, etInputHeight, etInputWeight;
    private TextView tvInputBmiBadge;
    private EditText etInputNotes;
    private MaterialButton btnSaveSubject, btnCancelEdit;

    // List & Stats
    private TextView tvRegisteredSectionTitle, tvRegisteredCountBadge, tvEmptySubjects;
    private RecyclerView rvSubjects;

    private SubjectManager subjectManager;
    private SubjectAdapter adapter;
    private final List<SubjectProfile> displayedSubjects = new ArrayList<>();

    private boolean isEditMode = false;
    private String editingSubjectId = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_subject_management);

        subjectManager = SubjectManager.getInstance(this);

        initViews();
        setupListeners();
        setupRecyclerView();
        resetFormToDefault();
        loadSubjectList();

        boolean isOnboarding = getIntent().getBooleanExtra("EXTRA_ONBOARDING", false);
        if (isOnboarding && !subjectManager.hasSubjects()) {
            new AlertDialog.Builder(this)
                    .setTitle("👋 Selamat Datang di ActiveDiffPPG!")
                    .setMessage("Untuk memulai sistem monitoring kesehatan dan estimasi tekanan darah (AD-cPPG), silakan daftarkan profil Anda terlebih dahulu.")
                    .setPositiveButton("Mulai Input Profil", null)
                    .setCancelable(false)
                    .show();
        }
    }

    private void initViews() {
        btnBack = findViewById(R.id.btnBack);
        tvHeaderSubtitle = findViewById(R.id.tvHeaderSubtitle);

        tvFormTitle = findViewById(R.id.tvFormTitle);
        tvFormSubtitle = findViewById(R.id.tvFormSubtitle);
        etInputSubjectId = findViewById(R.id.etInputSubjectId);
        etInputSubjectName = findViewById(R.id.etInputSubjectName);
        rgInputGender = findViewById(R.id.rgInputGender);
        rbInputMale = findViewById(R.id.rbInputMale);
        rbInputFemale = findViewById(R.id.rbInputFemale);
        etInputAge = findViewById(R.id.etInputAge);
        etInputHeight = findViewById(R.id.etInputHeight);
        etInputWeight = findViewById(R.id.etInputWeight);
        tvInputBmiBadge = findViewById(R.id.tvInputBmiBadge);
        etInputNotes = findViewById(R.id.etInputNotes);
        btnSaveSubject = findViewById(R.id.btnSaveSubject);
        btnCancelEdit = findViewById(R.id.btnCancelEdit);

        tvRegisteredSectionTitle = findViewById(R.id.tvRegisteredSectionTitle);
        tvRegisteredCountBadge = findViewById(R.id.tvRegisteredCountBadge);
        tvEmptySubjects = findViewById(R.id.tvEmptySubjects);
        rvSubjects = findViewById(R.id.rvSubjects);
    }

    private void setupListeners() {
        btnBack.setOnClickListener(v -> {
            if (!subjectManager.hasSubjects()) {
                Toast.makeText(this, "Silakan daftarkan minimal 1 profil subjek terlebih dahulu untuk memulai aplikasi.", Toast.LENGTH_LONG).show();
                return;
            }
            setResult(RESULT_OK);
            finish();
        });

        // Watcher live BMI calculation
        TextWatcher bmiWatcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateLiveBmiPreview();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        };
        etInputHeight.addTextChangedListener(bmiWatcher);
        etInputWeight.addTextChangedListener(bmiWatcher);

        btnSaveSubject.setOnClickListener(v -> saveSubjectData());

        btnCancelEdit.setOnClickListener(v -> resetFormToDefault());
    }

    private void setupRecyclerView() {
        adapter = new SubjectAdapter(displayedSubjects, new SubjectAdapter.OnSubjectActionListener() {
            @Override
            public void onSelect(SubjectProfile profile) {
                subjectManager.setActiveSubjectId(profile.id);
                Toast.makeText(SubjectManagementActivity.this, "Subjek Aktif: " + profile.id + " (" + profile.name + ")", Toast.LENGTH_SHORT).show();
                setResult(RESULT_OK);
                finish();
            }

            @Override
            public void onEdit(SubjectProfile profile) {
                populateFormForEdit(profile);
            }

            @Override
            public void onDelete(SubjectProfile profile) {
                promptDeleteSubject(profile);
            }
        });

        rvSubjects.setLayoutManager(new LinearLayoutManager(this));
        rvSubjects.setAdapter(adapter);
    }

    private void loadSubjectList() {
        displayedSubjects.clear();
        displayedSubjects.addAll(subjectManager.getAllSubjects());

        if (displayedSubjects.isEmpty()) {
            tvEmptySubjects.setVisibility(View.VISIBLE);
            rvSubjects.setVisibility(View.GONE);
        } else {
            tvEmptySubjects.setVisibility(View.GONE);
            rvSubjects.setVisibility(View.VISIBLE);
        }

        tvRegisteredCountBadge.setText(String.format(Locale.US, "%d Subjek", displayedSubjects.size()));
        tvHeaderSubtitle.setText(String.format(Locale.US, "%d Subjek Terdaftar di Database", displayedSubjects.size()));
        adapter.notifyDataSetChanged();
    }

    private void updateLiveBmiPreview() {
        try {
            String hStr = etInputHeight.getText().toString().trim();
            String wStr = etInputWeight.getText().toString().trim();
            if (hStr.isEmpty() || wStr.isEmpty()) {
                tvInputBmiBadge.setText("BMI: --");
                tvInputBmiBadge.setTextColor(Color.parseColor("#94A3B8"));
                return;
            }
            double h = Double.parseDouble(hStr);
            double w = Double.parseDouble(wStr);
            if (h <= 0 || w <= 0) {
                tvInputBmiBadge.setText("BMI: --");
                tvInputBmiBadge.setTextColor(Color.parseColor("#94A3B8"));
                return;
            }
            double hM = h / 100.0;
            double bmi = w / (hM * hM);

            String cat;
            int col;
            if (bmi < 18.5) {
                cat = "Kurus";
                col = Color.parseColor("#F59E0B");
            } else if (bmi < 25.0) {
                cat = "Normal";
                col = Color.parseColor("#10B981");
            } else if (bmi < 30.0) {
                cat = "Gemuk";
                col = Color.parseColor("#F59E0B");
            } else {
                cat = "Obesitas";
                col = Color.parseColor("#EF4444");
            }
            tvInputBmiBadge.setText(String.format(Locale.US, "%.1f (%s)", bmi, cat));
            tvInputBmiBadge.setTextColor(col);
        } catch (Exception e) {
            tvInputBmiBadge.setText("BMI: --");
            tvInputBmiBadge.setTextColor(Color.parseColor("#94A3B8"));
        }
    }

    private void resetFormToDefault() {
        isEditMode = false;
        editingSubjectId = null;

        tvFormTitle.setText("➕ Daftarkan Subjek Baru");
        tvFormSubtitle.setText("Parameter demografi & antropometri akan tersimpan otomatis.");
        etInputSubjectId.setEnabled(true);
        etInputSubjectId.setText(subjectManager.generateNextSubjectId());
        etInputSubjectName.setText("");
        rbInputMale.setChecked(true);
        etInputAge.setText("24");
        etInputHeight.setText("170");
        etInputWeight.setText("65");
        etInputNotes.setText("");
        btnSaveSubject.setText("💾 Simpan Profil Subjek");
        btnCancelEdit.setVisibility(View.GONE);

        updateLiveBmiPreview();
    }

    private void populateFormForEdit(SubjectProfile profile) {
        if (profile == null) return;
        isEditMode = true;
        editingSubjectId = profile.id;

        tvFormTitle.setText("✏️ Edit Data Subjek " + profile.id);
        tvFormSubtitle.setText("Perbarui parameter pasien lalu tekan 'Perbarui Profil'.");
        etInputSubjectId.setEnabled(false);
        etInputSubjectId.setText(profile.id);
        etInputSubjectName.setText(profile.name);

        if ("Female".equalsIgnoreCase(profile.gender)) {
            rbInputFemale.setChecked(true);
        } else {
            rbInputMale.setChecked(true);
        }

        etInputAge.setText(String.valueOf(profile.age));
        etInputHeight.setText(String.valueOf((int) profile.heightCm));
        etInputWeight.setText(String.valueOf((int) profile.weightKg));
        etInputNotes.setText(profile.notes);

        btnSaveSubject.setText("💾 Perbarui Profil Subjek");
        btnCancelEdit.setVisibility(View.VISIBLE);

        updateLiveBmiPreview();
    }

    private void saveSubjectData() {
        String id = etInputSubjectId.getText().toString().trim().toUpperCase(Locale.US);
        if (id.isEmpty()) {
            Toast.makeText(this, "ID Subjek tidak boleh kosong!", Toast.LENGTH_SHORT).show();
            etInputSubjectId.requestFocus();
            return;
        }

        String name = etInputSubjectName.getText().toString().trim();
        String gender = rbInputFemale.isChecked() ? "Female" : "Male";

        int age = 24;
        try {
            age = Integer.parseInt(etInputAge.getText().toString().trim());
        } catch (Exception ignored) {}

        double height = 170.0;
        try {
            height = Double.parseDouble(etInputHeight.getText().toString().trim());
        } catch (Exception ignored) {}

        double weight = 65.0;
        try {
            weight = Double.parseDouble(etInputWeight.getText().toString().trim());
        } catch (Exception ignored) {}

        String notes = etInputNotes.getText().toString().trim();

        SubjectProfile profile = new SubjectProfile(id, name, gender, age, height, weight, notes);
        boolean success = subjectManager.saveSubject(profile);

        if (success) {
            Toast.makeText(this, (isEditMode ? "Pembaruan" : "Pendaftaran") + " Subjek " + id + " Berhasil Disimpan!", Toast.LENGTH_SHORT).show();
            subjectManager.setActiveSubjectId(id);

            if (getIntent().getBooleanExtra("EXTRA_ONBOARDING", false)) {
                setResult(RESULT_OK);
                finish();
                return;
            }

            resetFormToDefault();
            loadSubjectList();
        } else {
            Toast.makeText(this, "Gagal menyimpan data subjek", Toast.LENGTH_SHORT).show();
        }
    }

    private void promptDeleteSubject(SubjectProfile profile) {
        new AlertDialog.Builder(this)
                .setTitle("🗑️ Hapus Subjek " + profile.id + "?")
                .setMessage(String.format(Locale.US,
                        "Apakah Anda yakin ingin menghapus data profil %s (%s)?\n\nCatatan: File CSV riwayat rekaman yang telah tersimpan tidak akan terhapus.",
                        profile.id, profile.name))
                .setPositiveButton("Hapus", (dialog, which) -> {
                    subjectManager.deleteSubject(profile.id);
                    Toast.makeText(this, "Subjek " + profile.id + " berhasil dihapus", Toast.LENGTH_SHORT).show();
                    if (isEditMode && profile.id.equalsIgnoreCase(editingSubjectId)) {
                        resetFormToDefault();
                    }
                    loadSubjectList();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    // --- ADAPTER RECYCLERVIEW SUBJEK ---
    public static class SubjectAdapter extends RecyclerView.Adapter<SubjectAdapter.ViewHolder> {

        public interface OnSubjectActionListener {
            void onSelect(SubjectProfile profile);
            void onEdit(SubjectProfile profile);
            void onDelete(SubjectProfile profile);
        }

        private final List<SubjectProfile> list;
        private final OnSubjectActionListener listener;

        public SubjectAdapter(List<SubjectProfile> list, OnSubjectActionListener listener) {
            this.list = list;
            this.listener = listener;
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_subject_card, parent, false);
            return new ViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            SubjectProfile p = list.get(position);
            holder.tvSubjectIdBadge.setText(p.id);
            holder.tvSubjectName.setText((p.name != null && !p.name.isEmpty()) ? p.name : "Subjek " + p.id);
            holder.tvSubjectSpecs.setText(p.getDetailedSpecs());

            holder.tvSubjectBmiBadge.setText(String.format(Locale.US, "BMI: %.1f (%s)", p.getBmi(), p.getBmiCategory()));
            try {
                holder.tvSubjectBmiBadge.setTextColor(Color.parseColor(p.getBmiColorHex()));
            } catch (Exception ignored) {}

            if (p.notes != null && !p.notes.isEmpty()) {
                holder.tvSubjectNotes.setVisibility(View.VISIBLE);
                holder.tvSubjectNotes.setText("Catatan: " + p.notes);
            } else {
                holder.tvSubjectNotes.setVisibility(View.GONE);
            }

            // Indikator Subjek Aktif
            String activeId = SubjectManager.getInstance(holder.itemView.getContext()).getActiveSubjectId();
            if (p.id.equalsIgnoreCase(activeId)) {
                holder.tvActiveBadge.setVisibility(View.VISIBLE);
                holder.btnSelectSubject.setText("✓ Sedang Aktif");
                holder.btnSelectSubject.setEnabled(false);
                holder.btnSelectSubject.setBackgroundColor(Color.parseColor("#064E3B"));
            } else {
                holder.tvActiveBadge.setVisibility(View.GONE);
                holder.btnSelectSubject.setText("✓ Pilih Subjek Ini");
                holder.btnSelectSubject.setEnabled(true);
                holder.btnSelectSubject.setBackgroundColor(Color.parseColor("#0D9488"));
            }

            holder.btnSelectSubject.setOnClickListener(v -> {
                if (listener != null) listener.onSelect(p);
            });
            holder.btnEditSubject.setOnClickListener(v -> {
                if (listener != null) listener.onEdit(p);
            });
            if (holder.btnViewHealthTrend != null) {
                holder.btnViewHealthTrend.setOnClickListener(v -> {
                    Intent intent = new Intent(v.getContext(), SubjectHealthDashboardActivity.class);
                    intent.putExtra(SubjectHealthDashboardActivity.EXTRA_SUBJECT_ID, p.id);
                    v.getContext().startActivity(intent);
                });
            }
            holder.btnDeleteSubject.setOnClickListener(v -> {
                if (listener != null) listener.onDelete(p);
            });
        }

        @Override
        public int getItemCount() {
            return list.size();
        }

        public static class ViewHolder extends RecyclerView.ViewHolder {
            final TextView tvSubjectIdBadge, tvSubjectName, tvActiveBadge;
            final TextView tvSubjectSpecs, tvSubjectBmiBadge, tvSubjectNotes;
            final MaterialButton btnSelectSubject, btnEditSubject, btnViewHealthTrend, btnDeleteSubject;

            public ViewHolder(@NonNull View itemView) {
                super(itemView);
                tvSubjectIdBadge = itemView.findViewById(R.id.tvSubjectIdBadge);
                tvSubjectName = itemView.findViewById(R.id.tvSubjectName);
                tvActiveBadge = itemView.findViewById(R.id.tvActiveBadge);
                tvSubjectSpecs = itemView.findViewById(R.id.tvSubjectSpecs);
                tvSubjectBmiBadge = itemView.findViewById(R.id.tvSubjectBmiBadge);
                tvSubjectNotes = itemView.findViewById(R.id.tvSubjectNotes);
                btnSelectSubject = itemView.findViewById(R.id.btnSelectSubject);
                btnEditSubject = itemView.findViewById(R.id.btnEditSubject);
                btnViewHealthTrend = itemView.findViewById(R.id.btnViewHealthTrend);
                btnDeleteSubject = itemView.findViewById(R.id.btnDeleteSubject);
            }
        }
    }
}

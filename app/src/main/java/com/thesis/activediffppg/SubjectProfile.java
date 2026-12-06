package com.thesis.activediffppg;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.Serializable;
import java.util.Locale;

/**
 * Model Data Profil Subjek & Parameter Demografi/Antropometri.
 */
public class SubjectProfile implements Serializable {
    public String id;          // Contoh: "S01", "S02"
    public String name;        // Contoh: "Khalifatur Rauf", "Subjek Uji 2"
    public String gender;      // "Male" atau "Female"
    public int age;            // Usia (tahun), contoh: 24
    public double heightCm;    // Tinggi badan (cm), contoh: 170.0
    public double weightKg;    // Berat badan (kg), contoh: 65.0
    public String notes;       // Catatan klinis/eksperimental (opsional)
    public double baselineSbp; // SBP acuan istirahat (mmHg) untuk deteksi delta BP
    public double baselineDbp; // DBP acuan istirahat (mmHg) untuk deteksi delta BP
    public long createdAt;     // Timestamp pendaftaran

    public SubjectProfile() {
        this.id = "S01";
        this.name = "Subjek 1";
        this.gender = "Male";
        this.age = 24;
        this.heightCm = 170.0;
        this.weightKg = 65.0;
        this.notes = "Subjek Riset Default";
        this.baselineSbp = 0.0;
        this.baselineDbp = 0.0;
        this.createdAt = System.currentTimeMillis();
    }

    public SubjectProfile(String id, String name, String gender, int age, double heightCm, double weightKg, String notes) {
        this.id = (id != null && !id.trim().isEmpty()) ? id.trim().toUpperCase(Locale.US) : "S01";
        this.name = (name != null) ? name.trim() : "";
        this.gender = (gender != null && ("Female".equalsIgnoreCase(gender) || "Wanita".equalsIgnoreCase(gender))) ? "Female" : "Male";
        this.age = (age > 0) ? age : 24;
        this.heightCm = (heightCm > 0) ? heightCm : 170.0;
        this.weightKg = (weightKg > 0) ? weightKg : 65.0;
        this.notes = (notes != null) ? notes.trim() : "";
        this.baselineSbp = 0.0;
        this.baselineDbp = 0.0;
        this.createdAt = System.currentTimeMillis();
    }

    public double getBmi() {
        if (heightCm <= 0) return 0.0;
        double hM = heightCm / 100.0;
        return weightKg / (hM * hM);
    }

    public String getBmiCategory() {
        double bmi = getBmi();
        if (bmi <= 0) return "--";
        if (bmi < 18.5) return "Kurus";
        if (bmi < 25.0) return "Normal";
        if (bmi < 30.0) return "Gemuk";
        return "Obesitas";
    }

    public String getBmiColorHex() {
        double bmi = getBmi();
        if (bmi <= 0) return "#94A3B8";
        if (bmi < 18.5) return "#F59E0B";
        if (bmi < 25.0) return "#10B981";
        if (bmi < 30.0) return "#F59E0B";
        return "#EF4444";
    }

    public String getGenderDisplay() {
        return "Female".equalsIgnoreCase(gender) ? "Wanita" : "Pria";
    }

    public String getDropdownSummary() {
        String dispName = (name != null && !name.trim().isEmpty()) ? " - " + name : "";
        return String.format(Locale.US, "👤 %s%s (%s, %d th)", id, dispName, getGenderDisplay(), age);
    }

    public String getDetailedSpecs() {
        return String.format(Locale.US, "%s • %d thn • %s cm • %s kg • BMI %.1f (%s)",
                getGenderDisplay(), age,
                stripTrailingZero(heightCm), stripTrailingZero(weightKg),
                getBmi(), getBmiCategory());
    }

    public static String stripTrailingZero(double val) {
        if (val == (long) val) return String.format(Locale.US, "%d", (long) val);
        return String.format(Locale.US, "%.1f", val);
    }

    public void updateBaseline(double sbp, double dbp) {
        this.baselineSbp = sbp;
        this.baselineDbp = dbp;
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("id", id);
            obj.put("name", name);
            obj.put("gender", gender);
            obj.put("age", age);
            obj.put("heightCm", heightCm);
            obj.put("weightKg", weightKg);
            obj.put("notes", notes);
            obj.put("baselineSbp", baselineSbp);
            obj.put("baselineDbp", baselineDbp);
            obj.put("createdAt", createdAt);
        } catch (JSONException ignored) {}
        return obj;
    }

    public static SubjectProfile fromJson(JSONObject obj) {
        if (obj == null) return null;
        SubjectProfile p = new SubjectProfile();
        p.id = obj.optString("id", "S01").toUpperCase(Locale.US);
        p.name = obj.optString("name", "");
        p.gender = obj.optString("gender", "Male");
        p.age = obj.optInt("age", 24);
        p.heightCm = obj.optDouble("heightCm", 170.0);
        p.weightKg = obj.optDouble("weightKg", 65.0);
        p.notes = obj.optString("notes", "");
        p.baselineSbp = obj.optDouble("baselineSbp", 0.0);
        p.baselineDbp = obj.optDouble("baselineDbp", 0.0);
        p.createdAt = obj.optLong("createdAt", System.currentTimeMillis());
        return p;
    }
}

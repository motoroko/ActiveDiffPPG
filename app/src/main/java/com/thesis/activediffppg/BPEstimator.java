package com.thesis.activediffppg;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * BPEstimator - On-Device ML Inference Engine untuk Estimasi Tekanan Darah.
 * Mengeksekusi Coupled Dual-Pipeline Ridge Regression (29 Fitur Baku Bebas Leakage):
 * - 23 Fitur Morfologi Denyut cPPG (termasuk Area_Ratio & HR_bpm)
 * - 6 Fitur Demografi & Antropometri (Age, Gender_Binary, Height_cm, Weight_kg, BMI, Age_BMI)
 * - StandardScaler Normalization (29 Dimensi)
 * - Coupled Hemodynamics Enforcement (PP >= 20.0 mmHg, MAP = DBP + 1/3 PP)
 * - ACC/AHA 2017 Clinical Categorization & Pelacakan Delta BP Relatif (ΔBP)
 */
public class BPEstimator {

    private static final String TAG = "BPEstimator";
    private static final String MODEL_ASSET_FILE = "best_pipeline_29features.json";

    private static BPEstimator instance;
    private boolean isModelLoaded = false;
    private String loadError = "";
    private String modelArchitecture = "Ridge_Regression_Coupled";
    private int totalFeatures = 29;

    // StandardScaler parameters
    private double[] scalerMean;
    private double[] scalerScale;

    // SBP Ridge Pipeline Parameters
    private double sbpIntercept;
    private double[] sbpCoefficients;
    private double[] sbpBoundsLow;
    private double[] sbpBoundsHigh;

    // DBP Ridge Pipeline Parameters
    private double dbpIntercept;
    private double[] dbpCoefficients;
    private double[] dbpBoundsLow;
    private double[] dbpBoundsHigh;

    public static class BPResult {
        public final double sbp;
        public final double dbp;
        public final double map;
        public final double pp;
        public final double deltaSbp;
        public final double deltaDbp;
        public final String category;
        public final String categoryColorHex;
        public final int validBeats;
        public final double bpm;
        public final boolean isValid;
        public final String errorMessage;

        public BPResult(double sbp, double dbp, double map, double pp,
                        double deltaSbp, double deltaDbp,
                        String category, String categoryColorHex,
                        int validBeats, double bpm) {
            this.sbp = sbp;
            this.dbp = dbp;
            this.map = map;
            this.pp = pp;
            this.deltaSbp = deltaSbp;
            this.deltaDbp = deltaDbp;
            this.category = category;
            this.categoryColorHex = categoryColorHex;
            this.validBeats = validBeats;
            this.bpm = bpm;
            this.isValid = true;
            this.errorMessage = "";
        }

        public BPResult(String errorMessage) {
            this.sbp = 0;
            this.dbp = 0;
            this.map = 0;
            this.pp = 0;
            this.deltaSbp = 0;
            this.deltaDbp = 0;
            this.category = "Invalid";
            this.categoryColorHex = "#64748B";
            this.validBeats = 0;
            this.bpm = 0;
            this.isValid = false;
            this.errorMessage = errorMessage;
        }

        public String getBpDisplay() {
            return String.format(Locale.US, "%.0f / %.0f", sbp, dbp);
        }

        public String getFullSummary() {
            return String.format(Locale.US,
                    "BP: %.0f / %.0f mmHg (%s)\nMAP: %.0f mmHg • PP: %.0f mmHg\nHR: %.0f BPM • Beats: %d Clean",
                    sbp, dbp, category, map, pp, bpm, validBeats);
        }
    }

    public static synchronized BPEstimator getInstance(Context context) {
        if (instance == null) {
            instance = new BPEstimator(context.getApplicationContext());
        }
        return instance;
    }

    private BPEstimator(Context context) {
        loadModel(context);
    }

    private void loadModel(Context context) {
        try {
            InputStream is = context.getAssets().open(MODEL_ASSET_FILE);
            int size = is.available();
            byte[] buffer = new byte[size];
            int readBytes = is.read(buffer);
            is.close();

            String jsonStr = new String(buffer, 0, readBytes, StandardCharsets.UTF_8);
            JSONObject root = new JSONObject(jsonStr);

            if (root.has("metadata")) {
                JSONObject meta = root.getJSONObject("metadata");
                modelArchitecture = meta.optString("model_architecture", "Ridge_Regression_Coupled");
            }

            JSONArray featArr = root.optJSONArray("features");
            if (featArr != null) {
                totalFeatures = featArr.length();
            } else {
                totalFeatures = 29;
            }

            String[] featureNames = new String[totalFeatures];
            for (int i = 0; i < totalFeatures; i++) {
                featureNames[i] = (featArr != null) ? featArr.optString(i, "") : "";
            }

            // Pemuatan StandardScaler Parameter
            JSONArray meanArr = root.optJSONArray("scaler_mean");
            JSONArray scaleArr = root.optJSONArray("scaler_scale");
            scalerMean = new double[totalFeatures];
            scalerScale = new double[totalFeatures];
            for (int i = 0; i < totalFeatures; i++) {
                scalerMean[i] = (meanArr != null) ? meanArr.optDouble(i, 0.0) : 0.0;
                scalerScale[i] = (scaleArr != null) ? scaleArr.optDouble(i, 1.0) : 1.0;
            }

            // 1. Parsing SBP Ridge Pipeline
            JSONObject sbpObj = root.getJSONObject("sbp_pipeline");
            sbpIntercept = sbpObj.optDouble("intercept", 142.1162);
            JSONArray sbpCoefArr = sbpObj.optJSONArray("coefficients");
            sbpCoefficients = new double[totalFeatures];
            if (sbpCoefArr != null) {
                for (int i = 0; i < totalFeatures; i++) {
                    sbpCoefficients[i] = sbpCoefArr.optDouble(i, 0.0);
                }
            }

            JSONObject sbpBoundsObj = sbpObj.optJSONObject("outlier_bounds");
            sbpBoundsLow = new double[totalFeatures];
            sbpBoundsHigh = new double[totalFeatures];
            for (int i = 0; i < totalFeatures; i++) {
                String feat = featureNames[i];
                if (sbpBoundsObj != null && sbpBoundsObj.has(feat)) {
                    JSONObject b = sbpBoundsObj.getJSONObject(feat);
                    sbpBoundsLow[i] = b.optDouble("low", -1e9);
                    sbpBoundsHigh[i] = b.optDouble("high", 1e9);
                } else {
                    sbpBoundsLow[i] = -1e9;
                    sbpBoundsHigh[i] = 1e9;
                }
            }

            // 2. Parsing DBP Ridge Pipeline
            JSONObject dbpObj = root.getJSONObject("dbp_pipeline");
            dbpIntercept = dbpObj.optDouble("intercept", 77.3278);
            JSONArray dbpCoefArr = dbpObj.optJSONArray("coefficients");
            dbpCoefficients = new double[totalFeatures];
            if (dbpCoefArr != null) {
                for (int i = 0; i < totalFeatures; i++) {
                    dbpCoefficients[i] = dbpCoefArr.optDouble(i, 0.0);
                }
            }

            JSONObject dbpBoundsObj = dbpObj.optJSONObject("outlier_bounds");
            dbpBoundsLow = new double[totalFeatures];
            dbpBoundsHigh = new double[totalFeatures];
            for (int i = 0; i < totalFeatures; i++) {
                String feat = featureNames[i];
                if (dbpBoundsObj != null && dbpBoundsObj.has(feat)) {
                    JSONObject b = dbpBoundsObj.getJSONObject(feat);
                    dbpBoundsLow[i] = b.optDouble("low", -1e9);
                    dbpBoundsHigh[i] = b.optDouble("high", 1e9);
                } else {
                    dbpBoundsLow[i] = -1e9;
                    dbpBoundsHigh[i] = 1e9;
                }
            }

            isModelLoaded = true;
            Log.i(TAG, String.format(Locale.US,
                    "Model %s loaded successfully: Features=%d, SBP Intercept=%.2f, DBP Intercept=%.2f",
                    modelArchitecture, totalFeatures, sbpIntercept, dbpIntercept));

        } catch (Exception e) {
            isModelLoaded = false;
            loadError = e.getMessage();
            Log.e(TAG, "Error loading ML pipeline asset: " + e.getMessage(), e);
        }
    }

    public boolean isLoaded() {
        return isModelLoaded;
    }

    public String getLoadError() {
        return loadError;
    }

    /**
     * Memprediksi SBP, DBP, MAP, PP, dan delta BP dengan memasukkan fitur demografi subjek.
     * 
     * @param features21 Array 21 fitur morfologi denyut cPPG
     * @param age Usia subjek (tahun)
     * @param gender Jenis kelamin ("Male" / "Female" / "Pria" / "Wanita")
     * @param heightCm Tinggi badan (cm)
     * @param weightKg Berat badan (kg)
     * @param bmi Body Mass Index
     * @param baselineSbp SBP acuan istirahat t0 (jika ada, default 0)
     * @param baselineDbp DBP acuan istirahat t0 (jika ada, default 0)
     * @param meanBpm Rata-rata denyut per menit
     * @param cleanBeats Jumlah denyut bersih yang digunakan
     * @return BPResult hasil inferensi lengkap
     */
    public BPResult predictWithDemographics(double[] features21,
                                            int age,
                                            String gender,
                                            double heightCm,
                                            double weightKg,
                                            double bmi,
                                            double baselineSbp,
                                            double baselineDbp,
                                            double meanBpm,
                                            int cleanBeats) {
        if (!isModelLoaded) {
            return new BPResult("Model ML belum siap: " + loadError);
        }

        // Validasi Guardrail: Cegah inferensi dengan fitur kosong atau semua nol
        if (features21 == null || cleanBeats <= 0) {
            return new BPResult("Fitur morfologi denyut tidak mencukupi untuk inferensi");
        }
        boolean hasNonZero = false;
        for (double val : features21) {
            if (Math.abs(val) > 1e-5) {
                hasNonZero = true;
                break;
            }
        }
        if (!hasNonZero) {
            return new BPResult("Vektor morfologi tidak valid (semua fitur bernilai 0)");
        }

        // 1. Membangun Vektor Fitur Lengkap 29 Dimensi
        double[] x29 = new double[29];
        int len = Math.min(21, features21.length);
        System.arraycopy(features21, 0, x29, 0, len);

        // Fitur 21 (Index 21): Area_Ratio = Total_Systolic_Energy / (Total_Diastolic_Energy + 1e-5)
        double sysEnergy = (x29[13] > 0) ? x29[13] : (x29[0] * 0.75);
        double diaEnergy = (x29[14] > 0) ? x29[14] : (x29[3] * 0.65);
        x29[21] = sysEnergy / (diaEnergy + 1e-5);

        // Fitur 22 (Index 22): HR_bpm
        if (meanBpm > 30.0 && meanBpm < 220.0) {
            x29[22] = meanBpm;
        } else if (x29[4] > 100.0) { // Cycle_Duration_ms
            x29[22] = 60000.0 / x29[4];
        } else {
            x29[22] = 75.0;
        }

        // Fitur 23 (Index 23): Age
        x29[23] = (age > 0) ? (double) age : 24.0;

        // Fitur 24 (Index 24): Gender_Binary (1.0 for Male, 0.0 for Female)
        String g = (gender != null) ? gender.trim().toUpperCase(Locale.US) : "MALE";
        boolean isFemale = g.startsWith("F") || g.startsWith("W") || (g.startsWith("P") && !g.equals("PRIA")) || g.equals("0");
        x29[24] = isFemale ? 0.0 : 1.0;

        // Fitur 25 (Index 25): Height_cm
        x29[25] = (heightCm > 50.0 && heightCm < 250.0) ? heightCm : 168.0;

        // Fitur 26 (Index 26): Weight_kg
        x29[26] = (weightKg > 20.0 && weightKg < 250.0) ? weightKg : 65.0;

        // Fitur 27 (Index 27): BMI
        if (bmi > 10.0 && bmi < 60.0) {
            x29[27] = bmi;
        } else {
            double hM = x29[25] / 100.0;
            x29[27] = x29[26] / (hM * hM);
        }

        // Fitur 28 (Index 28): Age_BMI
        x29[28] = x29[23] * x29[27];

        // 2. Linear Dot Product Ridge untuk SBP
        double sbpSum = 0.0;
        for (int j = 0; j < 29; j++) {
            double val = x29[j];
            double low = sbpBoundsLow[j];
            double high = sbpBoundsHigh[j];
            double clipped = (high > low) ? Math.max(low, Math.min(high, val)) : val;
            double scale = (scalerScale != null && j < scalerScale.length && scalerScale[j] > 1e-7) ? scalerScale[j] : 1.0;
            double mean = (scalerMean != null && j < scalerMean.length) ? scalerMean[j] : 0.0;
            double z = (clipped - mean) / scale;
            sbpSum += sbpCoefficients[j] * z;
        }
        double rawSbp = sbpSum + sbpIntercept;

        // 3. Linear Dot Product Ridge untuk DBP
        double dbpSum = 0.0;
        for (int j = 0; j < 29; j++) {
            double val = x29[j];
            double low = dbpBoundsLow[j];
            double high = dbpBoundsHigh[j];
            double clipped = (high > low) ? Math.max(low, Math.min(high, val)) : val;
            double scale = (scalerScale != null && j < scalerScale.length && scalerScale[j] > 1e-7) ? scalerScale[j] : 1.0;
            double mean = (scalerMean != null && j < scalerMean.length) ? scalerMean[j] : 0.0;
            double z = (clipped - mean) / scale;
            dbpSum += dbpCoefficients[j] * z;
        }
        double rawDbp = dbpSum + dbpIntercept;

        // 4. Enforce Coupled Hemodynamics (Standar Kardiovaskular Fisiologis)
        double pp = rawSbp - rawDbp;
        double sbp = rawSbp;
        double dbp = rawDbp;

        if (pp < 20.0) {
            sbp = dbp + 25.0; // Enforce minimal PP fisiologis 25 mmHg
            pp = 25.0;
        }

        // Mean Arterial Pressure: MAP = DBP + 1/3 * PP
        double map = dbp + (1.0 / 3.0) * pp;

        // Batasi nilai ke rentang fisiologis manusia yang masuk akal
        sbp = Math.max(80.0, Math.min(200.0, sbp));
        dbp = Math.max(50.0, Math.min(130.0, dbp));

        // Pelacakan Perubahan Relatif (ΔBP) terhadap Baseline Istirahat t0
        double deltaSbp = 0.0;
        double deltaDbp = 0.0;
        if (baselineSbp > 50.0 && baselineDbp > 30.0) {
            deltaSbp = sbp - baselineSbp;
            deltaDbp = dbp - baselineDbp;
        }

        // Kategori Klinis ACC/AHA 2017
        String category;
        String colorHex;
        if (sbp < 120.0 && dbp < 80.0) {
            category = "Normal";
            colorHex = "#10B981"; // Emerald Green
        } else if (sbp < 130.0 && dbp < 80.0) {
            category = "Elevated";
            colorHex = "#F59E0B"; // Amber
        } else if (sbp < 140.0 || dbp < 90.0) {
            category = "Hipertensi Stage 1";
            colorHex = "#F97316"; // Orange
        } else {
            category = "Hipertensi Stage 2";
            colorHex = "#EF4444"; // Crimson Red
        }

        return new BPResult(sbp, dbp, map, pp, deltaSbp, deltaDbp, category, colorHex, cleanBeats, meanBpm);
    }

    /**
     * Metode estimasi fallback kompatibel untuk 21 fitur morfologi dengan demografi default.
     */
    public BPResult predict(double[] features21, double baselineSbp, double baselineDbp, double meanBpm, int cleanBeats) {
        return predictWithDemographics(features21, 24, "Male", 170.0, 65.0, 22.49, baselineSbp, baselineDbp, meanBpm, cleanBeats);
    }
}

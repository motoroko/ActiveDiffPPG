package com.thesis.activediffppg;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * BPEstimator - On-Device ML Inference Engine untuk Estimasi Tekanan Darah.
 * Mengeksekusi Best Model Dual-Estimator SVR_RBF (29 Fitur Baku Tabel 3.3, Bebas Leakage):
 * - SBP Pipeline: Outlier Clipping (IEEE 1708) -> QuantileTransformer (Uniform) -> SVR (RBF)
 * - DBP Pipeline: Outlier Clipping (IEEE 1708) -> PowerTransformer (Yeo-Johnson) -> SVR (RBF)
 * - Coupled Hemodynamics Enforcement (PP >= 20.0 mmHg, MAP = DBP + 1/3 PP)
 * - ACC/AHA 2017 Clinical Categorization & Pelacakan Delta BP Relatif (ΔBP)
 */
public class BPEstimator {

    private static final String TAG = "BPEstimator";
    private static final String CONFIG_ASSET_FILE = "best_svr_config.json";
    private static final String SBP_SV_FILE = "best_sbp_sv.bin";
    private static final String SBP_DUAL_FILE = "best_sbp_dual.bin";
    private static final String SBP_QUANTILES_FILE = "best_sbp_quantiles.bin";
    private static final String DBP_SV_FILE = "best_dbp_sv.bin";
    private static final String DBP_DUAL_FILE = "best_dbp_dual.bin";

    private static BPEstimator instance;
    private boolean isModelLoaded = false;
    private String loadError = "";
    private String modelArchitecture = "Physiology-Informed Dual-Estimator SVR_RBF";
    private int totalFeatures = 29;
    private String[] featureNames;

    // SBP SVR_RBF + QuantileUniform Parameters
    private double sbpIntercept;
    private double sbpGamma;
    private int sbpNSv;
    private int sbpNQuantiles;
    private double[] sbpReferences;
    private double[][] sbpQuantiles; // [n_features][n_quantiles]
    private double[] sbpSvFlat;      // [n_sv * n_features]
    private double[] sbpDualCoef;    // [n_sv]
    private double[] sbpBoundsLow;
    private double[] sbpBoundsHigh;

    // DBP SVR_RBF + PowerTransformer (Yeo-Johnson) Parameters
    private double dbpIntercept;
    private double dbpGamma;
    private int dbpNSv;
    private double[] dbpLambdas;
    private double[] dbpMean;
    private double[] dbpScale;
    private double[] dbpSvFlat;      // [n_sv * n_features]
    private double[] dbpDualCoef;    // [n_sv]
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

    private byte[] readAssetBytes(Context context, String fileName) throws Exception {
        try (InputStream is = context.getAssets().open(fileName);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }

    private double[] readDoubleArrayBin(Context context, String fileName, int expectedCount) throws Exception {
        byte[] raw = readAssetBytes(context, fileName);
        ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int count = raw.length / 8;
        if (expectedCount > 0 && count != expectedCount) {
            throw new IllegalStateException("Unexpected binary size in " + fileName + ": got " + count + ", expected " + expectedCount);
        }
        double[] out = new double[count];
        for (int i = 0; i < count; i++) {
            out[i] = bb.getDouble();
        }
        return out;
    }

    private double[] jsonArrayToDoubleArray(JSONArray arr, double fallback) {
        if (arr == null) return new double[0];
        double[] out = new double[arr.length()];
        for (int i = 0; i < arr.length(); i++) {
            out[i] = arr.optDouble(i, fallback);
        }
        return out;
    }

    private void loadModel(Context context) {
        try {
            String jsonStr = new String(readAssetBytes(context, CONFIG_ASSET_FILE), StandardCharsets.UTF_8);
            JSONObject root = new JSONObject(jsonStr);

            modelArchitecture = root.optString("architecture", modelArchitecture);
            JSONArray featArr = root.getJSONArray("features");
            totalFeatures = featArr.length();
            featureNames = new String[totalFeatures];
            for (int i = 0; i < totalFeatures; i++) {
                featureNames[i] = featArr.getString(i);
            }

            // 1. Parse SBP SVR_RBF + QuantileUniform
            JSONObject sbpObj = root.getJSONObject("sbp");
            sbpIntercept = sbpObj.getDouble("intercept");
            sbpGamma = sbpObj.getDouble("gamma");
            sbpNSv = sbpObj.getInt("n_sv");
            sbpNQuantiles = sbpObj.getInt("n_quantiles");
            sbpReferences = jsonArrayToDoubleArray(sbpObj.getJSONArray("references"), 0.0);
            sbpBoundsLow = jsonArrayToDoubleArray(sbpObj.getJSONArray("bounds_low"), -1e9);
            sbpBoundsHigh = jsonArrayToDoubleArray(sbpObj.getJSONArray("bounds_high"), 1e9);

            sbpSvFlat = readDoubleArrayBin(context, SBP_SV_FILE, sbpNSv * totalFeatures);
            sbpDualCoef = readDoubleArrayBin(context, SBP_DUAL_FILE, sbpNSv);
            double[] qFlat = readDoubleArrayBin(context, SBP_QUANTILES_FILE, totalFeatures * sbpNQuantiles);
            sbpQuantiles = new double[totalFeatures][sbpNQuantiles];
            for (int j = 0; j < totalFeatures; j++) {
                System.arraycopy(qFlat, j * sbpNQuantiles, sbpQuantiles[j], 0, sbpNQuantiles);
            }

            // 2. Parse DBP SVR_RBF + PowerTransformer
            JSONObject dbpObj = root.getJSONObject("dbp");
            dbpIntercept = dbpObj.getDouble("intercept");
            dbpGamma = dbpObj.getDouble("gamma");
            dbpNSv = dbpObj.getInt("n_sv");
            dbpLambdas = jsonArrayToDoubleArray(dbpObj.getJSONArray("lambdas"), 1.0);
            dbpMean = jsonArrayToDoubleArray(dbpObj.getJSONArray("mean"), 0.0);
            dbpScale = jsonArrayToDoubleArray(dbpObj.getJSONArray("scale"), 1.0);
            dbpBoundsLow = jsonArrayToDoubleArray(dbpObj.getJSONArray("bounds_low"), -1e9);
            dbpBoundsHigh = jsonArrayToDoubleArray(dbpObj.getJSONArray("bounds_high"), 1e9);

            dbpSvFlat = readDoubleArrayBin(context, DBP_SV_FILE, dbpNSv * totalFeatures);
            dbpDualCoef = readDoubleArrayBin(context, DBP_DUAL_FILE, dbpNSv);

            isModelLoaded = true;
            Log.i(TAG, String.format(Locale.US,
                    "Model %s loaded: Features=%d, SBP SVs=%d, DBP SVs=%d",
                    modelArchitecture, totalFeatures, sbpNSv, dbpNSv));

        } catch (Exception e) {
            isModelLoaded = false;
            loadError = e.getMessage();
            Log.e(TAG, "Error loading SVR ML pipeline assets: " + e.getMessage(), e);
        }
    }

    public boolean isLoaded() {
        return isModelLoaded;
    }

    public String getLoadError() {
        return loadError;
    }

    /**
     * Memetakan 21 fitur dari PPGMorphologyExtractor + HR_bpm + Area_Ratio + Demografi
     * ke urutan tepat 29 fitur Tabel 3.3 sesuai best_svr_config.json.
     */
    private double[] buildAligned29Features(double[] features21,
                                            int age,
                                            String gender,
                                            double heightCm,
                                            double weightKg,
                                            double bmi,
                                            double meanBpm) {
        Map<String, Double> map = new HashMap<>(32);
        // Urutan features21 dari PPGMorphologyExtractor.java
        String[] f21Names = new String[] {
                "Systolic_Rise_Time_ms", "Pulse_Width_50_ms", "Pulse_Width_75_ms",
                "Diastolic_Decay_Time_ms", "Cycle_Duration_ms", "Peak_Ratio",
                "Pulse_Area", "Stiffness_Index_m_s", "Reflection_Index_pct",
                "Mean_Systolic_Slope", "Max_Systolic_Slope", "Diastolic_Slope",
                "Normalized_Pulse_Width", "Total_Systolic_Energy", "Total_Diastolic_Energy",
                "Energy_Ratio", "Peak_Ratio_a1_b1", "Area_Ratio_b2_c2",
                "Peak_Ratio_c1_d1", "Slope_Ratio_max_mean", "Energy_Spread_e1_f1"
        };
        for (int i = 0; i < f21Names.length && i < features21.length; i++) {
            map.put(f21Names[i], features21[i]);
        }

        double tUp = map.getOrDefault("Systolic_Rise_Time_ms", 160.0);
        double tDia = map.getOrDefault("Diastolic_Decay_Time_ms", 640.0);
        double tCycle = map.getOrDefault("Cycle_Duration_ms", 800.0);
        double sysEnergy = map.getOrDefault("Total_Systolic_Energy", tUp * 0.75);
        double diaEnergy = map.getOrDefault("Total_Diastolic_Energy", tDia * 0.65);
        if (sysEnergy <= 0) sysEnergy = tUp * 0.75;
        if (diaEnergy <= 0) diaEnergy = tDia * 0.65;
        map.put("Area_Ratio", sysEnergy / (diaEnergy + 1e-5));

        double hrBpm;
        if (meanBpm > 30.0 && meanBpm < 220.0) {
            hrBpm = meanBpm;
        } else if (tCycle > 100.0) {
            hrBpm = 60000.0 / tCycle;
        } else {
            hrBpm = 75.0;
        }
        map.put("HR_bpm", hrBpm);

        double ageVal = (age > 0) ? (double) age : 24.0;
        String g = (gender != null) ? gender.trim().toUpperCase(Locale.US) : "MALE";
        boolean isFemale = g.startsWith("F") || g.startsWith("W") || (g.startsWith("P") && !g.equals("PRIA")) || g.equals("0");
        double genderBin = isFemale ? 0.0 : 1.0;
        double hCm = (heightCm > 50.0 && heightCm < 250.0) ? heightCm : 168.0;
        double wKg = (weightKg > 20.0 && weightKg < 250.0) ? weightKg : 65.0;
        double bmiVal = (bmi > 10.0 && bmi < 60.0) ? bmi : (wKg / ((hCm / 100.0) * (hCm / 100.0)));
        double ageBmi = ageVal * bmiVal;

        map.put("Age", ageVal);
        map.put("Gender_Binary", genderBin);
        map.put("Height_cm", hCm);
        map.put("Weight_kg", wKg);
        map.put("BMI", bmiVal);
        map.put("Age_BMI", ageBmi);

        double[] x29 = new double[totalFeatures];
        for (int j = 0; j < totalFeatures; j++) {
            Double v = map.get(featureNames[j]);
            x29[j] = (v != null && !Double.isNaN(v) && !Double.isInfinite(v)) ? v : 0.0;
        }
        return x29;
    }

    /**
     * Interpolasi 1D identik dengan numpy.interp(x, xp, fp) untuk array xp menaik.
     */
    private static double interp1D(double x, double[] xp, double[] fp) {
        int n = xp.length;
        if (x <= xp[0]) return fp[0];
        if (x >= xp[n - 1]) return fp[n - 1];
        int lo = 0;
        int hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (xp[mid] <= x) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        double denom = xp[hi] - xp[lo];
        if (Math.abs(denom) < 1e-12) {
            return fp[lo];
        }
        return fp[lo] + (x - xp[lo]) * (fp[hi] - fp[lo]) / denom;
    }

    /**
     * Interpolasi 1D simetris untuk array xp menurun (-q[::-1], -r[::-1]) sesuai sklearn QuantileTransformer.
     */
    private static double interp1DReversedNeg(double x, double[] qCol, double[] rCol) {
        int n = qCol.length;
        double negX = -x;
        double firstXp = -qCol[n - 1];
        double lastXp = -qCol[0];
        if (negX <= firstXp) return -rCol[n - 1];
        if (negX >= lastXp) return -rCol[0];
        int lo = 0;
        int hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            double midVal = -qCol[n - 1 - mid];
            if (midVal <= negX) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        double xLo = -qCol[n - 1 - lo];
        double xHi = -qCol[n - 1 - hi];
        double fLo = -rCol[n - 1 - lo];
        double fHi = -rCol[n - 1 - hi];
        double denom = xHi - xLo;
        if (Math.abs(denom) < 1e-12) {
            return fLo;
        }
        return fLo + (negX - xLo) * (fHi - fLo) / denom;
    }

    private double[] transformQuantileUniform(double[] xRaw, double[] boundsLow, double[] boundsHigh) {
        double[] out = new double[totalFeatures];
        for (int j = 0; j < totalFeatures; j++) {
            double val = xRaw[j];
            if (boundsHigh[j] > boundsLow[j]) {
                val = Math.max(boundsLow[j], Math.min(boundsHigh[j], val));
            }
            double[] qCol = sbpQuantiles[j];
            if (qCol[0] == qCol[sbpNQuantiles - 1]) {
                out[j] = (val <= qCol[0]) ? 0.0 : 1.0;
            } else {
                double fwd = interp1D(val, qCol, sbpReferences);
                double bwd = interp1DReversedNeg(val, qCol, sbpReferences);
                out[j] = 0.5 * (fwd - bwd);
            }
        }
        return out;
    }

    private double[] transformPowerYeoJohnson(double[] xRaw, double[] boundsLow, double[] boundsHigh) {
        double[] out = new double[totalFeatures];
        for (int j = 0; j < totalFeatures; j++) {
            double x = xRaw[j];
            if (boundsHigh[j] > boundsLow[j]) {
                x = Math.max(boundsLow[j], Math.min(boundsHigh[j], x));
            }
            double lmb = dbpLambdas[j];
            double yj;
            if (x >= 0.0) {
                if (Math.abs(lmb) < 1e-9) {
                    yj = Math.log1p(x);
                } else {
                    yj = (Math.pow(x + 1.0, lmb) - 1.0) / lmb;
                }
            } else {
                if (Math.abs(lmb - 2.0) < 1e-9) {
                    yj = -Math.log1p(-x);
                } else {
                    yj = -(Math.pow(1.0 - x, 2.0 - lmb) - 1.0) / (2.0 - lmb);
                }
            }
            double sc = (Math.abs(dbpScale[j]) > 1e-12) ? dbpScale[j] : 1.0;
            out[j] = (yj - dbpMean[j]) / sc;
        }
        return out;
    }

    private double predictSvrRbf(double[] xScaled, double[] svFlat, double[] dualCoef,
                                 int nSv, double gamma, double intercept) {
        double sum = intercept;
        for (int i = 0; i < nSv; i++) {
            int offset = i * totalFeatures;
            double sqDist = 0.0;
            for (int j = 0; j < totalFeatures; j++) {
                double d = xScaled[j] - svFlat[offset + j];
                sqDist += d * d;
            }
            sum += dualCoef[i] * Math.exp(-gamma * sqDist);
        }
        return sum;
    }

    /**
     * Memprediksi SBP, DBP, MAP, PP, dan delta BP dengan memasukkan fitur demografi subjek.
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

        // 1. Susun vektor 29 fitur sesuai urutan Tabel 3.3
        double[] x29 = buildAligned29Features(features21, age, gender, heightCm, weightKg, bmi, meanBpm);

        // 2. Inferensi Best Model SBP (QuantileUniform + SVR_RBF)
        double[] xSbpScaled = transformQuantileUniform(x29, sbpBoundsLow, sbpBoundsHigh);
        double rawSbp = predictSvrRbf(xSbpScaled, sbpSvFlat, sbpDualCoef, sbpNSv, sbpGamma, sbpIntercept);

        // 3. Inferensi Best Model DBP (PowerTransformer Yeo-Johnson + SVR_RBF)
        double[] xDbpScaled = transformPowerYeoJohnson(x29, dbpBoundsLow, dbpBoundsHigh);
        double rawDbp = predictSvrRbf(xDbpScaled, dbpSvFlat, dbpDualCoef, dbpNSv, dbpGamma, dbpIntercept);

        // 4. Enforce Coupled Hemodynamics (Standar Kardiovaskular Fisiologis)
        double pp = rawSbp - rawDbp;
        double sbp = rawSbp;
        double dbp = rawDbp;

        if (pp < 20.0) {
            sbp = dbp + 25.0;
            pp = 25.0;
        }

        double map = dbp + (1.0 / 3.0) * pp;

        sbp = Math.max(80.0, Math.min(200.0, sbp));
        dbp = Math.max(50.0, Math.min(130.0, dbp));

        double deltaSbp = 0.0;
        double deltaDbp = 0.0;
        if (baselineSbp > 50.0 && baselineDbp > 30.0) {
            deltaSbp = sbp - baselineSbp;
            deltaDbp = dbp - baselineDbp;
        }

        String category;
        String colorHex;
        if (sbp < 120.0 && dbp < 80.0) {
            category = "Normal";
            colorHex = "#10B981";
        } else if (sbp < 130.0 && dbp < 80.0) {
            category = "Elevated";
            colorHex = "#F59E0B";
        } else if (sbp < 140.0 || dbp < 90.0) {
            category = "Hipertensi Stage 1";
            colorHex = "#F97316";
        } else {
            category = "Hipertensi Stage 2";
            colorHex = "#EF4444";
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

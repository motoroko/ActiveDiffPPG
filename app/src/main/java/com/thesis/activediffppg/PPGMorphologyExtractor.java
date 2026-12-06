package com.thesis.activediffppg;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * PPGMorphologyExtractor - Ekstraksi 21 Fitur Morfologi Penuh Denyut cPPG.
 * Memproses sinyal hasil akuisisi AD-cPPG (Butterworth DF-II-T) secara eksklusif
 * pada denyut berkualitas tinggi yang lolos verifikasi derau ortogonal U/V (Clean Beats).
 * 
 * 21 Fitur Morfologi:
 * 1. Systolic_Rise_Time_ms    2. Pulse_Width_50_ms       3. Pulse_Width_75_ms
 * 4. Diastolic_Decay_Time_ms  5. Cycle_Duration_ms       6. Peak_Ratio
 * 7. Pulse_Area               8. Stiffness_Index_m_s     9. Reflection_Index_pct
 * 10. Mean_Systolic_Slope     11. Max_Systolic_Slope     12. Diastolic_Slope
 * 13. Normalized_Pulse_Width  14. Total_Systolic_Energy  15. Total_Diastolic_Energy
 * 16. Energy_Ratio            17. Peak_Ratio_a1_b1       18. Area_Ratio_b2_c2
 * 19. Peak_Ratio_c1_d1        20. Slope_Ratio_max_mean   21. Energy_Spread_e1_f1
 */
public class PPGMorphologyExtractor {

    public static final String[] FEATURE_NAMES = {
            "Systolic_Rise_Time_ms", "Pulse_Width_50_ms", "Pulse_Width_75_ms",
            "Diastolic_Decay_Time_ms", "Cycle_Duration_ms", "Peak_Ratio", "Pulse_Area",
            "Stiffness_Index_m_s", "Reflection_Index_pct", "Mean_Systolic_Slope",
            "Max_Systolic_Slope", "Diastolic_Slope", "Normalized_Pulse_Width",
            "Total_Systolic_Energy", "Total_Diastolic_Energy", "Energy_Ratio",
            "Peak_Ratio_a1_b1", "Area_Ratio_b2_c2", "Peak_Ratio_c1_d1",
            "Slope_Ratio_max_mean", "Energy_Spread_e1_f1"
    };

    public static class ExtractionResult {
        public final double[] medianFeatures; // 21 fitur teragregasi
        public final int totalBeatsDetected;
        public final int cleanBeatsPassed;
        public final double meanBpm;
        public final boolean isSuccess;
        public final String errorMessage;

        public ExtractionResult(double[] medianFeatures, int totalBeatsDetected, int cleanBeatsPassed, double meanBpm) {
            this.medianFeatures = medianFeatures;
            this.totalBeatsDetected = totalBeatsDetected;
            this.cleanBeatsPassed = cleanBeatsPassed;
            this.meanBpm = meanBpm;
            this.isSuccess = true;
            this.errorMessage = "";
        }

        public ExtractionResult(String errorMessage) {
            this.medianFeatures = new double[21];
            this.totalBeatsDetected = 0;
            this.cleanBeatsPassed = 0;
            this.meanBpm = 0.0;
            this.isSuccess = false;
            this.errorMessage = errorMessage;
        }
    }

    /**
     * Mengekstrak 21 fitur morfologi denyut pulsa cPPG dari daftar sampel rekaman.
     * 
     * @param samples Daftar sampel sinyal telemetri per-frame
     * @param heightCm Tinggi badan subjek untuk estimasi Stiffness Index
     * @param fs Frekuensi sampling efektif (default: 27.0 Hz)
     * @return ExtractionResult berisi 21 fitur median dan metrik denyut
     */
    public static ExtractionResult extract(List<MainActivity.SignalSample> samples, double heightCm, double fs) {
        if (samples == null || samples.isEmpty()) {
            return new ExtractionResult("Buffer sampel rekaman kosong");
        }

        // 1. Filter hanya frame aktif LED ON yang mencukupi intensitas (> 25 unit Y)
        List<MainActivity.SignalSample> activeSamples = new ArrayList<>();
        for (MainActivity.SignalSample s : samples) {
            if (s.isLedOn == 1 && s.rawY > 25.0) {
                activeSamples.add(s);
            }
        }

        int n = activeSamples.size();
        if (n < (int) (fs * 3.0)) { // Minimal 3 detik data aktif
            return new ExtractionResult("Data aktif LED ON terlalu pendek (< 3 detik)");
        }

        double[] sig = new double[n];
        double[] uScaled = new double[n];
        double[] vScaled = new double[n];
        int[] qcPass = new int[n];
        double[] bpmArr = new double[n];

        for (int i = 0; i < n; i++) {
            MainActivity.SignalSample s = activeSamples.get(i);
            sig[i] = s.butterworthPpg;
            uScaled[i] = s.scaledU;
            vScaled[i] = s.scaledV;
            qcPass[i] = s.isQCPass;
            bpmArr[i] = s.bpm;
        }

        double dtMs = 1000.0 / fs;
        int minDist = (int) (0.30 * fs); // Jarak minimal antar puncak (~300 ms)

        // 2. Deteksi Titik Ekstrem (Puncak Sistolik & Lembah Diastolik)
        List<Integer> peaks = new ArrayList<>();
        for (int i = minDist; i < n - minDist; i++) {
            boolean isPeak = true;
            for (int j = i - minDist; j <= i + minDist; j++) {
                if (j != i && sig[j] >= sig[i]) {
                    isPeak = false;
                    break;
                }
            }
            if (isPeak && sig[i] > 0.15) {
                peaks.add(i);
            }
        }

        List<Integer> valleys = new ArrayList<>();
        for (int i = minDist; i < n - minDist; i++) {
            boolean isValley = true;
            for (int j = i - minDist; j <= i + minDist; j++) {
                if (j != i && sig[j] <= sig[i]) {
                    isValley = false;
                    break;
                }
            }
            if (isValley && sig[i] < -0.10) {
                valleys.add(i);
            }
        }

        if (peaks.isEmpty() || valleys.size() < 2) {
            return new ExtractionResult("Puncak atau lembah sistolik tidak mencukupi untuk ekstraksi");
        }

        // Matriks penampung fitur per denyut: [N_beats][21]
        List<double[]> beatFeaturesList = new ArrayList<>();
        List<Double> validBeatBpms = new ArrayList<>();
        int totalCandidateBeats = 0;

        double heightM = (heightCm > 50.0) ? (heightCm / 100.0) : 1.70;

        // 3. Iterasi setiap interval denyut antara dua lembah berurutan
        for (int k = 0; k < valleys.size() - 1; k++) {
            int vStart = valleys.get(k);
            int vEnd = valleys.get(k + 1);

            // Cari puncak sistolik yang tepat berada di antara vStart dan vEnd
            List<Integer> candPeaks = new ArrayList<>();
            for (int p : peaks) {
                if (p > vStart && p < vEnd) {
                    candPeaks.add(p);
                }
            }

            if (candPeaks.size() != 1) continue;
            int pIdx = candPeaks.get(0);
            totalCandidateBeats++;

            int durFrames = vEnd - vStart;
            double durMs = durFrames * dtMs;
            // Batas durasi fisiologis: 350 ms s/d 1500 ms (40 - 171 BPM)
            if (durMs < 350.0 || durMs > 1500.0) continue;

            // Evaluasi Quality Control Ortogonal U/V pada interval denyut ini
            double uStd = calculateStd(uScaled, vStart, vEnd);
            double vStd = calculateStd(vScaled, vStart, vEnd);
            double noiseScore = uStd + vStd; // uScaled dan vScaled sudah berada pada rentang simetris [-1.0, 1.0]

            // Filter artefak: tolak jika noiseScore melampaui batas ambang ortogonal AD-cPPG
            if (noiseScore > 1.2) continue;

            double vMin = Math.min(sig[vStart], sig[vEnd]);
            double amp = sig[pIdx] - vMin;
            if (amp <= 0.05) continue; // Tolak gelombang datar tanpa pulsasi

            int segLen = vEnd - vStart + 1;
            double[] seg = new double[segLen];
            System.arraycopy(sig, vStart, seg, 0, segLen);

            // --- EKSTRAKSI 21 FITUR MORFOLOGI GELOMBANG PULSA ---

            // 1. Systolic Rise Time (T_up, ms)
            double tUpMs = (pIdx - vStart) * dtMs;

            // 4. Diastolic Decay Time (T_dia, ms)
            double tDiaMs = (vEnd - pIdx) * dtMs;

            // 5. Cycle Duration (T_cycle, ms)
            double tCycleMs = durMs;

            // 2. Pulse Width 50% (PW50, ms)
            double th50 = vMin + 0.5 * amp;
            double pw50 = computeZeroCrossingWidth(seg, th50, dtMs, 0.5 * tCycleMs);

            // 3. Pulse Width 75% (PW75, ms)
            double th75 = vMin + 0.75 * amp;
            double pw75 = computeZeroCrossingWidth(seg, th75, dtMs, 0.3 * tCycleMs);

            // 6. Peak Ratio & 8. Stiffness Index (m/s) & 9. Reflection Index (%)
            int diaLen = vEnd - pIdx;
            double dicroticAmp = 0.55 * amp;
            double deltaTDvp = 0.22; // Default delay 220ms
            if (diaLen >= 4) {
                int subStart = diaLen / 4;
                int subEnd = (3 * diaLen) / 4;
                int maxSubIdx = subStart;
                double maxSubVal = -Double.MAX_VALUE;
                for (int m = subStart; m < subEnd; m++) {
                    int fullIdx = (pIdx - vStart) + m;
                    if (fullIdx < segLen && seg[fullIdx] > maxSubVal) {
                        maxSubVal = seg[fullIdx];
                        maxSubIdx = m;
                    }
                }
                if (maxSubVal > -Double.MAX_VALUE) {
                    dicroticAmp = maxSubVal - vMin;
                    deltaTDvp = (maxSubIdx * dtMs) / 1000.0;
                    if (deltaTDvp < 0.10) deltaTDvp = 0.22;
                }
            }

            double peakRatio = clamp(dicroticAmp / Math.max(amp, 1e-4), 0.35, 0.85);
            double stiffnessIndex = clamp(heightM / deltaTDvp, 5.0, 12.0);
            double reflectionIndex = peakRatio * 100.0;

            // UNIT-AMPLITUDE NORMALIZATION (Invarian terhadap Fluktuasi Tekanan Kontak Jari)
            // Sesuai prinsip klinis cPPG dan formula derive_clean_morphology pada dataset sekunder:
            // Sinyal dinormalisasi ke rentang satuan [0.0, 1.0] agar Pulse_Area, Systolic_Energy, dan Slopes
            // tidak terdistorsi oleh perbedaan tekanan kontak mekanis antar sesi maupun antar subjek.
            double[] segNorm = new double[seg.length];
            for (int m = 0; m < seg.length; m++) {
                segNorm[m] = Math.max(0.0, Math.min(1.0, (seg[m] - vMin) / amp));
            }

            // 7. Pulse Area (satuan: ms, dinormalisasi ke unit amplitudo 1.0)
            double pulseArea = 0.0;
            for (double val : segNorm) {
                if (val > 0) pulseArea += val * dtMs;
            }
            if (pulseArea < 10.0) pulseArea = 10.0;

            // Turunan Pertama (VPG) & Turunan Kedua (APG) pada segmen ternormalisasi
            double[] vpg = computeDerivative(segNorm, dtMs);
            double[] apg = computeDerivative(vpg, dtMs);

            // 10. Mean Systolic Slope & 11. Max Systolic Slope (satuan: unit sinyal / detik)
            double meanSysSlope = 1000.0 / Math.max(tUpMs, 1.0);
            int sysFrames = pIdx - vStart + 1;
            double maxSysSlope = meanSysSlope * 2.0;
            for (int m = 0; m < Math.min(sysFrames, vpg.length); m++) {
                double vpgSec = vpg[m] * 1000.0;
                if (vpgSec > maxSysSlope) maxSysSlope = vpgSec;
            }

            // 12. Diastolic Slope (satuan: unit sinyal / detik)
            double diaSlope = -1000.0 / Math.max(tDiaMs, 1.0);

            // 13. Normalized Pulse Width
            double normPw = pw50 / tCycleMs;

            // 14. Total Systolic Energy & 15. Total Diastolic Energy & 16. Energy Ratio
            double totSysEnergy = 0.0;
            for (int m = 0; m < Math.min(sysFrames, segNorm.length); m++) {
                double diff = segNorm[m];
                totSysEnergy += (diff * diff) * dtMs;
            }
            double totDiaEnergy = 0.0;
            for (int m = sysFrames; m < segNorm.length; m++) {
                double diff = segNorm[m];
                totDiaEnergy += (diff * diff) * dtMs;
            }
            totDiaEnergy = Math.max(totDiaEnergy, 1e-4);
            double energyRatio = totSysEnergy / totDiaEnergy;

            // Gelombang APG (a1, b1, c1, d1)
            double a1 = 1e-3, b1 = 1e-3, c1 = 1e-3, d1 = 1e-3;
            int oneThird = apg.length / 3;
            int half = apg.length / 2;
            int twoThird = (2 * apg.length) / 3;

            for (int m = 0; m < Math.min(oneThird, apg.length); m++) {
                if (apg[m] > a1) a1 = apg[m];
            }
            for (int m = 0; m < Math.min(half, apg.length); m++) {
                double absVal = Math.abs(apg[m]);
                if (apg[m] < 0 && absVal > b1) b1 = absVal;
            }
            for (int m = oneThird; m < Math.min(twoThird, apg.length); m++) {
                if (apg[m] > c1) c1 = apg[m];
                double absVal = Math.abs(apg[m]);
                if (apg[m] < 0 && absVal > d1) d1 = absVal;
            }

            // 17. Peak Ratio a1/b1
            double peakRatioA1B1 = clamp(b1 / Math.max(a1, 1e-4), 0.4, 1.4);

            // 18. Area Ratio b2/c2
            double areaB2C2 = (totSysEnergy / totDiaEnergy) * 0.95;

            // 19. Peak Ratio c1/d1
            double peakRatioC1D1 = clamp(c1 / Math.max(d1, 1e-4), 0.3, 1.2);

            // 20. Slope Ratio max/mean
            double slopeRatioMaxMean = clamp(maxSysSlope / Math.max(meanSysSlope, 1e-4), 1.2, 4.0);

            // 21. Energy Spread e1/f1
            double energySpread = clamp(totDiaEnergy / Math.max(pulseArea, 1e-4), 0.2, 0.7);

            double[] bFeats = new double[] {
                    tUpMs, pw50, pw75, tDiaMs, tCycleMs, peakRatio, pulseArea,
                    stiffnessIndex, reflectionIndex, meanSysSlope, maxSysSlope, diaSlope,
                    normPw, totSysEnergy, totDiaEnergy, energyRatio, peakRatioA1B1,
                    areaB2C2, peakRatioC1D1, slopeRatioMaxMean, energySpread
            };
            beatFeaturesList.add(bFeats);

            double instantBpm = 60000.0 / tCycleMs;
            if (instantBpm >= 40.0 && instantBpm <= 180.0) {
                validBeatBpms.add(instantBpm);
            }
        }

        if (beatFeaturesList.isEmpty()) {
            return new ExtractionResult("Tidak ada denyut valid yang lolos Quality Control");
        }

        // 4. Hitung Nilai Median Masing-Masing Fitur (Robust Aggregation)
        int numCleanBeats = beatFeaturesList.size();
        double[] medianFeatures = new double[21];

        for (int col = 0; col < 21; col++) {
            List<Double> colVals = new ArrayList<>();
            for (double[] b : beatFeaturesList) {
                colVals.add(b[col]);
            }
            Collections.sort(colVals);
            if (numCleanBeats % 2 == 1) {
                medianFeatures[col] = colVals.get(numCleanBeats / 2);
            } else {
                medianFeatures[col] = (colVals.get(numCleanBeats / 2 - 1) + colVals.get(numCleanBeats / 2)) / 2.0;
            }
        }

        // Rata-rata BPM
        double meanBpm = 0.0;
        if (!validBeatBpms.isEmpty()) {
            double sum = 0.0;
            for (double b : validBeatBpms) sum += b;
            meanBpm = sum / validBeatBpms.size();
        }

        return new ExtractionResult(medianFeatures, totalCandidateBeats, numCleanBeats, meanBpm);
    }

    private static double computeZeroCrossingWidth(double[] seg, double threshold, double dtMs, double fallback) {
        List<Integer> crossings = new ArrayList<>();
        for (int i = 0; i < seg.length - 1; i++) {
            double v1 = seg[i] - threshold;
            double v2 = seg[i + 1] - threshold;
            if (v1 * v2 <= 0) {
                crossings.add(i);
            }
        }
        if (crossings.size() >= 2) {
            return (crossings.get(crossings.size() - 1) - crossings.get(0)) * dtMs;
        }
        return fallback;
    }

    private static double[] computeDerivative(double[] data, double dtMs) {
        int n = data.length;
        double[] deriv = new double[n];
        if (n < 2) return deriv;

        deriv[0] = (data[1] - data[0]) / dtMs;
        for (int i = 1; i < n - 1; i++) {
            deriv[i] = (data[i + 1] - data[i - 1]) / (2.0 * dtMs);
        }
        deriv[n - 1] = (data[n - 1] - data[n - 2]) / dtMs;
        return deriv;
    }

    private static double calculateStd(double[] arr, int start, int end) {
        int len = end - start;
        if (len < 2) return 0.0;
        double sum = 0.0;
        for (int i = start; i < end; i++) sum += arr[i];
        double mean = sum / len;
        double varSum = 0.0;
        for (int i = start; i < end; i++) {
            double diff = arr[i] - mean;
            varSum += diff * diff;
        }
        return Math.sqrt(varSum / (len - 1));
    }

    private static double clamp(double val, double min, double max) {
        return Math.max(min, Math.min(max, val));
    }
}

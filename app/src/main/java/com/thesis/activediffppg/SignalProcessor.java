package com.thesis.activediffppg;

import java.util.Arrays;
import java.util.LinkedList;

/**
 * SignalProcessor - Fase 2: Peningkatan Pemrosesan Sinyal & Quality Control.
 * Mengimplementasikan:
 * 1. DC Removal & Basic Filter (Moving Average)
 * 2. Butterworth Bandpass Filter (0.5 - 4.0 Hz, Ordo 2, 4-pole IIR)
 *    Struktur Numerik: Direct Form II Transposed (DF-II-T) pada Fs = 27.0 Hz (Unconditionally Stable)
 * 3. Min-Max Scaling Noise Reference (U & V) untuk visualisasi pergerakan mikroskopis [-1.0, 1.0]
 * 4. Adaptive Systolic Peak & Valley Detector dengan Refractory Period Fisiologis (300 - 1800 ms)
 * 5. Beat-Level Rejection berbasis variabilitas kanal ortogonal U/V (AD-cPPG Quality Control)
 */
public class SignalProcessor {

    // --- KONFIGURASI SAMPLING 27 FPS (Hardware Camera2 Riil) ---
    private static final int DC_BUFFER_SIZE = 54; // 2.0 detik rolling window untuk DC baseline
    private static final int NOISE_WINDOW_SIZE = 54; // 2.0 detik rolling window untuk scaling U & V
    private static final int BEAT_INTERVAL_MIN_FRAMES = 8; // Refractory period: ~300ms = 200 BPM maks fisiologis
    private static final int PPG_WINDOW_SIZE = 54; // 2.0 detik rolling window untuk estimasi deviasi standar pulsa
    private static final int MAX_VALID_BEAT_INTERVALS = 6; // Rentang 6 beat valid terakhir untuk rata-rata durasi beat

    // DC Removal Mandiri untuk Basic Filter
    private final LinkedList<Double> basicDcBuffer = new LinkedList<>();
    private double basicDcSum = 0;

    // Moving Average Filter (Basic)
    private static final int MA_SIZE = 6;
    private final LinkedList<Double> maBuffer = new LinkedList<>();
    private double maSum = 0;

    // DC Removal Mandiri untuk Butterworth Filter
    private final LinkedList<Double> bwDcBuffer = new LinkedList<>();
    private double bwDcSum = 0;

    // Butterworth Bandpass Filter 0.5 - 4.0 Hz (Ordo 2, 4-pole IIR pada Fs = 27.0 Hz)
    // Koefisien diskrit Scipy (Direct Form II Transposed):
    // b = [0.1035963724046337, 0.0, -0.2071927448092674, 0.0, 0.1035963724046337]
    // a = [1.0, -2.741136301788588, 2.8874029217224297, -1.4597870718983146, 0.32071536453638566]
    private static final double[] B_COEFF = {
            0.1035963724046337, 0.0, -0.2071927448092674, 0.0, 0.1035963724046337
    };
    private static final double[] A_COEFF = {
            1.0, -2.741136301788588, 2.8874029217224297, -1.4597870718983146, 0.32071536453638566
    };

    // State internal Direct Form II Transposed (w[0] s/d w[3])
    private final double[] wState = new double[4];

    // Rolling Buffer untuk estimasi amplitudo adaptif (Adaptive Peak Detection)
    private final LinkedList<Double> ppgRollingWindow = new LinkedList<>();

    // Rolling Buffer untuk Min-Max Scaling Noise Ref (U & V)
    private final LinkedList<Double> uBuffer = new LinkedList<>();
    private final LinkedList<Double> vBuffer = new LinkedList<>();

    // Beat Detection & Quality Control
    public static class BeatEvent {
        public final boolean isBeat;
        public final boolean isQualityPass;
        public final double peakValue;
        public final double bpm;
        public final double noiseScore;

        public BeatEvent(boolean isBeat, boolean isQualityPass, double peakValue, double bpm, double noiseScore) {
            this.isBeat = isBeat;
            this.isQualityPass = isQualityPass;
            this.peakValue = peakValue;
            this.bpm = bpm;
            this.noiseScore = noiseScore;
        }
    }

    private boolean isPeakArmed = false;
    private double peakCandidate = 0;
    private int framesSinceLastBeat = 0;
    private long lastValidBeatTimestamp = 0;
    private int totalBeats = 0;
    private int validBeats = 0;
    private double currentBpm = 0;

    // Buffer rentang waktu (durasi/IBI dalam ms) masing-masing beat valid
    private final LinkedList<Double> validBeatDurationsMs = new LinkedList<>();

    // Buffer simpangan U dan V selama denyut saat ini
    private final LinkedList<Double> currentBeatU = new LinkedList<>();
    private final LinkedList<Double> currentBeatV = new LinkedList<>();
    private double prevU = 0;
    private double prevV = 0;
    private double maxJumpUVInBeat = 0;

    /**
     * Alias backward-compatible untuk applyBasicFilter.
     */
    public double applyFilter(double rawY) {
        return applyBasicFilter(rawY);
    }

    /**
     * Filter Dasar Sinyal Y (DC Removal Mandiri + Moving Average Smoothing + Invert).
     */
    public double applyBasicFilter(double rawY) {
        // DC Removal
        basicDcBuffer.add(rawY);
        basicDcSum += rawY;
        if (basicDcBuffer.size() > DC_BUFFER_SIZE) {
            basicDcSum -= basicDcBuffer.removeFirst();
        }
        double dc = basicDcSum / basicDcBuffer.size();
        double ac = rawY - dc;

        // Moving Average
        maBuffer.add(ac);
        maSum += ac;
        if (maBuffer.size() > MA_SIZE) {
            maSum -= maBuffer.removeFirst();
        }
        double smoothed = maSum / maBuffer.size();

        return -smoothed; // Invert agar sistol berada di puncak positif
    }

    /**
     * Inisialisasi awal sektor baru saat LED ON telah stabil (settled).
     * Mencegah lompatan step response (impuls raksasa) pada filter IIR Butterworth
     * dengan cara melakukan pre-seeding buffer DC dan me-reset state internal DF-II-T.
     */
    public void prepareNewSector(double initialY) {
        // Pre-seed buffer DC Butterworth
        bwDcBuffer.clear();
        bwDcSum = initialY * DC_BUFFER_SIZE;
        for (int i = 0; i < DC_BUFFER_SIZE; i++) {
            bwDcBuffer.add(initialY);
        }

        // Pre-seed buffer DC Basic
        basicDcBuffer.clear();
        basicDcSum = initialY * DC_BUFFER_SIZE;
        for (int i = 0; i < DC_BUFFER_SIZE; i++) {
            basicDcBuffer.add(initialY);
        }

        maBuffer.clear();
        maSum = 0;

        // Reset state Direct Form II Transposed
        Arrays.fill(wState, 0.0);

        // Reset buffer estimasi amplitudo
        ppgRollingWindow.clear();
        for (int i = 0; i < PPG_WINDOW_SIZE; i++) {
            ppgRollingWindow.add(0.0);
        }

        currentBeatU.clear();
        currentBeatV.clear();
        prevU = 0;
        prevV = 0;
        maxJumpUVInBeat = 0;
        isPeakArmed = false;
        peakCandidate = 0;
        framesSinceLastBeat = 0;
        lastValidBeatTimestamp = 0;
    }

    /**
     * Fase 2: Butterworth Bandpass Filter (0.5 - 4.0 Hz) pada komponen AC.
     * Menggunakan struktur Direct Form II Transposed (DF-II-T).
     */
    public double applyButterworth(double rawY) {
        // 1. DC Removal mandiri agar IIR tidak mengalami saturasi offset DC
        bwDcBuffer.add(rawY);
        bwDcSum += rawY;
        if (bwDcBuffer.size() > DC_BUFFER_SIZE) {
            bwDcSum -= bwDcBuffer.removeFirst();
        }
        double dc = bwDcSum / bwDcBuffer.size();

        // 2. Inversi polaritas AC: saat sistol, darah menyerap lebih banyak cahaya (transmisi Y turun)
        double x = -(rawY - dc);

        // 3. Soft-clamping input AC ke rentang [-15.0, 15.0] untuk stabilitas transien
        x = Math.max(-15.0, Math.min(15.0, x));

        // 4. Komputasi Direct Form II Transposed (DF-II-T):
        //    y[n] = b0 * x[n] + w1[n-1]
        //    w1[n] = b1 * x[n] - a1 * y[n] + w2[n-1]
        //    w2[n] = b2 * x[n] - a2 * y[n] + w3[n-1]
        //    w3[n] = b3 * x[n] - a3 * y[n] + w4[n-1]
        //    w4[n] = b4 * x[n] - a4 * y[n]
        double y = B_COEFF[0] * x + wState[0];
        wState[0] = B_COEFF[1] * x - A_COEFF[1] * y + wState[1];
        wState[1] = B_COEFF[2] * x - A_COEFF[2] * y + wState[2];
        wState[2] = B_COEFF[3] * x - A_COEFF[3] * y + wState[3];
        wState[3] = B_COEFF[4] * x - A_COEFF[4] * y;

        // 5. Simpan ke rolling buffer untuk perhitungan ambang batas adaptif deteksi puncak
        ppgRollingWindow.add(y);
        if (ppgRollingWindow.size() > PPG_WINDOW_SIZE) {
            ppgRollingWindow.removeFirst();
        }

        return y;
    }

    /**
     * Min-Max Scaling untuk Noise Reference (U & V) dinormalisasikan ke rentang [-1.0, 1.0].
     * Titik 0.0 merepresentasikan baseline diam netral (resting equilibrium).
     * Fluktuasi positif/negatif merepresentasikan arah dan magnitudo pergeseran mikroskopis jaringan.
     */
    public double[] getScaledNoiseRef(double u, double v) {
        uBuffer.add(u);
        vBuffer.add(v);
        if (uBuffer.size() > NOISE_WINDOW_SIZE) uBuffer.removeFirst();
        if (vBuffer.size() > NOISE_WINDOW_SIZE) vBuffer.removeFirst();

        double uMin = Double.MAX_VALUE, uMax = -Double.MAX_VALUE;
        for (double val : uBuffer) {
            if (val < uMin) uMin = val;
            if (val > uMax) uMax = val;
        }

        double vMin = Double.MAX_VALUE, vMax = -Double.MAX_VALUE;
        for (double val : vBuffer) {
            if (val < vMin) vMin = val;
            if (val > vMax) vMax = val;
        }

        // Rentang minimal 0.30 unit untuk mencegah amplifikasi noise kuantisasi saat jari diam absolut
        double uSpan = Math.max(0.30, uMax - uMin);
        double vSpan = Math.max(0.30, vMax - vMin);

        // Petakan ke rentang [-1.0, 1.0] dengan 0.0 sebagai titik tengah
        double uScaled = (((u - uMin) / uSpan) * 2.0) - 1.0;
        double vScaled = (((v - vMin) / vSpan) * 2.0) - 1.0;

        // Clamp ketat ke rentang [-1.0, 1.0]
        uScaled = Math.max(-1.0, Math.min(1.0, uScaled));
        vScaled = Math.max(-1.0, Math.min(1.0, vScaled));

        return new double[]{uScaled, vScaled};
    }

    /**
     * Deteksi Denyut Sistolik Adaptif & Beat-Level Rejection Berbasis Variasi Sinyal U/V.
     * Menggunakan Adaptive Peak-Valley Thresholding yang proporsional terhadap deviasi standar sinyal.
     */
    public BeatEvent processBeatQC(double filteredY, double u, double v, long now) {
        framesSinceLastBeat++;
        currentBeatU.add(u);
        currentBeatV.add(v);

        // Catat lonjakan per-frame pada kanal U dan V (indikator kuat artefak gerak mendadak)
        if (prevU != 0 && prevV != 0) {
            double jumpU = Math.abs(u - prevU);
            double jumpV = Math.abs(v - prevV);
            double currentJump = Math.max(jumpU, jumpV);
            if (currentJump > maxJumpUVInBeat) {
                maxJumpUVInBeat = currentJump;
            }
        }
        prevU = u;
        prevV = v;

        // Hitung deviasi standar sinyal PPG terkini untuk ambang batas adaptif
        double ppgStd = calculateStdDev(ppgRollingWindow);
        if (ppgStd < 0.3) ppgStd = 0.3; // Batas lantai deviasi standar

        // Ambang batas adaptif sistolik (V_up) dan diastolik (V_low)
        double upperThreshold = Math.max(0.25, 0.40 * ppgStd);
        double lowerThreshold = Math.min(-0.15, -0.25 * ppgStd);

        if (filteredY > upperThreshold) {
            isPeakArmed = true;
            if (filteredY > peakCandidate) {
                peakCandidate = filteredY;
            }
        }

        // Ketika sinyal menukik ke bawah lowerThreshold setelah mencapai puncak
        if (isPeakArmed && filteredY < lowerThreshold) {
            if (framesSinceLastBeat >= BEAT_INTERVAL_MIN_FRAMES) { // Refractory period (~300ms)
                totalBeats++;

                // Hitung noise energi dari U dan V selama interval denyut ini
                double uStd = calculateStdDev(currentBeatU);
                double vStd = calculateStdDev(currentBeatV);
                double noiseScore = uStd + vStd;

                // Threshold Beat-Level Rejection (AD-cPPG):
                // 1. Pada kondisi fisiologis normal bersih tanpa gerak: noiseScore ~ 2.0 s/d 4.5
                // 2. Jika terjadi artefak gerak/pergeseran jari nyata: noiseScore > 6.0 ATAU lonjakan frame > 3.5 unit
                boolean isPass = (noiseScore <= 6.0) && (maxJumpUVInBeat <= 3.5);

                if (isPass) {
                    validBeats++;

                    // 1. Hitung durasi / rentang waktu (beat duration / IBI) denyut valid ini dalam milidetik
                    // Menerapkan Anchor-Beat Logic:
                    // Puncak valid pertama di awal sektor (lastValidBeatTimestamp == 0) hanya bertindak sebagai jangkar referensi (t_anchor),
                    // sehingga jeda acak dari awal penyalaan LED tidak mendistorsi perhitungan IBI fisiologis.
                    // Durasi denyut IBI murni dihitung saat puncak valid kedua, ketiga, dst terdeteksi di dalam sektor yang sama.
                    if (lastValidBeatTimestamp > 0) {
                        long deltaMs = now - lastValidBeatTimestamp;
                        // Rentang fisiologis denyut jantung manusia normal: 350 - 1500 ms (~40 - 171 BPM)
                        if (deltaMs >= 350 && deltaMs <= 1500) {
                            validBeatDurationsMs.add((double) deltaMs);
                            if (validBeatDurationsMs.size() > MAX_VALID_BEAT_INTERVALS) {
                                validBeatDurationsMs.removeFirst();
                            }

                            // 2. Hitung rata-rata rentang waktu beat valid
                            double sumDuration = 0;
                            for (double dur : validBeatDurationsMs) {
                                sumDuration += dur;
                            }
                            double avgBeatDurationMs = sumDuration / validBeatDurationsMs.size();

                            // 3. Estimasi Heart-Beat BPM:
                            //    BPM = 60.000 ms / rata-rata rentang waktu per beat (ms)
                            if (avgBeatDurationMs > 0) {
                                double estimatedBpm = 60000.0 / avgBeatDurationMs;
                                if (estimatedBpm >= 40.0 && estimatedBpm <= 180.0) {
                                    if (currentBpm == 0) {
                                        currentBpm = estimatedBpm;
                                    } else {
                                        // Moving average filter untuk kestabilan pembacaan visual
                                        currentBpm = (0.70 * currentBpm) + (0.30 * estimatedBpm);
                                    }
                                }
                            }
                        }
                    }

                    // Perbarui anchor timestamp untuk denyut valid terkini
                    lastValidBeatTimestamp = now;
                } else {
                    // BEAT DITOLAK (REJECTED BEAT):
                    // Tidak dimasukkan ke buffer validBeatDurationsMs.
                    // currentBpm tetap mempertahankan nilai valid stabil terakhir (di-hold).
                }

                framesSinceLastBeat = 0;
                isPeakArmed = false;

                double beatPeak = peakCandidate;
                peakCandidate = 0;
                currentBeatU.clear();
                currentBeatV.clear();
                maxJumpUVInBeat = 0;

                return new BeatEvent(true, isPass, beatPeak, currentBpm, noiseScore);
            }
            isPeakArmed = false;
        }

        return new BeatEvent(false, false, 0, currentBpm, 0);
    }

    private double calculateStdDev(LinkedList<Double> list) {
        if (list.size() < 2) return 0;
        double sum = 0;
        for (double v : list) sum += v;
        double mean = sum / list.size();
        double varSum = 0;
        for (double v : list) {
            varSum += (v - mean) * (v - mean);
        }
        return Math.sqrt(varSum / (list.size() - 1));
    }

    public double getQualityScore() {
        if (totalBeats == 0) return 100.0;
        return ((double) validBeats / totalBeats) * 100.0;
    }

    public int getValidBeats() { return validBeats; }
    public int getTotalBeats() { return totalBeats; }
    public double getCurrentBpm() { return currentBpm; }

    /**
     * Mendapatkan estimasi deviasi standar sinyal PPG terkini (rolling window 60 frame ~2.2s).
     * Digunakan untuk memantau batas tekanan kontak jari secara real-time.
     */
    public double getLivePpgStd() {
        return calculateStdDev(ppgRollingWindow);
    }

    public double getAverageBeatDurationMs() {
        if (validBeatDurationsMs.isEmpty()) return 0;
        double sum = 0;
        for (double d : validBeatDurationsMs) sum += d;
        return sum / validBeatDurationsMs.size();
    }

    public void reset() {
        basicDcBuffer.clear();
        basicDcSum = 0;
        bwDcBuffer.clear();
        bwDcSum = 0;
        maBuffer.clear();
        maSum = 0;
        Arrays.fill(wState, 0.0);
        ppgRollingWindow.clear();
        uBuffer.clear();
        vBuffer.clear();
        currentBeatU.clear();
        currentBeatV.clear();
        validBeatDurationsMs.clear();
        prevU = 0;
        prevV = 0;
        maxJumpUVInBeat = 0;
        isPeakArmed = false;
        peakCandidate = 0;
        framesSinceLastBeat = 0;
        lastValidBeatTimestamp = 0;
        totalBeats = 0;
        validBeats = 0;
        currentBpm = 0;
    }
}
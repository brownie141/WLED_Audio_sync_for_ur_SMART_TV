package com.gathin.wledaudiosync;

/**
 * Converts Android Visualizer FFT + waveform buffers into WLED-compatible
 * 16-band GEQ values, smoothed AGC levels, zero-crossings, and beat triggers.
 */
public class AudioDspProcessor {
    // 16 perceptual frequency band boundaries in Hz (sub-bass to upper treble)
    private static final float[] BAND_EDGES_HZ = {
            40f, 75f, 115f, 165f, 230f, 320f, 440f, 600f,
            820f, 1120f, 1520f, 2060f, 2800f, 3800f, 5200f, 7200f, 10500f
    };

    private final float[] smoothedBands = new float[16];
    private float smoothedLevel = 0f;
    private float agcFloor = 18f;
    private float agcPeak = 65f;
    private float beatEnergyAvg = 10f;
    private long lastBeatMs = 0L;
    private int frameCounter = 0;

    public void reset() {
        for (int i = 0; i < 16; i++) {
            smoothedBands[i] = 0f;
        }
        smoothedLevel = 0f;
        agcFloor = 18f;
        agcPeak = 65f;
        beatEnergyAvg = 10f;
        lastBeatMs = 0L;
        frameCounter = 0;
    }

    public AudioAnalysisResult process(
            byte[] fftBytes,
            byte[] waveBytes,
            int samplingRateHz,
            float sensitivity,
            float smoothing,
            int noiseGate,
            long nowMs) {

        AudioAnalysisResult result = new AudioAnalysisResult();
        result.frameCounter = frameCounter++ & 0xFF;

        int zeroCrossings = 0;
        double rmsSum = 0.0;
        boolean waveActive = false;
        if (waveBytes != null && waveBytes.length > 1) {
            int prev = (waveBytes[0] & 0xFF) - 128;
            rmsSum += prev * prev;
            if (prev != 0) waveActive = true;
            for (int i = 1; i < waveBytes.length; i++) {
                int sample = (waveBytes[i] & 0xFF) - 128;
                rmsSum += sample * sample;
                if (sample != 0) waveActive = true;
                if ((prev < 0 && sample >= 0) || (prev >= 0 && sample < 0)) {
                    zeroCrossings++;
                }
                prev = sample;
            }
            rmsSum = Math.sqrt(rmsSum / waveBytes.length);
        }
        result.zeroCrossingCount = zeroCrossings;

        int captureSize = fftBytes != null ? fftBytes.length : 0;
        int numBins = captureSize / 2;
        float binHz = (numBins > 0 && samplingRateHz > 0)
                ? (samplingRateHz / (float) captureSize)
                : 46.875f;

        float maxBinMag = 0f;
        int maxBinIdx = 1;
        boolean fftActive = false;

        float[] rawBands = new float[16];
        if (fftBytes != null && numBins > 2) {
            // Compute bin magnitudes once
            float[] binMags = new float[numBins];
            for (int k = 1; k < numBins; k++) {
                float re = fftBytes[2 * k];
                float im = fftBytes[2 * k + 1];
                float mag = (float) Math.hypot(re, im);
                binMags[k] = mag;
                if (mag > 0.01f) fftActive = true;
                if (k * binHz >= 40f && mag > maxBinMag) {
                    maxBinMag = mag;
                    maxBinIdx = k;
                }
            }

            for (int b = 0; b < 16; b++) {
                float fLow = BAND_EDGES_HZ[b];
                float fHigh = BAND_EDGES_HZ[b + 1];
                int kStart = Math.max(1, (int) Math.floor(fLow / binHz));
                int kEnd = Math.min(numBins - 1, (int) Math.ceil(fHigh / binHz));
                if (kEnd < kStart) kEnd = kStart;

                float peak = 0f;
                float sum = 0f;
                int count = 0;
                for (int k = kStart; k <= kEnd; k++) {
                    float m = binMags[k];
                    if (m > peak) peak = m;
                    sum += m;
                    count++;
                }
                float mean = count > 0 ? (sum / count) : 0f;
                // Blend peak & mean so narrow tones and broadband music both drive the band
                float bandVal = 0.65f * peak + 0.35f * mean;
                // Mild high-frequency tilt compensation (natural audio rolls off ~3-6 dB/octave)
                float tilt = 1.0f + (b * 0.13f);
                // Scale into ~0..255 range (Android FFT byte magnitudes typically reach 30..140)
                rawBands[b] = bandVal * tilt * 2.1f * sensitivity;
            }
        }

        result.silent = !waveActive && !fftActive;

        // Raw overall level from waveform RMS + FFT energy
        float waveLevel = (float) (rmsSum * 3.4f * sensitivity);
        float bandAvg = 0f;
        for (int b = 0; b < 16; b++) {
            bandAvg += rawBands[b];
        }
        bandAvg /= 16f;
        float rawLevel = Math.max(waveLevel, bandAvg * 1.15f);

        // Noise gate
        if (rawLevel < noiseGate) {
            rawLevel = 0f;
        }
        rawLevel = clamp(rawLevel, 0f, 255f);

        // Adaptive AGC for smooth sampleSmth / sampleAgc
        if (rawLevel > agcPeak) {
            agcPeak = 0.7f * agcPeak + 0.3f * rawLevel;
        } else {
            agcPeak = Math.max(40f, 0.992f * agcPeak + 0.008f * rawLevel);
        }
        if (rawLevel > 0f && rawLevel < agcFloor) {
            agcFloor = 0.9f * agcFloor + 0.1f * rawLevel;
        } else {
            agcFloor = 0.995f * agcFloor + 0.005f * Math.min(rawLevel, 25f);
        }

        float span = Math.max(25f, agcPeak - agcFloor * 0.5f);
        float agcNormalized = rawLevel <= 0f ? 0f : clamp(((rawLevel - agcFloor * 0.3f) / span) * 235f, 0f, 255f);

        float alpha = clamp(smoothing, 0f, 0.85f);
        smoothedLevel = alpha * smoothedLevel + (1f - alpha) * agcNormalized;
        if (rawLevel == 0f && smoothedLevel < 1.0f) {
            smoothedLevel = 0f;
        }

        for (int b = 0; b < 16; b++) {
            float val = rawBands[b] < noiseGate * 1.1f ? 0f : clamp(rawBands[b], 0f, 255f);
            smoothedBands[b] = alpha * smoothedBands[b] + (1f - alpha) * val;
            if (val == 0f && smoothedBands[b] < 1.0f) {
                smoothedBands[b] = 0f;
            }
            result.fftResult[b] = Math.round(clamp(smoothedBands[b], 0f, 255f));
        }

        // Beat / peak detection on bass & kick bands (bands 0..3)
        float bassEnergy = (rawBands[0] * 1.3f + rawBands[1] * 1.2f + rawBands[2] + rawBands[3] * 0.7f) / 4.2f;
        boolean beat = false;
        if (bassEnergy > Math.max(26f, noiseGate * 2.2f)
                && bassEnergy > beatEnergyAvg * 1.36f
                && (nowMs - lastBeatMs) >= 140L) {
            beat = true;
            lastBeatMs = nowMs;
        }
        beatEnergyAvg = 0.92f * beatEnergyAvg + 0.08f * bassEnergy;

        result.sampleRaw = rawLevel;
        result.sampleSmth = smoothedLevel;
        result.sampleAgc = Math.round(clamp(smoothedLevel, 0f, 255f));
        result.samplePeak = beat;
        // Scale Android FFT magnitude (max ~181) into WLED's typical 0..4096 range
        result.fftMagnitude = clamp(maxBinMag * 18.0f * sensitivity, 0f, 4096f);
        result.fftMajorPeakHz = maxBinIdx * binHz;
        return result;
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}

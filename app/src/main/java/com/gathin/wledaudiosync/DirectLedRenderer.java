package com.gathin.wledaudiosync;

/**
 * Renders TV-audio-reactive RGB frames for WLED's Direct Realtime (DRGB/DNRGB) protocol.
 * Allows even plain ESP8266 WLED builds (without AudioReactive usermod) to react to TV audio.
 */
public class DirectLedRenderer {
    private float hueCursor = 0f;
    private float pulseLevel = 0f;
    private float flashEnergy = 0f;

    public void reset() {
        hueCursor = 0f;
        pulseLevel = 0f;
        flashEnergy = 0f;
    }

    public byte[] render(AudioAnalysisResult audio, SyncConfig.DirectEffect effect, int ledCount) {
        int count = Math.max(1, Math.min(1500, ledCount));
        byte[] rgb = new byte[count * 3];

        float energy = Math.min(1f, audio.sampleSmth / 230f);
        if (audio.samplePeak) {
            flashEnergy = 1f;
            hueCursor = (hueCursor + 42f) % 360f;
        } else {
            flashEnergy *= 0.84f;
        }
        pulseLevel = 0.65f * pulseLevel + 0.35f * energy;
        hueCursor = (hueCursor + 0.45f + energy * 1.8f) % 360f;

        switch (effect) {
            case SPECTRUM_BARS:
                renderSpectrumBars(rgb, count, audio);
                break;
            case BASS_PULSE:
                renderBassPulse(rgb, count, audio);
                break;
            case CENTER_BURST:
                renderCenterBurst(rgb, count, audio);
                break;
            case AMBIENT_VU:
                renderAmbientVu(rgb, count, audio);
                break;
            case BEAT_FLASH:
                renderBeatFlash(rgb, count, audio);
                break;
        }
        return rgb;
    }

    private void renderSpectrumBars(byte[] rgb, int count, AudioAnalysisResult audio) {
        for (int i = 0; i < count; i++) {
            float pos = count == 1 ? 0f : (i / (float) (count - 1)) * 15f;
            int b0 = (int) Math.floor(pos);
            int b1 = Math.min(15, b0 + 1);
            float frac = pos - b0;
            float val = (audio.fftResult[b0] * (1f - frac) + audio.fftResult[b1] * frac) / 255f;
            float hue = (pos / 15f) * 260f; // Red bass -> orange -> green -> cyan -> violet treble
            float bri = Math.min(1f, val * 1.15f);
            writeHsv(rgb, i, hue, 0.95f, bri);
        }
    }

    private void renderBassPulse(byte[] rgb, int count, AudioAnalysisResult audio) {
        float bass = (audio.fftResult[0] + audio.fftResult[1] + audio.fftResult[2]) / (3f * 255f);
        float highs = (audio.fftResult[10] + audio.fftResult[11] + audio.fftResult[12]) / (3f * 255f);
        float bri = Math.min(1f, Math.max(bass * 1.2f, pulseLevel * 0.8f));
        float hue = (hueCursor + highs * 90f) % 360f;
        for (int i = 0; i < count; i++) {
            float edge = Math.abs((i / (float) Math.max(1, count - 1)) * 2f - 1f);
            float localBri = Math.max(0f, bri - edge * 0.25f * (1f - flashEnergy));
            writeHsv(rgb, i, (hue + i * (120f / count)) % 360f, 0.92f, localBri);
        }
    }

    private void renderCenterBurst(byte[] rgb, int count, AudioAnalysisResult audio) {
        float half = Math.max(1f, count / 2f);
        float activeSpan = Math.min(1f, pulseLevel * 1.25f + flashEnergy * 0.35f);
        for (int i = 0; i < count; i++) {
            float dist = Math.abs(i - (count - 1) / 2f) / half; // 0 at center, 1 at edges
            int bandIdx = Math.min(15, (int) (dist * 15f));
            float bandAmp = audio.fftResult[bandIdx] / 255f;
            float bri = dist <= activeSpan ? Math.max(0.15f, bandAmp) * (1f - dist * 0.35f) : bandAmp * 0.12f;
            float hue = (hueCursor + dist * 160f) % 360f;
            writeHsv(rgb, i, hue, 0.95f, Math.min(1f, bri));
        }
    }

    private void renderAmbientVu(byte[] rgb, int count, AudioAnalysisResult audio) {
        // Warm-to-cool cinema bias light that never strobes harshly
        float bass = (audio.fftResult[0] + audio.fftResult[1]) / 510f;
        float mid = (audio.fftResult[5] + audio.fftResult[6] + audio.fftResult[7]) / 765f;
        float bri = 0.08f + Math.min(0.92f, pulseLevel * 0.95f);
        float hue = (24f + mid * 180f + bass * 30f) % 360f;
        for (int i = 0; i < count; i++) {
            writeHsv(rgb, i, hue, 0.78f, bri);
        }
    }

    private void renderBeatFlash(byte[] rgb, int count, AudioAnalysisResult audio) {
        float bri = Math.max(pulseLevel * 0.45f, flashEnergy);
        for (int i = 0; i < count; i++) {
            writeHsv(rgb, i, (hueCursor + (i * 45f / count)) % 360f, 0.95f, Math.min(1f, bri));
        }
    }

    private static void writeHsv(byte[] rgb, int index, float hueDeg, float sat, float val) {
        float h = ((hueDeg % 360f) + 360f) % 360f / 60f;
        float c = val * sat;
        float x = c * (1f - Math.abs(h % 2f - 1f));
        float m = val - c;
        float r = 0, g = 0, b = 0;
        if (h < 1f) { r = c; g = x; }
        else if (h < 2f) { r = x; g = c; }
        else if (h < 3f) { g = c; b = x; }
        else if (h < 4f) { g = x; b = c; }
        else if (h < 5f) { r = x; b = c; }
        else { r = c; b = x; }

        int off = index * 3;
        rgb[off] = (byte) Math.max(0, Math.min(255, Math.round((r + m) * 255f)));
        rgb[off + 1] = (byte) Math.max(0, Math.min(255, Math.round((g + m) * 255f)));
        rgb[off + 2] = (byte) Math.max(0, Math.min(255, Math.round((b + m) * 255f)));
    }
}

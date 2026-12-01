package com.gathin.wledaudiosync;

public class AudioAnalysisResult {
    public float sampleRaw;
    public float sampleSmth;
    public int sampleAgc;
    public boolean samplePeak;
    public int frameCounter;
    public final int[] fftResult = new int[16];
    public int zeroCrossingCount;
    public float fftMagnitude;
    public float fftMajorPeakHz;
    public boolean silent;

    public AudioAnalysisResult copy() {
        AudioAnalysisResult out = new AudioAnalysisResult();
        out.sampleRaw = this.sampleRaw;
        out.sampleSmth = this.sampleSmth;
        out.sampleAgc = this.sampleAgc;
        out.samplePeak = this.samplePeak;
        out.frameCounter = this.frameCounter;
        System.arraycopy(this.fftResult, 0, out.fftResult, 0, 16);
        out.zeroCrossingCount = this.zeroCrossingCount;
        out.fftMagnitude = this.fftMagnitude;
        out.fftMajorPeakHz = this.fftMajorPeakHz;
        out.silent = this.silent;
        return out;
    }
}

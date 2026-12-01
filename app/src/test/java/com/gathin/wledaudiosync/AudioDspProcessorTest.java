package com.gathin.wledaudiosync;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AudioDspProcessorTest {

    @Test
    public void testSilentInputProducesZeroAndSilentFlag() {
        AudioDspProcessor dsp = new AudioDspProcessor();
        byte[] fft = new byte[1024];
        byte[] wave = new byte[1024];
        for (int i = 0; i < wave.length; i++) {
            wave[i] = (byte) 128; // silence centered at 128
        }
        AudioAnalysisResult res = dsp.process(fft, wave, 48000, 1.4f, 0.45f, 6, 1000L);
        assertTrue(res.silent);
        assertTrue(res.sampleRaw == 0f);
        assertFalse(res.samplePeak);
    }

    @Test
    public void testBassEnergyDrivesLowBandsAndBeat() {
        AudioDspProcessor dsp = new AudioDspProcessor();
        byte[] fft = new byte[1024];
        byte[] wave = new byte[1024];
        for (int i = 0; i < wave.length; i++) {
            wave[i] = (byte) (128 + (i % 16 < 8 ? 50 : -50));
        }
        // Put strong energy in bin 2 (~93.75 Hz at 48kHz / 1024)
        fft[4] = 90;
        fft[5] = 40;

        AudioAnalysisResult res = dsp.process(fft, wave, 48000, 1.4f, 0.0f, 6, 1000L);
        assertFalse(res.silent);
        assertTrue(res.fftResult[1] > 100);
        assertTrue(res.samplePeak);
        assertTrue(res.fftMajorPeakHz > 80f && res.fftMajorPeakHz < 110f);
        assertTrue(res.zeroCrossingCount > 50);
    }
}

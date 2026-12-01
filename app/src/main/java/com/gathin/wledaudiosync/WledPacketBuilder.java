package com.gathin.wledaudiosync;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds binary UDP packets for WLED:
 * - Audio Sync v2 ("00002", 44 bytes, port 11988)
 * - Audio Sync v1 ("00001", 88 bytes, port 11988)
 * - WLED UDP Realtime DRGB / DNRGB (port 21324)
 */
public final class WledPacketBuilder {
    public static final int AUDIO_SYNC_V2_SIZE = 44;
    public static final int AUDIO_SYNC_V1_SIZE = 88;
    private static final int DRGB_MAX_LEDS = 490;
    private static final int DNRGB_CHUNK_LEDS = 489;

    private WledPacketBuilder() {}

    public static byte[] buildAudioSyncV2Packet(AudioAnalysisResult r) {
        ByteBuffer buf = ByteBuffer.allocate(AUDIO_SYNC_V2_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        // Offset 0..5: "00002\0"
        buf.put("00002".getBytes(StandardCharsets.US_ASCII));
        buf.put((byte) 0);
        // Offset 6..7: pressure[2] (optional sound pressure 8.8 fixed point)
        int pressureInt = Math.max(0, Math.min(255, Math.round(r.sampleSmth)));
        buf.put((byte) pressureInt);
        buf.put((byte) 0);
        // Offset 8..11: float sampleRaw
        buf.putFloat(r.sampleRaw);
        // Offset 12..15: float sampleSmth
        buf.putFloat(r.sampleSmth);
        // Offset 16: uint8_t samplePeak
        buf.put((byte) (r.samplePeak ? 1 : 0));
        // Offset 17: uint8_t frameCounter
        buf.put((byte) (r.frameCounter & 0xFF));
        // Offset 18..33: uint8_t fftResult[16]
        for (int i = 0; i < 16; i++) {
            buf.put((byte) (Math.max(0, Math.min(255, r.fftResult[i])) & 0xFF));
        }
        // Offset 34..35: uint16_t zeroCrossingCount
        buf.putShort((short) Math.max(0, Math.min(65535, r.zeroCrossingCount)));
        // Offset 36..39: float FFT_Magnitude
        buf.putFloat(r.fftMagnitude);
        // Offset 40..43: float FFT_MajorPeak
        buf.putFloat(r.fftMajorPeakHz);
        return buf.array();
    }

    public static byte[] buildAudioSyncV1Packet(AudioAnalysisResult r) {
        ByteBuffer buf = ByteBuffer.allocate(AUDIO_SYNC_V1_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        // Offset 0..5: "00001\0"
        buf.put("00001".getBytes(StandardCharsets.US_ASCII));
        buf.put((byte) 0);
        // Offset 6..37: uint8_t myVals[32]
        for (int i = 0; i < 32; i++) {
            int val = (i < 16) ? r.fftResult[i] : 0;
            buf.put((byte) (val & 0xFF));
        }
        // Offset 38..39: compiler padding to 4-byte int boundary
        buf.put((byte) 0);
        buf.put((byte) 0);
        // Offset 40..43: int sampleAgc
        buf.putInt(r.sampleAgc);
        // Offset 44..47: int sampleRaw
        buf.putInt(Math.round(r.sampleRaw));
        // Offset 48..51: float sampleAvg
        buf.putFloat(r.sampleSmth);
        // Offset 52: bool samplePeak
        buf.put((byte) (r.samplePeak ? 1 : 0));
        // Offset 53..68: uint8_t fftResult[16]
        for (int i = 0; i < 16; i++) {
            buf.put((byte) (Math.max(0, Math.min(255, r.fftResult[i])) & 0xFF));
        }
        // Offset 69..71: compiler padding to 8-byte double boundary
        buf.put((byte) 0);
        buf.put((byte) 0);
        buf.put((byte) 0);
        // Offset 72..79: double FFT_Magnitude
        buf.putDouble(r.fftMagnitude);
        // Offset 80..87: double FFT_MajorPeak
        buf.putDouble(r.fftMajorPeakHz);
        return buf.array();
    }

    public static List<byte[]> buildRealtimeLedPackets(byte[] rgbBytes, int ledCount, int timeoutSeconds) {
        List<byte[]> packets = new ArrayList<>();
        int count = Math.max(1, Math.min(rgbBytes.length / 3, ledCount));
        byte timeout = (byte) Math.max(1, Math.min(255, timeoutSeconds));

        if (count <= DRGB_MAX_LEDS) {
            byte[] pkt = new byte[2 + count * 3];
            pkt[0] = 2; // DRGB
            pkt[1] = timeout;
            System.arraycopy(rgbBytes, 0, pkt, 2, count * 3);
            packets.add(pkt);
            return packets;
        }

        // DNRGB for > 490 LEDs
        int start = 0;
        while (start < count) {
            int chunk = Math.min(DNRGB_CHUNK_LEDS, count - start);
            byte[] pkt = new byte[4 + chunk * 3];
            pkt[0] = 4; // DNRGB
            pkt[1] = timeout;
            pkt[2] = (byte) ((start >> 8) & 0xFF);
            pkt[3] = (byte) (start & 0xFF);
            System.arraycopy(rgbBytes, start * 3, pkt, 4, chunk * 3);
            packets.add(pkt);
            start += chunk;
        }
        return packets;
    }
}

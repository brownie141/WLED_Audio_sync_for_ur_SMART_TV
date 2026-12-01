package com.gathin.wledaudiosync;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertArrayEquals;

public class WledPacketBuilderTest {

    @Test
    public void testAudioSyncV2PacketLayout() {
        AudioAnalysisResult r = new AudioAnalysisResult();
        r.sampleRaw = 123.5f;
        r.sampleSmth = 99.25f;
        r.samplePeak = true;
        r.frameCounter = 210;
        for (int i = 0; i < 16; i++) {
            r.fftResult[i] = i * 15;
        }
        r.zeroCrossingCount = 420;
        r.fftMagnitude = 1850.5f;
        r.fftMajorPeakHz = 140.25f;

        byte[] pkt = WledPacketBuilder.buildAudioSyncV2Packet(r);
        assertEquals(44, pkt.length);

        ByteBuffer buf = ByteBuffer.wrap(pkt).order(ByteOrder.LITTLE_ENDIAN);
        byte[] header = new byte[6];
        buf.get(header);
        assertArrayEquals(new byte[]{'0', '0', '0', '0', '2', 0}, header);

        // pressure[2]
        assertEquals(99, buf.get() & 0xFF);
        assertEquals(0, buf.get() & 0xFF);
        // sampleRaw, sampleSmth
        assertEquals(123.5f, buf.getFloat(), 0.001f);
        assertEquals(99.25f, buf.getFloat(), 0.001f);
        // samplePeak, frameCounter
        assertEquals(1, buf.get() & 0xFF);
        assertEquals(210, buf.get() & 0xFF);
        // fftResult[16]
        for (int i = 0; i < 16; i++) {
            assertEquals(i * 15, buf.get() & 0xFF);
        }
        // zeroCrossingCount
        assertEquals(420, buf.getShort() & 0xFFFF);
        // FFT_Magnitude, FFT_MajorPeak
        assertEquals(1850.5f, buf.getFloat(), 0.01f);
        assertEquals(140.25f, buf.getFloat(), 0.01f);
    }

    @Test
    public void testAudioSyncV1PacketLayout() {
        AudioAnalysisResult r = new AudioAnalysisResult();
        r.sampleAgc = 150;
        r.sampleRaw = 142f;
        r.sampleSmth = 138.5f;
        r.samplePeak = true;
        r.fftResult[0] = 200;
        r.fftResult[15] = 88;
        r.fftMagnitude = 2048.0f;
        r.fftMajorPeakHz = 95.0f;

        byte[] pkt = WledPacketBuilder.buildAudioSyncV1Packet(r);
        assertEquals(88, pkt.length);

        ByteBuffer buf = ByteBuffer.wrap(pkt).order(ByteOrder.LITTLE_ENDIAN);
        byte[] header = new byte[6];
        buf.get(header);
        assertArrayEquals(new byte[]{'0', '0', '0', '0', '1', 0}, header);

        assertEquals(150, buf.getInt(40));
        assertEquals(142, buf.getInt(44));
        assertEquals(138.5f, buf.getFloat(48), 0.001f);
        assertEquals(1, buf.get(52));
        assertEquals(200, buf.get(53) & 0xFF);
        assertEquals(88, buf.get(68) & 0xFF);
        assertEquals(2048.0, buf.getDouble(72), 0.01);
        assertEquals(95.0, buf.getDouble(80), 0.01);
    }

    @Test
    public void testRealtimeDrgbAndDnrgbFraming() {
        byte[] small = new byte[60 * 3];
        small[0] = 10;
        small[1] = 20;
        small[2] = 30;
        List<byte[]> drgb = WledPacketBuilder.buildRealtimeLedPackets(small, 60, 2);
        assertEquals(1, drgb.size());
        assertEquals(2 + 180, drgb.get(0).length);
        assertEquals(2, drgb.get(0)[0]);
        assertEquals(2, drgb.get(0)[1]);
        assertEquals(10, drgb.get(0)[2]);

        byte[] large = new byte[600 * 3];
        List<byte[]> dnrgb = WledPacketBuilder.buildRealtimeLedPackets(large, 600, 3);
        assertEquals(2, dnrgb.size());
        assertEquals(4, dnrgb.get(0)[0]); // DNRGB
        assertEquals(0, dnrgb.get(0)[2]);
        assertEquals(0, dnrgb.get(0)[3]);
        assertEquals(4 + 489 * 3, dnrgb.get(0).length);
        assertEquals(4 + 111 * 3, dnrgb.get(1).length);
        assertEquals(1, dnrgb.get(1)[2] & 0xFF);
        assertEquals(233, dnrgb.get(1)[3] & 0xFF); // 489 = 0x01E9
    }
}

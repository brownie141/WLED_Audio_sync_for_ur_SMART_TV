package com.gathin.wledaudiosync;

import android.content.Context;
import android.content.SharedPreferences;

public class SyncConfig {
    public static final String PREFS_NAME = "wled_audio_sync_prefs";
    public static final String MULTICAST_IP = "239.0.0.1";
    public static final int DEFAULT_AUDIO_SYNC_PORT = 11988;
    public static final int DEFAULT_REALTIME_PORT = 21324;

    public enum Protocol {
        AUDIO_SYNC_V2("Audio Sync v2 (WLED 0.14+)"),
        AUDIO_SYNC_V1("Audio Sync v1 (WLED-SR 0.13)"),
        DIRECT_DRGB("Direct LEDs (DRGB - ESP8266/All)");

        public final String label;

        Protocol(String label) {
            this.label = label;
        }
    }

    public enum TransportMode {
        UNICAST_AND_MULTICAST("Unicast + Multicast"),
        UNICAST_ONLY("Unicast Only"),
        MULTICAST_ONLY("Multicast (239.0.0.1)");

        public final String label;

        TransportMode(String label) {
            this.label = label;
        }
    }

    public enum DirectEffect {
        SPECTRUM_BARS("Spectrum Bars"),
        BASS_PULSE("Bass Pulse"),
        CENTER_BURST("Center Burst"),
        AMBIENT_VU("Ambient Cinema Glow"),
        BEAT_FLASH("Beat Hue Shift");

        public final String label;

        DirectEffect(String label) {
            this.label = label;
        }
    }

    public String targetIp = "";
    public String deviceName = "";
    public Protocol protocol = Protocol.AUDIO_SYNC_V2;
    public TransportMode transportMode = TransportMode.UNICAST_AND_MULTICAST;
    public DirectEffect directEffect = DirectEffect.SPECTRUM_BARS;
    public int audioSyncPort = DEFAULT_AUDIO_SYNC_PORT;
    public int realtimePort = DEFAULT_REALTIME_PORT;
    public int ledCount = 60;
    public float sensitivity = 1.4f;
    public float smoothing = 0.45f;
    public int noiseGate = 6;
    public boolean normalizedScaling = true;
    public boolean autoStartOnBoot = false;

    public static SyncConfig load(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        SyncConfig cfg = new SyncConfig();
        cfg.targetIp = prefs.getString("targetIp", "");
        cfg.deviceName = prefs.getString("deviceName", "");
        cfg.protocol = safeEnum(Protocol.class, prefs.getString("protocol", null), Protocol.AUDIO_SYNC_V2);
        cfg.transportMode = safeEnum(TransportMode.class, prefs.getString("transportMode", null), TransportMode.UNICAST_AND_MULTICAST);
        cfg.directEffect = safeEnum(DirectEffect.class, prefs.getString("directEffect", null), DirectEffect.SPECTRUM_BARS);
        cfg.audioSyncPort = prefs.getInt("audioSyncPort", DEFAULT_AUDIO_SYNC_PORT);
        cfg.realtimePort = prefs.getInt("realtimePort", DEFAULT_REALTIME_PORT);
        cfg.ledCount = clampInt(prefs.getInt("ledCount", 60), 1, 1500);
        cfg.sensitivity = clampFloat(prefs.getFloat("sensitivity", 1.4f), 0.3f, 4.0f);
        cfg.smoothing = clampFloat(prefs.getFloat("smoothing", 0.45f), 0.0f, 0.85f);
        cfg.noiseGate = clampInt(prefs.getInt("noiseGate", 6), 0, 40);
        cfg.normalizedScaling = prefs.getBoolean("normalizedScaling", true);
        cfg.autoStartOnBoot = prefs.getBoolean("autoStartOnBoot", false);
        return cfg;
    }

    public void save(Context context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString("targetIp", targetIp == null ? "" : targetIp.trim())
                .putString("deviceName", deviceName == null ? "" : deviceName)
                .putString("protocol", protocol.name())
                .putString("transportMode", transportMode.name())
                .putString("directEffect", directEffect.name())
                .putInt("audioSyncPort", audioSyncPort)
                .putInt("realtimePort", realtimePort)
                .putInt("ledCount", clampInt(ledCount, 1, 1500))
                .putFloat("sensitivity", clampFloat(sensitivity, 0.3f, 4.0f))
                .putFloat("smoothing", clampFloat(smoothing, 0.0f, 0.85f))
                .putInt("noiseGate", clampInt(noiseGate, 0, 40))
                .putBoolean("normalizedScaling", normalizedScaling)
                .putBoolean("autoStartOnBoot", autoStartOnBoot)
                .apply();
    }

    private static <E extends Enum<E>> E safeEnum(Class<E> cls, String value, E fallback) {
        if (value == null) return fallback;
        try {
            return Enum.valueOf(cls, value);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static float clampFloat(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}

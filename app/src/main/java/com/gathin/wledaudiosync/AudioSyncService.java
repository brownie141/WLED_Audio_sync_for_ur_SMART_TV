package com.gathin.wledaudiosync;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.audiofx.Visualizer;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Foreground service that captures TV global output-mix audio via Android Visualizer(0)
 * and streams UDP packets (Audio Sync v2/v1 or Direct DRGB/DNRGB) to WLED at ~45 FPS.
 */
public class AudioSyncService extends Service {
    public static final String ACTION_START = "com.gathin.wledaudiosync.START";
    public static final String ACTION_STOP = "com.gathin.wledaudiosync.STOP";
    public static final String ACTION_RELOAD_CONFIG = "com.gathin.wledaudiosync.RELOAD_CONFIG";

    private static final String CHANNEL_ID = "wled_audio_sync_channel";
    private static final int NOTIFICATION_ID = 1001;
    private static final long FRAME_INTERVAL_MS = 22L; // ~45 FPS

    public static class LiveSnapshot {
        public final boolean running;
        public final int packetsPerSec;
        public final AudioAnalysisResult audio;
        public final String statusMessage;
        public final boolean audioSilentWarning;

        public LiveSnapshot(boolean running, int packetsPerSec, AudioAnalysisResult audio,
                            String statusMessage, boolean audioSilentWarning) {
            this.running = running;
            this.packetsPerSec = packetsPerSec;
            this.audio = audio;
            this.statusMessage = statusMessage;
            this.audioSilentWarning = audioSilentWarning;
        }
    }

    public interface StatusListener {
        void onStatusChanged(LiveSnapshot snapshot);
    }

    private static final CopyOnWriteArrayList<StatusListener> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile LiveSnapshot latestSnapshot = new LiveSnapshot(
            false, 0, new AudioAnalysisResult(), "Stopped", false);

    public static void addListener(StatusListener listener) {
        LISTENERS.addIfAbsent(listener);
        listener.onStatusChanged(latestSnapshot);
    }

    public static void removeListener(StatusListener listener) {
        LISTENERS.remove(listener);
    }

    public static LiveSnapshot getLatestSnapshot() {
        return latestSnapshot;
    }

    public static boolean isRunning() {
        return latestSnapshot.running;
    }

    private final AtomicBoolean workerActive = new AtomicBoolean(false);
    private volatile SyncConfig config;
    private Thread workerThread;
    private WifiManager.MulticastLock multicastLock;
    private PowerManager.WakeLock wakeLock;

    @Override
    public void onCreate() {
        super.onCreate();
        ensureNotificationChannel();
        config = SyncConfig.load(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            stopStreaming();
            stopSelf();
            return START_NOT_STICKY;
        }
        config = SyncConfig.load(this);
        if (ACTION_RELOAD_CONFIG.equals(action) && workerActive.get()) {
            updateNotification();
            return START_STICKY;
        }
        startForegroundWithNotification();
        startStreaming();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopStreaming();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startForegroundWithNotification() {
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void updateNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification());
        }
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, AudioSyncService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        SyncConfig cfg = config != null ? config : SyncConfig.load(this);
        String target = (cfg.targetIp != null && !cfg.targetIp.isEmpty())
                ? cfg.targetIp : SyncConfig.MULTICAST_IP;
        String text = cfg.protocol.label + " -> " + target;

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setOngoing(true)
                .setContentIntent(openPi)
                .addAction(android.R.drawable.ic_media_pause, getString(R.string.action_stop), stopPi)
                .build();
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void startStreaming() {
        if (!workerActive.compareAndSet(false, true)) {
            return;
        }
        acquireLocks();
        workerThread = new Thread(this::runStreamLoop, "WledAudioSyncLoop");
        workerThread.setPriority(Thread.MAX_PRIORITY);
        workerThread.start();
    }

    private void stopStreaming() {
        workerActive.set(false);
        if (workerThread != null) {
            workerThread.interrupt();
            try {
                workerThread.join(600);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            workerThread = null;
        }
        releaseLocks();
        publishSnapshot(new LiveSnapshot(false, 0, new AudioAnalysisResult(), "Stopped", false));
    }

    private void runStreamLoop() {
        Visualizer visualizer = null;
        DatagramSocket socket = null;
        AudioDspProcessor dsp = new AudioDspProcessor();
        DirectLedRenderer renderer = new DirectLedRenderer();

        byte[] fftBuf = null;
        byte[] waveBuf = null;
        int samplingRateHz = 48000;
        boolean lastNormalized = config.normalizedScaling;

        long ppsWindowStart = System.currentTimeMillis();
        int ppsCounter = 0;
        int currentPps = 0;
        int silentFrames = 0;
        String cachedTargetIp = null;
        InetAddress cachedUnicastAddr = null;
        InetAddress multicastAddr = null;

        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            multicastAddr = InetAddress.getByName(SyncConfig.MULTICAST_IP);

            while (workerActive.get()) {
                long frameStart = System.currentTimeMillis();
                SyncConfig cfg = this.config;

                if (visualizer == null || cfg.normalizedScaling != lastNormalized) {
                    releaseVisualizer(visualizer);
                    visualizer = null;
                    lastNormalized = cfg.normalizedScaling;
                    try {
                        visualizer = createVisualizer(cfg.normalizedScaling);
                        int capSize = visualizer.getCaptureSize();
                        fftBuf = new byte[capSize];
                        waveBuf = new byte[capSize];
                        int rateMilliHz = visualizer.getSamplingRate();
                        samplingRateHz = rateMilliHz > 0 ? rateMilliHz / 1000 : 48000;
                    } catch (Exception e) {
                        publishSnapshot(new LiveSnapshot(true, 0, new AudioAnalysisResult(),
                                "Audio capture init failed: " + e.getMessage(), false));
                        sleepQuietly(1000);
                        continue;
                    }
                }

                int fftStatus = visualizer.getFft(fftBuf);
                int waveStatus = visualizer.getWaveForm(waveBuf);
                if (fftStatus != Visualizer.SUCCESS && waveStatus != Visualizer.SUCCESS) {
                    releaseVisualizer(visualizer);
                    visualizer = null;
                    publishSnapshot(new LiveSnapshot(true, currentPps, new AudioAnalysisResult(),
                            "Reconnecting audio capture...", false));
                    sleepQuietly(300);
                    continue;
                }

                AudioAnalysisResult analysis = dsp.process(
                        fftStatus == Visualizer.SUCCESS ? fftBuf : null,
                        waveStatus == Visualizer.SUCCESS ? waveBuf : null,
                        samplingRateHz,
                        cfg.sensitivity,
                        cfg.smoothing,
                        cfg.noiseGate,
                        frameStart);

                if (analysis.silent) {
                    silentFrames++;
                } else {
                    silentFrames = 0;
                }

                // Resolve unicast address only when IP changes
                String ipStr = cfg.targetIp != null ? cfg.targetIp.trim() : "";
                if (!ipStr.equals(cachedTargetIp)) {
                    cachedTargetIp = ipStr;
                    cachedUnicastAddr = null;
                    if (!ipStr.isEmpty()) {
                        try {
                            cachedUnicastAddr = InetAddress.getByName(ipStr);
                        } catch (Exception ignored) {}
                    }
                }

                String sendError = null;
                int sentThisFrame = 0;
                try {
                    if (cfg.protocol == SyncConfig.Protocol.DIRECT_DRGB) {
                        if (cachedUnicastAddr != null) {
                            byte[] rgb = renderer.render(analysis, cfg.directEffect, cfg.ledCount);
                            List<byte[]> packets = WledPacketBuilder.buildRealtimeLedPackets(rgb, cfg.ledCount, 2);
                            for (byte[] pkt : packets) {
                                socket.send(new DatagramPacket(pkt, pkt.length, cachedUnicastAddr, cfg.realtimePort));
                                sentThisFrame++;
                            }
                        } else {
                            sendError = "Set WLED IP address for Direct LED mode";
                        }
                    } else {
                        byte[] pkt = cfg.protocol == SyncConfig.Protocol.AUDIO_SYNC_V2
                                ? WledPacketBuilder.buildAudioSyncV2Packet(analysis)
                                : WledPacketBuilder.buildAudioSyncV1Packet(analysis);

                        boolean sendUnicast = cfg.transportMode != SyncConfig.TransportMode.MULTICAST_ONLY
                                && cachedUnicastAddr != null;
                        boolean sendMulticast = cfg.transportMode != SyncConfig.TransportMode.UNICAST_ONLY;

                        if (sendUnicast) {
                            socket.send(new DatagramPacket(pkt, pkt.length, cachedUnicastAddr, cfg.audioSyncPort));
                            sentThisFrame++;
                        }
                        if (sendMulticast && multicastAddr != null) {
                            socket.send(new DatagramPacket(pkt, pkt.length, multicastAddr, cfg.audioSyncPort));
                            sentThisFrame++;
                        }
                        if (!sendUnicast && !sendMulticast) {
                            sendError = "Set WLED IP address or enable Multicast";
                        }
                    }
                } catch (Exception e) {
                    sendError = "UDP error: " + e.getMessage();
                }

                if (sentThisFrame > 0) {
                    ppsCounter++;
                }
                long now = System.currentTimeMillis();
                if (now - ppsWindowStart >= 1000L) {
                    currentPps = ppsCounter;
                    ppsCounter = 0;
                    ppsWindowStart = now;
                }

                String statusMsg;
                if (sendError != null) {
                    statusMsg = sendError;
                } else if (cfg.protocol == SyncConfig.Protocol.DIRECT_DRGB) {
                    statusMsg = "Streaming " + cfg.directEffect.label + " -> " + cachedTargetIp + ":" + cfg.realtimePort;
                } else {
                    String dest = (cfg.transportMode == SyncConfig.TransportMode.MULTICAST_ONLY || cachedUnicastAddr == null)
                            ? SyncConfig.MULTICAST_IP
                            : (cfg.transportMode == SyncConfig.TransportMode.UNICAST_ONLY ? cachedTargetIp : cachedTargetIp + " + Multicast");
                    statusMsg = "Streaming " + cfg.protocol.label + " -> " + dest + ":" + cfg.audioSyncPort;
                }

                boolean silentWarn = silentFrames > 90; // ~2 seconds of complete digital zero
                publishSnapshot(new LiveSnapshot(true, currentPps, analysis.copy(), statusMsg, silentWarn));

                long elapsed = System.currentTimeMillis() - frameStart;
                long sleepMs = FRAME_INTERVAL_MS - elapsed;
                if (sleepMs > 0) {
                    sleepQuietly(sleepMs);
                }
            }
        } catch (Exception e) {
            publishSnapshot(new LiveSnapshot(false, 0, new AudioAnalysisResult(),
                    "Stopped: " + e.getMessage(), false));
        } finally {
            releaseVisualizer(visualizer);
            if (socket != null) {
                socket.close();
            }
        }
    }

    private static Visualizer createVisualizer(boolean normalizedScaling) {
        Visualizer v = new Visualizer(0);
        v.setEnabled(false);
        int[] range = Visualizer.getCaptureSizeRange();
        int desired = Math.min(1024, range[1]);
        desired = Math.max(desired, range[0]);
        v.setCaptureSize(desired);
        v.setScalingMode(normalizedScaling
                ? Visualizer.SCALING_MODE_NORMALIZED
                : Visualizer.SCALING_MODE_AS_PLAYED);
        try {
            v.setMeasurementMode(Visualizer.MEASUREMENT_MODE_PEAK_RMS);
        } catch (Exception ignored) {}
        v.setEnabled(true);
        return v;
    }

    private static void releaseVisualizer(Visualizer v) {
        if (v != null) {
            try {
                v.setEnabled(false);
            } catch (Exception ignored) {}
            try {
                v.release();
            } catch (Exception ignored) {}
        }
    }

    private void acquireLocks() {
        try {
            WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wifi != null && multicastLock == null) {
                multicastLock = wifi.createMulticastLock("WledAudioSyncMulticast");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Exception ignored) {}
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WledAudioSync::StreamLock");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            }
        } catch (Exception ignored) {}
    }

    private void releaseLocks() {
        try {
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
        } catch (Exception ignored) {}
        multicastLock = null;
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {}
        wakeLock = null;
    }

    private static void publishSnapshot(LiveSnapshot snapshot) {
        latestSnapshot = snapshot;
        for (StatusListener listener : LISTENERS) {
            listener.onStatusChanged(snapshot);
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

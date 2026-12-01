package com.gathin.wledaudiosync;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_PERMISSIONS = 2001;

    private SyncConfig config;
    private WledDiscovery discovery;

    private TextView tvStatusDetail;
    private TextView tvStatusBadge;
    private TextView tvSilentWarning;
    private SpectrumView spectrumView;
    private Button btnToggleSync;
    private TextView tvTargetSummary;
    private Button btnScanWled;
    private Button btnManualIp;
    private LinearLayout discoveredContainer;
    private Button btnProtocol;
    private Button btnSecondaryMode;
    private LinearLayout rowLedCount;
    private TextView tvLedCount;
    private TextView tvSensitivity;
    private TextView tvSmoothing;
    private TextView tvNoiseGate;
    private Button btnVolumeMode;
    private Button btnAutoBoot;

    private final AudioSyncService.StatusListener statusListener = snapshot -> runOnUiThread(() -> {
        updateLiveUi(snapshot);
    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        config = SyncConfig.load(this);
        discovery = new WledDiscovery(this);

        bindViews();
        wireActions();
        refreshConfigUi();
        btnToggleSync.requestFocus();
    }

    @Override
    protected void onStart() {
        super.onStart();
        AudioSyncService.addListener(statusListener);
    }

    @Override
    protected void onStop() {
        AudioSyncService.removeListener(statusListener);
        super.onStop();
    }

    private void bindViews() {
        tvStatusDetail = findViewById(R.id.tvStatusDetail);
        tvStatusBadge = findViewById(R.id.tvStatusBadge);
        tvSilentWarning = findViewById(R.id.tvSilentWarning);
        spectrumView = findViewById(R.id.spectrumView);
        btnToggleSync = findViewById(R.id.btnToggleSync);
        tvTargetSummary = findViewById(R.id.tvTargetSummary);
        btnScanWled = findViewById(R.id.btnScanWled);
        btnManualIp = findViewById(R.id.btnManualIp);
        discoveredContainer = findViewById(R.id.discoveredContainer);
        btnProtocol = findViewById(R.id.btnProtocol);
        btnSecondaryMode = findViewById(R.id.btnSecondaryMode);
        rowLedCount = findViewById(R.id.rowLedCount);
        tvLedCount = findViewById(R.id.tvLedCount);
        tvSensitivity = findViewById(R.id.tvSensitivity);
        tvSmoothing = findViewById(R.id.tvSmoothing);
        tvNoiseGate = findViewById(R.id.tvNoiseGate);
        btnVolumeMode = findViewById(R.id.btnVolumeMode);
        btnAutoBoot = findViewById(R.id.btnAutoBoot);
    }

    private void wireActions() {
        btnToggleSync.setOnClickListener(v -> {
            if (AudioSyncService.isRunning()) {
                stopSyncService();
            } else {
                startSyncWithPermissionCheck();
            }
        });

        btnScanWled.setOnClickListener(v -> startWledScan());
        btnManualIp.setOnClickListener(v -> showManualIpDialog());

        btnProtocol.setOnClickListener(v -> {
            SyncConfig.Protocol[] values = SyncConfig.Protocol.values();
            config.protocol = values[(config.protocol.ordinal() + 1) % values.length];
            saveAndNotifyService();
            refreshConfigUi();
        });

        btnSecondaryMode.setOnClickListener(v -> {
            if (config.protocol == SyncConfig.Protocol.DIRECT_DRGB) {
                SyncConfig.DirectEffect[] fx = SyncConfig.DirectEffect.values();
                config.directEffect = fx[(config.directEffect.ordinal() + 1) % fx.length];
            } else {
                SyncConfig.TransportMode[] modes = SyncConfig.TransportMode.values();
                config.transportMode = modes[(config.transportMode.ordinal() + 1) % modes.length];
            }
            saveAndNotifyService();
            refreshConfigUi();
        });

        findViewById(R.id.btnLedMinus).setOnClickListener(v -> adjustLedCount(-10));
        findViewById(R.id.btnLedPlus).setOnClickListener(v -> adjustLedCount(10));

        findViewById(R.id.btnSensMinus).setOnClickListener(v -> adjustSensitivity(-0.1f));
        findViewById(R.id.btnSensPlus).setOnClickListener(v -> adjustSensitivity(0.1f));

        findViewById(R.id.btnSmoothMinus).setOnClickListener(v -> adjustSmoothing(-0.05f));
        findViewById(R.id.btnSmoothPlus).setOnClickListener(v -> adjustSmoothing(0.05f));

        findViewById(R.id.btnGateMinus).setOnClickListener(v -> adjustNoiseGate(-2));
        findViewById(R.id.btnGatePlus).setOnClickListener(v -> adjustNoiseGate(2));

        btnVolumeMode.setOnClickListener(v -> {
            config.normalizedScaling = !config.normalizedScaling;
            saveAndNotifyService();
            refreshConfigUi();
        });

        btnAutoBoot.setOnClickListener(v -> {
            config.autoStartOnBoot = !config.autoStartOnBoot;
            saveAndNotifyService();
            refreshConfigUi();
        });
    }

    private void adjustLedCount(int delta) {
        config.ledCount = Math.max(1, Math.min(1500, config.ledCount + delta));
        saveAndNotifyService();
        refreshConfigUi();
    }

    private void adjustSensitivity(float delta) {
        config.sensitivity = Math.max(0.3f, Math.min(4.0f, Math.round((config.sensitivity + delta) * 10f) / 10f));
        saveAndNotifyService();
        refreshConfigUi();
    }

    private void adjustSmoothing(float delta) {
        config.smoothing = Math.max(0.0f, Math.min(0.85f, Math.round((config.smoothing + delta) * 100f) / 100f));
        saveAndNotifyService();
        refreshConfigUi();
    }

    private void adjustNoiseGate(int delta) {
        config.noiseGate = Math.max(0, Math.min(40, config.noiseGate + delta));
        saveAndNotifyService();
        refreshConfigUi();
    }

    private void saveAndNotifyService() {
        config.save(this);
        if (AudioSyncService.isRunning()) {
            Intent intent = new Intent(this, AudioSyncService.class)
                    .setAction(AudioSyncService.ACTION_RELOAD_CONFIG);
            startService(intent);
        }
    }

    private void refreshConfigUi() {
        String ipText = (config.targetIp != null && !config.targetIp.isEmpty())
                ? (config.deviceName != null && !config.deviceName.isEmpty()
                        ? config.deviceName + " (" + config.targetIp + ")"
                        : config.targetIp)
                : "Multicast 239.0.0.1 (no IP set)";
        tvTargetSummary.setText("Target WLED: " + ipText);

        btnProtocol.setText("Protocol: " + config.protocol.label);
        if (config.protocol == SyncConfig.Protocol.DIRECT_DRGB) {
            btnSecondaryMode.setText("Direct Effect: " + config.directEffect.label);
            rowLedCount.setVisibility(View.VISIBLE);
        } else {
            btnSecondaryMode.setText("Delivery: " + config.transportMode.label);
            rowLedCount.setVisibility(View.GONE);
        }

        tvLedCount.setText(String.valueOf(config.ledCount));
        tvSensitivity.setText(String.format(Locale.US, "%.1fx", config.sensitivity));
        tvSmoothing.setText(String.format(Locale.US, "%d%%", Math.round(config.smoothing * 100f)));
        tvNoiseGate.setText(String.valueOf(config.noiseGate));
        btnVolumeMode.setText(config.normalizedScaling
                ? "Volume: Normalized (All TV Volumes)"
                : "Volume: Follow TV Volume");
        btnAutoBoot.setText("Start on TV Boot: " + (config.autoStartOnBoot ? "ON" : "OFF"));
    }

    private void updateLiveUi(AudioSyncService.LiveSnapshot snap) {
        if (snap.running) {
            btnToggleSync.setText("Stop Audio Sync");
            btnToggleSync.setBackgroundResource(R.drawable.tv_stop_btn_bg);
            tvStatusBadge.setText("LIVE • " + snap.packetsPerSec + " pkt/s");
            tvStatusBadge.setTextColor(0xFF00D4AA);
        } else {
            btnToggleSync.setText("Start Audio Sync");
            btnToggleSync.setBackgroundResource(R.drawable.tv_primary_btn_bg);
            tvStatusBadge.setText("STOPPED • 0 pkt/s");
            tvStatusBadge.setTextColor(0xFF9AA8BC);
        }
        tvStatusDetail.setText(snap.statusMessage);
        tvSilentWarning.setVisibility(snap.running && snap.audioSilentWarning ? View.VISIBLE : View.GONE);
        spectrumView.updateAudio(snap.audio);
    }

    private void startWledScan() {
        if (discovery.isScanning()) {
            return;
        }
        btnScanWled.setText("Scanning...");
        btnScanWled.setEnabled(false);
        discoveredContainer.removeAllViews();

        discovery.startScan(new WledDiscovery.Listener() {
            @Override
            public void onDeviceFound(WledDevice device) {
                addDiscoveredButton(device);
            }

            @Override
            public void onScanFinished(List<WledDevice> devices) {
                btnScanWled.setText("Scan Wi-Fi / LAN");
                btnScanWled.setEnabled(true);
                if (devices.isEmpty()) {
                    Toast.makeText(MainActivity.this,
                            "No WLED devices answered on LAN. Try Enter WLED IP.",
                            Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private void addDiscoveredButton(WledDevice device) {
        Button btn = new Button(this, null, 0, R.style.TvButton);
        btn.setText("Use " + device.getSummary());
        btn.setTextSize(13f);
        btn.setAllCaps(false);
        btn.setTextColor(0xFFF3F6FA);
        btn.setBackgroundResource(R.drawable.tv_btn_bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = 6;
        btn.setLayoutParams(lp);
        btn.setOnClickListener(v -> {
            config.targetIp = device.ip;
            config.deviceName = device.name;
            if (device.ledCount > 0) {
                config.ledCount = device.ledCount;
            }
            if ("esp8266".equalsIgnoreCase(device.arch)) {
                Toast.makeText(this,
                        "ESP8266 detected! Tip: Use 'Direct LEDs (DRGB)' if AudioReactive isn't installed.",
                        Toast.LENGTH_LONG).show();
            }
            saveAndNotifyService();
            refreshConfigUi();
            btnToggleSync.requestFocus();
        });
        discoveredContainer.addView(btn);
    }

    private void showManualIpDialog() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("e.g. 192.168.1.105");
        input.setText(config.targetIp);
        input.setTextColor(0xFFF3F6FA);
        input.setHintTextColor(0xFF7B8798);

        new AlertDialog.Builder(this)
                .setTitle("Enter WLED IP Address")
                .setMessage("Leave blank to use Multicast (239.0.0.1) only.")
                .setView(input)
                .setPositiveButton("Save", (d, which) -> {
                    String entered = input.getText().toString().trim();
                    config.targetIp = entered;
                    config.deviceName = "";
                    saveAndNotifyService();
                    refreshConfigUi();
                    if (!entered.isEmpty()) {
                        probeSingleDevice(entered);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void probeSingleDevice(String ip) {
        new Thread(() -> {
            WledDevice dev = WledDiscovery.probeWledHttp(ip, 1000);
            if (dev != null) {
                runOnUiThread(() -> {
                    config.deviceName = dev.name;
                    if (dev.ledCount > 0) {
                        config.ledCount = dev.ledCount;
                    }
                    saveAndNotifyService();
                    refreshConfigUi();
                    Toast.makeText(this, "Found " + dev.getSummary(), Toast.LENGTH_SHORT).show();
                });
            }
        }, "WledSingleProbe").start();
    }

    private void startSyncWithPermissionCheck() {
        boolean hasAudio = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        boolean needsPostNotif = Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(this, "android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED;

        if (!hasAudio) {
            if (ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)) {
                Toast.makeText(this, R.string.permission_rationale, Toast.LENGTH_LONG).show();
            }
            String[] perms = needsPostNotif
                    ? new String[]{Manifest.permission.RECORD_AUDIO, "android.permission.POST_NOTIFICATIONS"}
                    : new String[]{Manifest.permission.RECORD_AUDIO};
            ActivityCompat.requestPermissions(this, perms, REQ_PERMISSIONS);
            return;
        }
        startSyncService();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) {
                startSyncService();
            } else {
                Toast.makeText(this,
                        "Audio permission denied. You can also grant it via ADB.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void startSyncService() {
        Intent svc = new Intent(this, AudioSyncService.class).setAction(AudioSyncService.ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svc);
        } else {
            startService(svc);
        }
    }

    private void stopSyncService() {
        Intent svc = new Intent(this, AudioSyncService.class).setAction(AudioSyncService.ACTION_STOP);
        startService(svc);
    }
}

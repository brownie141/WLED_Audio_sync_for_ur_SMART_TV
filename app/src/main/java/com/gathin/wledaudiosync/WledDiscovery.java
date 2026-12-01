package com.gathin.wledaudiosync;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Discovers WLED controllers on the local network using both mDNS (_wled._tcp / _http._tcp)
 * and a fast /24 subnet HTTP probe on /json/info (handles Ethernet TVs and routers that block mDNS).
 */
public class WledDiscovery {
    public interface Listener {
        void onDeviceFound(WledDevice device);
        void onScanFinished(List<WledDevice> devices);
    }

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean scanning = new AtomicBoolean(false);
    private NsdManager nsdManager;
    private NsdManager.DiscoveryListener wledMdnsListener;

    public WledDiscovery(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public boolean isScanning() {
        return scanning.get();
    }

    public void startScan(Listener listener) {
        if (!scanning.compareAndSet(false, true)) {
            return;
        }
        final Map<String, WledDevice> found = new ConcurrentHashMap<>();
        startMdns(found, listener);

        Thread scanThread = new Thread(() -> {
            try {
                List<String> subnets = getLocalIpv4Prefixes();
                ExecutorService pool = Executors.newFixedThreadPool(24);
                for (String prefix : subnets) {
                    for (int host = 1; host <= 254; host++) {
                        final String ip = prefix + "." + host;
                        pool.execute(() -> {
                            WledDevice dev = probeWledHttp(ip, 350);
                            if (dev != null && found.putIfAbsent(dev.ip, dev) == null) {
                                mainHandler.post(() -> listener.onDeviceFound(dev));
                            }
                        });
                    }
                }
                pool.shutdown();
                pool.awaitTermination(8, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                stopMdns();
                scanning.set(false);
                List<WledDevice> list = new ArrayList<>(found.values());
                Collections.sort(list, (a, b) -> a.ip.compareTo(b.ip));
                mainHandler.post(() -> listener.onScanFinished(list));
            }
        }, "WledSubnetScanner");
        scanThread.start();
    }

    public static WledDevice probeWledHttp(String ip, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + ip + "/json/info");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() != 200) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
            }
            JSONObject json = new JSONObject(sb.toString());
            // Verify this is actually a WLED controller (has "leds" and "ver" or "brand":"WLED")
            if (!json.has("leds") && !"WLED".equalsIgnoreCase(json.optString("brand"))) {
                return null;
            }
            String name = json.optString("name", "WLED");
            String arch = json.optString("arch", "");
            String ver = json.optString("ver", "");
            int ledCount = 0;
            JSONObject leds = json.optJSONObject("leds");
            if (leds != null) {
                ledCount = leds.optInt("count", 0);
            }
            return new WledDevice(ip, name, arch, ver, ledCount);
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private void startMdns(Map<String, WledDevice> found, Listener listener) {
        try {
            nsdManager = (NsdManager) appContext.getSystemService(Context.NSD_SERVICE);
            if (nsdManager == null) return;
            wledMdnsListener = new NsdManager.DiscoveryListener() {
                @Override public void onDiscoveryStarted(String serviceType) {}
                @Override public void onDiscoveryStopped(String serviceType) {}
                @Override public void onStartDiscoveryFailed(String serviceType, int errorCode) {}
                @Override public void onStopDiscoveryFailed(String serviceType, int errorCode) {}
                @Override public void onServiceLost(NsdServiceInfo serviceInfo) {}

                @Override
                public void onServiceFound(NsdServiceInfo serviceInfo) {
                    try {
                        nsdManager.resolveService(serviceInfo, new NsdManager.ResolveListener() {
                            @Override public void onResolveFailed(NsdServiceInfo si, int errorCode) {}

                            @Override
                            public void onServiceResolved(NsdServiceInfo si) {
                                InetAddress host = si.getHost();
                                if (host == null) return;
                                String ip = host.getHostAddress();
                                if (ip == null) return;
                                WledDevice dev = probeWledHttp(ip, 600);
                                if (dev == null) {
                                    dev = new WledDevice(ip, si.getServiceName(), "", "", 0);
                                }
                                WledDevice finalDev = dev;
                                if (found.putIfAbsent(ip, finalDev) == null) {
                                    mainHandler.post(() -> listener.onDeviceFound(finalDev));
                                }
                            }
                        });
                    } catch (Exception ignored) {}
                }
            };
            nsdManager.discoverServices("_wled._tcp.", NsdManager.PROTOCOL_DNS_SD, wledMdnsListener);
        } catch (Exception ignored) {}
    }

    private void stopMdns() {
        try {
            if (nsdManager != null && wledMdnsListener != null) {
                nsdManager.stopServiceDiscovery(wledMdnsListener);
            }
        } catch (Exception ignored) {
        } finally {
            wledMdnsListener = null;
        }
    }

    private static List<String> getLocalIpv4Prefixes() {
        List<String> prefixes = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (!iface.isUp() || iface.isLoopback()) continue;
                Enumeration<InetAddress> addrs = iface.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        String host = addr.getHostAddress();
                        if (host != null) {
                            int lastDot = host.lastIndexOf('.');
                            if (lastDot > 0) {
                                String prefix = host.substring(0, lastDot);
                                if (!prefixes.contains(prefix)) {
                                    prefixes.add(prefix);
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return prefixes;
    }
}

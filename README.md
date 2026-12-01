# WLED TV Audio Sync

Android TV app that captures TV output audio without a microphone (`android.media.audiofx.Visualizer` on session `0`) and streams real-time audio reactivity packets over Wi-Fi/LAN UDP to WLED (ESP32 and ESP8266).

## Protocols Supported
- **Audio Sync v2 (`00002`, 44-byte UDP, port `11988`)** — WLED 0.14+ / MoonModules AudioReactive (Unicast & Multicast `239.0.0.1`)
- **Audio Sync v1 (`00001`, 88-byte UDP, port `11988`)** — Legacy WLED-SR 0.13.x
- **Direct LEDs (`DRGB` / `DNRGB`, port `21324`)** — Works on stock ESP8266 / ESP32 WLED builds without the AudioReactive usermod

## Build & Install (ADB)
```powershell
.\build-and-install.ps1
```

## Author
- **Brownie** — [browinworks.in](https://browinworks.in)

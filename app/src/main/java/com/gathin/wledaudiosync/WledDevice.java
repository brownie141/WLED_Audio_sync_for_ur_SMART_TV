package com.gathin.wledaudiosync;

public class WledDevice {
    public final String ip;
    public final String name;
    public final String arch;
    public final String version;
    public final int ledCount;

    public WledDevice(String ip, String name, String arch, String version, int ledCount) {
        this.ip = ip;
        this.name = name;
        this.arch = arch;
        this.version = version;
        this.ledCount = ledCount;
    }

    public String getSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append(name != null && !name.isEmpty() ? name : "WLED");
        sb.append(" (").append(ip).append(")");
        if (arch != null && !arch.isEmpty()) {
            sb.append(" • ").append(arch.toUpperCase());
        }
        if (ledCount > 0) {
            sb.append(" • ").append(ledCount).append(" LEDs");
        }
        if (version != null && !version.isEmpty()) {
            sb.append(" • v").append(version);
        }
        return sb.toString();
    }
}

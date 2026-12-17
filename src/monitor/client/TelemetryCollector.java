package monitor.client;

import com.sun.management.OperatingSystemMXBean;
import monitor.protocol.Protocol.HeartbeatPayload;
import monitor.protocol.Protocol.ProcessInfo;

import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;

/**
 * Collects local CPU usage, physical RAM usage, and active OS processes using JDK 21 APIs.
 * Performs a short warm-up sample on construction so the first CPU reading is valid.
 */
public final class TelemetryCollector {

    private static final int MAX_PROCESSES = 60;

    private final OperatingSystemMXBean osBean;
    private final String clientId;
    private final String hostname;
    private final String ip;
    private final String osName;
    private volatile double lastValidCpuPercent = 0.0;

    public TelemetryCollector(String clientId) {
        this.osBean = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        this.hostname = resolveHostname();
        this.clientId = (clientId == null || clientId.isBlank()) ? this.hostname : clientId;
        this.ip = resolveLocalIp();
        this.osName = System.getProperty("os.name", "Unknown OS");
        warmUpCpuCounter();
    }

    private void warmUpCpuCounter() {
        osBean.getCpuLoad();
        try {
            Thread.sleep(250L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        double second = osBean.getCpuLoad();
        if (second >= 0.0) {
            lastValidCpuPercent = roundOneDecimal(clampPercent(second * 100.0));
        }
    }

    public double sampleCpuPercent() {
        double raw = osBean.getCpuLoad();
        if (raw >= 0.0) {
            double pct = roundOneDecimal(clampPercent(raw * 100.0));
            lastValidCpuPercent = pct;
            return pct;
        }
        return lastValidCpuPercent;
    }

    public HeartbeatPayload collectHeartbeat() {
        return collectHeartbeat(false);
    }

    public HeartbeatPayload collectHeartbeat(boolean locked) {
        double cpu = sampleCpuPercent();
        long totalBytes = osBean.getTotalMemorySize();
        long freeBytes = osBean.getFreeMemorySize();
        long totalMb = Math.max(1L, totalBytes / (1024L * 1024L));
        long usedMb = Math.max(0L, (totalBytes - freeBytes) / (1024L * 1024L));
        double ramPct = roundOneDecimal(clampPercent((usedMb * 100.0) / totalMb));
        int procCount = (int) ProcessHandle.allProcesses().count();

        return new HeartbeatPayload(
                clientId,
                hostname,
                ip,
                osName,
                cpu,
                usedMb,
                totalMb,
                ramPct,
                procCount,
                locked,
                System.currentTimeMillis()
        );
    }

    public List<ProcessInfo> collectProcesses() {
        return ProcessHandle.allProcesses()
                .map(ph -> {
                    ProcessHandle.Info info = ph.info();
                    String cmd = info.command().map(TelemetryCollector::basename).orElse("system");
                    String user = info.user().orElse("-");
                    long cpuMs = info.totalCpuDuration().map(Duration::toMillis).orElse(0L);
                    return new ProcessInfo(ph.pid(), cmd, user, cpuMs);
                })
                .sorted(Comparator.comparingLong(ProcessInfo::cpuMs).reversed()
                        .thenComparingLong(ProcessInfo::pid))
                .limit(MAX_PROCESSES)
                .toList();
    }

    public String clientId() {
        return clientId;
    }

    public String hostname() {
        return hostname;
    }

    public String osName() {
        return osName;
    }

    private static String basename(String fullPath) {
        try {
            Path p = Path.of(fullPath).getFileName();
            return p != null ? p.toString() : fullPath;
        } catch (Exception e) {
            int idx = Math.max(fullPath.lastIndexOf('/'), fullPath.lastIndexOf('\\'));
            return idx >= 0 && idx + 1 < fullPath.length() ? fullPath.substring(idx + 1) : fullPath;
        }
    }

    private static double clampPercent(double val) {
        return Math.max(0.0, Math.min(100.0, val));
    }

    private static double roundOneDecimal(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    private static String resolveHostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "STUDENT-PC";
        }
    }

    private static String resolveLocalIp() {
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return "127.0.0.1";
        }
    }
}

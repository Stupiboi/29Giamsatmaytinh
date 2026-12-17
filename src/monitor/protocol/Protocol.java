package monitor.protocol;

import java.util.List;

/**
 * Shared protocol constants, status state machine, and immutable message records
 * for the hybrid UDP (5s heartbeat) + TCP (control/processes) + TCP (screen stream) protocol.
 */
public final class Protocol {

    public static final int DEFAULT_UDP_PORT = 9876;
    public static final int DEFAULT_TCP_PORT = 9877;
    public static final int DEFAULT_SCREEN_PORT = 9878;
    public static final int DEFAULT_HTTP_PORT = 8080;

    public static final long HEARTBEAT_INTERVAL_MS = 5_000L;
    public static final long LATE_THRESHOLD_MS = 6_000L;
    public static final long OFFLINE_TIMEOUT_MS = 15_000L;

    private Protocol() {}

    public enum ClientStatus {
        ONLINE,
        LATE,
        OFFLINE
    }

    public record ProcessInfo(long pid, String name, String user, long cpuMs) {}

    public record HeartbeatPayload(
            String clientId,
            String hostname,
            String ip,
            String os,
            double cpuPercent,
            long ramUsedMb,
            long ramTotalMb,
            double ramPercent,
            int processCount,
            boolean locked,
            long timestampMs
    ) {
        public HeartbeatPayload(
                String clientId,
                String hostname,
                String ip,
                String os,
                double cpuPercent,
                long ramUsedMb,
                long ramTotalMb,
                double ramPercent,
                int processCount,
                long timestampMs
        ) {
            this(clientId, hostname, ip, os, cpuPercent, ramUsedMb, ramTotalMb, ramPercent, processCount, false, timestampMs);
        }
    }

    public record ProcessSnapshot(
            String clientId,
            long capturedAtMs,
            List<ProcessInfo> processes
    ) {}

    /**
     * Classifies a workstation's connectivity from elapsed milliseconds since its last heartbeat.
     * Uses 6s for minor jitter over the 5s cadence and 15s (3 missed beats) for offline timeout.
     */
    public static ClientStatus statusForElapsed(long elapsedMs) {
        if (elapsedMs <= LATE_THRESHOLD_MS) {
            return ClientStatus.ONLINE;
        }
        if (elapsedMs <= OFFLINE_TIMEOUT_MS) {
            return ClientStatus.LATE;
        }
        return ClientStatus.OFFLINE;
    }
}

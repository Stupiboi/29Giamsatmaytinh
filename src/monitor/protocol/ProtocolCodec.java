package monitor.protocol;

import monitor.protocol.Protocol.HeartbeatPayload;
import monitor.protocol.Protocol.ProcessInfo;
import monitor.protocol.Protocol.ProcessSnapshot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared JSON serialization and parsing helpers for client/server UDP and TCP messages.
 */
public final class ProtocolCodec {

    private ProtocolCodec() {}

    public static String encodeHeartbeat(HeartbeatPayload hb) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "HEARTBEAT");
        m.put("clientId", hb.clientId());
        m.put("hostname", hb.hostname());
        m.put("ip", hb.ip());
        m.put("os", hb.os());
        m.put("cpuPercent", hb.cpuPercent());
        m.put("ramUsedMb", hb.ramUsedMb());
        m.put("ramTotalMb", hb.ramTotalMb());
        m.put("ramPercent", hb.ramPercent());
        m.put("processCount", hb.processCount());
        m.put("locked", hb.locked());
        m.put("timestampMs", hb.timestampMs());
        return JsonMini.stringify(m);
    }

    public static HeartbeatPayload decodeHeartbeat(Map<String, Object> obj, String fallbackIp) {
        String clientId = JsonMini.str(obj, "clientId", "");
        if (clientId.isBlank()) {
            throw new IllegalArgumentException("Missing clientId in HEARTBEAT");
        }
        String ip = JsonMini.str(obj, "ip", fallbackIp);
        if (ip == null || ip.isBlank() || "127.0.0.1".equals(ip)) {
            if (fallbackIp != null && !fallbackIp.isBlank()) {
                ip = fallbackIp;
            }
        }
        boolean locked = Boolean.TRUE.equals(obj.get("locked"));
        return new HeartbeatPayload(
                clientId,
                JsonMini.str(obj, "hostname", clientId),
                ip,
                JsonMini.str(obj, "os", "Unknown"),
                JsonMini.num(obj, "cpuPercent", 0.0),
                JsonMini.lng(obj, "ramUsedMb", 0L),
                JsonMini.lng(obj, "ramTotalMb", 0L),
                JsonMini.num(obj, "ramPercent", 0.0),
                (int) JsonMini.lng(obj, "processCount", 0L),
                locked,
                JsonMini.lng(obj, "timestampMs", System.currentTimeMillis())
        );
    }

    public static String encodeRegister(String clientId, String hostname, String os) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "REGISTER");
        m.put("clientId", clientId);
        m.put("hostname", hostname);
        m.put("os", os);
        return JsonMini.stringify(m);
    }

    public static String encodeGetProcesses(String requestId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "GET_PROCESSES");
        m.put("requestId", requestId);
        return JsonMini.stringify(m);
    }

    public static String encodeStartScreen(int fps, double quality) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "START_SCREEN");
        m.put("fps", fps);
        m.put("quality", quality);
        return JsonMini.stringify(m);
    }

    public static String encodeStopScreen() {
        return "{\"type\":\"STOP_SCREEN\"}";
    }

    public static String encodeStartTeacherScreen(String mode) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "START_TEACHER_SCREEN");
        m.put("mode", (mode == null || mode.isBlank()) ? "windowed" : mode);
        return JsonMini.stringify(m);
    }

    public static String encodeStopTeacherScreen() {
        return "{\"type\":\"STOP_TEACHER_SCREEN\"}";
    }

    public static String encodeLockScreen(boolean locked, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", locked ? "LOCK_SCREEN" : "UNLOCK_SCREEN");
        if (message != null && !message.isBlank()) {
            m.put("message", message);
        }
        return JsonMini.stringify(m);
    }

    public static String encodePopupMessage(String title, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "POPUP_MESSAGE");
        m.put("title", title == null || title.isBlank() ? "Thông báo từ Giáo viên" : title);
        m.put("message", message == null ? "" : message);
        return JsonMini.stringify(m);
    }

    public static String encodeKillProcess(long pid, String requestId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "KILL_PROCESS");
        m.put("pid", pid);
        m.put("requestId", requestId);
        return JsonMini.stringify(m);
    }

    public static String encodeActionResult(String requestId, boolean ok, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "ACTION_RESULT");
        m.put("requestId", requestId);
        m.put("ok", ok);
        m.put("message", message == null ? "" : message);
        return JsonMini.stringify(m);
    }

    public static String encodeInputEvent(Map<String, Object> fields) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "INPUT_EVENT");
        m.putAll(fields);
        return JsonMini.stringify(m);
    }

    public static String encodeProcessList(ProcessSnapshot snapshot, String requestId) {
        List<Map<String, Object>> procs = new ArrayList<>(snapshot.processes().size());
        for (ProcessInfo p : snapshot.processes()) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("pid", p.pid());
            pm.put("name", p.name());
            pm.put("user", p.user());
            pm.put("cpuMs", p.cpuMs());
            procs.add(pm);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "PROCESS_LIST");
        m.put("clientId", snapshot.clientId());
        m.put("capturedAtMs", snapshot.capturedAtMs());
        if (requestId != null && !requestId.isBlank()) {
            m.put("requestId", requestId);
        }
        m.put("processes", procs);
        return JsonMini.stringify(m);
    }

    @SuppressWarnings("unchecked")
    public static ProcessSnapshot decodeProcessList(Map<String, Object> obj) {
        String clientId = JsonMini.str(obj, "clientId", "");
        long capturedAtMs = JsonMini.lng(obj, "capturedAtMs", System.currentTimeMillis());
        Object rawList = obj.get("processes");
        List<ProcessInfo> processes = new ArrayList<>();
        if (rawList instanceof List<?> items) {
            for (Object item : items) {
                if (item instanceof Map<?, ?> rawMap) {
                    Map<String, Object> pm = (Map<String, Object>) rawMap;
                    processes.add(new ProcessInfo(
                            JsonMini.lng(pm, "pid", 0L),
                            JsonMini.str(pm, "name", "unknown"),
                            JsonMini.str(pm, "user", "-"),
                            JsonMini.lng(pm, "cpuMs", 0L)
                    ));
                }
            }
        }
        return new ProcessSnapshot(clientId, capturedAtMs, List.copyOf(processes));
    }
}

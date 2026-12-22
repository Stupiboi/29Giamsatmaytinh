package monitor.server;

import monitor.protocol.JsonMini;
import monitor.protocol.Protocol;
import monitor.protocol.Protocol.ClientStatus;
import monitor.protocol.Protocol.HeartbeatPayload;
import monitor.protocol.Protocol.ProcessInfo;
import monitor.protocol.Protocol.ProcessSnapshot;
import monitor.protocol.ProtocolCodec;
import monitor.protocol.ScreenFrameCodec;
import monitor.protocol.ScreenFrameCodec.ScreenFrame;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * Thread-safe registry tracking every monitored student workstation,
 * its UDP heartbeat, TCP control session, lock state, and screen SSE viewers.
 */
public final class ClientRegistry {

    public interface TcpSession {
        void sendLine(String jsonLine) throws IOException;
        boolean isOpen();
    }

    public static final class ClientEntry {
        private final String clientId;
        private volatile String hostname;
        private volatile String ip;
        private volatile String os;
        private volatile double cpuPercent;
        private volatile long ramUsedMb;
        private volatile long ramTotalMb;
        private volatile double ramPercent;
        private volatile int processCount;
        private volatile boolean locked;
        private volatile long lastSeenMs;
        private volatile long processCapturedAtMs;
        private volatile List<ProcessInfo> processes = List.of();
        private volatile TcpSession tcpSession;

        private ClientEntry(String clientId, long nowMs) {
            this.clientId = clientId;
            this.hostname = clientId;
            this.ip = "-";
            this.os = "-";
            this.lastSeenMs = nowMs;
        }

        public String clientId() { return clientId; }
        public long lastSeenMs() { return lastSeenMs; }
        public boolean locked() { return locked; }
        public List<ProcessInfo> processes() { return processes; }
        public long processCapturedAtMs() { return processCapturedAtMs; }
        public boolean hasTcpChannel() {
            TcpSession s = tcpSession;
            return s != null && s.isOpen();
        }
    }

    private final Clock clock;
    private final ConcurrentHashMap<String, ClientEntry> clients = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<ProcessSnapshot>> pendingProcessRequests =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<Map<String, Object>>> pendingActionRequests =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<OutputStream>> screenViewers =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TeacherSubscriber> teacherSubscribers =
            new ConcurrentHashMap<>();

    private record TeacherSubscriber(Socket socket, DataOutputStream out) {}

    public ClientRegistry() {
        this(Clock.systemUTC());
    }

    public ClientRegistry(Clock clock) {
        this.clock = clock;
    }

    public void recordHeartbeat(HeartbeatPayload hb) {
        long now = clock.millis();
        ClientEntry entry = clients.computeIfAbsent(hb.clientId(), id -> new ClientEntry(id, now));
        entry.hostname = hb.hostname();
        entry.ip = hb.ip();
        entry.os = hb.os();
        entry.cpuPercent = hb.cpuPercent();
        entry.ramUsedMb = hb.ramUsedMb();
        entry.ramTotalMb = hb.ramTotalMb();
        entry.ramPercent = hb.ramPercent();
        entry.processCount = hb.processCount();
        entry.locked = hb.locked();
        entry.lastSeenMs = now;
    }

    public void registerTcpSession(String clientId, String hostname, String os, String ip, TcpSession session) {
        long now = clock.millis();
        ClientEntry entry = clients.computeIfAbsent(clientId, id -> new ClientEntry(id, now));
        if (hostname != null && !hostname.isBlank()) entry.hostname = hostname;
        if (os != null && !os.isBlank()) entry.os = os;
        if (ip != null && !ip.isBlank()) entry.ip = ip;
        entry.lastSeenMs = now;
        entry.tcpSession = session;

        CopyOnWriteArrayList<OutputStream> viewers = screenViewers.get(clientId);
        if (viewers != null && !viewers.isEmpty()) {
            sendQuietly(session, ProtocolCodec.encodeStartScreen(6, 0.55));
        }
    }

    public void clearTcpSession(String clientId, TcpSession session) {
        if (clientId == null) return;
        ClientEntry entry = clients.get(clientId);
        if (entry != null && entry.tcpSession == session) {
            entry.tcpSession = null;
        }
    }

    public void recordProcessSnapshot(ProcessSnapshot snapshot, String requestId) {
        long now = clock.millis();
        ClientEntry entry = clients.computeIfAbsent(snapshot.clientId(), id -> new ClientEntry(id, now));
        entry.processes = snapshot.processes();
        entry.processCapturedAtMs = snapshot.capturedAtMs();
        entry.processCount = Math.max(entry.processCount, snapshot.processes().size());

        if (requestId != null && !requestId.isBlank()) {
            CompletableFuture<ProcessSnapshot> future = pendingProcessRequests.remove(requestId);
            if (future != null) {
                future.complete(snapshot);
            }
        }
    }

    public void completeAction(String requestId, Map<String, Object> msg) {
        if (requestId == null || requestId.isBlank()) return;
        CompletableFuture<Map<String, Object>> future = pendingActionRequests.remove(requestId);
        if (future != null) {
            future.complete(msg);
        }
    }

    public ProcessSnapshot requestProcessesSync(String clientId, long timeoutMs) {
        ClientEntry entry = clients.get(clientId);
        if (entry == null) {
            return null;
        }
        TcpSession session = entry.tcpSession;
        if (session == null || !session.isOpen()) {
            return new ProcessSnapshot(clientId, entry.processCapturedAtMs, entry.processes);
        }
        String reqId = "req-" + UUID.randomUUID().toString().substring(0, 8);
        CompletableFuture<ProcessSnapshot> future = new CompletableFuture<>();
        pendingProcessRequests.put(reqId, future);
        try {
            session.sendLine(ProtocolCodec.encodeGetProcesses(reqId));
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            pendingProcessRequests.remove(reqId);
            return new ProcessSnapshot(clientId, entry.processCapturedAtMs, entry.processes);
        }
    }

    public Map<String, Object> killProcessSync(String clientId, long pid, long timeoutMs) {
        ClientEntry entry = clients.get(clientId);
        if (entry == null) {
            return Map.of("ok", false, "message", "Client not found");
        }
        TcpSession session = entry.tcpSession;
        if (session == null || !session.isOpen()) {
            return Map.of("ok", false, "message", "Client TCP channel is offline");
        }
        String reqId = "kill-" + UUID.randomUUID().toString().substring(0, 8);
        CompletableFuture<Map<String, Object>> future = new CompletableFuture<>();
        pendingActionRequests.put(reqId, future);
        try {
            session.sendLine(ProtocolCodec.encodeKillProcess(pid, reqId));
            Map<String, Object> res = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            return Map.of(
                    "ok", Boolean.TRUE.equals(res.get("ok")),
                    "message", JsonMini.str(res, "message", "")
            );
        } catch (Exception e) {
            pendingActionRequests.remove(reqId);
            return Map.of("ok", false, "message", "Timed out waiting for client reply");
        }
    }

    public boolean sendLock(String clientId, boolean locked, String message) {
        ClientEntry entry = clients.get(clientId);
        if (entry == null) return false;
        TcpSession session = entry.tcpSession;
        if (session == null || !session.isOpen()) return false;
        if (sendQuietly(session, ProtocolCodec.encodeLockScreen(locked, message))) {
            entry.locked = locked;
            return true;
        }
        return false;
    }

    public int sendLockAll(boolean locked, String message) {
        int sent = 0;
        for (ClientEntry entry : clients.values()) {
            TcpSession session = entry.tcpSession;
            if (session != null && session.isOpen()) {
                if (sendQuietly(session, ProtocolCodec.encodeLockScreen(locked, message))) {
                    entry.locked = locked;
                    sent++;
                }
            }
        }
        return sent;
    }

    public boolean sendPopup(String clientId, String title, String message) {
        ClientEntry entry = clients.get(clientId);
        if (entry == null) return false;
        TcpSession session = entry.tcpSession;
        if (session == null || !session.isOpen()) return false;
        return sendQuietly(session, ProtocolCodec.encodePopupMessage(title, message));
    }

    public int sendPopupAll(String title, String message) {
        int sent = 0;
        String payload = ProtocolCodec.encodePopupMessage(title, message);
        for (ClientEntry entry : clients.values()) {
            TcpSession session = entry.tcpSession;
            if (session != null && session.isOpen() && sendQuietly(session, payload)) {
                sent++;
            }
        }
        return sent;
    }

    public boolean sendInput(String clientId, Map<String, Object> fields) {
        ClientEntry entry = clients.get(clientId);
        if (entry == null) return false;
        TcpSession session = entry.tcpSession;
        if (session == null || !session.isOpen()) return false;
        return sendQuietly(session, ProtocolCodec.encodeInputEvent(fields));
    }

    public void addScreenViewer(String clientId, OutputStream os) {
        CopyOnWriteArrayList<OutputStream> list =
                screenViewers.computeIfAbsent(clientId, id -> new CopyOnWriteArrayList<>());
        list.add(os);
        if (list.size() == 1) {
            ClientEntry entry = clients.get(clientId);
            if (entry != null && entry.tcpSession != null && entry.tcpSession.isOpen()) {
                sendQuietly(entry.tcpSession, ProtocolCodec.encodeStartScreen(6, 0.55));
            }
        }
    }

    public void removeScreenViewer(String clientId, OutputStream os) {
        CopyOnWriteArrayList<OutputStream> list = screenViewers.get(clientId);
        if (list == null) return;
        list.remove(os);
        if (list.isEmpty()) {
            ClientEntry entry = clients.get(clientId);
            if (entry != null && entry.tcpSession != null && entry.tcpSession.isOpen()) {
                sendQuietly(entry.tcpSession, ProtocolCodec.encodeStopScreen());
            }
        }
    }

    public void closeAllScreenViewers() {
        for (CopyOnWriteArrayList<OutputStream> list : screenViewers.values()) {
            for (OutputStream os : list) {
                try { os.close(); } catch (IOException ignored) {}
            }
            list.clear();
        }
        screenViewers.clear();
    }

    public void addTeacherSubscriber(String clientId, Socket socket) throws IOException {
        DataOutputStream out = new DataOutputStream(socket.getOutputStream());
        TeacherSubscriber prev = teacherSubscribers.put(clientId, new TeacherSubscriber(socket, out));
        if (prev != null) {
            try { prev.socket().close(); } catch (IOException ignored) {}
        }
    }

    public void removeTeacherSubscriber(String clientId, Socket socket) {
        TeacherSubscriber sub = teacherSubscribers.get(clientId);
        if (sub != null && sub.socket() == socket) {
            teacherSubscribers.remove(clientId, sub);
        }
    }

    public void closeAllTeacherSubscribers() {
        for (TeacherSubscriber sub : teacherSubscribers.values()) {
            try { sub.socket().close(); } catch (IOException ignored) {}
        }
        teacherSubscribers.clear();
    }

    public int teacherSubscriberCount() {
        return teacherSubscribers.size();
    }

    public int sendStartTeacherScreen(String targetClientId, String mode) {
        String payload = ProtocolCodec.encodeStartTeacherScreen(mode);
        if (targetClientId != null && !targetClientId.isBlank()) {
            ClientEntry entry = clients.get(targetClientId);
            if (entry != null && entry.tcpSession != null && entry.tcpSession.isOpen()) {
                return sendQuietly(entry.tcpSession, payload) ? 1 : 0;
            }
            return 0;
        }
        int sent = 0;
        for (ClientEntry entry : clients.values()) {
            if (entry.tcpSession != null && entry.tcpSession.isOpen() && sendQuietly(entry.tcpSession, payload)) {
                sent++;
            }
        }
        return sent;
    }

    public int sendStopTeacherScreen() {
        String payload = ProtocolCodec.encodeStopTeacherScreen();
        int sent = 0;
        for (ClientEntry entry : clients.values()) {
            if (entry.tcpSession != null && entry.tcpSession.isOpen() && sendQuietly(entry.tcpSession, payload)) {
                sent++;
            }
        }
        closeAllTeacherSubscribers();
        return sent;
    }

    public int broadcastTeacherFrame(ScreenFrame frame) {
        if (teacherSubscribers.isEmpty()) return 0;
        byte[] packetBytes;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(16384);
            ScreenFrameCodec.writeFrame(new DataOutputStream(baos), frame);
            packetBytes = baos.toByteArray();
        } catch (IOException e) {
            return 0;
        }
        for (Map.Entry<String, TeacherSubscriber> entry : teacherSubscribers.entrySet()) {
            TeacherSubscriber sub = entry.getValue();
            try {
                synchronized (sub.out()) {
                    sub.out().write(packetBytes);
                    sub.out().flush();
                }
            } catch (IOException e) {
                teacherSubscribers.remove(entry.getKey(), sub);
                try { sub.socket().close(); } catch (IOException ignored) {}
            }
        }
        return packetBytes.length;
    }

    public void broadcastScreenFrame(String clientId, ScreenFrame frame) {
        CopyOnWriteArrayList<OutputStream> list = screenViewers.get(clientId);
        if (list == null || list.isEmpty()) return;
        String json = ScreenFrameCodec.toBrowserEventJson(frame);
        byte[] bytes = ("event: frame\ndata: " + json + "\n\n").getBytes(StandardCharsets.UTF_8);

        for (OutputStream os : list) {
            try {
                synchronized (os) {
                    os.write(bytes);
                    os.flush();
                }
            } catch (IOException e) {
                removeScreenViewer(clientId, os);
                try { os.close(); } catch (IOException ignored) {}
            }
        }
    }

    private static boolean sendQuietly(TcpSession session, String jsonLine) {
        try {
            session.sendLine(jsonLine);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public ClientEntry get(String clientId) {
        return clients.get(clientId);
    }

    public ClientStatus statusOf(ClientEntry entry) {
        long elapsedMs = Math.max(0L, clock.millis() - entry.lastSeenMs);
        return Protocol.statusForElapsed(elapsedMs);
    }

    public List<Map<String, Object>> snapshotViews() {
        long now = clock.millis();
        List<ClientEntry> ordered = new ArrayList<>(clients.values());
        ordered.sort(Comparator.comparing(ClientEntry::clientId));

        List<Map<String, Object>> out = new ArrayList<>(ordered.size());
        for (ClientEntry e : ordered) {
            long elapsedMs = Math.max(0L, now - e.lastSeenMs);
            ClientStatus status = Protocol.statusForElapsed(elapsedMs);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("clientId", e.clientId);
            m.put("hostname", e.hostname);
            m.put("ip", e.ip);
            m.put("os", e.os);
            m.put("status", status.name());
            m.put("cpuPercent", e.cpuPercent);
            m.put("ramUsedMb", e.ramUsedMb);
            m.put("ramTotalMb", e.ramTotalMb);
            m.put("ramPercent", e.ramPercent);
            m.put("processCount", e.processCount);
            m.put("locked", e.locked);
            m.put("lastSeenMs", e.lastSeenMs);
            m.put("secondsSinceLastSeen", Math.round((elapsedMs / 1000.0) * 10.0) / 10.0);
            m.put("tcpConnected", e.hasTcpChannel());
            m.put("processCapturedAtMs", e.processCapturedAtMs);
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> snapshotSummaryEnvelope() {
        List<Map<String, Object>> list = snapshotViews();
        int online = 0;
        int late = 0;
        int offline = 0;
        int lockedCount = 0;
        double cpuSum = 0.0;
        double ramSum = 0.0;
        int activeCount = 0;

        for (Map<String, Object> item : list) {
            String st = String.valueOf(item.get("status"));
            if (Boolean.TRUE.equals(item.get("locked"))) {
                lockedCount++;
            }
            if ("ONLINE".equals(st)) {
                online++;
                activeCount++;
                cpuSum += ((Number) item.get("cpuPercent")).doubleValue();
                ramSum += ((Number) item.get("ramPercent")).doubleValue();
            } else if ("LATE".equals(st)) {
                late++;
                activeCount++;
                cpuSum += ((Number) item.get("cpuPercent")).doubleValue();
                ramSum += ((Number) item.get("ramPercent")).doubleValue();
            } else {
                offline++;
            }
        }

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("serverTimeMs", clock.millis());
        envelope.put("totalCount", list.size());
        envelope.put("onlineCount", online);
        envelope.put("lateCount", late);
        envelope.put("offlineCount", offline);
        envelope.put("lockedCount", lockedCount);
        envelope.put("meanCpuPercent", activeCount > 0 ? Math.round((cpuSum / activeCount) * 10.0) / 10.0 : 0.0);
        envelope.put("meanRamPercent", activeCount > 0 ? Math.round((ramSum / activeCount) * 10.0) / 10.0 : 0.0);
        envelope.put("clients", list);
        return envelope;
    }

    public static TcpSession writerSession(java.net.Socket socket, BufferedWriter out) {
        return new TcpSession() {
            @Override
            public void sendLine(String jsonLine) throws IOException {
                synchronized (out) {
                    out.write(jsonLine);
                    out.write('\n');
                    out.flush();
                }
            }

            @Override
            public boolean isOpen() {
                return !socket.isClosed() && socket.isConnected();
            }
        };
    }
}

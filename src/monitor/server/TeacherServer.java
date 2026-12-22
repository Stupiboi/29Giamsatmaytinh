package monitor.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import monitor.client.ScreenCapturer;
import monitor.protocol.JsonMini;
import monitor.protocol.Protocol;
import monitor.protocol.Protocol.HeartbeatPayload;
import monitor.protocol.Protocol.ProcessInfo;
import monitor.protocol.Protocol.ProcessSnapshot;
import monitor.protocol.ProtocolCodec;
import monitor.protocol.ScreenFrameCodec;
import monitor.protocol.ScreenFrameCodec.ScreenFrame;
import monitor.server.ClientRegistry.ClientEntry;
import monitor.server.ClientRegistry.TcpSession;

import java.awt.AWTException;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Hybrid Teacher Server combining:
 * - UDP :9876 for 5-second student heartbeats
 * - TCP :9877 for reliable registration, process snapshots, lock, popup, input, kill-process
 * - TCP :9878 for JPEG tile-diff remote screen frames
 * - HTTP :8080 for the Teacher Web Dashboard, JSON APIs, and SSE live streams
 */
public final class TeacherServer implements AutoCloseable {

    private static final int UDP_BUFFER_SIZE = 8192;

    private final ClientRegistry registry = new ClientRegistry();
    private final Path webRoot;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean broadcastingTeacher = new AtomicBoolean(false);
    private final CopyOnWriteArrayList<OutputStream> sseClients = new CopyOnWriteArrayList<>();
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor();

    private volatile String broadcastMode = "windowed";
    private volatile int broadcastFps = 6;
    private volatile float broadcastQuality = 0.55f;
    private volatile int broadcastLastFrameBytes = 0;
    private Thread teacherBroadcastThread;

    private DatagramSocket udpSocket;
    private ServerSocket tcpServer;
    private ServerSocket screenServer;
    private HttpServer httpServer;

    private final int requestedUdpPort;
    private final int requestedTcpPort;
    private final int requestedScreenPort;
    private final int requestedHttpPort;

    public TeacherServer(int udpPort, int tcpPort, int httpPort, Path webRoot) {
        this(udpPort, tcpPort, (udpPort == 0 && tcpPort == 0 && httpPort == 0) ? 0 : Protocol.DEFAULT_SCREEN_PORT,
                httpPort, webRoot);
    }

    public TeacherServer(int udpPort, int tcpPort, int screenPort, int httpPort, Path webRoot) {
        this.requestedUdpPort = udpPort;
        this.requestedTcpPort = tcpPort;
        this.requestedScreenPort = screenPort;
        this.requestedHttpPort = httpPort;
        this.webRoot = webRoot.toAbsolutePath().normalize();
    }

    public void start() throws IOException {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        this.udpSocket = new DatagramSocket(requestedUdpPort);
        this.tcpServer = new ServerSocket(requestedTcpPort);
        this.screenServer = new ServerSocket(requestedScreenPort);
        this.httpServer = HttpServer.create(new InetSocketAddress(requestedHttpPort), 0);

        configureHttpRoutes();
        httpServer.setExecutor(workers);
        httpServer.start();

        workers.submit(this::runUdpLoop);
        workers.submit(this::runTcpAcceptLoop);
        workers.submit(this::runScreenAcceptLoop);
        ticker.scheduleAtFixedRate(this::broadcastState, 1L, 1L, TimeUnit.SECONDS);
    }

    public int udpPort() { return udpSocket.getLocalPort(); }
    public int tcpPort() { return tcpServer.getLocalPort(); }
    public int screenPort() { return screenServer.getLocalPort(); }
    public int httpPort() { return httpServer.getAddress().getPort(); }
    public ClientRegistry registry() { return registry; }

    private void runUdpLoop() {
        byte[] buffer = new byte[UDP_BUFFER_SIZE];
        while (running.get()) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                udpSocket.receive(packet);
                String raw = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8);
                Map<String, Object> obj = JsonMini.parseObject(raw);
                if ("HEARTBEAT".equals(JsonMini.str(obj, "type", ""))) {
                    HeartbeatPayload hb = ProtocolCodec.decodeHeartbeat(obj, packet.getAddress().getHostAddress());
                    registry.recordHeartbeat(hb);
                    broadcastState();
                }
            } catch (Exception e) {
                if (running.get()) {
                    System.err.println("[Server] UDP packet error: " + e.getMessage());
                }
            }
        }
    }

    private void runTcpAcceptLoop() {
        while (running.get()) {
            try {
                Socket clientSocket = tcpServer.accept();
                workers.submit(() -> handleTcpClient(clientSocket));
            } catch (IOException e) {
                if (running.get()) {
                    System.err.println("[Server] TCP accept error: " + e.getMessage());
                }
            }
        }
    }

    private void handleTcpClient(Socket socket) {
        String registeredClientId = null;
        TcpSession session = null;
        try (socket;
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             BufferedWriter out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))) {

            session = ClientRegistry.writerSession(socket, out);
            String remoteIp = socket.getInetAddress().getHostAddress();
            String line;
            while (running.get() && (line = in.readLine()) != null) {
                if (line.isBlank()) continue;
                Map<String, Object> msg = JsonMini.parseObject(line);
                String type = JsonMini.str(msg, "type", "");
                if ("REGISTER".equals(type)) {
                    registeredClientId = JsonMini.str(msg, "clientId", "");
                    if (!registeredClientId.isBlank()) {
                        registry.registerTcpSession(
                                registeredClientId,
                                JsonMini.str(msg, "hostname", registeredClientId),
                                JsonMini.str(msg, "os", "-"),
                                remoteIp,
                                session);
                        broadcastState();
                    }
                } else if ("PROCESS_LIST".equals(type)) {
                    ProcessSnapshot snap = ProtocolCodec.decodeProcessList(msg);
                    String reqId = JsonMini.str(msg, "requestId", "");
                    registry.recordProcessSnapshot(snap, reqId);
                } else if ("ACTION_RESULT".equals(type)) {
                    String reqId = JsonMini.str(msg, "requestId", "");
                    registry.completeAction(reqId, msg);
                }
            }
        } catch (Exception e) {
            if (running.get()) {
                System.err.println("[Server] TCP client closed (" + registeredClientId + "): " + e.getMessage());
            }
        } finally {
            registry.clearTcpSession(registeredClientId, session);
            broadcastState();
        }
    }

    private void runScreenAcceptLoop() {
        while (running.get()) {
            try {
                Socket socket = screenServer.accept();
                workers.submit(() -> handleScreenClient(socket));
            } catch (IOException e) {
                if (running.get()) {
                    System.err.println("[Server] Screen accept error: " + e.getMessage());
                }
            }
        }
    }

    private void handleScreenClient(Socket socket) {
        String subClientId = null;
        try (socket; DataInputStream in = new DataInputStream(socket.getInputStream())) {
            String header = in.readUTF();
            if (header.startsWith("SUB_TEACHER:")) {
                subClientId = header.substring("SUB_TEACHER:".length());
                registry.addTeacherSubscriber(subClientId, socket);
                broadcastState();
                // Hold socket open until teacher stops broadcast or student closes
                while (running.get() && in.read() != -1) {
                    // Wait for EOF
                }
                return;
            }
            while (running.get()) {
                ScreenFrame frame = ScreenFrameCodec.readFrame(in);
                registry.broadcastScreenFrame(header, frame);
            }
        } catch (EOFException ignored) {
        } catch (IOException e) {
            if (running.get() && subClientId == null) {
                System.err.println("[Server] Screen stream closed: " + e.getMessage());
            }
        } finally {
            if (subClientId != null) {
                registry.removeTeacherSubscriber(subClientId, socket);
                broadcastState();
            }
        }
    }

    private void configureHttpRoutes() {
        httpServer.createContext("/api/clients", this::handleClientsRoute);
        httpServer.createContext("/api/teacher-screen", this::handleTeacherScreenRoute);
        httpServer.createContext("/api/events", this::handleSseRoute);
        httpServer.createContext("/api/health", ex -> {
            List<Map<String, String>> hostIps = discoverHostIps();
            Map<String, Object> health = new LinkedHashMap<>();
            health.put("status", "ok");
            health.put("udpPort", udpPort());
            health.put("tcpPort", tcpPort());
            health.put("screenPort", screenPort());
            health.put("httpPort", httpPort());
            health.put("primaryIp", hostIps.isEmpty() ? "127.0.0.1" : hostIps.get(0).get("ip"));
            health.put("serverIps", hostIps);
            sendJson(ex, 200, JsonMini.stringify(health));
        });
        httpServer.createContext("/", this::handleStaticFile);
    }

    private void handleTeacherScreenRoute(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        String path = ex.getRequestURI().getPath();
        if ("/api/teacher-screen/start".equals(path)) {
            Map<String, Object> body = readJsonBody(ex);
            String mode = JsonMini.str(body, "mode", "windowed");
            int fps = (int) Math.max(1, Math.min(12, JsonMini.lng(body, "fps", 6L)));
            float quality = (float) Math.max(0.25, Math.min(0.85, JsonMini.num(body, "quality", 0.55)));
            String target = JsonMini.str(body, "targetClientId", "");
            int notified = startTeacherBroadcast(mode, fps, quality, target);
            sendJson(ex, 200, JsonMini.stringify(Map.of(
                    "ok", true, "active", true, "mode", broadcastMode, "fps", broadcastFps, "notified", notified)));
            return;
        }
        if ("/api/teacher-screen/stop".equals(path)) {
            int stopped = stopTeacherBroadcast();
            sendJson(ex, 200, JsonMini.stringify(Map.of("ok", true, "active", false, "stopped", stopped)));
            return;
        }
        sendJson(ex, 404, "{\"error\":\"Not found\"}");
    }

    public synchronized int startTeacherBroadcast(String mode, int fps, float quality, String targetClientId) {
        this.broadcastMode = "fullscreen".equalsIgnoreCase(mode) ? "fullscreen" : "windowed";
        this.broadcastFps = fps;
        this.broadcastQuality = quality;
        if (broadcastingTeacher.compareAndSet(false, true)) {
            teacherBroadcastThread = new Thread(this::runTeacherBroadcastLoop, "teacher-broadcast");
            teacherBroadcastThread.setDaemon(true);
            teacherBroadcastThread.start();
        }
        int notified = registry.sendStartTeacherScreen(targetClientId, this.broadcastMode);
        broadcastState();
        return notified;
    }

    public synchronized int stopTeacherBroadcast() {
        broadcastingTeacher.set(false);
        broadcastLastFrameBytes = 0;
        if (teacherBroadcastThread != null) {
            teacherBroadcastThread.interrupt();
            teacherBroadcastThread = null;
        }
        int stopped = registry.sendStopTeacherScreen();
        broadcastState();
        return stopped;
    }

    private void runTeacherBroadcastLoop() {
        ScreenCapturer capturer = null;
        try {
            capturer = new ScreenCapturer();
        } catch (AWTException ignored) {}

        BufferedImage prevSynthetic = null;
        int tick = 0;
        try {
            while (running.get() && broadcastingTeacher.get()) {
                long started = System.currentTimeMillis();
                if (registry.teacherSubscriberCount() > 0) {
                    ScreenFrame frame;
                    if (capturer != null) {
                        frame = capturer.captureNext(broadcastQuality);
                    } else {
                        BufferedImage img = new BufferedImage(640, 360, BufferedImage.TYPE_INT_RGB);
                        frame = ScreenFrameCodec.encodeDiff(prevSynthetic, img, broadcastQuality, tick % 20 == 0);
                        prevSynthetic = img;
                    }
                    if (!frame.tiles().isEmpty()) {
                        broadcastLastFrameBytes = registry.broadcastTeacherFrame(frame);
                    }
                    tick++;
                }
                long intervalMs = Math.max(80L, 1000L / Math.max(1, broadcastFps));
                long spent = System.currentTimeMillis() - started;
                if (intervalMs > spent) {
                    Thread.sleep(intervalMs - spent);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            if (running.get() && broadcastingTeacher.get()) {
                System.err.println("[Server] Teacher broadcast error: " + e.getMessage());
            }
        } finally {
            broadcastingTeacher.set(false);
        }
    }

    private void handleClientsRoute(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();

        if ("GET".equalsIgnoreCase(method) && ("/api/clients".equals(path) || "/api/clients/".equals(path))) {
            sendJson(ex, 200, buildStateJson());
            return;
        }

        if ("POST".equalsIgnoreCase(method) && "/api/clients/lock-all".equals(path)) {
            Map<String, Object> body = readJsonBody(ex);
            boolean locked = Boolean.TRUE.equals(body.get("locked"));
            String message = JsonMini.str(body, "message", "");
            int sent = registry.sendLockAll(locked, message);
            broadcastState();
            sendJson(ex, 200, JsonMini.stringify(Map.of("ok", true, "locked", locked, "count", sent)));
            return;
        }

        if ("POST".equalsIgnoreCase(method) && "/api/clients/notify-all".equals(path)) {
            Map<String, Object> body = readJsonBody(ex);
            String title = JsonMini.str(body, "title", "Thông báo từ Giáo viên");
            String message = JsonMini.str(body, "message", "");
            int sent = registry.sendPopupAll(title, message);
            sendJson(ex, 200, JsonMini.stringify(Map.of("ok", true, "count", sent)));
            return;
        }

        String prefix = "/api/clients/";
        if (!path.startsWith(prefix)) {
            sendJson(ex, 404, "{\"error\":\"Not found\"}");
            return;
        }
        String rest = path.substring(prefix.length());
        int slash = rest.indexOf('/');
        if (slash <= 0) {
            sendJson(ex, 404, "{\"error\":\"Not found\"}");
            return;
        }
        String clientId = URLDecoder.decode(rest.substring(0, slash), StandardCharsets.UTF_8);
        String actionPath = rest.substring(slash);

        ClientEntry entry = registry.get(clientId);
        if (entry == null) {
            sendJson(ex, 404, "{\"error\":\"Client not found\"}");
            return;
        }

        if ("GET".equalsIgnoreCase(method) && "/processes".equals(actionPath)) {
            handleGetProcesses(ex, clientId, entry);
            return;
        }
        if ("GET".equalsIgnoreCase(method) && "/screen".equals(actionPath)) {
            handleScreenSse(ex, clientId);
            return;
        }
        if ("POST".equalsIgnoreCase(method) && "/lock".equals(actionPath)) {
            Map<String, Object> body = readJsonBody(ex);
            boolean locked = Boolean.TRUE.equals(body.get("locked"));
            boolean ok = registry.sendLock(clientId, locked, JsonMini.str(body, "message", ""));
            broadcastState();
            sendJson(ex, ok ? 200 : 409, JsonMini.stringify(Map.of("ok", ok, "locked", locked)));
            return;
        }
        if ("POST".equalsIgnoreCase(method) && "/notify".equals(actionPath)) {
            Map<String, Object> body = readJsonBody(ex);
            boolean ok = registry.sendPopup(
                    clientId,
                    JsonMini.str(body, "title", "Thông báo từ Giáo viên"),
                    JsonMini.str(body, "message", ""));
            sendJson(ex, ok ? 200 : 409, JsonMini.stringify(Map.of("ok", ok)));
            return;
        }
        if ("POST".equalsIgnoreCase(method) && "/input".equals(actionPath)) {
            Map<String, Object> body = readJsonBody(ex);
            boolean ok = registry.sendInput(clientId, body);
            sendJson(ex, ok ? 200 : 409, JsonMini.stringify(Map.of("ok", ok)));
            return;
        }
        if ("POST".equalsIgnoreCase(method) && actionPath.startsWith("/processes/") && actionPath.endsWith("/kill")) {
            String pidStr = actionPath.substring("/processes/".length(), actionPath.length() - "/kill".length());
            long pid;
            try {
                pid = Long.parseLong(pidStr);
            } catch (NumberFormatException e) {
                sendJson(ex, 400, "{\"ok\":false,\"message\":\"Invalid PID\"}");
                return;
            }
            Map<String, Object> res = registry.killProcessSync(clientId, pid, 2000L);
            boolean ok = Boolean.TRUE.equals(res.get("ok"));
            sendJson(ex, ok ? 200 : 409, JsonMini.stringify(res));
            return;
        }

        sendJson(ex, 405, "{\"error\":\"Unsupported route or method\"}");
    }

    private void handleGetProcesses(HttpExchange ex, String clientId, ClientEntry entry) throws IOException {
        String query = ex.getRequestURI().getRawQuery();
        boolean refresh = query != null && query.contains("refresh=1");
        ProcessSnapshot snap = refresh
                ? registry.requestProcessesSync(clientId, 2000L)
                : new ProcessSnapshot(clientId, entry.processCapturedAtMs(), entry.processes());

        List<Map<String, Object>> procs = new ArrayList<>();
        if (snap != null) {
            for (ProcessInfo p : snap.processes()) {
                Map<String, Object> pm = new LinkedHashMap<>();
                pm.put("pid", p.pid());
                pm.put("name", p.name());
                pm.put("user", p.user());
                pm.put("cpuMs", p.cpuMs());
                procs.add(pm);
            }
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("clientId", clientId);
        res.put("tcpConnected", entry.hasTcpChannel());
        res.put("capturedAtMs", snap != null ? snap.capturedAtMs() : 0L);
        res.put("processes", procs);
        sendJson(ex, 200, JsonMini.stringify(res));
    }

    private void handleScreenSse(HttpExchange ex, String clientId) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("Connection", "keep-alive");
        ex.sendResponseHeaders(200, 0);

        OutputStream os = ex.getResponseBody();
        registry.addScreenViewer(clientId, os);
        try {
            synchronized (os) {
                os.write(": screen-stream-ready\n\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
        } catch (IOException e) {
            registry.removeScreenViewer(clientId, os);
            closeQuietly(os);
        }
    }

    private void handleSseRoute(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            ex.close();
            return;
        }
        ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("Connection", "keep-alive");
        ex.sendResponseHeaders(200, 0);

        OutputStream os = ex.getResponseBody();
        sseClients.add(os);
        try {
            writeSsePayload(os, buildStateJson());
        } catch (IOException e) {
            sseClients.remove(os);
            closeQuietly(os);
        }
    }

    private void broadcastState() {
        if (sseClients.isEmpty()) return;
        String json = buildStateJson();
        for (OutputStream os : sseClients) {
            try {
                writeSsePayload(os, json);
            } catch (IOException e) {
                sseClients.remove(os);
                closeQuietly(os);
            }
        }
    }

    private String buildStateJson() {
        List<Map<String, String>> hostIps = discoverHostIps();
        Map<String, Object> broadcastInfo = new LinkedHashMap<>();
        broadcastInfo.put("active", broadcastingTeacher.get());
        broadcastInfo.put("mode", broadcastMode);
        broadcastInfo.put("fps", broadcastFps);
        broadcastInfo.put("viewerCount", registry.teacherSubscriberCount());
        broadcastInfo.put("lastFrameKb", Math.round((broadcastLastFrameBytes / 1024.0) * 10.0) / 10.0);

        Map<String, Object> envelope = registry.snapshotSummaryEnvelope();
        envelope.put("udpPort", udpPort());
        envelope.put("tcpPort", tcpPort());
        envelope.put("screenPort", screenPort());
        envelope.put("primaryIp", hostIps.isEmpty() ? "127.0.0.1" : hostIps.get(0).get("ip"));
        envelope.put("serverIps", hostIps);
        envelope.put("teacherBroadcast", broadcastInfo);
        return JsonMini.stringify(envelope);
    }

    /**
     * Discovers active non-loopback, non-APIPA IPv4 addresses on the Teacher host,
     * ordering private LAN and Tailscale (100.64.0.0/10) addresses first.
     */
    public static List<Map<String, String>> discoverHostIps() {
        List<Map<String, String>> tailscale = new ArrayList<>();
        List<Map<String, String>> lan = new ArrayList<>();
        List<Map<String, String>> other = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                String name = nif.getDisplayName() != null ? nif.getDisplayName() : nif.getName();
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (!(addr instanceof Inet4Address v4)) continue;
                    String ip = v4.getHostAddress();
                    if (v4.isLoopbackAddress() || v4.isLinkLocalAddress() || ip.startsWith("169.254.")) continue;

                    Map<String, String> item = new LinkedHashMap<>();
                    item.put("ip", ip);
                    item.put("iface", name);
                    if (isTailscaleIp(v4) || name.toLowerCase().contains("tailscale")) {
                        item.put("kind", "Tailscale");
                        tailscale.add(item);
                    } else if (v4.isSiteLocalAddress()) {
                        item.put("kind", "LAN");
                        lan.add(item);
                    } else {
                        item.put("kind", "IPv4");
                        other.add(item);
                    }
                }
            }
        } catch (Exception ignored) {}

        List<Map<String, String>> result = new ArrayList<>(lan.size() + tailscale.size() + other.size());
        result.addAll(lan);
        result.addAll(tailscale);
        result.addAll(other);
        return result;
    }

    private static boolean isTailscaleIp(Inet4Address addr) {
        byte[] b = addr.getAddress();
        int first = b[0] & 0xFF;
        int second = b[1] & 0xFF;
        return first == 100 && second >= 64 && second <= 127;
    }

    private static Map<String, Object> readJsonBody(HttpExchange ex) throws IOException {
        byte[] bytes = ex.getRequestBody().readAllBytes();
        String raw = new String(bytes, StandardCharsets.UTF_8);
        if (raw.isBlank()) {
            return Map.of();
        }
        return JsonMini.parseObject(raw);
    }

    private static void writeSsePayload(OutputStream os, String json) throws IOException {
        byte[] bytes = ("event: state\ndata: " + json + "\n\n").getBytes(StandardCharsets.UTF_8);
        synchronized (os) {
            os.write(bytes);
            os.flush();
        }
    }

    private void handleStaticFile(HttpExchange ex) throws IOException {
        String reqPath = ex.getRequestURI().getPath();
        if ("/".equals(reqPath)) {
            reqPath = "/index.html";
        }
        String relative = reqPath.startsWith("/") ? reqPath.substring(1) : reqPath;
        Path resolved = webRoot.resolve(relative).normalize();
        if (!resolved.startsWith(webRoot) || !Files.isRegularFile(resolved)) {
            byte[] notFound = "404 Not Found".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(404, notFound.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(notFound);
            }
            return;
        }
        byte[] content = Files.readAllBytes(resolved);
        ex.getResponseHeaders().set("Content-Type", contentTypeFor(resolved.getFileName().toString()));
        ex.sendResponseHeaders(200, content.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(content);
        }
    }

    private static String contentTypeFor(String filename) {
        if (filename.endsWith(".html")) return "text/html; charset=utf-8";
        if (filename.endsWith(".css")) return "text/css; charset=utf-8";
        if (filename.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (filename.endsWith(".svg")) return "image/svg+xml";
        if (filename.endsWith(".json")) return "application/json; charset=utf-8";
        return "application/octet-stream";
    }

    private static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void closeQuietly(OutputStream os) {
        try {
            os.close();
        } catch (IOException ignored) {}
    }

    @Override
    public void close() {
        running.set(false);
        stopTeacherBroadcast();
        ticker.shutdownNow();
        for (OutputStream os : sseClients) {
            closeQuietly(os);
        }
        sseClients.clear();
        registry.closeAllScreenViewers();
        registry.closeAllTeacherSubscribers();
        if (udpSocket != null) udpSocket.close();
        if (tcpServer != null) {
            try { tcpServer.close(); } catch (IOException ignored) {}
        }
        if (screenServer != null) {
            try { screenServer.close(); } catch (IOException ignored) {}
        }
        workers.shutdownNow();
        if (httpServer != null) httpServer.stop(0);
    }

    public static void main(String[] args) throws Exception {
        int udpPort = args.length > 0 ? Integer.parseInt(args[0]) : Protocol.DEFAULT_UDP_PORT;
        int tcpPort = args.length > 1 ? Integer.parseInt(args[1]) : Protocol.DEFAULT_TCP_PORT;
        int httpPort = args.length > 2 ? Integer.parseInt(args[2]) : Protocol.DEFAULT_HTTP_PORT;
        Path webRoot = Path.of(args.length > 3 ? args[3] : "web");
        int screenPort = args.length > 4 ? Integer.parseInt(args[4]) : Protocol.DEFAULT_SCREEN_PORT;

        TeacherServer server = new TeacherServer(udpPort, tcpPort, screenPort, httpPort, webRoot);
        server.start();
        List<Map<String, String>> hostIps = discoverHostIps();
        System.out.printf("TeacherServer running:%n  Dashboard -> http://localhost:%d/%n  UDP Heartbeat -> :%d%n  TCP Control -> :%d%n  TCP Screen -> :%d%n",
                server.httpPort(), server.udpPort(), server.tcpPort(), server.screenPort());
        if (hostIps.isEmpty()) {
            System.out.println("  Teacher IP -> 127.0.0.1 (local only)");
        } else {
            System.out.println("  Teacher IP(s) for Student PCs:");
            for (Map<String, String> entry : hostIps) {
                System.out.printf("    - %s (%s: %s)%n", entry.get("ip"), entry.get("kind"), entry.get("iface"));
            }
            System.out.printf("  Student connect command:%n    java -cp out monitor.client.StudentAgent %s%n",
                    hostIps.get(0).get("ip"));
        }
        Thread.currentThread().join();
    }
}

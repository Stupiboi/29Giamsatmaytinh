package monitor.client;

import monitor.protocol.JsonMini;
import monitor.protocol.Protocol;
import monitor.protocol.Protocol.HeartbeatPayload;
import monitor.protocol.Protocol.ProcessSnapshot;
import monitor.protocol.ProtocolCodec;
import monitor.protocol.ScreenFrameCodec;
import monitor.protocol.ScreenFrameCodec.ScreenFrame;

import java.awt.AWTException;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Student workstation monitoring agent.
 * - UDP :9876 -> 5s heartbeats (CPU, RAM, process count, lock state)
 * - TCP :9877 -> control channel (processes, lock/unlock, popup, kill process, input)
 * - TCP :9878 -> on-demand JPEG tile-diff screen stream
 */
public final class StudentAgent implements AutoCloseable {

    private final String serverHost;
    private final int udpPort;
    private final int tcpPort;
    private final int screenPort;
    private final boolean allowControl;
    private final TelemetryCollector collector;
    private final ScreenLockOverlay lockOverlay;
    private final TeacherScreenViewer teacherViewer = new TeacherScreenViewer();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean streamingScreen = new AtomicBoolean(false);
    private final AtomicBoolean watchingTeacher = new AtomicBoolean(false);
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    private InetAddress serverAddress;
    private DatagramSocket udpSocket;
    private Thread tcpThread;
    private Thread screenThread;
    private Thread teacherWatchThread;
    private volatile Socket teacherWatchSocket;
    private ScreenCapturer screenCapturer;
    private InputController inputController;
    private volatile int streamFps = 6;
    private volatile float streamQuality = 0.55f;

    public StudentAgent(String serverHost, String clientId, int udpPort, int tcpPort) {
        this(serverHost, clientId, udpPort, tcpPort, Protocol.DEFAULT_SCREEN_PORT, true);
    }

    public StudentAgent(String serverHost, String clientId, int udpPort, int tcpPort, int screenPort, boolean allowControl) {
        this.serverHost = serverHost;
        this.udpPort = udpPort;
        this.tcpPort = tcpPort;
        this.screenPort = screenPort;
        this.allowControl = allowControl;
        this.collector = new TelemetryCollector(clientId);
        this.lockOverlay = new ScreenLockOverlay(this::sendImmediateHeartbeat);

        try {
            this.screenCapturer = new ScreenCapturer();
        } catch (AWTException e) {
            System.err.println("[Client] Screen capture disabled: " + e.getMessage());
        }
        if (allowControl) {
            try {
                this.inputController = new InputController();
            } catch (AWTException e) {
                System.err.println("[Client] Remote input disabled: " + e.getMessage());
            }
        }
    }

    public void start() throws IOException {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        this.serverAddress = InetAddress.getByName(serverHost);
        this.udpSocket = new DatagramSocket();

        scheduler.scheduleAtFixedRate(this::sendImmediateHeartbeat,
                0L, Protocol.HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS);

        tcpThread = new Thread(this::runTcpLoop, "student-tcp-" + collector.clientId());
        tcpThread.setDaemon(true);
        tcpThread.start();
    }

    private void sendImmediateHeartbeat() {
        if (!running.get() || udpSocket == null || serverAddress == null) {
            return;
        }
        try {
            HeartbeatPayload payload = collector.collectHeartbeat(lockOverlay.isLocked());
            byte[] data = ProtocolCodec.encodeHeartbeat(payload).getBytes(StandardCharsets.UTF_8);
            DatagramPacket packet = new DatagramPacket(data, data.length, serverAddress, udpPort);
            udpSocket.send(packet);
        } catch (Exception e) {
            System.err.println("[Client] UDP heartbeat error: " + e.getMessage());
        }
    }

    private void runTcpLoop() {
        while (running.get()) {
            try (Socket socket = new Socket(serverHost, tcpPort);
                 BufferedWriter out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                 BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {

                out.write(ProtocolCodec.encodeRegister(collector.clientId(), collector.hostname(), collector.osName()));
                out.write('\n');
                out.write(ProtocolCodec.encodeProcessList(
                        new ProcessSnapshot(collector.clientId(), System.currentTimeMillis(), collector.collectProcesses()),
                        "init"));
                out.write('\n');
                out.flush();

                String line;
                while (running.get() && (line = in.readLine()) != null) {
                    if (line.isBlank()) continue;
                    handleServerCommand(line, out);
                }
            } catch (Exception e) {
                stopScreenStream();
                stopWatchingTeacherScreen();
                if (running.get()) {
                    System.err.println("[Client] TCP disconnected (" + e.getMessage() + "), retrying in 3s...");
                    sleepQuietly(3000L);
                }
            }
        }
    }

    private void handleServerCommand(String line, BufferedWriter out) throws IOException {
        Map<String, Object> msg = JsonMini.parseObject(line);
        String type = JsonMini.str(msg, "type", "");
        switch (type) {
            case "GET_PROCESSES" -> sendProcessSnapshot(out, JsonMini.str(msg, "requestId", ""));
            case "START_SCREEN" -> {
                streamFps = (int) Math.max(1, Math.min(15, JsonMini.lng(msg, "fps", 6L)));
                streamQuality = (float) Math.max(0.25, Math.min(0.9, JsonMini.num(msg, "quality", 0.55)));
                startScreenStream();
            }
            case "STOP_SCREEN" -> stopScreenStream();
            case "START_TEACHER_SCREEN" -> startWatchingTeacherScreen(JsonMini.str(msg, "mode", "windowed"));
            case "STOP_TEACHER_SCREEN" -> stopWatchingTeacherScreen();
            case "LOCK_SCREEN" -> {
                lockOverlay.lock(JsonMini.str(msg, "message", ""));
                sendImmediateHeartbeat();
            }
            case "UNLOCK_SCREEN" -> {
                lockOverlay.unlock();
                sendImmediateHeartbeat();
            }
            case "POPUP_MESSAGE" -> PopupNotifier.show(
                    JsonMini.str(msg, "title", "Thông báo từ Giáo viên"),
                    JsonMini.str(msg, "message", ""));
            case "INPUT_EVENT" -> {
                if (allowControl && inputController != null && !lockOverlay.isLocked()) {
                    inputController.apply(msg);
                }
            }
            case "KILL_PROCESS" -> handleKillProcess(msg, out);
            default -> {}
        }
    }

    private void handleKillProcess(Map<String, Object> msg, BufferedWriter out) throws IOException {
        String reqId = JsonMini.str(msg, "requestId", "");
        long pid = JsonMini.lng(msg, "pid", -1L);
        long selfPid = ProcessHandle.current().pid();
        boolean ok = false;
        String resultMsg;

        if (pid <= 0) {
            resultMsg = "Invalid PID";
        } else if (pid == selfPid) {
            resultMsg = "Refused: cannot terminate StudentAgent itself";
        } else {
            Optional<ProcessHandle> target = ProcessHandle.of(pid);
            if (target.isEmpty() || !target.get().isAlive()) {
                resultMsg = "Process PID " + pid + " is not running";
            } else {
                ok = target.get().destroy() || target.get().destroyForcibly();
                resultMsg = ok ? ("Terminated PID " + pid) : ("Access denied terminating PID " + pid);
            }
        }

        synchronized (out) {
            out.write(ProtocolCodec.encodeActionResult(reqId, ok, resultMsg));
            out.write('\n');
            out.flush();
        }
        if (ok) {
            sleepQuietly(150L);
            sendProcessSnapshot(out, "after-kill");
        }
    }

    private void sendProcessSnapshot(BufferedWriter out, String requestId) throws IOException {
        ProcessSnapshot snap = new ProcessSnapshot(
                collector.clientId(),
                System.currentTimeMillis(),
                collector.collectProcesses()
        );
        synchronized (out) {
            out.write(ProtocolCodec.encodeProcessList(snap, requestId));
            out.write('\n');
            out.flush();
        }
    }

    private synchronized void startScreenStream() {
        if (screenCapturer == null || streamingScreen.get()) {
            return;
        }
        streamingScreen.set(true);
        screenCapturer.resetBaseline();
        screenThread = new Thread(this::runScreenStreamLoop, "student-screen-" + collector.clientId());
        screenThread.setDaemon(true);
        screenThread.start();
    }

    private synchronized void stopScreenStream() {
        streamingScreen.set(false);
        if (screenThread != null) {
            screenThread.interrupt();
            screenThread = null;
        }
    }

    private void runScreenStreamLoop() {
        try (Socket socket = new Socket(serverHost, screenPort);
             DataOutputStream out = new DataOutputStream(socket.getOutputStream())) {
            out.writeUTF(collector.clientId());
            out.flush();

            while (running.get() && streamingScreen.get()) {
                long started = System.currentTimeMillis();
                ScreenFrame frame = screenCapturer.captureNext(streamQuality);
                if (!frame.tiles().isEmpty()) {
                    ScreenFrameCodec.writeFrame(out, frame);
                }
                long intervalMs = Math.max(66L, 1000L / Math.max(1, streamFps));
                long spent = System.currentTimeMillis() - started;
                if (intervalMs > spent) {
                    Thread.sleep(intervalMs - spent);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            if (running.get() && streamingScreen.get()) {
                System.err.println("[Client] Screen stream stopped: " + e.getMessage());
            }
        } finally {
            streamingScreen.set(false);
        }
    }

    private synchronized void startWatchingTeacherScreen(String mode) {
        stopWatchingTeacherScreen();
        watchingTeacher.set(true);
        teacherViewer.open(mode);
        teacherWatchThread = new Thread(this::runTeacherWatchLoop, "watch-teacher-" + collector.clientId());
        teacherWatchThread.setDaemon(true);
        teacherWatchThread.start();
    }

    private synchronized void stopWatchingTeacherScreen() {
        watchingTeacher.set(false);
        teacherViewer.close();
        Socket s = teacherWatchSocket;
        teacherWatchSocket = null;
        if (s != null) {
            try { s.close(); } catch (IOException ignored) {}
        }
        if (teacherWatchThread != null) {
            teacherWatchThread.interrupt();
            teacherWatchThread = null;
        }
    }

    private void runTeacherWatchLoop() {
        try (Socket socket = new Socket(serverHost, screenPort);
             DataOutputStream out = new DataOutputStream(socket.getOutputStream());
             DataInputStream in = new DataInputStream(socket.getInputStream())) {
            this.teacherWatchSocket = socket;
            out.writeUTF("SUB_TEACHER:" + collector.clientId());
            out.flush();

            while (running.get() && watchingTeacher.get()) {
                ScreenFrame frame = ScreenFrameCodec.readFrame(in);
                teacherViewer.applyFrame(frame);
            }
        } catch (EOFException ignored) {
        } catch (Exception e) {
            if (running.get() && watchingTeacher.get()) {
                System.err.println("[Client] Teacher screen stream ended: " + e.getMessage());
            }
        } finally {
            watchingTeacher.set(false);
            teacherViewer.close();
            teacherWatchSocket = null;
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        running.set(false);
        stopScreenStream();
        stopWatchingTeacherScreen();
        lockOverlay.unlock();
        scheduler.shutdownNow();
        if (udpSocket != null) {
            udpSocket.close();
        }
        if (tcpThread != null) {
            tcpThread.interrupt();
        }
    }

    public static void main(String[] args) throws Exception {
        String host = "127.0.0.1";
        String clientId = null;
        int udpPort = Protocol.DEFAULT_UDP_PORT;
        int tcpPort = Protocol.DEFAULT_TCP_PORT;
        int screenPort = Protocol.DEFAULT_SCREEN_PORT;
        boolean allowControl = true;

        int positional = 0;
        for (String arg : args) {
            if ("--no-control".equals(arg)) {
                allowControl = false;
            } else {
                switch (positional++) {
                    case 0 -> host = arg;
                    case 1 -> clientId = arg;
                    case 2 -> udpPort = Integer.parseInt(arg);
                    case 3 -> tcpPort = Integer.parseInt(arg);
                    case 4 -> screenPort = Integer.parseInt(arg);
                    default -> {}
                }
            }
        }

        StudentAgent agent = new StudentAgent(host, clientId, udpPort, tcpPort, screenPort, allowControl);
        agent.start();
        System.out.printf("StudentAgent started -> server=%s udp=%d tcp=%d screen=%d allowControl=%s%n",
                host, udpPort, tcpPort, screenPort, allowControl);
        Thread.currentThread().join();
    }
}

package monitor.sim;

import monitor.protocol.JsonMini;
import monitor.protocol.Protocol;
import monitor.protocol.Protocol.HeartbeatPayload;
import monitor.protocol.Protocol.ProcessInfo;
import monitor.protocol.Protocol.ProcessSnapshot;
import monitor.protocol.ProtocolCodec;
import monitor.protocol.ScreenFrameCodec;
import monitor.protocol.ScreenFrameCodec.ScreenFrame;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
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
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Local 5-client simulator for autonomous end-to-end testing of:
 * - 5s UDP heartbeats + 15s offline timeout
 * - TCP process list & remote kill-process
 * - Veyon screen lock/unlock, popup notifications, and remote screen/input streaming
 */
public final class ClientSimulator implements AutoCloseable {

    private record NodeProfile(
            String clientId,
            String ip,
            String os,
            double baseCpu,
            double cpuVariance,
            long totalRamMb,
            double baseRamPct,
            List<ProcessInfo> baseProcesses,
            boolean dropsAfterThreeBeats
    ) {}

    private static final class SimState {
        final NodeProfile profile;
        final CopyOnWriteArrayList<ProcessInfo> processes;
        final AtomicBoolean streaming = new AtomicBoolean(false);
        final AtomicBoolean watchingTeacher = new AtomicBoolean(false);
        volatile boolean locked;
        volatile String lockMessage = "";
        volatile String popupText = "";
        volatile double cursorX = 0.5;
        volatile double cursorY = 0.5;
        volatile String lastInput = "none";
        volatile double lastCpu;
        volatile double lastRam;
        Thread screenThread;
        Thread teacherWatchThread;
        volatile Socket teacherWatchSocket;

        SimState(NodeProfile profile) {
            this.profile = profile;
            this.processes = new CopyOnWriteArrayList<>(profile.baseProcesses());
            this.lastCpu = profile.baseCpu();
            this.lastRam = profile.baseRamPct();
        }
    }

    private static final List<NodeProfile> PROFILES = List.of(
            new NodeProfile("PC-01-LAB", "192.168.1.11", "Windows 11", 74.0, 12.0, 16384, 69.0,
                    List.of(
                            new ProcessInfo(8412, "idea64.exe", "student01", 264_000),
                            new ProcessInfo(3104, "chrome.exe", "student01", 172_500),
                            new ProcessInfo(5920, "java.exe", "student01", 98_400),
                            new ProcessInfo(2248, "Code.exe", "student01", 54_200),
                            new ProcessInfo(1180, "explorer.exe", "student01", 31_100)
                    ), false),
            new NodeProfile("PC-02-LAB", "192.168.1.12", "Windows 11", 24.0, 8.0, 16384, 48.0,
                    List.of(
                            new ProcessInfo(4120, "Code.exe", "student02", 89_000),
                            new ProcessInfo(2090, "msedge.exe", "student02", 62_400),
                            new ProcessInfo(5510, "javac.exe", "student02", 18_200),
                            new ProcessInfo(1044, "explorer.exe", "student02", 24_000)
                    ), false),
            new NodeProfile("PC-03-LAB", "192.168.1.13", "Ubuntu 24.04", 49.0, 10.0, 16384, 81.0,
                    List.of(
                            new ProcessInfo(9201, "firefox", "student03", 312_000),
                            new ProcessInfo(7144, "dockerd", "root", 215_000),
                            new ProcessInfo(6332, "java", "student03", 122_000),
                            new ProcessInfo(1880, "gnome-shell", "student03", 45_000)
                    ), false),
            new NodeProfile("PC-04-LAB", "192.168.1.14", "Windows 11", 14.0, 6.0, 8192, 39.0,
                    List.of(
                            new ProcessInfo(3312, "WINWORD.EXE", "student04", 41_000),
                            new ProcessInfo(1820, "explorer.exe", "student04", 21_500),
                            new ProcessInfo(4410, "notepad.exe", "student04", 3_200)
                    ), false),
            new NodeProfile("PC-05-LAB", "192.168.1.15", "Windows 11", 33.0, 7.0, 16384, 52.0,
                    List.of(
                            new ProcessInfo(7804, "chrome.exe", "student05", 95_000),
                            new ProcessInfo(5100, "java.exe", "student05", 48_000),
                            new ProcessInfo(1192, "explorer.exe", "student05", 19_000)
                    ), true)
    );

    private final String serverHost;
    private final int udpPort;
    private final int tcpPort;
    private final int screenPort;
    private final boolean cycleOffline;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(5);
    private final List<Socket> openSockets = new ArrayList<>();
    private final List<SimState> states = new ArrayList<>();
    private DatagramSocket udpSocket;

    public ClientSimulator(String serverHost, int udpPort, int tcpPort, boolean cycleOffline) {
        this(serverHost, udpPort, tcpPort, Protocol.DEFAULT_SCREEN_PORT, cycleOffline);
    }

    public ClientSimulator(String serverHost, int udpPort, int tcpPort, int screenPort, boolean cycleOffline) {
        this.serverHost = serverHost;
        this.udpPort = udpPort;
        this.tcpPort = tcpPort;
        this.screenPort = screenPort;
        this.cycleOffline = cycleOffline;
    }

    public void start() throws IOException {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        this.udpSocket = new DatagramSocket();
        InetAddress address = InetAddress.getByName(serverHost);

        for (int i = 0; i < PROFILES.size(); i++) {
            SimState st = new SimState(PROFILES.get(i));
            states.add(st);
            Random rng = new Random(1000L + i);
            final int[] tick = {0};

            scheduler.scheduleAtFixedRate(() -> {
                if (!running.get()) return;
                tick[0]++;
                if (st.profile.dropsAfterThreeBeats()) {
                    if (!cycleOffline && tick[0] > 2) return;
                    if (cycleOffline && (tick[0] % 8 >= 3 && tick[0] % 8 <= 6)) return;
                }
                sendSimulatedHeartbeat(st, address, rng);
            }, i * 150L, Protocol.HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS);

            Thread tcpThread = new Thread(() -> runSimulatedTcp(st, address, rng), "sim-tcp-" + st.profile.clientId());
            tcpThread.setDaemon(true);
            tcpThread.start();
        }
    }

    private void sendSimulatedHeartbeat(SimState st, InetAddress addr, Random rng) {
        try {
            NodeProfile p = st.profile;
            st.lastCpu = round1(clamp(p.baseCpu() + (rng.nextDouble() * 2 - 1) * p.cpuVariance()));
            st.lastRam = round1(clamp(p.baseRamPct() + (rng.nextDouble() * 2 - 1) * 4.0));
            long usedMb = Math.round((st.lastRam / 100.0) * p.totalRamMb());
            int procCount = 52 + st.processes.size() * 6 + rng.nextInt(12);

            HeartbeatPayload hb = new HeartbeatPayload(
                    p.clientId(), p.clientId(), p.ip(), p.os(),
                    st.lastCpu, usedMb, p.totalRamMb(), st.lastRam, procCount, st.locked, System.currentTimeMillis());
            byte[] data = ProtocolCodec.encodeHeartbeat(hb).getBytes(StandardCharsets.UTF_8);
            udpSocket.send(new DatagramPacket(data, data.length, addr, udpPort));
        } catch (Exception e) {
            if (running.get()) {
                System.err.println("[Sim] UDP error (" + st.profile.clientId() + "): " + e.getMessage());
            }
        }
    }

    private void runSimulatedTcp(SimState st, InetAddress udpAddr, Random rng) {
        while (running.get()) {
            try (Socket socket = new Socket(serverHost, tcpPort);
                 BufferedWriter out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                 BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {

                synchronized (openSockets) { openSockets.add(socket); }
                out.write(ProtocolCodec.encodeRegister(st.profile.clientId(), st.profile.clientId(), st.profile.os()));
                out.write('\n');
                out.write(ProtocolCodec.encodeProcessList(buildSnapshot(st, rng), "init"));
                out.write('\n');
                out.flush();

                String line;
                while (running.get() && (line = in.readLine()) != null) {
                    if (line.isBlank()) continue;
                    handleCommand(st, line, out, udpAddr, rng);
                }
            } catch (IOException e) {
                stopScreen(st);
                stopWatchingTeacher(st);
                if (running.get()) {
                    try { Thread.sleep(2000L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                }
            }
        }
    }

    private void handleCommand(SimState st, String line, BufferedWriter out, InetAddress udpAddr, Random rng) throws IOException {
        Map<String, Object> msg = JsonMini.parseObject(line);
        String type = JsonMini.str(msg, "type", "");
        switch (type) {
            case "GET_PROCESSES" -> {
                String reqId = JsonMini.str(msg, "requestId", "");
                sendLine(out, ProtocolCodec.encodeProcessList(buildSnapshot(st, rng), reqId));
            }
            case "LOCK_SCREEN" -> {
                st.locked = true;
                st.lockMessage = JsonMini.str(msg, "message", "Màn hình đang bị khóa.");
                sendSimulatedHeartbeat(st, udpAddr, rng);
            }
            case "UNLOCK_SCREEN" -> {
                st.locked = false;
                st.lockMessage = "";
                sendSimulatedHeartbeat(st, udpAddr, rng);
            }
            case "POPUP_MESSAGE" -> st.popupText = JsonMini.str(msg, "title", "") + ": " + JsonMini.str(msg, "message", "");
            case "KILL_PROCESS" -> {
                String reqId = JsonMini.str(msg, "requestId", "");
                long pid = JsonMini.lng(msg, "pid", -1L);
                boolean removed = st.processes.removeIf(p -> p.pid() == pid);
                sendLine(out, ProtocolCodec.encodeActionResult(reqId, removed,
                        removed ? ("Simulated kill PID " + pid) : ("PID " + pid + " not found")));
                if (removed) {
                    sendLine(out, ProtocolCodec.encodeProcessList(buildSnapshot(st, rng), "after-kill"));
                }
            }
            case "INPUT_EVENT" -> {
                String action = JsonMini.str(msg, "action", "");
                if (msg.containsKey("x") && msg.containsKey("y")) {
                    st.cursorX = JsonMini.num(msg, "x", st.cursorX);
                    st.cursorY = JsonMini.num(msg, "y", st.cursorY);
                }
                st.lastInput = action;
            }
            case "START_SCREEN" -> startScreen(st);
            case "STOP_SCREEN" -> stopScreen(st);
            case "START_TEACHER_SCREEN" -> startWatchingTeacher(st);
            case "STOP_TEACHER_SCREEN" -> stopWatchingTeacher(st);
            default -> {}
        }
    }

    private static void sendLine(BufferedWriter out, String json) throws IOException {
        synchronized (out) {
            out.write(json);
            out.write('\n');
            out.flush();
        }
    }

    private void startScreen(SimState st) {
        if (st.streaming.get()) return;
        st.streaming.set(true);
        st.screenThread = new Thread(() -> streamSyntheticScreen(st), "sim-screen-" + st.profile.clientId());
        st.screenThread.setDaemon(true);
        st.screenThread.start();
    }

    private void stopScreen(SimState st) {
        st.streaming.set(false);
        if (st.screenThread != null) {
            st.screenThread.interrupt();
            st.screenThread = null;
        }
    }

    private void streamSyntheticScreen(SimState st) {
        try (Socket socket = new Socket(serverHost, screenPort);
             DataOutputStream out = new DataOutputStream(socket.getOutputStream())) {
            out.writeUTF(st.profile.clientId());
            out.flush();

            BufferedImage prev = null;
            int idx = 0;
            while (running.get() && st.streaming.get()) {
                BufferedImage frameImg = renderSimFrame(st);
                ScreenFrame frame = ScreenFrameCodec.encodeDiff(prev, frameImg, 0.6f, idx % 20 == 0);
                if (!frame.tiles().isEmpty()) {
                    ScreenFrameCodec.writeFrame(out, frame);
                }
                prev = frameImg;
                idx++;
                Thread.sleep(200L);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        } finally {
            st.streaming.set(false);
        }
    }

    private void startWatchingTeacher(SimState st) {
        stopWatchingTeacher(st);
        st.watchingTeacher.set(true);
        st.teacherWatchThread = new Thread(() -> {
            try (Socket socket = new Socket(serverHost, screenPort);
                 DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                 DataInputStream in = new DataInputStream(socket.getInputStream())) {
                st.teacherWatchSocket = socket;
                out.writeUTF("SUB_TEACHER:" + st.profile.clientId());
                out.flush();
                while (running.get() && st.watchingTeacher.get()) {
                    ScreenFrameCodec.readFrame(in);
                }
            } catch (EOFException ignored) {
            } catch (Exception ignored) {
            } finally {
                st.watchingTeacher.set(false);
                st.teacherWatchSocket = null;
            }
        }, "sim-watch-" + st.profile.clientId());
        st.teacherWatchThread.setDaemon(true);
        st.teacherWatchThread.start();
    }

    private void stopWatchingTeacher(SimState st) {
        st.watchingTeacher.set(false);
        Socket s = st.teacherWatchSocket;
        st.teacherWatchSocket = null;
        if (s != null) {
            try { s.close(); } catch (IOException ignored) {}
        }
        if (st.teacherWatchThread != null) {
            st.teacherWatchThread.interrupt();
            st.teacherWatchThread = null;
        }
    }

    private static BufferedImage renderSimFrame(SimState st) {
        int w = 960;
        int h = 540;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        g.setColor(new Color(0x0E, 0x17, 0x2A));
        g.fillRect(0, 0, w, h);

        // Simulated desktop editor window
        g.setColor(new Color(0x16, 0x22, 0x3D));
        g.fillRoundRect(48, 48, 864, 420, 12, 12);
        g.setColor(new Color(0x2D, 0x45, 0x7A));
        g.drawRoundRect(48, 48, 864, 420, 12, 12);

        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.BOLD, 24));
        g.drawString(st.profile.clientId() + " — " + st.profile.os() + " (" + st.profile.ip() + ")", 80, 102);

        g.setColor(new Color(0x93, 0xC5, 0xFD));
        g.setFont(new Font("Monospaced", Font.PLAIN, 18));
        String nowStr = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        g.drawString(String.format("Simulated Desktop · Time %s · CPU %.1f%% · RAM %.1f%%", nowStr, st.lastCpu, st.lastRam), 80, 146);
        g.drawString("Last Remote Input: " + st.lastInput + String.format(" @ (%.2f, %.2f)", st.cursorX, st.cursorY), 80, 184);

        if (!st.popupText.isBlank()) {
            g.setColor(new Color(0x1E, 0x5B, 0xFF));
            g.fillRoundRect(80, 220, 790, 58, 8, 8);
            g.setColor(Color.WHITE);
            g.drawString("POPUP: " + st.popupText, 98, 256);
        }

        if (st.locked) {
            g.setColor(new Color(0x0B, 0x12, 0x30));
            g.fillRect(0, 0, w, h);
            g.setColor(new Color(0xE2, 0x1D, 0x2D));
            g.drawRect(140, 170, 680, 200);
            g.setColor(Color.WHITE);
            g.setFont(new Font("SansSerif", Font.BOLD, 28));
            g.drawString("MÀN HÌNH ĐANG BỊ KHÓA BỞI GIÁO VIÊN", 180, 250);
            g.setFont(new Font("SansSerif", Font.PLAIN, 18));
            g.drawString(st.lockMessage, 180, 300);
        }

        // Draw remote cursor crosshair
        int cx = (int) Math.round(st.cursorX * (w - 1));
        int cy = (int) Math.round(st.cursorY * (h - 1));
        g.setColor(new Color(0x22, 0xB1, 0x4C));
        g.drawOval(cx - 10, cy - 10, 20, 20);
        g.drawLine(cx - 14, cy, cx + 14, cy);
        g.drawLine(cx, cy - 14, cx, cy + 14);
        g.dispose();
        return img;
    }

    private static ProcessSnapshot buildSnapshot(SimState st, Random rng) {
        List<ProcessInfo> list = new ArrayList<>(st.processes.size());
        for (ProcessInfo base : st.processes) {
            list.add(new ProcessInfo(base.pid(), base.name(), base.user(), base.cpuMs() + rng.nextInt(5000)));
        }
        return new ProcessSnapshot(st.profile.clientId(), System.currentTimeMillis(), list);
    }

    private static double clamp(double v) { return Math.max(0.0, Math.min(100.0, v)); }
    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }

    @Override
    public void close() {
        running.set(false);
        for (SimState st : states) {
            stopScreen(st);
            stopWatchingTeacher(st);
        }
        scheduler.shutdownNow();
        if (udpSocket != null) udpSocket.close();
        synchronized (openSockets) {
            for (Socket s : openSockets) {
                try { s.close(); } catch (IOException ignored) {}
            }
            openSockets.clear();
        }
    }

    public static void main(String[] args) throws Exception {
        String host = "127.0.0.1";
        int udpPort = Protocol.DEFAULT_UDP_PORT;
        int tcpPort = Protocol.DEFAULT_TCP_PORT;
        int screenPort = Protocol.DEFAULT_SCREEN_PORT;
        boolean cycle = false;
        for (String a : args) {
            if ("--cycle-offline".equals(a)) cycle = true;
            else if (a.startsWith("--host=")) host = a.substring("--host=".length());
            else if (a.startsWith("--udp=")) udpPort = Integer.parseInt(a.substring("--udp=".length()));
            else if (a.startsWith("--tcp=")) tcpPort = Integer.parseInt(a.substring("--tcp=".length()));
            else if (a.startsWith("--screen=")) screenPort = Integer.parseInt(a.substring("--screen=".length()));
        }

        ClientSimulator sim = new ClientSimulator(host, udpPort, tcpPort, screenPort, cycle);
        sim.start();
        System.out.printf("ClientSimulator running 5 simulated workstations -> %s (UDP :%d, TCP :%d, Screen :%d, cycleOffline=%s)%n",
                host, udpPort, tcpPort, screenPort, cycle);
        Thread.currentThread().join();
    }
}

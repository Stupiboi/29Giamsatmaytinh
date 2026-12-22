package monitor;

import monitor.client.TelemetryCollector;
import monitor.protocol.JsonMini;
import monitor.protocol.Protocol;
import monitor.protocol.Protocol.ClientStatus;
import monitor.protocol.Protocol.HeartbeatPayload;
import monitor.protocol.Protocol.ProcessInfo;
import monitor.protocol.Protocol.ProcessSnapshot;
import monitor.protocol.ProtocolCodec;
import monitor.protocol.ScreenFrameCodec;
import monitor.protocol.ScreenFrameCodec.ScreenFrame;
import monitor.server.ClientRegistry;
import monitor.server.TeacherServer;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Deterministic unit and loopback integration test suite (no external test runner JAR required).
 */
public final class MonitorSelfTest {

    public static void main(String[] args) throws Exception {
        System.out.println("[1/6] testJsonMiniRoundtrip...");
        testJsonMiniRoundtrip();
        System.out.println("[2/6] testStatusThresholdStateMachine...");
        testStatusThresholdStateMachine();
        System.out.println("[3/6] testRegistryClockTimeoutTransitions...");
        testRegistryClockTimeoutTransitions();
        System.out.println("[4/6] testTelemetryCollectorWarmupAndProcesses...");
        testTelemetryCollectorWarmupAndProcesses();
        System.out.println("[5/6] testScreenFrameTileDiffAndBinaryRoundtrip...");
        testScreenFrameTileDiffAndBinaryRoundtrip();
        System.out.println("[6/6] testServerHybridUdpTcpScreenAndControls...");
        testServerHybridUdpTcpScreenAndControls();
        System.out.println("ALL 6 TESTS PASSED");
        System.exit(0);
    }

    private static void testJsonMiniRoundtrip() {
        HeartbeatPayload hb = new HeartbeatPayload(
                "PC-01", "host\"1", "192.168.1.10", "Windows 11",
                45.6, 8192, 16384, 50.0, 92, true, 1733540000000L);
        String json = ProtocolCodec.encodeHeartbeat(hb);
        HeartbeatPayload decoded = ProtocolCodec.decodeHeartbeat(JsonMini.parseObject(json), "10.0.0.1");
        assertEq("PC-01", decoded.clientId(), "clientId");
        assertEq("host\"1", decoded.hostname(), "hostname escaping");
        assertTrue(decoded.locked(), "locked flag preserved");
        assertTrue(Math.abs(decoded.cpuPercent() - 45.6) < 0.001, "cpuPercent");
        assertEq(8192L, decoded.ramUsedMb(), "ramUsedMb");
    }

    private static void testStatusThresholdStateMachine() {
        assertEq(ClientStatus.ONLINE, Protocol.statusForElapsed(0L), "0ms ONLINE");
        assertEq(ClientStatus.ONLINE, Protocol.statusForElapsed(5_000L), "5s ONLINE");
        assertEq(ClientStatus.ONLINE, Protocol.statusForElapsed(6_000L), "6s ONLINE");
        assertEq(ClientStatus.LATE, Protocol.statusForElapsed(6_001L), "6.001s LATE");
        assertEq(ClientStatus.LATE, Protocol.statusForElapsed(15_000L), "15s LATE");
        assertEq(ClientStatus.OFFLINE, Protocol.statusForElapsed(15_001L), "15.001s OFFLINE");
    }

    private static void testRegistryClockTimeoutTransitions() {
        AtomicLong now = new AtomicLong(1_000_000L);
        Clock fakeClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
        };
        ClientRegistry registry = new ClientRegistry(fakeClock);
        registry.recordHeartbeat(new HeartbeatPayload(
                "PC-TEST", "PC-TEST", "127.0.0.1", "Windows", 22.5, 4096, 8192, 50.0, 40, now.get()));

        assertEq("ONLINE", registry.snapshotViews().get(0).get("status"), "initial ONLINE");
        now.addAndGet(8_000L);
        assertEq("LATE", registry.snapshotViews().get(0).get("status"), "after 8s LATE");
        now.addAndGet(8_000L);
        assertEq("OFFLINE", registry.snapshotViews().get(0).get("status"), "after 16s OFFLINE");
    }

    private static void testTelemetryCollectorWarmupAndProcesses() {
        TelemetryCollector collector = new TelemetryCollector("LOCAL-TEST");
        HeartbeatPayload hb = collector.collectHeartbeat();
        assertTrue(hb.cpuPercent() >= 0.0 && hb.cpuPercent() <= 100.0, "CPU bounded 0..100");
        assertTrue(hb.ramTotalMb() > 0, "RAM total > 0");
        assertTrue(hb.processCount() > 0, "Process count > 0");
        List<ProcessInfo> procs = collector.collectProcesses();
        assertTrue(!procs.isEmpty() && procs.size() <= 60, "Process list bounded 1..60");
    }

    private static void testScreenFrameTileDiffAndBinaryRoundtrip() throws Exception {
        BufferedImage img1 = new BufferedImage(360, 240, BufferedImage.TYPE_INT_RGB);
        Graphics2D g1 = img1.createGraphics();
        g1.setColor(Color.BLUE);
        g1.fillRect(0, 0, 360, 240);
        g1.dispose();

        ScreenFrame keyframe = ScreenFrameCodec.encodeDiff(null, img1, 0.6f, false);
        assertTrue(keyframe.keyframe(), "first frame is keyframe");
        assertEq(ScreenFrameCodec.GRID_COLS * ScreenFrameCodec.GRID_ROWS, keyframe.tiles().size(), "keyframe tile count");

        ScreenFrame noDiff = ScreenFrameCodec.encodeDiff(img1, img1, 0.6f, false);
        assertTrue(!noDiff.keyframe(), "identical frame not keyframe");
        assertEq(0, noDiff.tiles().size(), "identical frame has 0 diff tiles");

        BufferedImage img2 = new BufferedImage(360, 240, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2 = img2.createGraphics();
        g2.drawImage(img1, 0, 0, null);
        g2.setColor(Color.RED);
        g2.fillRect(5, 5, 20, 20);
        g2.dispose();

        ScreenFrame oneTileDiff = ScreenFrameCodec.encodeDiff(img1, img2, 0.6f, false);
        assertEq(1, oneTileDiff.tiles().size(), "single corner edit produces 1 diff tile");

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ScreenFrameCodec.writeFrame(new DataOutputStream(baos), oneTileDiff);
        ScreenFrame decoded = ScreenFrameCodec.readFrame(new DataInputStream(new ByteArrayInputStream(baos.toByteArray())));
        assertEq(360, decoded.screenW(), "decoded width");
        assertEq(240, decoded.screenH(), "decoded height");
        assertEq(1, decoded.tiles().size(), "decoded tile count");
        assertTrue(decoded.tiles().get(0).jpegBytes().length > 50, "JPEG bytes populated");
    }

    private static void testServerHybridUdpTcpScreenAndControls() throws Exception {
        try (TeacherServer server = new TeacherServer(0, 0, 0, Path.of("web"))) {
            server.start();
            int udpPort = server.udpPort();
            int tcpPort = server.tcpPort();
            int screenPort = server.screenPort();
            int httpPort = server.httpPort();

            try (DatagramSocket udp = new DatagramSocket()) {
                HeartbeatPayload hb = new HeartbeatPayload(
                        "PC-LOOP", "PC-LOOP", "127.0.0.1", "Windows 11",
                        63.2, 10240, 16384, 62.5, 77, false, System.currentTimeMillis());
                byte[] bytes = ProtocolCodec.encodeHeartbeat(hb).getBytes(StandardCharsets.UTF_8);
                udp.send(new DatagramPacket(bytes, bytes.length, InetAddress.getByName("127.0.0.1"), udpPort));
            }

            AtomicBoolean gotLock = new AtomicBoolean(false);
            AtomicBoolean gotPopup = new AtomicBoolean(false);
            AtomicBoolean gotInput = new AtomicBoolean(false);
            AtomicBoolean gotStartTeacher = new AtomicBoolean(false);
            AtomicBoolean gotStopTeacher = new AtomicBoolean(false);

            try (Socket tcp = new Socket("127.0.0.1", tcpPort)) {
                BufferedWriter out = new BufferedWriter(new OutputStreamWriter(tcp.getOutputStream(), StandardCharsets.UTF_8));
                BufferedReader in = new BufferedReader(new InputStreamReader(tcp.getInputStream(), StandardCharsets.UTF_8));

                out.write(ProtocolCodec.encodeRegister("PC-LOOP", "PC-LOOP", "Windows 11"));
                out.write('\n');
                out.flush();

                Thread responder = new Thread(() -> {
                    try {
                        String line;
                        while ((line = in.readLine()) != null) {
                            Map<String, Object> cmd = JsonMini.parseObject(line);
                            String type = JsonMini.str(cmd, "type", "");
                            if ("GET_PROCESSES".equals(type)) {
                                String reqId = JsonMini.str(cmd, "requestId", "");
                                ProcessSnapshot snap = new ProcessSnapshot("PC-LOOP", System.currentTimeMillis(),
                                        List.of(new ProcessInfo(999L, "java.exe", "tester", 1234L)));
                                out.write(ProtocolCodec.encodeProcessList(snap, reqId));
                                out.write('\n');
                                out.flush();
                            } else if ("LOCK_SCREEN".equals(type)) {
                                gotLock.set(true);
                            } else if ("POPUP_MESSAGE".equals(type)) {
                                gotPopup.set(true);
                            } else if ("INPUT_EVENT".equals(type)) {
                                gotInput.set(true);
                            } else if ("START_TEACHER_SCREEN".equals(type)) {
                                gotStartTeacher.set(true);
                            } else if ("STOP_TEACHER_SCREEN".equals(type)) {
                                gotStopTeacher.set(true);
                            } else if ("KILL_PROCESS".equals(type)) {
                                String reqId = JsonMini.str(cmd, "requestId", "");
                                out.write(ProtocolCodec.encodeActionResult(reqId, true, "Terminated PID 999"));
                                out.write('\n');
                                out.flush();
                            }
                        }
                    } catch (Exception ignored) {}
                });
                responder.setDaemon(true);
                responder.start();

                Thread.sleep(150L);
                HttpClient http = HttpClient.newHttpClient();

                HttpResponse<String> procRes = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + "/api/clients/PC-LOOP/processes?refresh=1"))
                                .GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEq(200, procRes.statusCode(), "GET /processes?refresh=1 200");
                assertTrue(procRes.body().contains("java.exe"), "processes JSON contains java.exe");

                HttpResponse<String> lockRes = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + "/api/clients/PC-LOOP/lock"))
                                .POST(HttpRequest.BodyPublishers.ofString("{\"locked\":true,\"message\":\"Test lock\"}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEq(200, lockRes.statusCode(), "POST /lock 200");

                HttpResponse<String> notifyRes = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + "/api/clients/PC-LOOP/notify"))
                                .POST(HttpRequest.BodyPublishers.ofString("{\"title\":\"Notice\",\"message\":\"Hello\"}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEq(200, notifyRes.statusCode(), "POST /notify 200");

                HttpResponse<String> inputRes = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + "/api/clients/PC-LOOP/input"))
                                .POST(HttpRequest.BodyPublishers.ofString("{\"action\":\"MOUSE_MOVE\",\"x\":0.5,\"y\":0.5}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEq(200, inputRes.statusCode(), "POST /input 200");

                HttpResponse<String> killRes = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + "/api/clients/PC-LOOP/processes/999/kill"))
                                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEq(200, killRes.statusCode(), "POST /kill 200");
                assertTrue(killRes.body().contains("Terminated PID 999"), "kill confirmation returned");

                // Test binary TCP screen stream -> SSE /api/clients/PC-LOOP/screen
                HttpResponse<InputStream> sseRes = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + "/api/clients/PC-LOOP/screen"))
                                .GET().build(),
                        HttpResponse.BodyHandlers.ofInputStream());
                assertEq(200, sseRes.statusCode(), "GET /screen SSE 200");

                try (Socket screenSock = new Socket("127.0.0.1", screenPort);
                     DataOutputStream screenOut = new DataOutputStream(screenSock.getOutputStream());
                     BufferedReader sseReader = new BufferedReader(new InputStreamReader(sseRes.body(), StandardCharsets.UTF_8))) {
                    screenOut.writeUTF("PC-LOOP");
                    BufferedImage img = new BufferedImage(120, 80, BufferedImage.TYPE_INT_RGB);
                    ScreenFrameCodec.writeFrame(screenOut, ScreenFrameCodec.encodeDiff(null, img, 0.5f, true));

                    String sseLine;
                    boolean foundFrameEvent = false;
                    for (int i = 0; i < 10 && (sseLine = sseReader.readLine()) != null; i++) {
                        if (sseLine.contains("event: frame")) {
                            foundFrameEvent = true;
                            break;
                        }
                    }
                    assertTrue(foundFrameEvent, "SSE screen endpoint delivered frame event");
                }

                Thread.sleep(100L);
                assertTrue(gotLock.get(), "client received LOCK_SCREEN");
                assertTrue(gotPopup.get(), "client received POPUP_MESSAGE");
                assertTrue(gotInput.get(), "client received INPUT_EVENT");

                // Test Teacher -> Student screen broadcast over TCP :9878
                HttpResponse<String> startBcRes = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + "/api/teacher-screen/start"))
                                .POST(HttpRequest.BodyPublishers.ofString("{\"mode\":\"windowed\",\"fps\":5}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEq(200, startBcRes.statusCode(), "POST /api/teacher-screen/start 200");

                try (Socket subSock = new Socket("127.0.0.1", screenPort)) {
                    DataOutputStream subOut = new DataOutputStream(subSock.getOutputStream());
                    DataInputStream subIn = new DataInputStream(subSock.getInputStream());
                    subOut.writeUTF("SUB_TEACHER:PC-LOOP");
                    subOut.flush();
                    ScreenFrame teacherFrame = ScreenFrameCodec.readFrame(subIn);
                    assertTrue(teacherFrame.screenW() > 0 && !teacherFrame.tiles().isEmpty(),
                            "received live teacher ScreenFrame");
                }

                HttpResponse<String> stopBcRes = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + "/api/teacher-screen/stop"))
                                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEq(200, stopBcRes.statusCode(), "POST /api/teacher-screen/stop 200");
                Thread.sleep(100L);
                assertTrue(gotStartTeacher.get(), "client received START_TEACHER_SCREEN");
                assertTrue(gotStopTeacher.get(), "client received STOP_TEACHER_SCREEN");
            }
        }
    }

    private static void assertTrue(boolean cond, String label) {
        if (!cond) throw new AssertionError("Assertion failed: " + label);
    }

    private static void assertEq(Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("Assertion failed [" + label + "]: expected=" + expected + " actual=" + actual);
        }
    }
}

# Agent Operational Guide — Lab 29 Remote Computer Monitor

This guide is written for AI coding/ops agents onboarding onto `29Giamsatmaytinh` or deploying it onto new Teacher and Student PCs.

## 1. Architecture & Repository Map

Zero-dependency **Java 21** hybrid **UDP + TCP** monitoring system with an embedded JDK `HttpServer` web dashboard.

- **Protocol & Serialization (`src/monitor/protocol/`):**
  - `Protocol.java` — Ports (`9876` UDP, `9877` TCP, `8080` HTTP), cadence (`5000 ms`), thresholds (`<= 6000 ms` `ONLINE`, `6001–15000 ms` `LATE`, `> 15000 ms` `OFFLINE`), immutable Java records (`HeartbeatPayload`, `ProcessInfo`, `ProcessSnapshot`).
  - `JsonMini.java` — Zero-dependency JSON parser/serializer.
  - `ProtocolCodec.java` — Shared encoders/decoders for `HEARTBEAT`, `REGISTER`, `GET_PROCESSES`, `PROCESS_LIST`.
- **Student Client (`src/monitor/client/`):**
  - `TelemetryCollector.java` — Uses `com.sun.management.OperatingSystemMXBean` (250 ms warm-up on init so the first CPU tick is valid, never `-1.0`) and `ProcessHandle.allProcesses()` (top 60 sorted by `cpuMs` desc).
  - `StudentAgent.java` — Sends UDP `:9876` heartbeats every 5s and keeps a persistent TCP `:9877` connection (auto-retries every 3s) to push `REGISTER` + initial `PROCESS_LIST` and answer `GET_PROCESSES`.
- **Teacher Server (`src/monitor/server/`):**
  - `ClientRegistry.java` — Thread-safe `ConcurrentHashMap` tracking heartbeats, TCP sessions, and `CompletableFuture` process requests.
  - `TeacherServer.java` — Binds UDP `:9876`, TCP `:9877`, and HTTP `:8080` (`/` static `web/`, `/api/clients`, `/api/clients/{id}/processes`, `/api/events` SSE, `/api/health`).
- **Simulator & Tests:**
  - `src/monitor/sim/ClientSimulator.java` — Spins up 5 simulated nodes (`PC-01-LAB`..`PC-05-LAB`); `PC-05-LAB` drops heartbeats to exercise `ONLINE -> LATE -> OFFLINE`.
  - `test/monitor/MonitorSelfTest.java` — Self-contained 5-test unit + loopback UDP/TCP/HTTP integration suite.
- **Frontend (`web/`):** `index.html`, `styles.css`, `app.js` (Midnight Transit design system; documented in `DESIGN.md` and `PRODUCT.md`).
- **Domain Skills (`.agents/skills/`):** Read `telemetry-collector`, `heartbeat-protocol`, `teacher-dashboard`, `client-simulator`, `java-coding-standards`, `java-junit`, and `ponytail` before modifying those layers.

---

## 2. Prerequisites on Target Machines

- **Teacher / Build PC:** **JDK 21+** (`java` and `javac` on `PATH`). Verify:
  ```powershell
  java -version
  javac -version
  ```
- **Student PC (runtime-only):** **Java 21+ JRE or JDK** (`java` on `PATH`). No Maven, Gradle, Node.js, or external JARs are required.

---

## 3. Installing & Building on a New PC

### A. Teacher PC (or Development Machine)
Copy the project folder (minimum required: `src/`, `test/`, `web/`, `start-demo.cmd`, `monitor.cmd`) to the target machine, then compile and verify:

**PowerShell:**
```powershell
cd <project-dir>
New-Item -ItemType Directory -Force out | Out-Null
$files = Get-ChildItem -Recurse src, test -Filter *.java | ForEach-Object { $_.FullName }
javac -encoding UTF-8 -d out $files
java -cp out monitor.MonitorSelfTest
```

**CMD:**
```cmd
cd /d <project-dir>
if not exist out mkdir out
dir /s /b src\*.java test\*.java > "%TEMP%\lab29_sources.txt"
javac -encoding UTF-8 -d out @"%TEMP%\lab29_sources.txt"
del "%TEMP%\lab29_sources.txt"
java -cp out monitor.MonitorSelfTest
```

Expected output: `ALL 5 TESTS PASSED`.

### B. Student PC (Minimal Deployment)
1. Copy **only** the compiled `out/` directory from the Teacher/Build PC onto the Student PC (e.g., `C:\Lab29\out\`). Student machines do **not** need `src/`, `test/`, or `web/`.
2. Run `StudentAgent` pointing at the Teacher PC's LAN IP (see Section 4).

*(Alternative: copy the whole `29Giamsatmaytinh/` folder and use `monitor.cmd` option `3`.)*

---

## 4. Exact Runtime Commands

### Teacher Server
```cmd
java -cp out monitor.server.TeacherServer [udpPort] [tcpPort] [httpPort] [webDir]
```
- Defaults: `udpPort=9876`, `tcpPort=9877`, `httpPort=8080`, `webDir=web`.
- **Important:** `web/` must exist at `webDir` (relative to working directory or absolute path), otherwise `/` returns `404`.
- Dashboard URL: `http://localhost:8080/` (or `http://<teacher-ip>:8080/`).

### Real Student Agent
```cmd
java -cp out monitor.client.StudentAgent [serverHost] [clientId] [udpPort] [tcpPort]
```
- Defaults: `serverHost=127.0.0.1`, `clientId=<local hostname>`, `udpPort=9876`, `tcpPort=9877`.
- Example on a real lab PC:
  ```cmd
  java -cp out monitor.client.StudentAgent 192.168.1.10 PC-01
  ```

### Local 5-Client Simulator (Single-PC Testing / Demo)
```cmd
java -cp out monitor.sim.ClientSimulator [--host=127.0.0.1] [--udp=9876] [--tcp=9877] [--cycle-offline]
```
- Without `--cycle-offline`, `PC-05-LAB` stops after 2 heartbeats so you can observe a permanent `OFFLINE` transition after 15s.
- With `--cycle-offline`, `PC-05-LAB` alternates online and offline windows continuously.

### Windows GUI Launchers (Human Convenience)
- `start-demo.cmd`: Compiles if needed, launches `TeacherServer` + `ClientSimulator --cycle-offline`, opens browser.
- `monitor.cmd`: Interactive menu for demo, server-only, real student agent, self-test, and recompile.

---

## 5. Multi-PC LAN & Firewall Setup (Windows)

On the **Teacher PC**:
1. Discover LAN IP: `ipconfig` (e.g., `192.168.1.10`).
2. Allow inbound traffic on UDP `9876` and TCP `9877` (Administrator PowerShell):
   ```powershell
   New-NetFirewallRule -DisplayName "Lab29 UDP Heartbeat" -Direction Inbound -Protocol UDP -LocalPort 9876 -Action Allow
   New-NetFirewallRule -DisplayName "Lab29 TCP Snapshots" -Direction Inbound -Protocol TCP -LocalPort 9877 -Action Allow
   ```
   *(Optional if viewing the dashboard from another machine: also allow TCP `8080`.)*
3. Verify reachability from a **Student PC**:
   ```powershell
   Test-NetConnection -ComputerName 192.168.1.10 -Port 9877
   ```

---

## 6. HTTP / SSE Endpoints (For Automated Verification)

- `GET /api/health` -> `{"status":"ok","udpPort":9876,"tcpPort":9877,"httpPort":8080}`
- `GET /api/clients` -> Fleet summary (`totalCount`, `onlineCount`, `lateCount`, `offlineCount`, `meanCpuPercent`, `meanRamPercent`) and `clients[]` (`clientId`, `ip`, `os`, `status`, `cpuPercent`, `ramUsedMb`, `ramTotalMb`, `ramPercent`, `processCount`, `secondsSinceLastSeen`, `tcpConnected`).
- `GET /api/clients/{clientId}/processes` -> Cached process list (`?refresh=1` sends `GET_PROCESSES` over the client's open TCP `:9877` socket with a 2s timeout).
- `GET /api/events` -> `text/event-stream` emitting `event: state` JSON snapshots every 1s and on packet updates.

---

## 7. Agent Verification & Troubleshooting Checklist

### Post-Edit Verification Sequence
1. Recompile `src/` and `test/` into `out/`.
2. Run `java -cp out monitor.MonitorSelfTest` (must print `ALL 5 TESTS PASSED`).
3. If UI files (`web/*`) changed, start `TeacherServer` + `ClientSimulator`, poll `http://127.0.0.1:8080/api/clients` and `/api/clients/PC-01-LAB/processes?refresh=1`, and run `impeccable detect --json web/index.html web/styles.css web/app.js` (expect `[]`).

### Common Failure Modes
- **`BindException: Address already in use`:** An earlier `TeacherServer` JVM is still holding `:9876`, `:9877`, or `:8080`. Find and stop it or pass custom ports.
- **Dashboard returns `404 Not Found`:** `TeacherServer` was launched from a working directory where `web/` does not exist; pass the explicit `webDir` path as the 4th argument.
- **Client shows `UDP ONLY` (`tcpConnected: false`):** Student PC can reach UDP `:9876` (or cached UDP entry exists) while TCP `:9877` is blocked by firewall or not yet connected.
- **Client stuck `OFFLINE`:** Check Teacher PC firewall for UDP `:9876`, verify both machines are on the same subnet, and confirm `StudentAgent` targets the Teacher IP rather than `127.0.0.1`.

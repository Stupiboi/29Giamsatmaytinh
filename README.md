# 29. Giám sát & Điều khiển máy tính từ xa (Remote Classroom PC Monitor & Control)

Zero-dependency Java 21 client-server monitoring and remote classroom control system using a hybrid **UDP + TCP** protocol and a live web Teacher Dashboard.

## Architecture

- **UDP `:9876`** — Student agents send JSON heartbeats (`CPU%`, `RAM used/total`, `processCount`, `locked`, `hostname`, `IP`, `OS`) every **5 seconds**.
- **TCP `:9877`** — Persistent control channel (`REGISTER`, `PROCESS_LIST`, `LOCK_SCREEN`/`UNLOCK_SCREEN`, `POPUP_MESSAGE`, `KILL_PROCESS`, `INPUT_EVENT`).
- **TCP `:9878`** — On-demand binary **JPEG tile-diff** remote screen stream (`6x4` grid) using `java.awt.Robot`.
- **HTTP `:8080`** — Embedded JDK `HttpServer` serves the Teacher Dashboard (`web/`), REST APIs, and live SSE streams (`/api/events`, `/api/clients/{id}/screen`).
- **Offline detection:** `0–6s` = `ONLINE`, `6–15s` = `LATE`, `>15s` = `OFFLINE`.

## Compile (JDK 21)

```powershell
New-Item -ItemType Directory -Force out | Out-Null
$files = Get-ChildItem -Recurse src, test -Filter *.java | ForEach-Object { $_.FullName }
javac -encoding UTF-8 -d out $files
```

## Run Self-Tests

```powershell
java -cp out monitor.MonitorSelfTest
```

## Run Demo Locally (Teacher Server + 5 Simulated Students)

Terminal 1 (Teacher Server):
```powershell
java -cp out monitor.server.TeacherServer
```
Open http://localhost:8080/ in your browser.

Terminal 2 (5 Simulated Student PCs — supports live simulated screen, remote input, lock/unlock, popup, kill-process, and 15s `OFFLINE` timeout):
```powershell
java -cp out monitor.sim.ClientSimulator --cycle-offline
```

## Run Real Student Agent (on each lab machine)

```powershell
java -cp out monitor.client.StudentAgent <teacher-server-ip> PC-REAL-01
```
*(Add `--no-control` if you only want screen viewing without remote mouse/keyboard control.)*

## Windows Launchers

- `setup.cmd` — Installs JDK 21 if needed and compiles the application.
- `CreateTeacher.cmd` — Shows Teacher IP(s), starts `TeacherServer`, and opens http://localhost:8080/.
- `start-demo.cmd` — Starts `TeacherServer` + 5 simulated clients and opens the dashboard.
- `monitor.cmd` — Interactive launcher menu.

# Product

<!-- impeccable:product-schema 1 -->

## Platform

web

## Stack

Zero-dependency Java 21 (`java.net` UDP/TCP + `jdk.httpserver.HttpServer`) backend + static HTML/CSS/JS Teacher Dashboard (compiles directly with `javac`; no Maven/Gradle build tools required).

## Users

- **Primary user:** Computer-lab teacher / instructor monitoring a classroom of student workstations in real time from a single machine on the LAN.
- **Secondary actor (headless):** Student client agent running on each monitored workstation (plus a local 5-client simulator for testing and demoing).

## Product Purpose

Remote computer monitoring ("29. Giám sát máy tính từ xa"): allow a teacher server to track the live health and activity of connected student machines—specifically CPU usage, RAM usage, running process list, and online/offline status—without manual SSH/RDP into individual PCs.

## Positioning

A lightweight, zero-external-dependency Java 21 classroom telemetry system demonstrating a clean hybrid transport protocol:
- **UDP** for low-overhead 5-second periodic heartbeats (CPU%, RAM%, process count, timestamp).
- **TCP** for reliable client registration and on-demand / snapshot full running-process lists.
- **Browser-based Teacher Dashboard** served directly by the Java server (`HttpServer` + SSE/JSON API) so the teacher monitors all workstations immediately from any browser.

## Operating Context

- Used during live lab classes or network-programming demos on Windows/cross-platform JVM 21+.
- Heartbeat cadence: every **5 seconds** from each student client.
- Offline timeout: a workstation is marked **OFFLINE** if no heartbeat arrives within **15 seconds** (3 missed beats).
- Local verification: a built-in **5-client simulator** spins up 5 simulated student PCs locally (including simulated load variations and disconnect/timeout cases) so the full pipeline can be tested on one machine.

## Capabilities and Constraints

- **Included in scope:**
  - Student telemetry collector using JDK 21 (`com.sun.management.OperatingSystemMXBean`, `ProcessHandle.allProcesses()`, plus optional OS command enrichment where available) reporting CPU%, RAM used/total, hostname, OS, and running processes (PID, name/command, user, CPU time).
  - Hybrid TCP + UDP server in Java (`DatagramSocket` for 5s UDP heartbeats, `ServerSocket` for TCP registration & process snapshots).
  - Embedded JDK `HttpServer` serving the static Teacher Dashboard (`/`), live SSE stream (`/api/events`) and JSON endpoints (`/api/clients`, `/api/clients/{id}/processes`) for real-time updates.
  - Built-in 5-client local simulator for autonomous testing.
  - Unit/self-tests verifying protocol serialization, 15s offline timeout logic, and telemetry formatting.
- **Explicit non-goals:**
  - No authentication/login gate, no external database, no Maven/Gradle/Node build dependency, and no remote destructive actions (process kill/shutdown) in this slice.

## Product Principles

1. **Zero-friction setup:** Compile and run with standard JDK 21 (`javac` / `java`) with no external JARs or build tools.
2. **Protocol clarity:** Separate fast periodic UDP heartbeats (5s) from reliable TCP process-list transfers cleanly.
3. **Instant classroom scanability:** Let the teacher spot offline machines, high CPU/RAM load, and inspect any machine's running processes in one click.
4. **Honest states:** Never show stale metrics as live—explicitly surface `ONLINE`, `STALE`/`LATE`, and `OFFLINE` (>15s silence) states.

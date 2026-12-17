---
name: teacher-dashboard
description: Embedded JDK HttpServer SSE streaming rules, thread-safe server state, and Midnight Transit Diagram UI layout for the Teacher Dashboard.
---

# Teacher Dashboard (JDK HttpServer + Web UI)

## Backend Threading & Endpoints

- Serve static assets from `web/` and REST/SSE APIs via `com.sun.net.httpserver.HttpServer` on port `8080`.
- Store client states in a `ConcurrentHashMap<String, ClientState>` (thread-safe across UDP listener thread, TCP handler threads, 1s timeout sweep thread, and HTTP handlers).
- Endpoints:
  - `GET /` -> `web/index.html` (plus `.css`, `.js`)
  - `GET /api/clients` -> JSON array of all workstations with computed `status` (`ONLINE` / `LATE` / `OFFLINE`) and `secondsSinceLastSeen`
  - `GET /api/clients/{id}/processes` -> returns latest cached process snapshot, or triggers `GET_PROCESSES` over the client's open TCP `:9877` socket if `?refresh=1`
  - `GET /api/events` -> Server-Sent Events (`text/event-stream`) pushed every `1s` and on incoming UDP/TCP updates

## Frontend Update & UI Rules

- Update the dashboard via `EventSource('/api/events')` (with 5s `fetch('/api/clients')` fallback if SSE drops).
- Patch DOM rows/cells or keyed nodes cleanly without destroying active search focus or selected row state.
- Follow the committed **Midnight Transit Diagram** direction (`#0B1230` ground, `#0F1A3F` panels, `#22B14C` UDP/Online, `#1E5BFF` TCP/Selected, `#FFC20E` Late, `#E21D2D` Offline, `Barlow` + `Source Sans 3` + `JetBrains Mono` with `tabular-nums`).
- Never place kickers/eyebrows above headings; use crisp 1.5px inline SVGs instead of emojis.

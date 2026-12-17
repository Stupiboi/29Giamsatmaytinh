---
name: client-simulator
description: Local 5-client simulator for testing UDP 5s heartbeats, TCP process snapshots, and 15-second offline timeout transitions without 5 physical machines.
---

# Client Simulator (5 Local Student Nodes)

Run `ClientSimulator` against `127.0.0.1` (`UDP :9876`, `TCP :9877`) to verify the Teacher Server and Dashboard autonomously.

## Simulated Fleet Profile

1. `PC-01-LAB` — High CPU workload (`65–88%`), Java IDE + browser processes.
2. `PC-02-LAB` — Normal steady workload (`18–32%` CPU, `~48%` RAM).
3. `PC-03-LAB` — High memory workload (`~82%` RAM, `35–55%` CPU).
4. `PC-04-LAB` — Light idle workload (`8–18%` CPU, `~36%` RAM).
5. `PC-05-LAB` — **Disconnect scenario** (sends 3 heartbeats, then stops after ~12s—or toggles on a cycle when `--cycle-offline` is passed—so the server's `LATE` >5s and `OFFLINE` >15s transitions can be verified live).

## Verification Checklist

- Confirm all 5 appear in `/api/clients` within 5 seconds of simulator startup.
- Trigger `GET /api/clients/PC-01-LAB/processes?refresh=1` and confirm fresh TCP `PROCESS_LIST` delivery.
- Wait >15s after `PC-05-LAB` stops sending and confirm its status transitions `ONLINE -> LATE -> OFFLINE`.

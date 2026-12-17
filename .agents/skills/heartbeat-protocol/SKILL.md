---
name: heartbeat-protocol
description: Shared hybrid UDP/TCP JSON protocol, 5-second heartbeat cadence, and 15-second offline timeout state machine between student client and teacher server.
---

# Heartbeat Protocol (Hybrid UDP + TCP)

## Ports & Transport Split

- **UDP `:9876` (5s Periodic Heartbeat):** Lightweight datagrams sent by every student client every `5000 ms`.
- **TCP `:9877` (Registration & Process Snapshots):** Persistent newline-delimited JSON (`\n`) stream from client to server. Client registers on connect, sends an initial `PROCESS_LIST`, and replies whenever the server sends `GET_PROCESSES`.

## Shared JSON Schemas

### 1. UDP Heartbeat (`Client -> Server :9876`)
```json
{
  "type": "HEARTBEAT",
  "clientId": "PC-01-LAB",
  "hostname": "PC-01-LAB",
  "ip": "192.168.1.11",
  "os": "Windows 11",
  "cpuPercent": 42.5,
  "ramUsedMb": 8192,
  "ramTotalMb": 16384,
  "ramPercent": 50.0,
  "processCount": 84,
  "timestampMs": 1733540000000
}
```

### 2. TCP Registration (`Client -> Server :9877`)
```json
{"type":"REGISTER","clientId":"PC-01-LAB","hostname":"PC-01-LAB","os":"Windows 11"}
```

### 3. TCP Process Request (`Server -> Client :9877`)
```json
{"type":"GET_PROCESSES","requestId":"req-1"}
```

### 4. TCP Process List (`Client -> Server :9877`)
```json
{
  "type": "PROCESS_LIST",
  "clientId": "PC-01-LAB",
  "capturedAtMs": 1733540001200,
  "processes": [
    {"pid": 8412, "name": "idea64.exe", "user": "student01", "cpuMs": 252100}
  ]
}
```

## Offline Timeout State Machine

Compute `elapsedMs = nowMs - lastSeenMs`:
- `elapsedMs <= 6_000` -> `ONLINE` (within 5s cadence + 1s jitter)
- `6_000 < elapsedMs <= 15_000` -> `LATE` (missed 1–2 beats)
- `elapsedMs > 15_000` -> `OFFLINE` (missed 3 beats / 15-second timeout)

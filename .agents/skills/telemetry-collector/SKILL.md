---
name: telemetry-collector
description: Java 21 zero-dependency system telemetry collection patterns for CPU%, RAM usage, and running process lists without first-tick 0.0% bugs.
---

# Telemetry Collector (Java 21)

Use JDK 21 built-in `jdk.management` (`com.sun.management.OperatingSystemMXBean`) and `ProcessHandle` so the student client compiles with `javac` and runs cross-platform without external JARs.

## CPU Load Pattern (No Negative or 0.0% First Tick)

`OperatingSystemMXBean.getCpuLoad()` returns `< 0.0` (typically `-1.0`) or `0.0` on its initial call because the JVM has no prior CPU tick baseline.

1. Hold a singleton `OperatingSystemMXBean` instance for the client's lifetime (never recreate it per tick).
2. Perform a **warm-up sample** at collector initialization (`bean.getCpuLoad()`), sleep `250 ms`, then read again.
3. Clamp every reading to `[0.0, 100.0]`:
   - If `raw < 0.0`, fall back to the last valid reading (or `0.0` only if none exists yet).
   - Round to 1 decimal place (`Math.round(pct * 10.0) / 10.0`).

## RAM Pattern

- Total bytes: `bean.getTotalMemorySize()`
- Free bytes: `bean.getFreeMemorySize()`
- Used MB: `(total - free) / (1024 * 1024)`
- Total MB: `total / (1024 * 1024)`
- Usage %: `total > 0 ? clamp((total - free) * 100.0 / total) : 0.0`

## Running Process List Pattern

Use `ProcessHandle.allProcesses()`:

1. Extract `pid`, executable basename from `info().command()` (falling back to `"unknown"`), `user` from `info().user().orElse("-")`, and `cpuMs` from `info().totalCpuDuration().map(Duration::toMillis).orElse(0L)`.
2. Sort by `cpuMs` descending (tie-break by `pid` ascending).
3. Cap snapshot size to top `60` processes so TCP JSON payloads remain fast and bounded.

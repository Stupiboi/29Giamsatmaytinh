---
version: 1
slug: "web-index-html"
primary_target: "web/index.html"
related_targets: []
---

# Surface Brief: Teacher Monitor Dashboard (`web/index.html`)

- **Mode:** Operate
- **Audience:** Classroom instructor / lab administrator monitoring 5–30 student workstations over LAN.
- **Primary Task:** Scan CPU%, RAM usage, and 5-second UDP heartbeat health across all PCs; click any workstation to inspect its TCP-fetched running process list; detect offline machines (>15s silence) immediately.

## Direction contract

THESIS: A classroom workstation monitor built on midnight-blue enamel transit clarity—pairing instant status scanning across every student PC with a live TCP process inspector, refusing generic grey admin cards and glowing neon-terminal tropes.

OWN-WORLD: Midnight-enamel ground (`#0B1230`) and deep slate-navy plates (`#0F1A3F`) framed by crisp porcelain borders (`#22366B` / `#FFFFFF`), four disciplined transit line inks—green (`#22B14C`) for live UDP heartbeats, cobalt (`#1E5BFF`) for active TCP channels and selection, amber (`#FFC20E`) for 5–15s delayed beats, scarlet (`#E21D2D`) for >15s offline timeouts—set in Barlow, Source Sans 3, and tabular JetBrains Mono.

STORY: The teacher opens the dashboard on LAN, sees at a glance how many workstations are online, delayed, or offline along with the UDP :9876 and TCP :9877 channel state, filters or sorts by CPU/RAM load, and clicks any workstation row to inspect or manually refresh its running processes over TCP.

FIRST VIEWPORT: Top midnight-enamel header (`#0B1230`) with product title, 4-line transit status strip (UDP :9876 5s, TCP :9877, Online/Late/Offline counts), and search/filter bar; below it, a split workspace pairing the full-width sortable workstation telemetry table (status dot, hostname/IP, CPU bar, RAM bar, process count, 0–15s heartbeat track) on the left with a persistent TCP Running-Process Inspector panel on the right.

FORM: Midnight Transit Diagram (`wayfinding-cartography-signage-midnight-transit-diagram`, adopted from dealt challenger at position 3 on the roll), seed:5d33fefa44814b06.

FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance.

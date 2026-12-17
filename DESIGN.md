---
name: Classroom Network Monitor (Lab 29)
description: Midnight Transit Diagram design system for real-time classroom workstation monitoring.
colors:
  midnight-enamel: "#0B1230"
  navy-plate: "#0F1A3F"
  navy-elevated: "#142352"
  navy-selected: "#182F6E"
  border-hairline: "#22366B"
  border-strong: "#37549E"
  porcelain-ink: "#FFFFFF"
  porcelain-secondary: "#C5D3EE"
  porcelain-muted: "#A3B5DB"
  line-green: "#22B14C"
  line-cobalt: "#1E5BFF"
  line-amber: "#FFC20E"
  line-scarlet: "#E21D2D"
typography:
  display:
    fontFamily: "Barlow, system-ui, sans-serif"
    fontSize: "1.25rem"
    fontWeight: 700
    lineHeight: 1.2
  body:
    fontFamily: "Source Sans 3, system-ui, sans-serif"
    fontSize: "0.9375rem"
    fontWeight: 400
    lineHeight: 1.45
  mono:
    fontFamily: "JetBrains Mono, ui-monospace, monospace"
    fontSize: "0.8125rem"
    fontWeight: 500
    lineHeight: 1.4
rounded:
  xs: "3px"
  sm: "4px"
  md: "6px"
  pill: "999px"
spacing:
  xs: "6px"
  sm: "12px"
  md: "16px"
  lg: "24px"
components:
  button-primary:
    backgroundColor: "{colors.line-cobalt}"
    textColor: "{colors.porcelain-ink}"
    rounded: "{rounded.sm}"
    padding: "7px 12px"
  filter-chip-active:
    backgroundColor: "{colors.line-cobalt}"
    textColor: "{colors.porcelain-ink}"
    rounded: "{rounded.sm}"
    padding: "6px 13px"
---

# Design System: Classroom Network Monitor (Lab 29)

## Overview

**Creative North Star: "Midnight Transit Diagram"**

An operational telemetry dashboard grounded in deep midnight-blue enamel (`#0B1230`) and crisp porcelain typography (`#FFFFFF`), borrowing the instant state legibility of metropolitan transit signage while keeping standard, high-density web controls for classroom monitoring.

**Key Characteristics:**
- High-contrast midnight-navy ground and plate layering without decorative gradients or drop shadows.
- Four semantic line inks dedicated strictly to transport channels and health states (UDP green, TCP cobalt, late amber, offline scarlet).
- Tabular `JetBrains Mono` alignment for every numeric telemetry cell, PID, IP, and elapsed-second beat track.

## Colors

### Primary
- **Midnight Enamel** (`#0B1230`): Root application background and meter track trough.
- **Navy Plate** (`#0F1A3F`): Workstation table container, process inspector panel, and transit legend strip.
- **Cobalt Line** (`#1E5BFF`): Primary TCP snapshot channel indicator, active filter selection, selected row border/focus ring, and primary action button.

### Semantic State Inks
- **Signal Green** (`#22B14C`): UDP `:9876` heartbeat channel and `ONLINE` (<= 6s) status indicators.
- **Signal Amber** (`#FFC20E`): `LATE` (6–15s) heartbeat warning and >= 65% CPU/RAM load fill.
- **Signal Scarlet** (`#E21D2D`): `OFFLINE` (> 15s) timeout marker and >= 80% critical resource fill.

### Neutrals & Borders
- **Porcelain Ink** (`#FFFFFF`), **Secondary Porcelain** (`#C5D3EE`), **Muted Porcelain** (`#A3B5DB`).
- **Hairline Border** (`#22366B`) and **Strong Border** (`#37549E`) for crisp tabular separation.

## Typography

- **Headings & Metric Values:** `Barlow` (weights 500, 600, 700).
- **UI Body & Table Labels:** `Source Sans 3` (weights 400, 600, 700).
- **Telemetry Numerals, IPs, PIDs, Ports:** `JetBrains Mono` with `font-variant-numeric: tabular-nums`.

## Layout

- **Desktop (>= 1081px):** Top summary header, horizontal transit channel strip with interactive station hub pills, filter/sort/search toolbar, and a two-column split workspace (`minmax(0, 1fr)` workstation table + `420px` TCP process inspector).
- **Mobile (<= 720px):** Single-column stacked workspace keeping the compact 5-column workstation table and process inspector immediately reachable without horizontal overflow.

## Elevation & Depth

Flat tonal layering with `1px` structural hairline borders (`#22366B`) separating `#0B1230` troughs, `#0F1A3F` plates, and `#182F6E` active selections.

## Shapes

- `3px` on progress tracks and beat segments.
- `4px` on buttons, filter chips, inputs, and hub pills.
- `6px` on primary workspace panels.
- `999px` on workstation `ONLINE` / `LATE` / `OFFLINE` status pills.

## Components

- **Workstation Row:** Clickable and keyboard-focusable (`Enter` / `Space`), highlighting active selection in `#182F6E` and graying offline rows cleanly.
- **0–15s Beat Track:** Three-segment cadence bar paired with exact elapsed seconds (`1.2s ago`, `11.3s ago`, `22.1s timeout`).
- **TCP Process Inspector:** Persistent right-hand panel with `Refresh TCP` action, client-side process search, and sticky table headers.

## Do's and Don'ts

- **Do** reserve `#22B14C`, `#1E5BFF`, `#FFC20E`, and `#E21D2D` strictly for channel semantics, active selection, and health thresholds.
- **Don't** add kickers/eyebrows above headings, decorative blur/glass effects, or emoji icons.

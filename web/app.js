(() => {
  'use strict';

  const state = {
    envelope: { clients: [], totalCount: 0, onlineCount: 0, lateCount: 0, offlineCount: 0, lockedCount: 0, meanCpuPercent: 0, meanRamPercent: 0 },
    filter: 'ALL',
    sortBy: 'id',
    search: '',
    selectedId: null,
    activeTab: 'processes',
    procSearch: '',
    procCache: new Map(),
    loadingProc: false,
    remoteControl: false,
    diffOverlay: false,
    miniPreviews: false,
    screenExpanded: false,
    screenStreams: new Map(),
    frameCount: 0,
    lastKeyframeBytes: 0,
    totalSentBytes: 0,
    totalFullBytes: 0,
    lastMouseMoveSent: 0
  };

  const els = {
    sumOnline: document.getElementById('sum-online'),
    sumLate: document.getElementById('sum-late'),
    sumOffline: document.getElementById('sum-offline'),
    sumLocked: document.getElementById('sum-locked'),
    sumCpu: document.getElementById('sum-cpu'),
    sumRam: document.getElementById('sum-ram'),
    streamBadge: document.getElementById('stream-badge'),
    streamText: document.getElementById('stream-text'),
    udpPortLabel: document.getElementById('udp-port-label'),
    tcpPortLabel: document.getElementById('tcp-port-label'),
    screenPortLabel: document.getElementById('screen-port-label'),
    teacherIpBtn: document.getElementById('teacher-ip-btn'),
    teacherIpLabel: document.getElementById('teacher-ip-label'),
    hubMap: document.getElementById('hub-map'),
    cntAll: document.getElementById('cnt-all'),
    cntOnline: document.getElementById('cnt-online'),
    cntLate: document.getElementById('cnt-late'),
    cntOffline: document.getElementById('cnt-offline'),
    stationTable: document.getElementById('station-table'),
    tbody: document.getElementById('station-tbody'),
    emptyState: document.getElementById('empty-state'),
    sortSelect: document.getElementById('sort-select'),
    searchInput: document.getElementById('search-input'),
    miniPreviewBtn: document.getElementById('mini-preview-btn'),
    toggleBroadcastBtn: document.getElementById('toggle-broadcast-btn'),
    broadcastBar: document.getElementById('broadcast-bar'),
    broadcastLivePill: document.getElementById('broadcast-live-pill'),
    broadcastMode: document.getElementById('broadcast-mode'),
    broadcastPreset: document.getElementById('broadcast-preset'),
    broadcastTarget: document.getElementById('broadcast-target'),
    startBroadcastBtn: document.getElementById('start-broadcast-btn'),
    stopBroadcastBtn: document.getElementById('stop-broadcast-btn'),
    lockAllBtn: document.getElementById('lock-all-btn'),
    unlockAllBtn: document.getElementById('unlock-all-btn'),
    toggleNotifyBtn: document.getElementById('toggle-notify-btn'),
    notifyBar: document.getElementById('notify-bar'),
    notifyTitle: document.getElementById('notify-title'),
    notifyMsg: document.getElementById('notify-msg'),
    notifySelectedBtn: document.getElementById('notify-selected-btn'),
    notifyAllBtn: document.getElementById('notify-all-btn'),
    actionToast: document.getElementById('action-toast'),
    procTitle: document.getElementById('proc-title'),
    procMeta: document.getElementById('proc-meta'),
    procTcpBadge: document.getElementById('proc-tcp-badge'),
    lockOneBtn: document.getElementById('lock-one-btn'),
    popupLockBtn: document.getElementById('popup-lock-btn'),
    screenBackdrop: document.getElementById('screen-backdrop'),
    screenPopupTitle: document.getElementById('screen-popup-title'),
    refreshBtn: document.getElementById('refresh-proc-btn'),
    procSearch: document.getElementById('proc-search'),
    procTbody: document.getElementById('proc-tbody'),
    procEmpty: document.getElementById('proc-empty'),
    workspace: document.querySelector('.workspace'),
    tabProcesses: document.getElementById('tab-processes'),
    tabScreen: document.getElementById('tab-screen'),
    controlToggleBtn: document.getElementById('control-toggle-btn'),
    diffToggleBtn: document.getElementById('diff-toggle-btn'),
    expandScreenBtn: document.getElementById('expand-screen-btn'),
    fullscreenScreenBtn: document.getElementById('fullscreen-screen-btn'),
    screenStage: document.getElementById('screen-stage'),
    screenStats: document.getElementById('screen-stats'),
    screenCanvas: document.getElementById('screen-canvas'),
    diffOverlayCanvas: document.getElementById('diff-overlay-canvas'),
    diffGrid: document.getElementById('diff-grid'),
    diffTypeBadge: document.getElementById('diff-type-badge'),
    diffTileSummary: document.getElementById('diff-tile-summary'),
    diffBytesSummary: document.getElementById('diff-bytes-summary'),
    screenPlaceholder: document.getElementById('screen-placeholder')
  };

  const ctx = els.screenCanvas.getContext('2d');
  const diffCtx = els.diffOverlayCanvas.getContext('2d');
  let toastTimer = null;
  let diffFadeTimer = null;

  for (let i = 0; i < 24; i++) {
    const cell = document.createElement('span');
    cell.className = 'diff-cell';
    els.diffGrid.appendChild(cell);
  }
  const diffCells = Array.from(els.diffGrid.children);

  function showToast(text) {
    els.actionToast.textContent = text;
    els.actionToast.hidden = false;
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { els.actionToast.hidden = true; }, 3500);
  }

  function esc(val) {
    return String(val ?? '').replace(/[&<>"']/g, ch => ({
      '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    }[ch]));
  }

  function formatDuration(ms) {
    const totalSec = Math.max(0, Math.floor((Number(ms) || 0) / 1000));
    const min = Math.floor(totalSec / 60);
    const sec = totalSec % 60;
    return `${String(min).padStart(2, '0')}:${String(sec).padStart(2, '0')}`;
  }

  function meterClass(pct) {
    if (pct >= 80) return 'crit';
    if (pct >= 65) return 'warn';
    return '';
  }

  function badgeClass(status) {
    if (status === 'ONLINE') return 'badge-online';
    if (status === 'LATE') return 'badge-late';
    return 'badge-offline';
  }

  function statusDotColor(c) {
    if (c.locked) return '#E21D2D';
    if (c.status === 'ONLINE') return '#22B14C';
    if (c.status === 'LATE') return '#FFC20E';
    return '#E21D2D';
  }

  function beatSegmentsHtml(client) {
    const s = Number(client.secondsSinceLastSeen) || 0;
    if (client.status === 'OFFLINE') {
      return `<div class="beat-track"><div class="beat-segs"><span class="beat-seg off"></span><span class="beat-seg off"></span><span class="beat-seg off"></span></div><span class="mono sub-meta">${s.toFixed(1)}s timeout</span></div>`;
    }
    if (client.status === 'LATE') {
      return `<div class="beat-track"><div class="beat-segs"><span class="beat-seg on"></span><span class="beat-seg late"></span><span class="beat-seg"></span></div><span class="mono sub-meta">${s.toFixed(1)}s ago</span></div>`;
    }
    return `<div class="beat-track"><div class="beat-segs"><span class="beat-seg on"></span><span class="beat-seg"></span><span class="beat-seg"></span></div><span class="mono sub-meta">${s.toFixed(1)}s ago</span></div>`;
  }

  function visibleClients() {
    const q = state.search.trim().toLowerCase();
    const list = (state.envelope.clients || []).filter(c => {
      if (state.filter !== 'ALL' && c.status !== state.filter) return false;
      if (!q) return true;
      return (c.clientId || '').toLowerCase().includes(q)
        || (c.hostname || '').toLowerCase().includes(q)
        || (c.ip || '').toLowerCase().includes(q)
        || (c.os || '').toLowerCase().includes(q);
    });

    list.sort((a, b) => {
      if (state.sortBy === 'cpu') return (b.cpuPercent || 0) - (a.cpuPercent || 0);
      if (state.sortBy === 'ram') return (b.ramPercent || 0) - (a.ramPercent || 0);
      if (state.sortBy === 'lastSeen') return (b.secondsSinceLastSeen || 0) - (a.secondsSinceLastSeen || 0);
      return String(a.clientId).localeCompare(String(b.clientId));
    });
    return list;
  }

  function renderSummary() {
    const env = state.envelope;
    els.sumOnline.textContent = env.onlineCount ?? 0;
    els.sumLate.textContent = env.lateCount ?? 0;
    els.sumOffline.textContent = env.offlineCount ?? 0;
    els.sumLocked.textContent = env.lockedCount ?? 0;
    els.sumCpu.textContent = `${Number(env.meanCpuPercent || 0).toFixed(1)}%`;
    els.sumRam.textContent = `${Number(env.meanRamPercent || 0).toFixed(1)}%`;
    els.cntAll.textContent = env.totalCount ?? 0;
    els.cntOnline.textContent = env.onlineCount ?? 0;
    els.cntLate.textContent = env.lateCount ?? 0;
    els.cntOffline.textContent = env.offlineCount ?? 0;
    if (env.udpPort) els.udpPortLabel.textContent = `:${env.udpPort}`;
    if (env.tcpPort) els.tcpPortLabel.textContent = `:${env.tcpPort}`;
    if (env.screenPort) els.screenPortLabel.textContent = `:${env.screenPort}`;
    if (env.primaryIp && els.teacherIpLabel) {
      const ips = (env.serverIps || []).map(x => `${x.ip} (${x.kind})`).join(' · ');
      els.teacherIpLabel.textContent = env.primaryIp;
      els.teacherIpBtn.title = ips ? `Teacher IPs: ${ips} — Click to copy ${env.primaryIp}` : 'Copy Teacher IP';
      els.teacherIpBtn.dataset.ip = env.primaryIp;
    }
    const tb = env.teacherBroadcast || {};
    const isLive = Boolean(tb.active);
    els.toggleBroadcastBtn.classList.toggle('active', isLive);
    els.toggleBroadcastBtn.textContent = isLive ? `Sharing (${tb.viewerCount ?? 0})` : 'Share Screen';
    els.broadcastLivePill.classList.toggle('live', isLive);
    els.broadcastLivePill.textContent = isLive
      ? `LIVE · ${tb.viewerCount ?? 0} viewer(s) · ${Number(tb.lastFrameKb || 0).toFixed(1)} KB`
      : 'IDLE';
    els.startBroadcastBtn.textContent = isLive ? 'Update Share' : 'Start Share';
    els.stopBroadcastBtn.disabled = !isLive;
  }

  function renderHubMap() {
    const clients = state.envelope.clients || [];
    els.hubMap.innerHTML = clients.map(c => {
      const selected = c.clientId === state.selectedId ? ' selected' : '';
      return `<button type="button" class="hub-node${selected}" data-client-id="${esc(c.clientId)}">
        <span class="hub-dot" style="background:${statusDotColor(c)}"></span>
        <span>${esc(c.clientId)}</span>
      </button>`;
    }).join('');
  }

  function renderTable() {
    const clients = visibleClients();
    const total = (state.envelope.clients || []).length;
    els.emptyState.hidden = total > 0;
    els.stationTable.classList.toggle('no-previews', !state.miniPreviews);

    if (total > 0 && !state.selectedId) {
      selectClient(state.envelope.clients[0].clientId, false);
    }

    if (clients.length === 0 && total > 0) {
      els.tbody.innerHTML = `<tr><td colspan="8" style="text-align:center;color:var(--ink-muted);padding:28px;">No workstations match the active filter.</td></tr>`;
      return;
    }

    els.tbody.innerHTML = clients.map(c => {
      const isOffline = c.status === 'OFFLINE';
      const selected = c.clientId === state.selectedId ? ' selected' : '';
      const offClass = isOffline ? ' offline' : '';
      const cpuPct = Number(c.cpuPercent || 0);
      const ramPct = Number(c.ramPercent || 0);
      const ramText = c.ramTotalMb ? `${(c.ramUsedMb / 1024).toFixed(1)} / ${(c.ramTotalMb / 1024).toFixed(0)} GB` : '—';
      const lockedBadge = c.locked ? `<span class="status-badge badge-locked">LOCKED</span>` : '';
      const streamEntry = state.screenStreams.get(c.clientId);
      const hasThumb = Boolean(streamEntry && streamEntry.hasFrame && !isOffline);
      const emptyLabel = isOffline ? 'OFFLINE' : (c.tcpConnected ? 'LIVE...' : 'NO TCP');

      return `<tr class="station-row${selected}${offClass}" tabindex="0" data-client-id="${esc(c.clientId)}">
        <td class="col-preview">
          <div class="mini-screen-wrap" title="Click to select, double-click to expand live screen">
            <canvas class="mini-screen-canvas" width="96" height="54" data-mini-id="${esc(c.clientId)}"></canvas>
            <span class="mini-screen-empty" data-mini-empty="${esc(c.clientId)}"${hasThumb ? ' hidden' : ''}>${emptyLabel}</span>
          </div>
        </td>
        <td>
          <span class="station-name">${esc(c.clientId)}</span>
          <span class="sub-meta mono">${c.tcpConnected ? 'TCP LINKED' : 'UDP ONLY'}</span>
        </td>
        <td>
          <div class="status-stack">
            <span class="status-badge ${badgeClass(c.status)}">${esc(c.status)}</span>
            ${lockedBadge}
          </div>
        </td>
        <td>
          <div class="mono">${esc(c.ip)}</div>
          <div class="sub-meta">${esc(c.os)}</div>
        </td>
        <td class="meter-cell">
          ${isOffline ? '<span class="mono">—</span>' : `
            <div class="meter-label"><span class="mono">${cpuPct.toFixed(1)}%</span></div>
            <div class="meter-track"><div class="meter-fill ${meterClass(cpuPct)}" style="width:${Math.min(100, cpuPct)}%"></div></div>
          `}
        </td>
        <td class="meter-cell">
          ${isOffline ? '<span class="mono">—</span>' : `
            <div class="meter-label"><span class="mono">${ramPct.toFixed(1)}%</span><span class="sub-meta mono">${ramText}</span></div>
            <div class="meter-track"><div class="meter-fill ${meterClass(ramPct)}" style="width:${Math.min(100, ramPct)}%"></div></div>
          `}
        </td>
        <td class="mono">${isOffline ? '—' : (c.processCount ?? 0)}</td>
        <td>${beatSegmentsHtml(c)}</td>
      </tr>`;
    }).join('');

    if (state.miniPreviews) {
      repaintAllMiniCanvases();
    }
  }

  function renderInspector() {
    const client = (state.envelope.clients || []).find(c => c.clientId === state.selectedId);
    if (!client) {
      els.procTitle.textContent = 'Select a workstation';
      els.procMeta.textContent = 'Click any row to inspect processes, screen, or lock';
      els.procTcpBadge.textContent = 'NO TCP';
      els.procTcpBadge.classList.remove('active');
      els.refreshBtn.disabled = true;
      els.lockOneBtn.disabled = true;
      els.popupLockBtn.disabled = true;
      els.controlToggleBtn.disabled = true;
      els.procTbody.innerHTML = '';
      els.procEmpty.hidden = false;
      return;
    }

    els.procTitle.textContent = client.clientId;
    els.procMeta.textContent = `${client.os || 'Unknown OS'} · ${client.ip || '-'} · ${client.status}${client.locked ? ' · LOCKED' : ''}`;
    els.procTcpBadge.textContent = client.tcpConnected ? 'TCP CONNECTED' : 'CACHED SNAPSHOT';
    els.procTcpBadge.classList.toggle('active', Boolean(client.tcpConnected));
    els.refreshBtn.disabled = state.loadingProc;
    els.lockOneBtn.disabled = !client.tcpConnected;
    els.lockOneBtn.textContent = client.locked ? 'Unlock' : 'Lock';
    els.lockOneBtn.classList.toggle('is-locked', Boolean(client.locked));
    els.popupLockBtn.disabled = !client.tcpConnected;
    els.popupLockBtn.textContent = client.locked ? 'Unlock' : 'Lock';
    els.popupLockBtn.classList.toggle('is-locked', Boolean(client.locked));
    els.screenPopupTitle.textContent = client.clientId;
    els.controlToggleBtn.disabled = !client.tcpConnected;

    const cached = state.procCache.get(client.clientId);
    const processes = cached ? cached.processes : [];
    const q = state.procSearch.trim().toLowerCase();
    const filtered = processes.filter(p => {
      if (!q) return true;
      return String(p.name).toLowerCase().includes(q)
        || String(p.pid).includes(q)
        || String(p.user).toLowerCase().includes(q);
    });

    if (filtered.length === 0) {
      els.procTbody.innerHTML = '';
      els.procEmpty.textContent = state.loadingProc
        ? 'Requesting live process table over TCP...'
        : (processes.length === 0 ? 'No process snapshot captured yet for this workstation.' : 'No processes match your filter.');
      els.procEmpty.hidden = false;
      return;
    }

    els.procEmpty.hidden = true;
    els.procTbody.innerHTML = filtered.map(p => `
      <tr>
        <td class="mono">${esc(p.pid)}</td>
        <td><strong>${esc(p.name)}</strong></td>
        <td class="sub-meta">${esc(p.user)}</td>
        <td class="mono num">${formatDuration(p.cpuMs)}</td>
        <td class="num"><button type="button" class="btn-kill" data-pid="${esc(p.pid)}" data-name="${esc(p.name)}">Kill</button></td>
      </tr>
    `).join('');
  }

  function closeScreenStream() {
    for (const entry of state.screenStreams.values()) {
      entry.es.close();
    }
    state.screenStreams.clear();
  }

  function repaintMiniCanvas(clientId) {
    if (!state.miniPreviews) return;
    const entry = state.screenStreams.get(clientId);
    if (!entry || !entry.hasFrame) return;
    const canvas = els.tbody.querySelector(`.mini-screen-canvas[data-mini-id="${CSS.escape(clientId)}"]`);
    if (canvas) {
      canvas.getContext('2d').drawImage(entry.backCanvas, 0, 0, canvas.width, canvas.height);
    }
    const empty = els.tbody.querySelector(`.mini-screen-empty[data-mini-empty="${CSS.escape(clientId)}"]`);
    if (empty) empty.hidden = true;
  }

  function repaintAllMiniCanvases() {
    for (const clientId of state.screenStreams.keys()) {
      repaintMiniCanvas(clientId);
    }
  }

  function syncScreenStreams() {
    const needed = new Set();
    if (state.miniPreviews) {
      for (const c of (state.envelope.clients || [])) {
        if (c.tcpConnected && c.status !== 'OFFLINE') {
          needed.add(c.clientId);
        }
      }
    }
    if (state.activeTab === 'screen' && state.selectedId) {
      needed.add(state.selectedId);
    }

    for (const [clientId, entry] of state.screenStreams.entries()) {
      if (!needed.has(clientId)) {
        entry.es.close();
        state.screenStreams.delete(clientId);
      }
    }

    for (const clientId of needed) {
      if (!state.screenStreams.has(clientId)) {
        openClientStream(clientId);
      }
    }
  }

  function openClientStream(clientId) {
    const backCanvas = document.createElement('canvas');
    backCanvas.width = 960;
    backCanvas.height = 540;
    const backCtx = backCanvas.getContext('2d');
    const es = new EventSource(`/api/clients/${encodeURIComponent(clientId)}/screen`);
    const entry = { es, backCanvas, backCtx, hasFrame: false };
    state.screenStreams.set(clientId, entry);

    es.addEventListener('frame', ev => {
      const frame = JSON.parse(ev.data);
      handleClientFrame(clientId, entry, frame);
    });
    es.onerror = () => {
      if (clientId === state.selectedId && state.activeTab === 'screen') {
        els.screenStats.textContent = 'Stream reconnecting...';
      }
    };
  }

  function handleClientFrame(clientId, entry, frame) {
    if (!frame || !frame.screenW || !frame.screenH) return;
    if (entry.backCanvas.width !== frame.screenW || entry.backCanvas.height !== frame.screenH) {
      entry.backCanvas.width = frame.screenW;
      entry.backCanvas.height = frame.screenH;
    }

    const isFocused = (clientId === state.selectedId && state.activeTab === 'screen');
    if (isFocused) {
      if (els.screenCanvas.width !== frame.screenW || els.screenCanvas.height !== frame.screenH) {
        els.screenCanvas.width = frame.screenW;
        els.screenCanvas.height = frame.screenH;
        els.screenCanvas.style.aspectRatio = `${frame.screenW} / ${frame.screenH}`;
        els.diffOverlayCanvas.width = frame.screenW;
        els.diffOverlayCanvas.height = frame.screenH;
      }
      els.screenPlaceholder.hidden = true;
      state.frameCount++;
      els.screenStats.textContent = `${frame.screenW}×${frame.screenH} · ${frame.tiles.length}/24 tiles · #${state.frameCount}`;
      updateDiffTelemetry(frame);
      if (state.diffOverlay) {
        drawDiffOverlay(frame);
      }
    }

    for (const t of frame.tiles) {
      const img = new Image();
      img.onload = () => {
        entry.backCtx.drawImage(img, t.x, t.y, t.w, t.h);
        entry.hasFrame = true;
        if (state.miniPreviews) {
          repaintMiniCanvas(clientId);
        }
        if (clientId === state.selectedId && state.activeTab === 'screen') {
          ctx.drawImage(img, t.x, t.y, t.w, t.h);
        }
      };
      img.src = t.data;
    }
  }

  function ensureScreenStream() {
    if (state.activeTab === 'screen' && state.selectedId) {
      state.frameCount = 0;
      state.lastKeyframeBytes = 0;
      state.totalSentBytes = 0;
      state.totalFullBytes = 0;
      updateDiffTelemetry(null);

      const existing = state.screenStreams.get(state.selectedId);
      if (existing && existing.hasFrame) {
        els.screenCanvas.width = existing.backCanvas.width;
        els.screenCanvas.height = existing.backCanvas.height;
        els.screenCanvas.style.aspectRatio = `${existing.backCanvas.width} / ${existing.backCanvas.height}`;
        els.diffOverlayCanvas.width = existing.backCanvas.width;
        els.diffOverlayCanvas.height = existing.backCanvas.height;
        ctx.drawImage(existing.backCanvas, 0, 0);
        els.screenPlaceholder.hidden = true;
        els.screenStats.textContent = `${existing.backCanvas.width}×${existing.backCanvas.height} · live`;
      } else {
        els.screenStats.textContent = 'Connecting stream...';
        els.screenPlaceholder.hidden = false;
        els.screenPlaceholder.textContent = `Starting remote screen stream for ${state.selectedId}...`;
      }
    }
    syncScreenStreams();
  }

  function updateDiffTelemetry(frame) {
    if (!frame) {
      diffCells.forEach(c => c.classList.remove('sent', 'keyframe'));
      els.diffTypeBadge.textContent = 'IDLE';
      els.diffTypeBadge.className = 'diff-type-badge';
      els.diffTileSummary.textContent = '0 / 24 tiles sent';
      els.diffBytesSummary.textContent = 'Waiting for first keyframe to measure diff savings...';
      return;
    }

    let frameBytes = 0;
    const activeIdx = new Set();
    for (const t of frame.tiles) {
      const comma = t.data.indexOf(',');
      if (comma >= 0) {
        frameBytes += Math.floor((t.data.length - comma - 1) * 0.75);
      }
      const col = Math.min(5, Math.floor(((t.x + t.w / 2) * 6) / frame.screenW));
      const row = Math.min(3, Math.floor(((t.y + t.h / 2) * 4) / frame.screenH));
      activeIdx.add(row * 6 + col);
    }

    if (frame.keyframe || state.lastKeyframeBytes === 0) {
      state.lastKeyframeBytes = Math.max(frameBytes, 1);
    }
    state.totalSentBytes += frameBytes;
    state.totalFullBytes += state.lastKeyframeBytes;

    diffCells.forEach((cell, idx) => {
      const hit = activeIdx.has(idx);
      cell.classList.toggle('sent', hit && !frame.keyframe);
      cell.classList.toggle('keyframe', hit && frame.keyframe);
    });

    els.diffTypeBadge.textContent = frame.keyframe ? 'KEYFRAME' : 'DELTA DIFF';
    els.diffTypeBadge.className = `diff-type-badge ${frame.keyframe ? 'keyframe' : 'delta'}`;
    const tileSavedPct = Math.round(((24 - frame.tiles.length) / 24) * 100);
    els.diffTileSummary.textContent = `${frame.tiles.length} / 24 tiles (${tileSavedPct}% skipped)`;

    const frameKb = (frameBytes / 1024).toFixed(1);
    const fullKb = (state.lastKeyframeBytes / 1024).toFixed(1);
    const sessionSavedPct = state.totalFullBytes > 0
      ? Math.max(0, Math.round(((state.totalFullBytes - state.totalSentBytes) / state.totalFullBytes) * 100))
      : 0;
    els.diffBytesSummary.textContent = `This frame: ${frameKb} KB (vs ${fullKb} KB full) · Session saved: ${sessionSavedPct}%`;
  }

  function drawDiffOverlay(frame) {
    const w = els.diffOverlayCanvas.width;
    const h = els.diffOverlayCanvas.height;
    diffCtx.clearRect(0, 0, w, h);

    // Draw subtle 6x4 tile grid lines
    diffCtx.strokeStyle = 'rgba(147, 197, 253, 0.25)';
    diffCtx.lineWidth = 1;
    for (let c = 1; c < 6; c++) {
      const x = Math.round((c * w) / 6);
      diffCtx.beginPath(); diffCtx.moveTo(x, 0); diffCtx.lineTo(x, h); diffCtx.stroke();
    }
    for (let r = 1; r < 4; r++) {
      const y = Math.round((r * h) / 4);
      diffCtx.beginPath(); diffCtx.moveTo(0, y); diffCtx.lineTo(w, y); diffCtx.stroke();
    }

    // Highlight changed tiles that arrived in this frame
    for (const t of frame.tiles) {
      diffCtx.fillStyle = frame.keyframe ? 'rgba(255, 194, 14, 0.10)' : 'rgba(34, 177, 76, 0.22)';
      diffCtx.fillRect(t.x, t.y, t.w, t.h);
      diffCtx.strokeStyle = frame.keyframe ? '#FFC20E' : '#22B14C';
      diffCtx.lineWidth = 2;
      diffCtx.strokeRect(t.x + 1, t.y + 1, Math.max(1, t.w - 2), Math.max(1, t.h - 2));
    }

    if (diffFadeTimer) clearTimeout(diffFadeTimer);
    diffFadeTimer = setTimeout(() => {
      if (!state.diffOverlay) return;
      diffCtx.clearRect(0, 0, w, h);
      diffCtx.strokeStyle = 'rgba(147, 197, 253, 0.22)';
      diffCtx.lineWidth = 1;
      for (let c = 1; c < 6; c++) {
        const x = Math.round((c * w) / 6);
        diffCtx.beginPath(); diffCtx.moveTo(x, 0); diffCtx.lineTo(x, h); diffCtx.stroke();
      }
      for (let r = 1; r < 4; r++) {
        const y = Math.round((r * h) / 4);
        diffCtx.beginPath(); diffCtx.moveTo(0, y); diffCtx.lineTo(w, y); diffCtx.stroke();
      }
    }, 450);
  }

  async function postJson(url, body) {
    const res = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body || {})
    });
    const text = await res.text();
    try { return { ok: res.ok, data: JSON.parse(text) }; } catch (_) { return { ok: res.ok, data: {} }; }
  }

  async function fetchProcesses(clientId, refresh) {
    if (!clientId) return;
    state.loadingProc = true;
    renderInspector();
    try {
      const url = `/api/clients/${encodeURIComponent(clientId)}/processes${refresh ? '?refresh=1' : ''}`;
      const res = await fetch(url);
      if (res.ok) {
        const data = await res.json();
        state.procCache.set(clientId, data);
      }
    } catch (err) {
      console.error('Process fetch failed:', err);
    } finally {
      state.loadingProc = false;
      renderInspector();
    }
  }

  function selectClient(clientId, forceRefresh) {
    const changed = state.selectedId !== clientId;
    state.selectedId = clientId;
    if (changed && state.remoteControl) {
      setRemoteControl(false);
    }
    renderHubMap();
    renderTable();
    fetchProcesses(clientId, forceRefresh);
    if (state.activeTab === 'screen') {
      ensureScreenStream();
    }
  }

  function setScreenExpanded(expanded) {
    state.screenExpanded = expanded;
    els.tabScreen.classList.toggle('screen-popup', expanded);
    els.screenBackdrop.hidden = !expanded;
    els.screenPopupTitle.hidden = !expanded;
    els.popupLockBtn.hidden = !expanded;
    els.expandScreenBtn.textContent = expanded ? 'Close' : 'Expand';
    els.expandScreenBtn.classList.toggle('active', expanded);
    if (expanded) {
      els.screenCanvas.focus();
    }
  }

  function setActiveTab(tab) {
    state.activeTab = tab;
    document.querySelectorAll('.tab-btn').forEach(b => b.classList.toggle('active', b.dataset.tab === tab));
    els.tabProcesses.hidden = tab !== 'processes';
    els.tabScreen.hidden = tab !== 'screen';
    if (tab === 'screen') {
      ensureScreenStream();
    } else {
      setRemoteControl(false);
      setScreenExpanded(false);
      syncScreenStreams();
    }
  }

  function setRemoteControl(enabled) {
    state.remoteControl = enabled;
    els.controlToggleBtn.textContent = enabled ? 'Remote Control: ON' : 'Remote Control: OFF';
    els.controlToggleBtn.classList.toggle('active', enabled);
    els.screenCanvas.classList.toggle('controlling', enabled);
  }

  function normalizedCoords(ev) {
    const rect = els.screenCanvas.getBoundingClientRect();
    if (!rect.width || !rect.height) return { x: 0.5, y: 0.5 };
    return {
      x: Math.max(0, Math.min(1, (ev.clientX - rect.left) / rect.width)),
      y: Math.max(0, Math.min(1, (ev.clientY - rect.top) / rect.height))
    };
  }

  function sendInput(payload) {
    if (!state.remoteControl || !state.selectedId) return;
    postJson(`/api/clients/${encodeURIComponent(state.selectedId)}/input`, payload).catch(() => {});
  }

  function applyEnvelope(data) {
    state.envelope = data;
    renderSummary();
    renderHubMap();
    renderTable();
    renderInspector();
    syncScreenStreams();
  }

  function setStreamStatus(mode, text) {
    els.streamBadge.classList.remove('live', 'error');
    if (mode) els.streamBadge.classList.add(mode);
    els.streamText.textContent = text;
  }

  function startLiveStream() {
    if (window.EventSource) {
      const es = new EventSource('/api/events');
      es.addEventListener('state', ev => {
        setStreamStatus('live', 'LIVE SSE');
        applyEnvelope(JSON.parse(ev.data));
      });
      es.onerror = () => setStreamStatus('error', 'RECONNECTING');
    } else {
      setStreamStatus('live', 'POLLING');
    }
    setInterval(async () => {
      try {
        const res = await fetch('/api/clients');
        if (res.ok) applyEnvelope(await res.json());
      } catch (_) {}
    }, 5000);
  }

  document.querySelectorAll('.filter-btn').forEach(btn => {
    btn.addEventListener('click', () => {
      document.querySelectorAll('.filter-btn').forEach(b => b.classList.remove('active'));
      btn.classList.add('active');
      state.filter = btn.dataset.filter;
      renderTable();
    });
  });

  document.querySelectorAll('.tab-btn').forEach(btn => {
    btn.addEventListener('click', () => setActiveTab(btn.dataset.tab));
  });

  els.sortSelect.addEventListener('change', () => { state.sortBy = els.sortSelect.value; renderTable(); });
  els.searchInput.addEventListener('input', () => { state.search = els.searchInput.value; renderTable(); });
  els.procSearch.addEventListener('input', () => { state.procSearch = els.procSearch.value; renderInspector(); });
  els.refreshBtn.addEventListener('click', () => { if (state.selectedId) fetchProcesses(state.selectedId, true); });

  async function toggleSelectedLock() {
    const client = (state.envelope.clients || []).find(c => c.clientId === state.selectedId);
    if (!client) return;
    const nextLocked = !client.locked;
    const { ok } = await postJson(`/api/clients/${encodeURIComponent(client.clientId)}/lock`, {
      locked: nextLocked,
      message: 'Màn hình đang bị khóa bởi giáo viên.'
    });
    showToast(ok ? `${client.clientId}: ${nextLocked ? 'Locked' : 'Unlocked'}` : `Failed to toggle lock on ${client.clientId}`);
  }

  els.lockOneBtn.addEventListener('click', toggleSelectedLock);
  els.popupLockBtn.addEventListener('click', toggleSelectedLock);

  els.miniPreviewBtn.addEventListener('click', () => {
    state.miniPreviews = !state.miniPreviews;
    els.miniPreviewBtn.textContent = state.miniPreviews ? 'Mini Screens: ON' : 'Mini Screens: OFF';
    els.miniPreviewBtn.classList.toggle('active', state.miniPreviews);
    renderTable();
    syncScreenStreams();
    showToast(state.miniPreviews
      ? 'Mini row screen previews enabled for online PCs'
      : 'Mini row screen previews disabled (stream stopped to save bandwidth & CPU)');
  });

  els.tbody.addEventListener('dblclick', ev => {
    const mini = ev.target.closest('.mini-screen-wrap');
    if (!mini) return;
    const row = mini.closest('.station-row');
    if (row) {
      selectClient(row.dataset.clientId, false);
      setActiveTab('screen');
      setScreenExpanded(true);
    }
  });

  els.toggleBroadcastBtn.addEventListener('click', () => {
    els.broadcastBar.hidden = !els.broadcastBar.hidden;
  });

  els.startBroadcastBtn.addEventListener('click', async () => {
    const [fpsStr, qualStr] = String(els.broadcastPreset.value || '6,0.55').split(',');
    const targetClientId = els.broadcastTarget.value === 'selected' ? (state.selectedId || '') : '';
    if (els.broadcastTarget.value === 'selected' && !targetClientId) {
      return showToast('Select a workstation first');
    }
    const { ok, data } = await postJson('/api/teacher-screen/start', {
      mode: els.broadcastMode.value,
      fps: Number(fpsStr) || 6,
      quality: Number(qualStr) || 0.55,
      targetClientId
    });
    showToast(ok
      ? `Sharing Teacher Screen (${data.mode}) to ${data.notified ?? 0} workstation(s)`
      : 'Failed to start screen broadcast');
  });

  els.stopBroadcastBtn.addEventListener('click', async () => {
    const { ok } = await postJson('/api/teacher-screen/stop', {});
    showToast(ok ? 'Stopped sharing Teacher Screen' : 'Failed to stop screen broadcast');
  });

  els.lockAllBtn.addEventListener('click', async () => {
    const { ok, data } = await postJson('/api/clients/lock-all', { locked: true, message: 'Cả lớp tạm dừng thao tác theo yêu cầu giáo viên.' });
    showToast(ok ? `Locked ${data.count ?? 0} workstation(s)` : 'Failed to lock classroom');
  });

  els.unlockAllBtn.addEventListener('click', async () => {
    const { ok, data } = await postJson('/api/clients/lock-all', { locked: false });
    showToast(ok ? `Unlocked ${data.count ?? 0} workstation(s)` : 'Failed to unlock classroom');
  });

  els.toggleNotifyBtn.addEventListener('click', () => {
    els.notifyBar.hidden = !els.notifyBar.hidden;
    if (!els.notifyBar.hidden) els.notifyMsg.focus();
  });

  els.notifySelectedBtn.addEventListener('click', async () => {
    if (!state.selectedId) return showToast('Select a workstation first');
    const msg = els.notifyMsg.value.trim();
    if (!msg) return showToast('Enter a notification message first');
    const { ok } = await postJson(`/api/clients/${encodeURIComponent(state.selectedId)}/notify`, {
      title: els.notifyTitle.value.trim(),
      message: msg
    });
    showToast(ok ? `Popup sent to ${state.selectedId}` : `Could not deliver popup to ${state.selectedId}`);
  });

  els.notifyAllBtn.addEventListener('click', async () => {
    const msg = els.notifyMsg.value.trim();
    if (!msg) return showToast('Enter a notification message first');
    const { ok, data } = await postJson('/api/clients/notify-all', {
      title: els.notifyTitle.value.trim(),
      message: msg
    });
    showToast(ok ? `Popup broadcast to ${data.count ?? 0} workstation(s)` : 'Broadcast failed');
  });

  els.procTbody.addEventListener('click', async ev => {
    const btn = ev.target.closest('.btn-kill');
    if (!btn || !state.selectedId) return;
    const pid = Number(btn.dataset.pid);
    const name = btn.dataset.name || `PID ${pid}`;
    btn.disabled = true;
    const { data } = await postJson(`/api/clients/${encodeURIComponent(state.selectedId)}/processes/${pid}/kill`, {});
    showToast(data.message || (data.ok ? `Terminated ${name}` : `Failed to kill ${name}`));
    await fetchProcesses(state.selectedId, true);
  });

  els.controlToggleBtn.addEventListener('click', () => setRemoteControl(!state.remoteControl));
  els.diffToggleBtn.addEventListener('click', () => {
    state.diffOverlay = !state.diffOverlay;
    els.diffOverlayCanvas.hidden = !state.diffOverlay;
    els.diffToggleBtn.textContent = state.diffOverlay ? 'Diff Overlay: ON' : 'Diff Overlay: OFF';
    els.diffToggleBtn.classList.toggle('active', state.diffOverlay);
    if (!state.diffOverlay) {
      diffCtx.clearRect(0, 0, els.diffOverlayCanvas.width, els.diffOverlayCanvas.height);
    }
  });
  els.expandScreenBtn.addEventListener('click', () => setScreenExpanded(!state.screenExpanded));
  els.screenBackdrop.addEventListener('click', () => setScreenExpanded(false));
  document.addEventListener('keydown', ev => {
    if (ev.key === 'Escape' && state.screenExpanded && !state.remoteControl && !document.fullscreenElement) {
      setScreenExpanded(false);
    }
  });
  els.fullscreenScreenBtn.addEventListener('click', () => {
    if (document.fullscreenElement) {
      document.exitFullscreen().catch(() => {});
    } else if (els.screenStage.requestFullscreen) {
      els.screenStage.requestFullscreen().catch(() => {});
    }
  });

  els.screenCanvas.addEventListener('mousemove', ev => {
    if (!state.remoteControl) return;
    const now = performance.now();
    if (now - state.lastMouseMoveSent < 45) return;
    state.lastMouseMoveSent = now;
    const { x, y } = normalizedCoords(ev);
    sendInput({ action: 'MOUSE_MOVE', x, y });
  });

  els.screenCanvas.addEventListener('mousedown', ev => {
    if (!state.remoteControl) return;
    els.screenCanvas.focus();
    const { x, y } = normalizedCoords(ev);
    sendInput({ action: 'MOUSE_DOWN', x, y, button: ev.button });
  });

  els.screenCanvas.addEventListener('mouseup', ev => {
    if (!state.remoteControl) return;
    const { x, y } = normalizedCoords(ev);
    sendInput({ action: 'MOUSE_UP', x, y, button: ev.button });
  });

  els.screenCanvas.addEventListener('contextmenu', ev => {
    if (state.remoteControl) ev.preventDefault();
  });

  els.screenCanvas.addEventListener('wheel', ev => {
    if (!state.remoteControl) return;
    ev.preventDefault();
    sendInput({ action: 'MOUSE_WHEEL', wheel: ev.deltaY > 0 ? 1 : -1 });
  }, { passive: false });

  els.screenCanvas.addEventListener('keydown', ev => {
    if (!state.remoteControl) return;
    ev.preventDefault();
    sendInput({ action: 'KEY_DOWN', keyCode: ev.keyCode });
  });

  els.screenCanvas.addEventListener('keyup', ev => {
    if (!state.remoteControl) return;
    ev.preventDefault();
    sendInput({ action: 'KEY_UP', keyCode: ev.keyCode });
  });

  els.tbody.addEventListener('click', ev => {
    const row = ev.target.closest('.station-row');
    if (row) selectClient(row.dataset.clientId, true);
  });

  els.tbody.addEventListener('keydown', ev => {
    if (ev.key === 'Enter' || ev.key === ' ') {
      const row = ev.target.closest('.station-row');
      if (row) {
        ev.preventDefault();
        selectClient(row.dataset.clientId, true);
      }
    }
  });

  els.hubMap.addEventListener('click', ev => {
    const btn = ev.target.closest('.hub-node');
    if (btn) selectClient(btn.dataset.clientId, true);
  });

  if (els.teacherIpBtn) {
    els.teacherIpBtn.addEventListener('click', async () => {
      const ip = els.teacherIpBtn.dataset.ip || els.teacherIpLabel.textContent;
      if (!ip) return;
      try {
        await navigator.clipboard.writeText(ip);
        els.teacherIpLabel.textContent = `Copied ${ip}`;
        setTimeout(() => { els.teacherIpLabel.textContent = ip; }, 1400);
      } catch (_) {}
    });
  }

  window.addEventListener('beforeunload', closeScreenStream);

  fetch('/api/clients')
    .then(r => r.ok ? r.json() : null)
    .then(data => { if (data) applyEnvelope(data); })
    .catch(() => {});

  startLiveStream();
})();

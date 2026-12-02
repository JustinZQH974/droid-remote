(() => {
  const QUALITY_PRESETS = {
    SMOOTH: { label: '流畅省流', quality: 52, maxFps: 12, scale: 0.42 },
    BALANCED: { label: '均衡标准', quality: 65, maxFps: 16, scale: 0.52 },
    HD: { label: '高清高帧', quality: 80, maxFps: 24, scale: 0.72 },
  };

  // DOM Elements
  const syncToggleBtn = document.getElementById('syncToggleBtn');
  const syncToggleLabel = document.getElementById('syncToggleLabel');
  const gridColsGroup = document.getElementById('gridColsGroup');
  const connBadge = document.getElementById('connBadge');
  const connStatusText = document.getElementById('connStatusText');

  const connectForm = document.getElementById('connectForm');
  const deviceIdInput = document.getElementById('deviceIdInput');
  const pinInput = document.getElementById('pinInput');

  const onlineCountBadge = document.getElementById('onlineCountBadge');
  const connectAllBtn = document.getElementById('connectAllBtn');
  const refreshHostsBtn = document.getElementById('refreshHostsBtn');
  const onlineHostsList = document.getElementById('onlineHostsList');

  const selectAllSyncBtn = document.getElementById('selectAllSyncBtn');
  const disconnectAllBtn = document.getElementById('disconnectAllBtn');
  const connectedDevicesList = document.getElementById('connectedDevicesList');
  const qualityGroup = document.getElementById('qualityGroup');

  const focusBanner = document.getElementById('focusBanner');
  const focusDeviceTitle = document.getElementById('focusDeviceTitle');
  const focusQuickTabs = document.getElementById('focusQuickTabs');
  const exitFocusBtn = document.getElementById('exitFocusBtn');

  const matrixStage = document.getElementById('matrixStage');
  const matrixEmptyState = document.getElementById('matrixEmptyState');
  const dockTargetHint = document.getElementById('dockTargetHint');
  const screenshotAllBtn = document.getElementById('screenshotAllBtn');

  const appCountBadge = document.getElementById('appCountBadge');
  const refreshAppsBtn = document.getElementById('refreshAppsBtn');
  const appTargetBanner = document.getElementById('appTargetBanner');
  const appSearchInput = document.getElementById('appSearchInput');
  const appsContainer = document.getElementById('appsContainer');
  const toastContainer = document.getElementById('toastContainer');

  // Global Workbench State
  // deviceId -> Session object
  const sessions = new Map();
  let onlineHostsCache = [];
  let activeDeviceId = null;     // 当前选中的焦点手机（右侧单机应用 & 单机按键目标）
  let focusedViewDeviceId = null; // 若非 null，则处于“单机放大视图”
  let groupSyncEnabled = false;
  let currentPresetKey = 'BALANCED';
  let currentColsMode = 'auto';

  // Remembered PINs in current browser session for quick batch connect
  const pinMemory = new Map();

  function showToast(text) {
    const el = document.createElement('div');
    el.className = 'toast';
    el.textContent = text;
    toastContainer.appendChild(el);
    setTimeout(() => el.remove(), 2800);
  }

  function escapeHtml(str) {
    return String(str)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function formatDeviceId(id) {
    return String(id).replace(/(\d{3})(?=\d)/g, '$1 ');
  }

  function getConnectedSessions() {
    return [...sessions.values()].filter((s) => s.isConnected);
  }

  function getSyncedSessions() {
    return [...sessions.values()].filter((s) => s.isConnected && s.syncChecked);
  }

  function sendJsonTo(session, payload) {
    if (session && session.ws && session.ws.readyState === WebSocket.OPEN) {
      session.ws.send(JSON.stringify(payload));
    }
  }

  // Update all topbar, sidebar, dock, and right-panel indicators
  function refreshWorkbenchChrome() {
    const connected = getConnectedSessions();
    const synced = getSyncedSessions();

    // Topbar connection badge
    connStatusText.textContent = `已连接 ${connected.length} 台`;
    connBadge.classList.toggle('connected', connected.length > 0);

    // Ensure activeDeviceId points to a valid connected session
    if (!activeDeviceId || !sessions.has(activeDeviceId)) {
      activeDeviceId = connected.length > 0 ? connected[0].deviceId : null;
    }
    if (focusedViewDeviceId && !sessions.has(focusedViewDeviceId)) {
      focusedViewDeviceId = null;
    }

    // Empty state visibility
    matrixEmptyState.classList.toggle('hidden', sessions.size > 0);

    // Sync Toggle Button
    syncToggleBtn.classList.toggle('active', groupSyncEnabled);
    if (groupSyncEnabled) {
      syncToggleLabel.textContent = `⚡ 群控同步：开启 (${synced.length}/${connected.length} 台)`;
    } else {
      syncToggleLabel.textContent = '⚡ 群控同步：已关闭';
    }

    // Matrix vs Focus Mode classes
    if (focusedViewDeviceId) {
      matrixStage.className = 'matrix-stage focus-mode';
      focusBanner.classList.remove('hidden');
      const fSession = sessions.get(focusedViewDeviceId);
      focusDeviceTitle.textContent = fSession
        ? `${fSession.deviceName} (${formatDeviceId(fSession.deviceId)})`
        : focusedViewDeviceId;
      renderFocusTabs(connected);
    } else {
      const colClass = currentColsMode === 'auto' ? 'auto-cols' : `cols-${currentColsMode}`;
      matrixStage.className = `matrix-stage ${colClass}`;
      focusBanner.classList.add('hidden');
    }

    // Update each card's visual border & focus classes
    for (const s of sessions.values()) {
      s.cardEl.classList.toggle('is-active', !groupSyncEnabled && s.deviceId === activeDeviceId);
      s.cardEl.classList.toggle('sync-armed', groupSyncEnabled && s.syncChecked && s.isConnected);
      s.cardEl.classList.toggle('is-focused-target', s.deviceId === focusedViewDeviceId);
      s.syncCheckbox.checked = s.syncChecked;
      requestAnimationFrame(() => alignOverlayCanvas(s));
    }

    // Update Bottom Dock & Right App Banner target hints
    if (groupSyncEnabled) {
      dockTargetHint.textContent = `⚡ 群控目标：已勾选 ${synced.length} 台手机`;
      dockTargetHint.classList.add('sync-on');
      appTargetBanner.textContent = `⚡ 群控批量模式：点击图标将在 ${synced.length} 台已勾选手机上同时打开软件`;
      appTargetBanner.classList.add('sync-mode');
    } else {
      dockTargetHint.classList.remove('sync-on');
      appTargetBanner.classList.remove('sync-mode');
      const active = activeDeviceId ? sessions.get(activeDeviceId) : null;
      if (active) {
        dockTargetHint.textContent = `当前单控：${active.deviceName} (${active.deviceId})`;
        appTargetBanner.textContent = `单机模式：${active.deviceName} (${formatDeviceId(active.deviceId)})`;
      } else {
        dockTargetHint.textContent = '目标：未选择手机';
        appTargetBanner.textContent = '当前操作对象：未连接设备';
      }
    }

    renderConnectedSidebar(connected);
    renderOnlineHostsList();
    renderAppsGrid();
  }

  function renderFocusTabs(connected) {
    focusQuickTabs.innerHTML = '';
    for (const s of connected) {
      const pill = document.createElement('button');
      pill.type = 'button';
      pill.className = `focus-tab-pill ${s.deviceId === focusedViewDeviceId ? 'active' : ''}`;
      pill.textContent = `${s.deviceName} (${s.deviceId})`;
      pill.addEventListener('click', () => {
        focusedViewDeviceId = s.deviceId;
        activeDeviceId = s.deviceId;
        refreshWorkbenchChrome();
      });
      focusQuickTabs.appendChild(pill);
    }
  }

  function renderConnectedSidebar(connected) {
    if (sessions.size === 0) {
      connectedDevicesList.innerHTML = '<div class="empty-hint">尚未连接任何手机</div>';
      return;
    }

    connectedDevicesList.innerHTML = '';
    for (const s of sessions.values()) {
      const item = document.createElement('div');
      item.className = `conn-item ${s.deviceId === activeDeviceId ? 'focused' : ''}`;

      const left = document.createElement('div');
      left.className = 'conn-item-left';

      const cb = document.createElement('input');
      cb.type = 'checkbox';
      cb.checked = s.syncChecked;
      cb.title = '勾选参与群控同步';
      cb.addEventListener('click', (e) => e.stopPropagation());
      cb.addEventListener('change', () => {
        s.syncChecked = cb.checked;
        refreshWorkbenchChrome();
      });

      const meta = document.createElement('div');
      meta.className = 'host-meta';
      meta.innerHTML = `
        <strong>${escapeHtml(s.deviceName)}</strong>
        <span>ID: ${escapeHtml(s.deviceId)} · ${s.isConnected ? `${s.fps} FPS` : '连接中...'}</span>
      `;

      left.appendChild(cb);
      left.appendChild(meta);
      left.addEventListener('click', () => {
        activeDeviceId = s.deviceId;
        if (focusedViewDeviceId) focusedViewDeviceId = s.deviceId;
        refreshWorkbenchChrome();
      });

      const actions = document.createElement('div');
      actions.className = 'conn-item-actions';

      const zoomBtn = document.createElement('button');
      zoomBtn.type = 'button';
      zoomBtn.className = 'tiny-icon-btn';
      zoomBtn.title = '放大聚焦此手机';
      zoomBtn.textContent = '🔍';
      zoomBtn.addEventListener('click', () => {
        activeDeviceId = s.deviceId;
        focusedViewDeviceId = focusedViewDeviceId === s.deviceId ? null : s.deviceId;
        refreshWorkbenchChrome();
      });

      const closeBtn = document.createElement('button');
      closeBtn.type = 'button';
      closeBtn.className = 'tiny-icon-btn';
      closeBtn.title = '断开此手机';
      closeBtn.textContent = '✕';
      closeBtn.addEventListener('click', () => {
        removeSession(s.deviceId, `已断开 ${s.deviceName}`);
      });

      actions.appendChild(zoomBtn);
      actions.appendChild(closeBtn);

      item.appendChild(left);
      item.appendChild(actions);
      connectedDevicesList.appendChild(item);
    }
  }

  // Online Hosts Discovery
  async function fetchOnlineHosts() {
    try {
      const res = await fetch('/api/hosts');
      const data = await res.json();
      onlineHostsCache = Array.isArray(data.hosts) ? data.hosts : [];
      onlineCountBadge.textContent = String(onlineHostsCache.length);
      renderOnlineHostsList();
    } catch {
      onlineHostsList.innerHTML = '<div class="empty-hint">无法获取在线列表</div>';
    }
  }

  function renderOnlineHostsList() {
    if (onlineHostsCache.length === 0) {
      onlineHostsList.innerHTML =
        '<div class="empty-hint">暂无在线被控手机<br/>请在手机端开启「远程被控共享」</div>';
      return;
    }

    onlineHostsList.innerHTML = '';
    for (const h of onlineHostsCache) {
      const alreadyLinked = sessions.has(h.deviceId);
      const row = document.createElement('div');
      row.className = 'host-item';
      row.innerHTML = `
        <div class="host-meta">
          <strong>${escapeHtml(h.deviceName || 'Android 手机')} (${escapeHtml(formatDeviceId(h.deviceId))})</strong>
          <span>${h.screenWidth}×${h.screenHeight} · 协助数: ${h.activeControllers}</span>
        </div>
        <span class="host-fill-tag ${alreadyLinked ? 'online-linked' : ''}">
          ${alreadyLinked ? '已连接' : '点此接入'}
        </span>
      `;
      row.addEventListener('click', () => {
        if (alreadyLinked) {
          activeDeviceId = h.deviceId;
          refreshWorkbenchChrome();
          showToast(`已选中 ${h.deviceName}`);
          return;
        }
        deviceIdInput.value = h.deviceId;
        const knownPin = pinMemory.get(h.deviceId) || pinInput.value.trim();
        if (knownPin) {
          addOrConnectDevice(h.deviceId, knownPin);
        } else {
          pinInput.focus();
          showToast(`已填入设备码 ${h.deviceId}，请输入 PIN 后回车连接`);
        }
      });
      onlineHostsList.appendChild(row);
    }
  }

  refreshHostsBtn.addEventListener('click', fetchOnlineHosts);
  fetchOnlineHosts();
  setInterval(fetchOnlineHosts, 4000);

  // Add / Connect Single or All Phones
  connectForm.addEventListener('submit', (e) => {
    e.preventDefault();
    const deviceId = deviceIdInput.value.trim().replace(/\s+/g, '');
    const pin = pinInput.value.trim();
    if (!deviceId || !pin) {
      showToast('请填写 6 位设备码和 PIN 密码');
      return;
    }
    pinMemory.set(deviceId, pin);
    addOrConnectDevice(deviceId, pin);
    deviceIdInput.value = '';
  });

  connectAllBtn.addEventListener('click', () => {
    const defaultPin = pinInput.value.trim();
    const pending = onlineHostsCache.filter((h) => !sessions.has(h.deviceId));
    if (pending.length === 0) {
      showToast('当前在线手机已全部连接，或暂无新在线设备');
      return;
    }

    let started = 0;
    for (const h of pending) {
      const pin = pinMemory.get(h.deviceId) || defaultPin;
      if (pin) {
        pinMemory.set(h.deviceId, pin);
        addOrConnectDevice(h.deviceId, pin);
        started++;
      }
    }

    if (started === 0) {
      pinInput.focus();
      showToast('请先在上方输入框填写统一连接 PIN 密码，再点击「全部连接」');
    } else {
      showToast(`正在批量接入 ${started} 台在线手机...`);
    }
  });

  selectAllSyncBtn.addEventListener('click', () => {
    const list = [...sessions.values()];
    if (list.length === 0) return;
    const allChecked = list.every((s) => s.syncChecked);
    for (const s of list) {
      s.syncChecked = !allChecked;
    }
    refreshWorkbenchChrome();
  });

  disconnectAllBtn.addEventListener('click', () => {
    if (sessions.size === 0) return;
    for (const id of [...sessions.keys()]) {
      removeSession(id);
    }
    showToast('已断开全部远程手机');
  });

  // Toggle Group Sync & Grid Columns
  syncToggleBtn.addEventListener('click', () => {
    groupSyncEnabled = !groupSyncEnabled;
    refreshWorkbenchChrome();
    if (groupSyncEnabled) {
      showToast(`已开启群控同步（当前勾选 ${getSyncedSessions().length} 台手机）`);
    } else {
      showToast('已切换回单机独立控制模式');
    }
  });

  gridColsGroup.addEventListener('click', (e) => {
    const btn = e.target.closest('.seg-btn');
    if (!btn) return;
    currentColsMode = btn.dataset.cols;
    focusedViewDeviceId = null;
    for (const b of gridColsGroup.querySelectorAll('.seg-btn')) {
      b.classList.toggle('active', b === btn);
    }
    refreshWorkbenchChrome();
  });

  exitFocusBtn.addEventListener('click', () => {
    focusedViewDeviceId = null;
    refreshWorkbenchChrome();
  });

  // Create DOM Card & WebSocket Session for a Phone
  function addOrConnectDevice(deviceId, pin) {
    if (sessions.has(deviceId)) {
      activeDeviceId = deviceId;
      refreshWorkbenchChrome();
      showToast(`设备 ${deviceId} 已在工作台中`);
      return;
    }

    const session = createDeviceCardSession(deviceId, pin);
    sessions.set(deviceId, session);
    activeDeviceId = deviceId;
    matrixStage.appendChild(session.cardEl);
    refreshWorkbenchChrome();

    openDeviceWebSocket(session);
  }

  function createDeviceCardSession(deviceId, pin) {
    const cardEl = document.createElement('div');
    cardEl.className = 'device-card';

    cardEl.innerHTML = `
      <div class="device-card-header">
        <label class="sync-check-wrap" title="勾选参与群控同步">
          <input type="checkbox" class="sync-cb" checked />
          <div class="card-title-box">
            <strong class="c-name">正在连接 ${escapeHtml(deviceId)}...</strong>
            <span class="c-sub">校验密码中</span>
          </div>
        </label>
        <div class="card-head-btns">
          <button type="button" class="card-btn zoom-btn" title="单机放大 / 还原">🔍 放大</button>
          <button type="button" class="card-btn danger close-btn" title="断开连接">✕</button>
        </div>
      </div>

      <div class="device-screen-box">
        <div class="canvas-holder">
          <canvas class="screen-canvas" width="540" height="1200"></canvas>
          <canvas class="overlay-canvas" width="540" height="1200"></canvas>
        </div>
        <div class="card-wait-mask">正在建立连接并等待首帧画面...</div>
      </div>

      <div class="device-card-footer">
        <button type="button" class="mini-nav-btn" data-act="BACK" title="返回">◀ 返回</button>
        <button type="button" class="mini-nav-btn" data-act="HOME" title="桌面">● 桌面</button>
        <button type="button" class="mini-nav-btn" data-act="RECENTS" title="多任务">■ 任务</button>
        <button type="button" class="mini-nav-btn" data-act="SHOT" title="单机截图">📷</button>
      </div>
    `;

    const screenCanvas = cardEl.querySelector('.screen-canvas');
    const overlayCanvas = cardEl.querySelector('.overlay-canvas');
    const canvasHolder = cardEl.querySelector('.canvas-holder');
    const syncCheckbox = cardEl.querySelector('.sync-cb');
    const nameEl = cardEl.querySelector('.c-name');
    const subEl = cardEl.querySelector('.c-sub');
    const waitMask = cardEl.querySelector('.card-wait-mask');
    const zoomBtn = cardEl.querySelector('.zoom-btn');
    const closeBtn = cardEl.querySelector('.close-btn');

    const session = {
      deviceId,
      pin,
      deviceName: `设备 ${deviceId}`,
      ws: null,
      isConnected: false,
      syncChecked: true,
      width: 1080,
      height: 2400,
      fps: 0,
      frameCounter: 0,
      lastFpsTick: performance.now(),
      decoding: false,
      hasFirstFrame: false,
      apps: [],
      cardEl,
      canvasHolder,
      screenCanvas,
      screenCtx: screenCanvas.getContext('2d'),
      overlayCanvas,
      overlayCtx: overlayCanvas.getContext('2d'),
      syncCheckbox,
      nameEl,
      subEl,
      waitMask,
      zoomBtn,
      resizeObserver: null,
    };

    // Clicking anywhere on card selects it as activeDeviceId
    cardEl.addEventListener('pointerdown', () => {
      if (activeDeviceId !== deviceId) {
        activeDeviceId = deviceId;
        refreshWorkbenchChrome();
      }
    });

    syncCheckbox.addEventListener('change', () => {
      session.syncChecked = syncCheckbox.checked;
      refreshWorkbenchChrome();
    });

    zoomBtn.addEventListener('click', (e) => {
      e.stopPropagation();
      activeDeviceId = deviceId;
      focusedViewDeviceId = focusedViewDeviceId === deviceId ? null : deviceId;
      zoomBtn.textContent = focusedViewDeviceId === deviceId ? '⊞ 还原' : '🔍 放大';
      refreshWorkbenchChrome();
    });

    closeBtn.addEventListener('click', (e) => {
      e.stopPropagation();
      removeSession(deviceId, `已断开 ${session.deviceName}`);
    });

    // Card footer mini navigation buttons
    for (const btn of cardEl.querySelectorAll('.mini-nav-btn')) {
      btn.addEventListener('click', (e) => {
        e.stopPropagation();
        const act = btn.dataset.act;
        if (act === 'SHOT') {
          downloadCanvasPng(session);
          return;
        }
        const targets = resolveTargetsForCard(session);
        for (const t of targets) {
          sendJsonTo(t, { type: 'global_action', action: act });
        }
      });
    }

    // Keep overlayCanvas aligned with rendered screenCanvas dimensions
    const ro = new ResizeObserver(() => alignOverlayCanvas(session));
    ro.observe(canvasHolder);
    ro.observe(screenCanvas);
    session.resizeObserver = ro;

    bindPointerGestures(session);
    return session;
  }

  function alignOverlayCanvas(session) {
    const sRect = session.screenCanvas.getBoundingClientRect();
    const hRect = session.canvasHolder.getBoundingClientRect();
    if (sRect.width <= 0 || sRect.height <= 0) return;

    const w = Math.round(sRect.width);
    const h = Math.round(sRect.height);
    const left = Math.round(sRect.left - hRect.left);
    const top = Math.round(sRect.top - hRect.top);

    const oc = session.overlayCanvas;
    oc.style.width = `${w}px`;
    oc.style.height = `${h}px`;
    oc.style.left = `${left}px`;
    oc.style.top = `${top}px`;
    if (oc.width !== w || oc.height !== h) {
      oc.width = w;
      oc.height = h;
    }
  }

  function openDeviceWebSocket(session) {
    const proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
    const ws = new WebSocket(`${proto}//${location.host}`);
    ws.binaryType = 'arraybuffer';
    session.ws = ws;

    ws.onopen = () => {
      sendJsonTo(session, {
        type: 'join_session',
        deviceId: session.deviceId,
        pin: session.pin,
        controllerName: 'Web 多机群控台',
      });
    };

    ws.onmessage = (event) => {
      if (event.data instanceof ArrayBuffer) {
        handleSessionBinaryFrame(session, event.data);
        return;
      }

      let msg;
      try {
        msg = JSON.parse(event.data);
      } catch {
        return;
      }

      switch (msg.type) {
        case 'session_joined': {
          session.isConnected = true;
          session.deviceName = msg.deviceName || `设备 ${session.deviceId}`;
          session.width = msg.screenWidth || 1080;
          session.height = msg.screenHeight || 2400;
          session.nameEl.textContent = session.deviceName;
          session.subEl.textContent = `${session.width}×${session.height} · 已连接`;
          session.waitMask.textContent = '已连接，等待手机传输首帧画面...';

          const p = QUALITY_PRESETS[currentPresetKey];
          sendJsonTo(session, {
            type: 'stream_config',
            quality: p.quality,
            maxFps: p.maxFps,
            scale: p.scale,
          });
          sendJsonTo(session, { type: 'get_apps' });

          refreshWorkbenchChrome();
          fetchOnlineHosts();
          showToast(`已接入：${session.deviceName}`);
          break;
        }

        case 'screen_info': {
          session.width = msg.screenWidth || session.width;
          session.height = msg.screenHeight || session.height;
          updateSessionSubtitle(session);
          requestAnimationFrame(() => alignOverlayCanvas(session));
          break;
        }

        case 'app_list': {
          session.apps = Array.isArray(msg.apps) ? msg.apps : [];
          renderAppsGrid();
          break;
        }

        case 'action_result': {
          if (msg.message) {
            showToast(`[${session.deviceName}] ${msg.message}`);
          }
          break;
        }

        case 'host_disconnected': {
          removeSession(session.deviceId, `${session.deviceName} 已停止共享`);
          break;
        }

        case 'error': {
          removeSession(session.deviceId, `[${session.deviceId}] ${msg.message || '连接失败'}`);
          break;
        }
      }
    };

    ws.onerror = () => {
      removeSession(session.deviceId, `[${session.deviceId}] 网络连接错误`);
    };

    ws.onclose = () => {
      if (sessions.has(session.deviceId)) {
        removeSession(session.deviceId, `${session.deviceName} 连接已断开`);
      }
    };
  }

  function updateSessionSubtitle(session) {
    session.subEl.textContent = `${session.width}×${session.height} · ${session.fps} FPS`;
  }

  async function handleSessionBinaryFrame(session, buffer) {
    if (buffer.byteLength <= 9) return;
    const view = new DataView(buffer);
    if (view.getUint8(0) !== 0x01) return;

    const seq = view.getUint32(1, false);
    const frameW = view.getUint16(5, false);
    const frameH = view.getUint16(7, false);

    sendJsonTo(session, { type: 'frame_ack', seq });

    if (frameW > 0 && frameH > 0 && (frameW !== session.width || frameH !== session.height)) {
      session.width = frameW;
      session.height = frameH;
    }

    if (session.decoding) return;
    session.decoding = true;

    try {
      const blob = new Blob([new Uint8Array(buffer, 9)]);
      const bitmap = await createImageBitmap(blob);

      if (
        session.screenCanvas.width !== bitmap.width ||
        session.screenCanvas.height !== bitmap.height
      ) {
        session.screenCanvas.width = bitmap.width;
        session.screenCanvas.height = bitmap.height;
        requestAnimationFrame(() => alignOverlayCanvas(session));
      }
      session.screenCtx.drawImage(bitmap, 0, 0);
      bitmap.close();

      if (!session.hasFirstFrame) {
        session.hasFirstFrame = true;
        session.waitMask.classList.add('hidden');
        alignOverlayCanvas(session);
      }

      session.frameCounter++;
      const now = performance.now();
      if (now - session.lastFpsTick >= 1000) {
        session.fps = session.frameCounter;
        session.frameCounter = 0;
        session.lastFpsTick = now;
        updateSessionSubtitle(session);
        renderConnectedSidebar(getConnectedSessions());
      }
    } catch {
      // Ignore single frame decode failure
    } finally {
      session.decoding = false;
    }
  }

  function removeSession(deviceId, toastMsg) {
    const s = sessions.get(deviceId);
    if (!s) return;
    sessions.delete(deviceId);

    if (s.resizeObserver) {
      try {
        s.resizeObserver.disconnect();
      } catch {}
    }
    if (s.ws) {
      try {
        s.ws.onclose = null;
        s.ws.close();
      } catch {}
    }
    s.cardEl.remove();

    if (toastMsg) showToast(toastMsg);
    refreshWorkbenchChrome();
    fetchOnlineHosts();
  }

  // Determine target sessions when interacting with a specific card:
  // If Group Sync is ON and this card is checked for sync -> broadcast to ALL checked sessions!
  // Otherwise -> send only to this card's session.
  function resolveTargetsForCard(originSession) {
    if (!originSession || !originSession.isConnected) return [];
    if (groupSyncEnabled && originSession.syncChecked) {
      return getSyncedSessions();
    }
    return [originSession];
  }

  // Determine target sessions when clicking bottom dock or right app launcher
  function resolveGlobalTargets() {
    if (groupSyncEnabled) {
      return getSyncedSessions();
    }
    const active = activeDeviceId ? sessions.get(activeDeviceId) : null;
    return active && active.isConnected ? [active] : [];
  }

  // Visual Ripple / Swipe Feedback across target sessions (Normalized 0..1 coordinates!)
  function playNormRippleOnTargets(targets, normX, normY, isLongPress = false) {
    const isSync = targets.length > 1 || groupSyncEnabled;
    const strokeColor = isLongPress
      ? 'rgba(34, 197, 94, 0.9)'
      : isSync
      ? 'rgba(168, 85, 247, 0.9)'
      : 'rgba(59, 130, 246, 0.85)';
    const maxR = isLongPress ? 34 : 24;

    for (const t of targets) {
      const oc = t.overlayCanvas;
      const ctx = t.overlayCtx;
      if (oc.width <= 0 || oc.height <= 0) continue;
      const cx = normX * oc.width;
      const cy = normY * oc.height;
      let r = 5;

      function step() {
        ctx.clearRect(0, 0, oc.width, oc.height);
        ctx.beginPath();
        ctx.arc(cx, cy, r, 0, Math.PI * 2);
        ctx.strokeStyle = strokeColor;
        ctx.lineWidth = 3;
        ctx.stroke();
        r += 3;
        if (r <= maxR) {
          requestAnimationFrame(step);
        } else {
          ctx.clearRect(0, 0, oc.width, oc.height);
        }
      }
      requestAnimationFrame(step);
    }
  }

  function drawNormSwipePreviewOnTargets(targets, startNormX, startNormY, currNormX, currNormY) {
    const color =
      targets.length > 1 || groupSyncEnabled
        ? 'rgba(168, 85, 247, 0.88)'
        : 'rgba(59, 130, 246, 0.88)';
    for (const t of targets) {
      const oc = t.overlayCanvas;
      const ctx = t.overlayCtx;
      if (oc.width <= 0 || oc.height <= 0) continue;
      const sx = startNormX * oc.width;
      const sy = startNormY * oc.height;
      const ex = currNormX * oc.width;
      const ey = currNormY * oc.height;

      ctx.clearRect(0, 0, oc.width, oc.height);
      ctx.beginPath();
      ctx.moveTo(sx, sy);
      ctx.lineTo(ex, ey);
      ctx.strokeStyle = color;
      ctx.lineWidth = 3.5;
      ctx.lineCap = 'round';
      ctx.stroke();

      ctx.beginPath();
      ctx.arc(ex, ey, 7, 0, Math.PI * 2);
      ctx.fillStyle = color;
      ctx.fill();
    }
  }

  function clearOverlayOnTargets(targets) {
    for (const t of targets) {
      t.overlayCtx.clearRect(0, 0, t.overlayCanvas.width, t.overlayCanvas.height);
    }
  }

  // Bind Tap / Long-Press / Swipe / Wheel gestures on a card's overlayCanvas
  function bindPointerGestures(session) {
    const oc = session.overlayCanvas;
    let pState = null;

    function toNorm(clientX, clientY) {
      const rect = oc.getBoundingClientRect();
      const x = Math.min(Math.max(clientX - rect.left, 0), rect.width);
      const y = Math.min(Math.max(clientY - rect.top, 0), rect.height);
      return {
        px: x,
        py: y,
        normX: rect.width > 0 ? x / rect.width : 0.5,
        normY: rect.height > 0 ? y / rect.height : 0.5,
      };
    }

    oc.addEventListener('pointerdown', (e) => {
      if (!session.isConnected || e.button !== 0) return;
      oc.setPointerCapture(e.pointerId);
      const pos = toNorm(e.clientX, e.clientY);
      const targets = resolveTargetsForCard(session);

      const st = {
        pointerId: e.pointerId,
        targets,
        startPx: pos.px,
        startPy: pos.py,
        startNormX: pos.normX,
        startNormY: pos.normY,
        currNormX: pos.normX,
        currNormY: pos.normY,
        startTime: performance.now(),
        moved: false,
        longPressed: false,
        timer: null,
      };

      st.timer = setTimeout(() => {
        if (!st.moved && pState === st) {
          st.longPressed = true;
          for (const t of st.targets) {
            sendJsonTo(t, {
              type: 'touch_long_press',
              x: st.startNormX,
              y: st.startNormY,
              durationMs: 650,
            });
          }
          playNormRippleOnTargets(st.targets, st.startNormX, st.startNormY, true);
        }
      }, 520);

      pState = st;
    });

    oc.addEventListener('pointermove', (e) => {
      if (!pState || e.pointerId !== pState.pointerId) return;
      const pos = toNorm(e.clientX, e.clientY);
      pState.currNormX = pos.normX;
      pState.currNormY = pos.normY;

      if (Math.hypot(pos.px - pState.startPx, pos.py - pState.startPy) > 9) {
        pState.moved = true;
        if (pState.timer) {
          clearTimeout(pState.timer);
          pState.timer = null;
        }
      }

      if (pState.moved && !pState.longPressed) {
        drawNormSwipePreviewOnTargets(
          pState.targets,
          pState.startNormX,
          pState.startNormY,
          pState.currNormX,
          pState.currNormY
        );
      }
    });

    function finishPointer(e) {
      if (!pState || e.pointerId !== pState.pointerId) return;
      const st = pState;
      pState = null;
      if (st.timer) clearTimeout(st.timer);
      clearOverlayOnTargets(st.targets);

      if (st.longPressed) return;

      const elapsed = Math.min(Math.max(Math.round(performance.now() - st.startTime), 90), 1200);
      if (st.moved) {
        for (const t of st.targets) {
          sendJsonTo(t, {
            type: 'touch_swipe',
            startX: st.startNormX,
            startY: st.startNormY,
            endX: st.currNormX,
            endY: st.currNormY,
            durationMs: elapsed,
          });
        }
      } else {
        for (const t of st.targets) {
          sendJsonTo(t, {
            type: 'touch_tap',
            x: st.startNormX,
            y: st.startNormY,
          });
        }
        playNormRippleOnTargets(st.targets, st.startNormX, st.startNormY, false);
      }
    }

    oc.addEventListener('pointerup', finishPointer);
    oc.addEventListener('pointercancel', finishPointer);

    // Mouse wheel scroll (single or group sync!)
    let lastWheel = 0;
    oc.addEventListener(
      'wheel',
      (e) => {
        if (!session.isConnected) return;
        e.preventDefault();
        const now = performance.now();
        if (now - lastWheel < 230) return;
        lastWheel = now;

        const pos = toNorm(e.clientX, e.clientY);
        const scrollDown = e.deltaY > 0;
        const startY = scrollDown ? 0.7 : 0.3;
        const endY = scrollDown ? 0.3 : 0.7;
        const targets = resolveTargetsForCard(session);

        for (const t of targets) {
          sendJsonTo(t, {
            type: 'touch_swipe',
            startX: pos.normX,
            startY,
            endX: pos.normX,
            endY,
            durationMs: 220,
          });
        }
      },
      { passive: false }
    );
  }

  // Quality Switching across ALL connected phones
  qualityGroup.addEventListener('click', (e) => {
    const btn = e.target.closest('.q-chip');
    if (!btn) return;
    const key = btn.dataset.preset;
    if (!QUALITY_PRESETS[key]) return;
    currentPresetKey = key;

    for (const el of qualityGroup.querySelectorAll('.q-chip')) {
      el.classList.toggle('active', el.dataset.preset === key);
    }

    const p = QUALITY_PRESETS[key];
    for (const s of getConnectedSessions()) {
      sendJsonTo(s, {
        type: 'stream_config',
        quality: p.quality,
        maxFps: p.maxFps,
        scale: p.scale,
      });
    }
    showToast(`全局画质已切换为：${p.label}`);
  });

  // Global Bottom Dock Actions & Keyboard Shortcuts
  for (const btn of document.querySelectorAll('.dock-btn[data-action]')) {
    btn.addEventListener('click', () => {
      const targets = resolveGlobalTargets();
      if (targets.length === 0) {
        showToast('请先连接或勾选目标手机');
        return;
      }
      for (const t of targets) {
        sendJsonTo(t, { type: 'global_action', action: btn.dataset.action });
      }
    });
  }

  window.addEventListener('keydown', (e) => {
    const tag = document.activeElement ? document.activeElement.tagName : '';
    if (tag === 'INPUT' || tag === 'TEXTAREA') return;

    if (e.key === 'Escape' || e.key === 'Home') {
      const targets = resolveGlobalTargets();
      if (targets.length === 0) return;
      e.preventDefault();
      const action = e.key === 'Escape' ? 'BACK' : 'HOME';
      for (const t of targets) {
        sendJsonTo(t, { type: 'global_action', action });
      }
    }
  });

  function downloadCanvasPng(session) {
    if (!session || !session.hasFirstFrame) {
      showToast('该手机暂无可保存的画面');
      return;
    }
    const link = document.createElement('a');
    link.download = `DroidRemote-${session.deviceId}-${Date.now()}.png`;
    link.href = session.screenCanvas.toDataURL('image/png');
    link.click();
  }

  screenshotAllBtn.addEventListener('click', () => {
    const targets = resolveGlobalTargets().filter((t) => t.hasFirstFrame);
    if (targets.length === 0) {
      showToast('暂无可保存画面的手机');
      return;
    }
    for (const t of targets) {
      downloadCanvasPng(t);
    }
    showToast(`已保存 ${targets.length} 台手机的屏幕截图`);
  });

  // Right-Side App Launcher (Single Focus Phone OR Aggregated Multi-Phone Sync!)
  refreshAppsBtn.addEventListener('click', () => {
    const targets = resolveGlobalTargets();
    if (targets.length === 0) {
      showToast('请先连接或勾选手机');
      return;
    }
    for (const t of targets) {
      sendJsonTo(t, { type: 'get_apps' });
    }
    showToast(`正在同步 ${targets.length} 台手机的软件列表...`);
  });

  appSearchInput.addEventListener('input', renderAppsGrid);

  function renderAppsGrid() {
    const targets = resolveGlobalTargets();
    if (targets.length === 0) {
      appCountBadge.textContent = '0';
      appsContainer.innerHTML =
        '<div class="empty-hint">连接手机后自动加载应用列表。<br/>开启「群控同步」时点击图标，将在所有勾选手机上同时打开该软件！</div>';
      return;
    }

    // Aggregate apps across target sessions (by packageName)
    const appMap = new Map();
    for (const t of targets) {
      for (const app of t.apps) {
        const existing = appMap.get(app.packageName);
        if (!existing) {
          appMap.set(app.packageName, {
            name: app.name,
            packageName: app.packageName,
            iconBase64: app.iconBase64,
            installedCount: 1,
          });
        } else {
          existing.installedCount++;
          if (!existing.iconBase64 && app.iconBase64) {
            existing.iconBase64 = app.iconBase64;
          }
        }
      }
    }

    const merged = [...appMap.values()].sort((a, b) =>
      String(a.name).localeCompare(String(b.name), 'zh-CN')
    );
    appCountBadge.textContent = String(merged.length);

    const kw = appSearchInput.value.trim().toLowerCase();
    const filtered = !kw
      ? merged
      : merged.filter(
          (a) =>
            (a.name && a.name.toLowerCase().includes(kw)) ||
            (a.packageName && a.packageName.toLowerCase().includes(kw))
        );

    if (filtered.length === 0) {
      appsContainer.innerHTML = '<div class="empty-hint">未找到匹配的应用</div>';
      return;
    }

    appsContainer.innerHTML = '';
    const showCountTag = groupSyncEnabled && targets.length > 1;

    for (const app of filtered) {
      const tile = document.createElement('div');
      tile.className = 'app-tile';
      tile.title = `${app.name}\n${app.packageName}`;

      if (showCountTag) {
        const tag = document.createElement('span');
        tag.className = 'app-host-count';
        tag.textContent = `${app.installedCount}/${targets.length}台`;
        tile.appendChild(tag);
      }

      if (app.iconBase64) {
        const img = document.createElement('img');
        img.src = `data:image/webp;base64,${app.iconBase64}`;
        img.alt = app.name;
        tile.appendChild(img);
      } else {
        const fb = document.createElement('div');
        fb.className = 'app-fallback-icon';
        fb.textContent = (app.name || 'A').slice(0, 1);
        tile.appendChild(fb);
      }

      const label = document.createElement('span');
      label.className = 'app-name';
      label.textContent = app.name || app.packageName;
      tile.appendChild(label);

      tile.addEventListener('click', () => {
        const currentTargets = resolveGlobalTargets();
        if (currentTargets.length === 0) return;
        for (const t of currentTargets) {
          sendJsonTo(t, { type: 'launch_app', packageName: app.packageName });
        }
        if (currentTargets.length > 1) {
          showToast(`⚡ 已向 ${currentTargets.length} 台手机下发启动：${app.name}`);
        } else {
          showToast(`正在打开：${app.name}`);
        }
      });

      appsContainer.appendChild(tile);
    }
  }
})();

import { SoundboxVoice, LANGUAGE_OPTIONS, VOICE_PRESETS } from './voice.js';

const STORAGE_SESSION_KEY = 'soundbox_session_v1';
const STORAGE_VOICE_KEY = 'soundbox_voice_v2';

const state = {
  session: null,
  shopSummary: null,
  transactions: [],
  listeners: [],
  seenTxIds: new Set(),
  ws: null,
  reconnectAttempt: 0,
  reconnectTimer: null,
  wakeLock: null,
  keepAwake: true,
};

const voice = new SoundboxVoice();

const el = {
  setupView: document.getElementById('setupView'),
  mainView: document.getElementById('mainView'),
  tabCreateShop: document.getElementById('tabCreateShop'),
  tabJoinShop: document.getElementById('tabJoinShop'),
  createShopForm: document.getElementById('createShopForm'),
  joinShopForm: document.getElementById('joinShopForm'),
  createShopName: document.getElementById('createShopName'),
  createShopPin: document.getElementById('createShopPin'),
  createDeviceName: document.getElementById('createDeviceName'),
  joinShopId: document.getElementById('joinShopId'),
  joinShopPin: document.getElementById('joinShopPin'),
  joinDeviceName: document.getElementById('joinDeviceName'),
  setupError: document.getElementById('setupError'),

  headerShopName: document.getElementById('headerShopName'),
  headerShopId: document.getElementById('headerShopId'),
  wsStatusPill: document.getElementById('wsStatusPill'),
  btnToggleAudio: document.getElementById('btnToggleAudio'),
  btnSwitchShop: document.getElementById('btnSwitchShop'),

  navTabs: Array.from(document.querySelectorAll('.nav-tab')),
  tabPanels: Array.from(document.querySelectorAll('.tab-panel')),

  heroPaymentCard: document.getElementById('heroPaymentCard'),
  devicesPill: document.getElementById('devicesPill'),
  statTodayTotal: document.getElementById('statTodayTotal'),
  statTodayCount: document.getElementById('statTodayCount'),
  latestStrip: document.getElementById('latestStrip'),
  heroDetails: document.getElementById('heroDetails'),
  heroSub: document.getElementById('heroSub'),
  heroAmount: document.getElementById('heroAmount'),
  btnQuickTestSound: document.getElementById('btnQuickTestSound'),
  btnQuickOpenConnect: document.getElementById('btnQuickOpenConnect'),
  filterVerifiedOnly: document.getElementById('filterVerifiedOnly'),
  btnClearHistory: document.getElementById('btnClearHistory'),
  txList: document.getElementById('txList'),

  presetBtns: Array.from(document.querySelectorAll('[data-sim-amount]')),
  btnFillCollectTrap: document.getElementById('btnFillCollectTrap'),
  btnFillOutgoing: document.getElementById('btnFillOutgoing'),
  btnFillBankSms: document.getElementById('btnFillBankSms'),
  rawSimForm: document.getElementById('rawSimForm'),
  simRawTitle: document.getElementById('simRawTitle'),
  simRawText: document.getElementById('simRawText'),
  simResultBox: document.getElementById('simResultBox'),

  voiceLangSelect: document.getElementById('voiceLangSelect'),
  voicePresetSelect: document.getElementById('voicePresetSelect'),
  voiceRateRange: document.getElementById('voiceRateRange'),
  voiceRateValue: document.getElementById('voiceRateValue'),
  voiceShortToggle: document.getElementById('voiceShortToggle'),
  voiceChimeToggle: document.getElementById('voiceChimeToggle'),
  wakeLockToggle: document.getElementById('wakeLockToggle'),
  btnTestVoice: document.getElementById('btnTestVoice'),

  androidPairingCode: document.getElementById('androidPairingCode'),
  btnCopyPairingCode: document.getElementById('btnCopyPairingCode'),
  copyFeedback: document.getElementById('copyFeedback'),
  lanShareField: document.getElementById('lanShareField'),
  shareLanUrl: document.getElementById('shareLanUrl'),
  btnCopyLanUrl: document.getElementById('btnCopyLanUrl'),
  shareListenerUrl: document.getElementById('shareListenerUrl'),
  btnCopyShareUrl: document.getElementById('btnCopyShareUrl'),
  bridgeShopIdDisplay: document.getElementById('bridgeShopIdDisplay'),
  bridgeWebhookUrl: document.getElementById('bridgeWebhookUrl'),
  bridgeSecretKey: document.getElementById('bridgeSecretKey'),
  btnCopyWebhook: document.getElementById('btnCopyWebhook'),
  btnCopyBridgeKey: document.getElementById('btnCopyBridgeKey'),
};

function escapeHtml(str) {
  return String(str ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function formatInr(amount) {
  const num = Number(amount || 0);
  const hasDecimals = Math.round(num * 100) % 100 !== 0;
  return new Intl.NumberFormat('en-IN', {
    style: 'currency',
    currency: 'INR',
    minimumFractionDigits: hasDecimals ? 2 : 0,
    maximumFractionDigits: 2,
  }).format(num);
}

function formatIstTime(iso) {
  return new Intl.DateTimeFormat('en-IN', {
    timeZone: 'Asia/Kolkata',
    hour: 'numeric',
    minute: '2-digit',
    hour12: true,
    day: '2-digit',
    month: 'short',
  }).format(new Date(iso));
}

function getAppBadgeMeta(appName = '') {
  const lower = appName.toLowerCase();
  if (lower.includes('gpay') || lower.includes('google')) return { cls: 'gpay', label: 'G' };
  if (lower.includes('phonepe')) return { cls: 'phonepe', label: 'Pe' };
  if (lower.includes('paytm')) return { cls: 'paytm', label: 'Py' };
  if (lower.includes('bhim')) return { cls: 'bhim', label: 'B' };
  return { cls: 'bank', label: '₹' };
}

async function apiJson(url, options = {}) {
  const res = await fetch(url, {
    headers: { 'Content-Type': 'application/json', ...(options.headers || {}) },
    ...options,
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new Error(data.error || `Request failed (${res.status})`);
  }
  return data;
}

function saveSession(session) {
  state.session = session;
  localStorage.setItem(STORAGE_SESSION_KEY, JSON.stringify(session));
}

function clearSession() {
  state.session = null;
  state.shopSummary = null;
  state.transactions = [];
  state.listeners = [];
  state.seenTxIds.clear();
  if (state.ws) {
    state.ws.close();
    state.ws = null;
  }
  clearTimeout(state.reconnectTimer);
  localStorage.removeItem(STORAGE_SESSION_KEY);
}

async function syncWakeLock() {
  if (!('wakeLock' in navigator)) return;
  if (voice.enabled && state.keepAwake) {
    if (!state.wakeLock) {
      try {
        state.wakeLock = await navigator.wakeLock.request('screen');
        state.wakeLock.addEventListener('release', () => {
          state.wakeLock = null;
        });
      } catch {
        // ignore
      }
    }
  } else if (state.wakeLock) {
    try {
      await state.wakeLock.release();
    } catch {
      // ignore
    }
    state.wakeLock = null;
  }
}

function renderAudioPill() {
  if (voice.enabled) {
    el.btnToggleAudio.className = 'speaker-pill on';
    el.btnToggleAudio.textContent = '🔊 Sound On';
  } else {
    el.btnToggleAudio.className = 'speaker-pill off';
    el.btnToggleAudio.textContent = '🔇 Tap for Sound';
  }
}

function renderListeners() {
  const count = state.listeners.length;
  el.devicesPill.textContent = `${count} device${count === 1 ? '' : 's'} online`;
}

function renderSummary() {
  if (!state.shopSummary) return;
  const name = state.shopSummary.name || 'RAGAM';
  el.headerShopName.textContent = name;
  el.headerShopId.textContent = state.shopSummary.id;
  voice.updateSettings({ shopName: name });
  el.statTodayTotal.textContent = formatInr(state.shopSummary.todayTotal);
  const c = state.shopSummary.todayCount;
  el.statTodayCount.textContent = `${c} payment${c === 1 ? '' : 's'} today`;
}

function renderHero(latest, flash = false) {
  if (!latest) {
    el.latestStrip.classList.remove('received');
    el.heroAmount.textContent = '₹0';
    el.heroDetails.textContent = 'Waiting for incoming payment...';
    el.heroSub.textContent = 'Alerts from your counter device appear here instantly';
    return;
  }

  el.latestStrip.classList.add('received');
  el.heroAmount.textContent = `+${formatInr(latest.amount)}`;
  el.heroDetails.textContent = `${latest.sender} • ${latest.app}`;
  const statusTag = latest.verified ? 'Verified' : 'Test';
  el.heroSub.textContent = `${statusTag} • ${formatIstTime(latest.timestamp)}${latest.utr ? ` • UTR ${latest.utr}` : ''}`;

  if (flash) {
    el.heroPaymentCard.classList.remove('flash');
    void el.heroPaymentCard.offsetWidth;
    el.heroPaymentCard.classList.add('flash');
  }
}

function renderTransactions() {
  const verifiedOnly = el.filterVerifiedOnly.checked;
  const visible = verifiedOnly
    ? state.transactions.filter((t) => t.verified)
    : state.transactions;

  renderHero(visible[0] || null, false);

  if (visible.length === 0) {
    el.txList.innerHTML = '<div class="empty-state">No payments yet. Connect your Counter App or tap Test Sound.</div>';
    return;
  }

  el.txList.innerHTML = visible
    .map((tx) => {
      const badge = tx.verified
        ? '<span class="trust-pill verified">Verified</span>'
        : '<span class="trust-pill test">Test</span>';
      const avatar = getAppBadgeMeta(tx.app);
      return `
        <div class="tx-item">
          <div class="tx-left-wrap">
            <div class="app-avatar ${avatar.cls}">${avatar.label}</div>
            <div class="tx-left">
              <div class="tx-sender">${escapeHtml(tx.sender)}</div>
              <div class="tx-meta">
                <span>${escapeHtml(tx.app)}</span>
                <span>•</span>
                <span>${escapeHtml(formatIstTime(tx.timestamp))}</span>
                ${badge}
              </div>
            </div>
          </div>
          <div class="tx-amount">+${escapeHtml(formatInr(tx.amount))}</div>
        </div>
      `;
    })
    .join('');
}

async function renderBridgeDetails() {
  if (!state.session) return;
  const origin = window.location.origin;
  const url = new URL(origin);
  url.searchParams.set('shop', state.session.shopId);
  if (state.session.pin) {
    url.searchParams.set('pin', state.session.pin);
  }
  el.shareListenerUrl.value = url.toString();
  el.bridgeShopIdDisplay.value = state.session.shopId;
  el.bridgeWebhookUrl.value = `${origin}/api/shops/${state.session.shopId}/webhook`;
  el.bridgeSecretKey.value = state.session.bridgeKey || '';

  let androidServerUrl = origin;
  if (window.location.hostname === 'localhost' || window.location.hostname === '127.0.0.1') {
    androidServerUrl = `${window.location.protocol}//10.0.2.2:${window.location.port || 3100}`;
  }

  try {
    const net = await apiJson('/api/network-info');
    if (Array.isArray(net.lanIps) && net.lanIps.length > 0) {
      const lanOrigin = `http://${net.lanIps[0]}:${net.port}`;
      const lanUrl = new URL(lanOrigin);
      lanUrl.searchParams.set('shop', state.session.shopId);
      if (state.session.pin) lanUrl.searchParams.set('pin', state.session.pin);
      el.shareLanUrl.value = lanUrl.toString();
      el.lanShareField.classList.remove('hidden');
      if (window.location.hostname !== 'localhost' && window.location.hostname !== '127.0.0.1') {
        androidServerUrl = lanOrigin;
      }
    }
  } catch {
    // ignore
  }

  const pairingPayload = {
    serverUrl: androidServerUrl,
    shopId: state.session.shopId,
    pin: state.session.pin || '',
    shopName: state.session.shopName || 'RAGAM',
    bridgeKey: state.session.bridgeKey || '',
  };
  el.androidPairingCode.value = `SOUNDBOX:${btoa(JSON.stringify(pairingPayload))}`;
}

function initVoiceControls() {
  el.voiceLangSelect.innerHTML = LANGUAGE_OPTIONS.map(
    (opt) => `<option value="${opt.id}">${escapeHtml(opt.label)}</option>`
  ).join('');

  el.voicePresetSelect.innerHTML = VOICE_PRESETS.map(
    (opt) => `<option value="${opt.id}">${escapeHtml(opt.label)}</option>`
  ).join('');

  try {
    const saved = JSON.parse(localStorage.getItem(STORAGE_VOICE_KEY) || '{}');
    voice.updateSettings(saved);
    if (typeof saved.keepAwake === 'boolean') state.keepAwake = saved.keepAwake;
  } catch {
    // ignore
  }

  el.voiceLangSelect.value = voice.settings.language;
  el.voicePresetSelect.value = voice.settings.voicePreset || 'phonepe_female';
  el.voiceRateRange.value = String(voice.settings.rate);
  el.voiceRateValue.textContent = Number(voice.settings.rate).toFixed(2);
  el.voiceShortToggle.checked = Boolean(voice.settings.shortPhrase);
  el.voiceChimeToggle.checked = Boolean(voice.settings.chime);
  el.wakeLockToggle.checked = Boolean(state.keepAwake);

  voice.onStateChange = renderAudioPill;

  const saveVoiceSettings = () => {
    localStorage.setItem(
      STORAGE_VOICE_KEY,
      JSON.stringify({ ...voice.settings, keepAwake: state.keepAwake })
    );
  };

  el.voiceLangSelect.addEventListener('change', () => {
    voice.updateSettings({ language: el.voiceLangSelect.value });
    saveVoiceSettings();
  });

  el.voicePresetSelect.addEventListener('change', () => {
    voice.updateSettings({ voicePreset: el.voicePresetSelect.value });
    saveVoiceSettings();
  });

  el.voiceRateRange.addEventListener('input', () => {
    const val = Number(el.voiceRateRange.value);
    el.voiceRateValue.textContent = val.toFixed(2);
    voice.updateSettings({ rate: val });
    saveVoiceSettings();
  });

  el.voiceShortToggle.addEventListener('change', () => {
    voice.updateSettings({ shortPhrase: el.voiceShortToggle.checked });
    saveVoiceSettings();
  });

  el.voiceChimeToggle.addEventListener('change', () => {
    voice.updateSettings({ chime: el.voiceChimeToggle.checked });
    saveVoiceSettings();
  });

  el.wakeLockToggle.addEventListener('change', () => {
    state.keepAwake = el.wakeLockToggle.checked;
    saveVoiceSettings();
    syncWakeLock();
  });

  const playSample = async () => {
    if (!voice.enabled) {
      await voice.unlock();
      syncWakeLock();
    }
    voice.enqueue({ amount: 250, sender: 'Rahul', app: 'GPay' });
  };

  el.btnTestVoice.addEventListener('click', playSample);
  el.btnQuickTestSound.addEventListener('click', playSample);
}

function connectWebSocket() {
  if (!state.session) return;
  clearTimeout(state.reconnectTimer);
  if (state.ws) {
    try {
      state.ws.close();
    } catch {
      // ignore
    }
  }

  const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  const wsUrl = new URL(`${proto}//${window.location.host}/ws`);
  wsUrl.searchParams.set('shopId', state.session.shopId);
  if (state.session.pin) wsUrl.searchParams.set('pin', state.session.pin);
  wsUrl.searchParams.set('deviceName', state.session.deviceName || 'Owner Phone');

  el.wsStatusPill.className = 'status-dot';
  el.wsStatusPill.textContent = 'Connecting';

  const ws = new WebSocket(wsUrl.toString());
  state.ws = ws;

  ws.addEventListener('open', () => {
    state.reconnectAttempt = 0;
    el.wsStatusPill.className = 'status-dot live';
    el.wsStatusPill.textContent = 'Live';
  });

  ws.addEventListener('message', (event) => {
    let msg;
    try {
      msg = JSON.parse(event.data);
    } catch {
      return;
    }

    if (msg.event === 'connected') {
      state.shopSummary = msg.shop;
      state.listeners = msg.listeners || [];
      renderSummary();
      renderListeners();
    } else if (msg.event === 'listeners_updated') {
      state.listeners = msg.listeners || [];
      renderListeners();
    } else if (msg.event === 'payment_received') {
      const tx = msg.transaction;
      if (msg.shop) state.shopSummary = msg.shop;
      if (tx && !state.seenTxIds.has(tx.id)) {
        state.seenTxIds.add(tx.id);
        state.transactions.unshift(tx);
        renderSummary();
        renderTransactions();
        renderHero(tx, true);
        voice.enqueue(tx);
      }
    } else if (msg.event === 'transactions_cleared') {
      state.transactions = [];
      state.seenTxIds.clear();
      if (msg.shop) state.shopSummary = msg.shop;
      renderSummary();
      renderTransactions();
    }
  });

  ws.addEventListener('close', () => {
    if (!state.session) return;
    el.wsStatusPill.className = 'status-dot';
    el.wsStatusPill.textContent = 'Offline';
    const delay = Math.min(8000, 1000 * 2 ** state.reconnectAttempt);
    state.reconnectAttempt += 1;
    state.reconnectTimer = setTimeout(connectWebSocket, delay);
  });
}

async function enterShopSession(sessionData) {
  const joined = await apiJson(`/api/shops/${encodeURIComponent(sessionData.shopId)}/join`, {
    method: 'POST',
    body: JSON.stringify({ pin: sessionData.pin || '' }),
  });

  state.shopSummary = joined.shop;
  state.transactions = joined.transactions || [];
  state.listeners = joined.listeners || [];
  state.seenTxIds = new Set(state.transactions.map((t) => t.id));

  if (!sessionData.bridgeKey) {
    try {
      const bridgeInfo = await apiJson(
        `/api/shops/${encodeURIComponent(sessionData.shopId)}/bridge-info`,
        {
          method: 'POST',
          body: JSON.stringify({ pin: sessionData.pin || '' }),
        }
      );
      sessionData.bridgeKey = bridgeInfo.bridgeKey;
    } catch {
      // ignore
    }
  }

  saveSession({ ...sessionData, shopName: joined.shop.name });
  el.setupView.classList.add('hidden');
  el.mainView.classList.remove('hidden');

  renderSummary();
  renderListeners();
  renderTransactions();
  renderAudioPill();
  renderBridgeDetails();
  connectWebSocket();
}

function bindEvents() {
  el.tabCreateShop.addEventListener('click', () => {
    el.tabCreateShop.classList.add('active');
    el.tabJoinShop.classList.remove('active');
    el.createShopForm.classList.remove('hidden');
    el.joinShopForm.classList.add('hidden');
    el.setupError.classList.add('hidden');
  });

  el.tabJoinShop.addEventListener('click', () => {
    el.tabJoinShop.classList.add('active');
    el.tabCreateShop.classList.remove('active');
    el.joinShopForm.classList.remove('hidden');
    el.createShopForm.classList.add('hidden');
    el.setupError.classList.add('hidden');
  });

  el.createShopForm.addEventListener('submit', async (e) => {
    e.preventDefault();
    el.setupError.classList.add('hidden');
    if (!voice.enabled) {
      voice.unlock();
      syncWakeLock();
    }
    try {
      const name = el.createShopName.value.trim() || 'RAGAM';
      const pin = el.createShopPin.value.trim();
      const deviceName = el.createDeviceName.value.trim() || 'Owner Phone';
      const created = await apiJson('/api/shops', {
        method: 'POST',
        body: JSON.stringify({ name, pin }),
      });
      await enterShopSession({
        shopId: created.shop.id,
        pin,
        deviceName,
        bridgeKey: created.bridgeKey,
      });
    } catch (err) {
      el.setupError.textContent = err.message;
      el.setupError.classList.remove('hidden');
    }
  });

  el.joinShopForm.addEventListener('submit', async (e) => {
    e.preventDefault();
    el.setupError.classList.add('hidden');
    if (!voice.enabled) {
      voice.unlock();
      syncWakeLock();
    }
    try {
      const shopId = el.joinShopId.value.trim().toUpperCase();
      const pin = el.joinShopPin.value.trim();
      const deviceName = el.joinDeviceName.value.trim() || 'Owner Phone';
      await enterShopSession({ shopId, pin, deviceName });
    } catch (err) {
      el.setupError.textContent = err.message;
      el.setupError.classList.remove('hidden');
    }
  });

  el.btnSwitchShop.addEventListener('click', () => {
    voice.disable();
    syncWakeLock();
    clearSession();
    el.mainView.classList.add('hidden');
    el.setupView.classList.remove('hidden');
  });

  el.btnToggleAudio.addEventListener('click', async () => {
    if (voice.enabled) {
      voice.disable();
    } else {
      await voice.unlock();
    }
    syncWakeLock();
    renderAudioPill();
  });

  const switchMainTab = (target) => {
    for (const b of el.navTabs) b.classList.toggle('active', b.dataset.tab === target);
    for (const panel of el.tabPanels) {
      panel.classList.toggle('hidden', panel.id !== `panel-${target}`);
    }
  };

  for (const tabBtn of el.navTabs) {
    tabBtn.addEventListener('click', () => switchMainTab(tabBtn.dataset.tab));
  }

  el.btnQuickOpenConnect.addEventListener('click', () => switchMainTab('bridge'));
  el.filterVerifiedOnly.addEventListener('change', renderTransactions);

  el.btnClearHistory.addEventListener('click', async () => {
    if (!state.session) return;
    await apiJson(`/api/shops/${encodeURIComponent(state.session.shopId)}/transactions`, {
      method: 'DELETE',
      body: JSON.stringify({ pin: state.session.pin || '' }),
    });
  });

  for (const btn of el.presetBtns) {
    btn.addEventListener('click', async () => {
      if (!state.session) return;
      if (!voice.enabled) {
        await voice.unlock();
        syncWakeLock();
      }
      await apiJson(`/api/shops/${encodeURIComponent(state.session.shopId)}/simulate`, {
        method: 'POST',
        body: JSON.stringify({
          pin: state.session.pin || '',
          amount: Number(btn.dataset.simAmount),
          sender: btn.dataset.simSender,
          app: btn.dataset.simApp,
        }),
      });
    });
  }

  el.btnFillCollectTrap.addEventListener('click', () => {
    el.simRawTitle.value = 'Google Pay';
    el.simRawText.value = 'Scammer has requested ₹500.00. Tap to approve and pay.';
  });

  el.btnFillOutgoing.addEventListener('click', () => {
    el.simRawTitle.value = 'PhonePe';
    el.simRawText.value = 'Paid ₹300.00 to Wholesale Supplier successfully.';
  });

  el.btnFillBankSms.addEventListener('click', () => {
    el.simRawTitle.value = 'VM-SBIUPI';
    el.simRawText.value = 'Dear UPI user A/C X4321 credited by Rs 750.00 on 08Dec26 from KARTHIK M Refno 634298712345';
  });

  el.rawSimForm.addEventListener('submit', async (e) => {
    e.preventDefault();
    if (!state.session) return;
    const res = await apiJson(`/api/shops/${encodeURIComponent(state.session.shopId)}/simulate`, {
      method: 'POST',
      body: JSON.stringify({
        pin: state.session.pin || '',
        title: el.simRawTitle.value,
        text: el.simRawText.value,
      }),
    });

    el.simResultBox.classList.remove('hidden', 'recorded', 'ignored');
    if (res.status === 'recorded') {
      el.simResultBox.classList.add('recorded');
      el.simResultBox.textContent = `Recorded & Broadcast: ${formatInr(res.transaction.amount)} from ${res.transaction.sender} (${res.transaction.app})`;
    } else {
      el.simResultBox.classList.add('ignored');
      el.simResultBox.textContent = `Safely Ignored (${res.status}): ${res.reason}`;
    }
  });

  const copyString = async (text) => {
    let copied = false;
    try {
      if (navigator.clipboard && window.isSecureContext) {
        await navigator.clipboard.writeText(text);
        copied = true;
      }
    } catch {
      copied = false;
    }
    if (!copied) {
      const ta = document.createElement('textarea');
      ta.value = text;
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.focus();
      ta.select();
      try {
        copied = document.execCommand('copy');
      } catch {
        copied = false;
      }
      document.body.removeChild(ta);
    }
    if (copied) {
      el.copyFeedback.classList.remove('hidden');
      setTimeout(() => el.copyFeedback.classList.add('hidden'), 2500);
    }
  };

  el.btnCopyPairingCode.addEventListener('click', () => copyString(el.androidPairingCode.value));
  el.btnCopyShareUrl.addEventListener('click', () => copyString(el.shareListenerUrl.value));
  el.btnCopyLanUrl.addEventListener('click', () => copyString(el.shareLanUrl.value));
  el.btnCopyWebhook.addEventListener('click', () => copyString(el.bridgeWebhookUrl.value));
  el.btnCopyBridgeKey.addEventListener('click', () => copyString(el.bridgeSecretKey.value));

  document.addEventListener('visibilitychange', async () => {
    if (document.visibilityState === 'visible' && state.session) {
      syncWakeLock();
      try {
        const params = new URLSearchParams({ pin: state.session.pin || '', limit: '100' });
        const fresh = await apiJson(
          `/api/shops/${encodeURIComponent(state.session.shopId)}/transactions?${params}`
        );
        state.shopSummary = fresh.shop;
        state.transactions = fresh.transactions || [];
        state.listeners = fresh.listeners || [];
        for (const t of state.transactions) state.seenTxIds.add(t.id);
        renderSummary();
        renderListeners();
        renderTransactions();
      } catch {
        // ignore
      }
      if (!state.ws || state.ws.readyState !== 1) {
        connectWebSocket();
      }
    }
  });
}

async function boot() {
  const splash = document.getElementById('splashOverlay');
  if (splash) {
    setTimeout(() => {
      splash.classList.add('done');
      setTimeout(() => splash.remove(), 450);
    }, 1050);
  }

  initVoiceControls();
  bindEvents();

  if ('serviceWorker' in navigator) {
    navigator.serviceWorker.register('/sw.js').catch(() => {});
  }

  const params = new URLSearchParams(window.location.search);
  const inviteShop = params.get('shop');
  const invitePin = params.get('pin') || '';

  if (inviteShop) {
    el.tabJoinShop.click();
    el.joinShopId.value = inviteShop.toUpperCase();
    el.joinShopPin.value = invitePin;
    try {
      await enterShopSession({
        shopId: inviteShop.toUpperCase(),
        pin: invitePin,
        deviceName: 'Owner Phone',
      });
      return;
    } catch {
      el.setupView.classList.remove('hidden');
      return;
    }
  }

  try {
    const saved = JSON.parse(localStorage.getItem(STORAGE_SESSION_KEY) || 'null');
    if (saved && saved.shopId) {
      await enterShopSession(saved);
      return;
    }
  } catch {
    clearSession();
  }

  el.setupView.classList.remove('hidden');
}

boot();

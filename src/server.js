import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import express from 'express';
import { WebSocketServer } from 'ws';
import { ShopStore } from './store.js';
import { parsePaymentNotification } from './parser.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const PUBLIC_DIR = path.resolve(__dirname, '../public');

export function createApp({ dataDir = path.resolve(__dirname, '../data') } = {}) {
  const app = express();
  const store = new ShopStore(dataDir);
  const server = http.createServer(app);
  const wss = new WebSocketServer({ noServer: true });

  // shopId -> Set<WebSocket>
  const shopClients = new Map();

  app.use(express.json({ limit: '256kb' }));
  app.use(express.static(PUBLIC_DIR));

  function getListeners(shopId) {
    const clients = shopClients.get(shopId);
    if (!clients) return [];
    const list = [];
    for (const ws of clients) {
      if (ws.readyState === 1) {
        list.push({
          deviceName: ws.deviceName || 'Phone',
          connectedAt: ws.connectedAt,
        });
      }
    }
    return list;
  }

  function broadcast(shopId, event, payload) {
    const clients = shopClients.get(shopId);
    if (!clients || clients.size === 0) return;
    const msg = JSON.stringify({ event, ...payload });
    for (const ws of clients) {
      if (ws.readyState === 1) {
        ws.send(msg);
      }
    }
  }

  function extractBridgeKey(req) {
    const auth = req.headers.authorization || '';
    if (auth.toLowerCase().startsWith('bearer ')) {
      return auth.slice(7).trim();
    }
    return (
      req.headers['x-bridge-key'] ||
      req.body?.bridgeKey ||
      req.query?.bridgeKey ||
      ''
    );
  }

  // --- API Routes ---

  app.get('/api/health', (_req, res) => {
    res.json({ ok: true, service: 'shop-soundbox', time: new Date().toISOString() });
  });

  app.get('/api/network-info', (req, res) => {
    const nets = os.networkInterfaces();
    const lanIps = [];
    for (const entries of Object.values(nets)) {
      if (!entries) continue;
      for (const net of entries) {
        if (net.family === 'IPv4' && !net.internal) {
          lanIps.push(net.address);
        }
      }
    }
    const port = server.address()?.port || Number(process.env.PORT) || 3100;
    res.json({ port, lanIps });
  });

  // Natural TTS audio proxy with disk cache (PhonePe-style clear voice across devices)
  const ALLOWED_TTS_LANGS = new Set(['en-IN', 'en-GB', 'en-AU', 'en-US', 'ml', 'hi', 'ta', 'te', 'kn']);
  const ttsCacheDir = path.join(dataDir, 'tts-cache');
  app.get('/api/tts', async (req, res) => {
    const rawLang = String(req.query.lang || 'en-IN').trim();
    const lang = ALLOWED_TTS_LANGS.has(rawLang) ? rawLang : 'en-IN';
    const text = String(req.query.text || '').trim().slice(0, 220);
    if (!text) {
      return res.status(400).json({ error: 'Missing text parameter' });
    }

    const cacheKey = crypto.createHash('sha1').update(`${lang}|${text}`).digest('hex');
    const cachedFile = path.join(ttsCacheDir, `${cacheKey}.mp3`);

    try {
      if (fs.existsSync(cachedFile)) {
        res.setHeader('Content-Type', 'audio/mpeg');
        res.setHeader('Cache-Control', 'public, max-age=86400');
        return fs.createReadStream(cachedFile).pipe(res);
      }

      const ttsUrl = new URL('https://translate.google.com/translate_tts');
      ttsUrl.searchParams.set('ie', 'UTF-8');
      ttsUrl.searchParams.set('client', 'tw-ob');
      ttsUrl.searchParams.set('tl', lang);
      ttsUrl.searchParams.set('q', text);

      const upstream = await fetch(ttsUrl.toString(), {
        headers: { 'User-Agent': 'Mozilla/5.0' },
      });
      if (!upstream.ok) {
        return res.status(502).json({ error: `TTS upstream error (${upstream.status})` });
      }
      const buf = Buffer.from(await upstream.arrayBuffer());
      fs.mkdirSync(ttsCacheDir, { recursive: true });
      fs.writeFileSync(cachedFile, buf);

      res.setHeader('Content-Type', 'audio/mpeg');
      res.setHeader('Cache-Control', 'public, max-age=86400');
      return res.send(buf);
    } catch (err) {
      return res.status(502).json({ error: err.message });
    }
  });

  app.post('/api/shops', (req, res) => {
    try {
      const { name, pin, id } = req.body || {};
      const publicShop = store.createShop({ name, pin, id });
      const rawShop = store.getShop(publicShop.id);
      res.status(201).json({
        shop: publicShop,
        bridgeKey: rawShop.bridgeKey,
      });
    } catch (err) {
      res.status(400).json({ error: err.message });
    }
  });

  app.post('/api/shops/:id/join', (req, res) => {
    const check = store.verifyViewer(req.params.id, req.body?.pin);
    if (!check.ok) {
      return res.status(check.status).json({ error: check.error });
    }
    const shopId = check.shop.id;
    res.json({
      shop: store.getPublicShopInfo(check.shop),
      transactions: store.getTransactions(shopId, { limit: 300 }),
      listeners: getListeners(shopId),
    });
  });

  app.post('/api/shops/:id/bridge-info', (req, res) => {
    const check = store.verifyViewer(req.params.id, req.body?.pin);
    if (!check.ok) {
      return res.status(check.status).json({ error: check.error });
    }
    res.json({
      shopId: check.shop.id,
      bridgeKey: check.shop.bridgeKey,
    });
  });

  app.get('/api/shops/:id/transactions', (req, res) => {
    const check = store.verifyViewer(req.params.id, req.query?.pin);
    if (!check.ok) {
      return res.status(check.status).json({ error: check.error });
    }
    const shopId = check.shop.id;
    res.json({
      shop: store.getPublicShopInfo(check.shop),
      transactions: store.getTransactions(shopId, {
        limit: req.query.limit,
        date: req.query.date,
      }),
      listeners: getListeners(shopId),
    });
  });

  app.delete('/api/shops/:id/transactions', (req, res) => {
    const pin = req.body?.pin ?? req.query?.pin;
    const check = store.verifyViewer(req.params.id, pin);
    if (!check.ok) {
      return res.status(check.status).json({ error: check.error });
    }
    const summary = store.clearTransactions(check.shop.id);
    broadcast(check.shop.id, 'transactions_cleared', { shop: summary });
    res.json({ ok: true, shop: summary });
  });

  /**
   * Verified Payment Bridge Webhook (called by Father's Android phone / MacroDroid / Listener APK).
   * Supports raw notification `{ packageName, title, text }` OR structured `{ amount, sender, app, utr }`.
   */
  app.post('/api/shops/:id/webhook', (req, res) => {
    const check = store.verifyBridge(req.params.id, extractBridgeKey(req));
    if (!check.ok) {
      return res.status(check.status).json({ error: check.error });
    }
    const shopId = check.shop.id;
    const body = req.body || {};

    let paymentData;
    if (body.title !== undefined || body.text !== undefined) {
      const parsed = parsePaymentNotification({
        packageName: body.packageName,
        title: body.title,
        text: body.text,
      });
      if (parsed.ignored) {
        return res.status(200).json({ status: 'ignored', reason: parsed.reason });
      }
      paymentData = { ...parsed, source: 'bridge' };
    } else if (body.amount !== undefined) {
      const amount = Number(body.amount);
      if (!Number.isFinite(amount) || amount <= 0 || amount > 10000000) {
        return res.status(400).json({ error: 'Invalid payment amount' });
      }
      paymentData = {
        amount,
        sender: body.sender || 'Customer',
        app: body.app || 'UPI',
        utr: body.utr || null,
        source: 'bridge',
        skipDedupe: Boolean(body.isTest),
      };
    } else {
      return res.status(400).json({
        error: 'Provide either notification { title, text } or structured { amount, sender, app }',
      });
    }

    const result = store.addTransaction(shopId, paymentData);
    if (result.duplicate) {
      return res.status(200).json({ status: 'duplicate', reason: result.reason, shop: result.summary });
    }

    broadcast(shopId, 'payment_received', {
      transaction: result.transaction,
      shop: result.summary,
    });

    res.status(201).json({
      status: 'recorded',
      transaction: result.transaction,
      shop: result.summary,
    });
  });

  /**
   * Simulator / Tester endpoint (clearly flagged verified: false, source: 'simulator').
   */
  app.post('/api/shops/:id/simulate', (req, res) => {
    const body = req.body || {};
    const check = store.verifyViewer(req.params.id, body.pin);
    if (!check.ok) {
      return res.status(check.status).json({ error: check.error });
    }
    const shopId = check.shop.id;

    let paymentData;
    if (body.title !== undefined || body.text !== undefined) {
      const parsed = parsePaymentNotification({
        packageName: body.packageName,
        title: body.title,
        text: body.text,
      });
      if (parsed.ignored) {
        return res.status(200).json({ status: 'ignored', reason: parsed.reason });
      }
      paymentData = { ...parsed, source: 'simulator' };
    } else {
      const amount = Number(body.amount);
      if (!Number.isFinite(amount) || amount <= 0 || amount > 10000000) {
        return res.status(400).json({ error: 'Invalid payment amount' });
      }
      paymentData = {
        amount,
        sender: body.sender || 'Test Customer',
        app: body.app || 'GPay',
        utr: body.utr || null,
        source: 'simulator',
      };
    }

    const result = store.addTransaction(shopId, paymentData);
    if (result.duplicate) {
      return res.status(200).json({ status: 'duplicate', reason: result.reason, shop: result.summary });
    }

    broadcast(shopId, 'payment_received', {
      transaction: result.transaction,
      shop: result.summary,
    });

    res.status(201).json({
      status: 'recorded',
      transaction: result.transaction,
      shop: result.summary,
    });
  });

  // Fallback to index.html for SPA/PWA routes
  app.get('*', (_req, res) => {
    res.sendFile(path.join(PUBLIC_DIR, 'index.html'));
  });

  // --- WebSocket Upgrade & Heartbeat ---

  server.on('upgrade', (req, socket, head) => {
    const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
    if (url.pathname !== '/ws') {
      socket.destroy();
      return;
    }

    const shopId = url.searchParams.get('shopId') || '';
    const pin = url.searchParams.get('pin') || '';
    const deviceName = (url.searchParams.get('deviceName') || 'Phone').slice(0, 32);
    const deviceId = (url.searchParams.get('deviceId') || '').slice(0, 64);

    const check = store.verifyViewer(shopId, pin);
    if (!check.ok) {
      socket.write(`HTTP/1.1 ${check.status} Unauthorized\r\n\r\n`);
      socket.destroy();
      return;
    }

    wss.handleUpgrade(req, socket, head, (ws) => {
      ws.shopId = check.shop.id;
      ws.deviceName = deviceName;
      ws.deviceId = deviceId;
      ws.connectedAt = new Date().toISOString();
      ws.lastSeen = Date.now();

      if (!shopClients.has(ws.shopId)) {
        shopClients.set(ws.shopId, new Set());
      }
      const set = shopClients.get(ws.shopId);

      // Deduplicate reconnecting phone by deviceId so ghost connections never inflate count
      if (deviceId) {
        for (const oldWs of Array.from(set)) {
          if (oldWs.deviceId === deviceId) {
            set.delete(oldWs);
            try {
              oldWs.terminate();
            } catch {
              // ignore
            }
          }
        }
      }
      set.add(ws);

      ws.on('pong', () => {
        ws.lastSeen = Date.now();
      });

      ws.on('message', () => {
        ws.lastSeen = Date.now();
      });

      ws.on('close', () => {
        const set = shopClients.get(ws.shopId);
        if (set) {
          set.delete(ws);
          if (set.size === 0) shopClients.delete(ws.shopId);
        }
        broadcast(ws.shopId, 'listeners_updated', {
          listeners: getListeners(ws.shopId),
        });
      });

      // Send initial snapshot and notify peers
      ws.send(JSON.stringify({
        event: 'connected',
        shop: store.getPublicShopInfo(check.shop),
        listeners: getListeners(ws.shopId),
      }));

      broadcast(ws.shopId, 'listeners_updated', {
        listeners: getListeners(ws.shopId),
      });
    });
  });

  const heartbeat = setInterval(() => {
    const now = Date.now();
    for (const [sId, clients] of shopClients.entries()) {
      let removed = false;
      for (const ws of Array.from(clients)) {
        if (now - (ws.lastSeen || 0) > 65_000) {
          clients.delete(ws);
          removed = true;
          try {
            ws.terminate();
          } catch {
            // ignore
          }
          continue;
        }
        try {
          ws.ping();
        } catch {
          // ignore
        }
      }
      if (clients.size === 0) {
        shopClients.delete(sId);
      } else if (removed) {
        broadcast(sId, 'listeners_updated', { listeners: getListeners(sId) });
      }
    }
  }, 25_000);
  heartbeat.unref();

  return {
    app,
    server,
    store,
    wss,
    close: () => {
      clearInterval(heartbeat);
      for (const clients of shopClients.values()) {
        for (const ws of clients) ws.terminate();
      }
      wss.close();
      server.closeAllConnections?.();
    },
  };
}

// Start server directly when run as entry point
const isMain = process.argv[1] && path.resolve(process.argv[1]) === __filename;
if (isMain) {
  const port = Number(process.env.PORT) || 3100;
  const dataDir = process.env.DATA_DIR || path.resolve(__dirname, '../data');
  const { server } = createApp({ dataDir });
  server.listen(port, '0.0.0.0', () => {
    console.log(`Shop Soundbox server running at http://localhost:${port}`);
  });
}

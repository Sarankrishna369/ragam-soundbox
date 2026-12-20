import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

const MAX_TRANSACTIONS_PER_SHOP = 500;

export function getIstDateKey(isoOrDate = new Date()) {
  const date = isoOrDate instanceof Date ? isoOrDate : new Date(isoOrDate);
  // Format YYYY-MM-DD in Asia/Kolkata (+05:30)
  return new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Kolkata',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(date);
}

function generateShopId() {
  const code = crypto.randomInt(1000, 9999);
  const chars = crypto.randomBytes(2).toString('hex').toUpperCase();
  return `SHOP-${code}${chars}`;
}

function generateSecret(bytes = 18) {
  return crypto.randomBytes(bytes).toString('base64url');
}

export class ShopStore {
  constructor(dataDir) {
    this.dataDir = dataDir;
    this.filePath = path.join(dataDir, 'store.json');
    this.shops = new Map();
    this._load();
  }

  _load() {
    try {
      if (!fs.existsSync(this.dataDir)) {
        fs.mkdirSync(this.dataDir, { recursive: true });
      }
      if (fs.existsSync(this.filePath)) {
        const raw = fs.readFileSync(this.filePath, 'utf8');
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed.shops)) {
          for (const shop of parsed.shops) {
            this.shops.set(shop.id, {
              ...shop,
              transactions: Array.isArray(shop.transactions) ? shop.transactions : [],
            });
          }
        }
      }
    } catch (err) {
      console.error('Failed to load store.json, starting fresh:', err.message);
    }
  }

  _save() {
    try {
      if (!fs.existsSync(this.dataDir)) {
        fs.mkdirSync(this.dataDir, { recursive: true });
      }
      const tmpPath = `${this.filePath}.tmp`;
      const payload = JSON.stringify({
        version: 1,
        updatedAt: new Date().toISOString(),
        shops: Array.from(this.shops.values()),
      }, null, 2);
      fs.writeFileSync(tmpPath, payload, 'utf8');
      fs.renameSync(tmpPath, this.filePath);
    } catch (err) {
      console.error('Failed to persist store.json:', err.message);
    }
  }

  createShop({ name, pin = '', id = '' } = {}) {
    const cleanName = String(name || 'RAGAM').trim().slice(0, 60) || 'RAGAM';
    const cleanPin = String(pin || '').trim().slice(0, 12);
    let shopId = String(id || '').trim().toUpperCase().replace(/[^A-Z0-9-]/g, '');
    if (!shopId) {
      do {
        shopId = generateShopId();
      } while (this.shops.has(shopId));
    } else if (this.shops.has(shopId)) {
      throw new Error('Shop ID already exists');
    }

    const shop = {
      id: shopId,
      name: cleanName,
      pin: cleanPin,
      bridgeKey: `sbk_${generateSecret(20)}`,
      createdAt: new Date().toISOString(),
      transactions: [],
    };

    this.shops.set(shop.id, shop);
    this._save();
    return this.getPublicShopInfo(shop);
  }

  getShop(shopId) {
    if (!shopId) return null;
    return this.shops.get(String(shopId).trim().toUpperCase()) || null;
  }

  verifyViewer(shopId, pin = '') {
    const shop = this.getShop(shopId);
    if (!shop) return { ok: false, status: 404, error: 'Shop not found' };
    if (shop.pin && String(pin || '').trim() !== shop.pin) {
      return { ok: false, status: 401, error: 'Invalid shop PIN' };
    }
    return { ok: true, shop };
  }

  verifyBridge(shopId, bridgeKey = '') {
    const shop = this.getShop(shopId);
    if (!shop) return { ok: false, status: 404, error: 'Shop not found' };
    const provided = String(bridgeKey || '').trim();
    if (!provided || provided !== shop.bridgeKey) {
      return { ok: false, status: 401, error: 'Invalid bridge key' };
    }
    return { ok: true, shop };
  }

  getPublicShopInfo(shop) {
    const todayKey = getIstDateKey();
    const todayTxns = shop.transactions.filter((t) => getIstDateKey(t.timestamp) === todayKey);
    const todayTotal = Math.round(todayTxns.reduce((sum, t) => sum + Number(t.amount || 0), 0) * 100) / 100;

    return {
      id: shop.id,
      name: shop.name,
      hasPin: Boolean(shop.pin),
      createdAt: shop.createdAt,
      todayDate: todayKey,
      todayTotal,
      todayCount: todayTxns.length,
      totalCount: shop.transactions.length,
    };
  }

  getTransactions(shopId, { limit = 50, date = '' } = {}) {
    const shop = this.getShop(shopId);
    if (!shop) return [];
    let list = shop.transactions;
    if (date) {
      list = list.filter((t) => getIstDateKey(t.timestamp) === date);
    }
    return list.slice(0, Math.max(1, Math.min(200, Number(limit) || 50)));
  }

  isDuplicate(shop, candidate) {
    if (candidate.skipDedupe || candidate.source === 'simulator') {
      return { duplicate: false };
    }
    const nowMs = Date.parse(candidate.timestamp);
    const candidateSender = String(candidate.sender || '').toLowerCase().trim();

    for (const existing of shop.transactions) {
      if (existing.source === 'simulator') continue;
      if (candidate.utr && existing.utr && candidate.utr === existing.utr) {
        return { duplicate: true, reason: `Duplicate UTR ${candidate.utr}` };
      }

      const ageMs = Math.abs(nowMs - Date.parse(existing.timestamp));
      if (ageMs > 45_000) break; // transactions are stored newest-first

      const sameAmount = Math.abs(Number(existing.amount) - Number(candidate.amount)) < 0.01;
      if (!sameAmount) continue;

      // Cross-app duplicate (e.g. GPay notification + Bank SMS for the same payment)
      if (existing.app !== candidate.app) {
        const existingSender = String(existing.sender || '').toLowerCase().trim();
        if (
          candidateSender === 'customer' ||
          existingSender === 'customer' ||
          existingSender === candidateSender
        ) {
          return { duplicate: true, reason: 'Cross-app duplicate (App + Bank SMS)' };
        }
      }
    }

    return { duplicate: false };
  }

  addTransaction(shopId, data) {
    const shop = this.getShop(shopId);
    if (!shop) throw new Error('Shop not found');

    const tx = {
      id: `tx_${crypto.randomUUID().slice(0, 12)}`,
      amount: Math.round(Number(data.amount) * 100) / 100,
      sender: String(data.sender || 'Customer').trim() || 'Customer',
      app: String(data.app || 'UPI').trim() || 'UPI',
      utr: data.utr ? String(data.utr).trim() : null,
      source: data.source || 'bridge', // 'bridge' | 'simulator' | 'manual'
      verified: data.source === 'bridge',
      rawTitle: data.rawTitle || '',
      rawText: data.rawText || '',
      timestamp: data.timestamp || new Date().toISOString(),
    };

    const dup = this.isDuplicate(shop, { ...tx, skipDedupe: Boolean(data.skipDedupe) });
    if (dup.duplicate) {
      return { duplicate: true, reason: dup.reason, summary: this.getPublicShopInfo(shop) };
    }

    shop.transactions.unshift(tx);
    if (shop.transactions.length > MAX_TRANSACTIONS_PER_SHOP) {
      shop.transactions.length = MAX_TRANSACTIONS_PER_SHOP;
    }

    this._save();
    return {
      duplicate: false,
      transaction: tx,
      summary: this.getPublicShopInfo(shop),
    };
  }

  clearTransactions(shopId) {
    const shop = this.getShop(shopId);
    if (!shop) throw new Error('Shop not found');
    shop.transactions = [];
    this._save();
    return this.getPublicShopInfo(shop);
  }
}

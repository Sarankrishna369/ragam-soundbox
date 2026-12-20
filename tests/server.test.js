import { describe, it, beforeEach, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import WebSocket from 'ws';
import { createApp } from '../src/server.js';

describe('Shop Soundbox Server & WebSocket Sync', () => {
  let tmpDir;
  let instance;
  let baseUrl;
  let wsBaseUrl;

  beforeEach(async () => {
    tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'soundbox-test-'));
    instance = createApp({ dataDir: tmpDir });
    await new Promise((resolve) => {
      instance.server.listen(0, '127.0.0.1', resolve);
    });
    const addr = instance.server.address();
    baseUrl = `http://127.0.0.1:${addr.port}`;
    wsBaseUrl = `ws://127.0.0.1:${addr.port}`;
  });

  afterEach(async () => {
    instance.close();
    await new Promise((resolve) => instance.server.close(resolve));
    fs.rmSync(tmpDir, { recursive: true, force: true });
  });

  it('creates shop, enforces PIN & bridgeKey, dedupes, and broadcasts to multiple phones', async () => {
    // 1. Create shop
    const createRes = await fetch(`${baseUrl}/api/shops`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ name: 'Appa Shop', pin: '4321' }),
    });
    assert.equal(createRes.status, 201);
    const created = await createRes.json();
    const shopId = created.shop.id;
    const bridgeKey = created.bridgeKey;
    assert.ok(shopId.startsWith('SHOP-'));
    assert.ok(bridgeKey.startsWith('sbk_'));

    // 2. Wrong PIN rejected
    const badJoin = await fetch(`${baseUrl}/api/shops/${shopId}/join`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ pin: '0000' }),
    });
    assert.equal(badJoin.status, 401);

    // 3. Connect two WebSocket listener phones
    const connectWs = (name) =>
      new Promise((resolve, reject) => {
        const ws = new WebSocket(
          `${wsBaseUrl}/ws?shopId=${shopId}&pin=4321&deviceName=${encodeURIComponent(name)}`
        );
        const events = [];
        ws.on('message', (raw) => {
          const parsed = JSON.parse(raw.toString());
          events.push(parsed);
          if (parsed.event === 'connected') resolve({ ws, events });
        });
        ws.on('error', reject);
      });

    const phone1 = await connectWs('Counter Phone');
    const phone2 = await connectWs('My Phone');

    // 4. Unauthorized webhook rejected
    const badHook = await fetch(`${baseUrl}/api/shops/${shopId}/webhook`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'x-bridge-key': 'wrong' },
      body: JSON.stringify({ title: 'Google Pay', text: 'Received ₹500 from Test' }),
    });
    assert.equal(badHook.status, 401);

    // 5. Valid webhook records & broadcasts to both phones
    const hookRes = await fetch(`${baseUrl}/api/shops/${shopId}/webhook`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'x-bridge-key': bridgeKey },
      body: JSON.stringify({
        packageName: 'com.google.android.apps.nbu.paisa.user',
        title: 'Google Pay',
        text: 'Received ₹500.00 from RAHUL K',
      }),
    });
    assert.equal(hookRes.status, 201);
    const hookData = await hookRes.json();
    assert.equal(hookData.status, 'recorded');
    assert.equal(hookData.transaction.amount, 500);
    assert.equal(hookData.transaction.verified, true);

    // Wait briefly for WS messages
    await new Promise((r) => setTimeout(r, 60));

    const p1Payment = phone1.events.find((e) => e.event === 'payment_received');
    const p2Payment = phone2.events.find((e) => e.event === 'payment_received');
    assert.ok(p1Payment);
    assert.ok(p2Payment);
    assert.equal(p1Payment.transaction.amount, 500);
    assert.equal(p2Payment.transaction.sender, 'RAHUL K');

    // 6. Duplicate Bank SMS for same payment within 45s is suppressed
    const dupRes = await fetch(`${baseUrl}/api/shops/${shopId}/webhook`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'x-bridge-key': bridgeKey },
      body: JSON.stringify({
        title: 'SBIUPI',
        text: 'A/c credited by Rs 500.00 from RAHUL K Refno 123456789012',
      }),
    });
    assert.equal(dupRes.status, 200);
    const dupData = await dupRes.json();
    assert.equal(dupData.status, 'duplicate');

    // 7. Repeated isTest webhook alerts (Send Test ₹150) are NEVER suppressed
    for (let i = 0; i < 3; i += 1) {
      const testRes = await fetch(`${baseUrl}/api/shops/${shopId}/webhook`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'x-bridge-key': bridgeKey },
        body: JSON.stringify({
          amount: 150,
          sender: 'Rahul Sharma',
          app: 'GPay',
          isTest: true,
        }),
      });
      assert.equal(testRes.status, 201);
      const testData = await testRes.json();
      assert.equal(testData.status, 'recorded');
    }

    phone1.ws.close();
    phone2.ws.close();
  });
});

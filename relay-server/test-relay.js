/**
 * Automated end-to-end verification test for DroidRemote Multi-Device Matrix & Group Sync Server.
 * Simulates 3 Android phones online simultaneously + Web Workbench multi-session group control.
 */

const assert = require('assert');
const http = require('http');
const { WebSocket } = require('ws');
const { server, wss } = require('./server');

function httpGet(url) {
  return new Promise((resolve, reject) => {
    http
      .get(url, (res) => {
        let body = '';
        res.setEncoding('utf8');
        res.on('data', (chunk) => (body += chunk));
        res.on('end', () => resolve({ statusCode: res.statusCode, headers: res.headers, body }));
      })
      .on('error', reject);
  });
}

async function waitForMessage(ws, predicate, timeoutMs = 3000) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      cleanup();
      reject(new Error('Timed out waiting for expected WebSocket message'));
    }, timeoutMs);

    function onMessage(data, isBinary) {
      if (isBinary) {
        if (predicate(data, true)) {
          cleanup();
          resolve({ data, isBinary: true });
        }
      } else {
        const parsed = JSON.parse(data.toString('utf8'));
        if (predicate(parsed, false)) {
          cleanup();
          resolve({ data: parsed, isBinary: false });
        }
      }
    }

    function cleanup() {
      clearTimeout(timer);
      ws.off('message', onMessage);
    }

    ws.on('message', onMessage);
  });
}

async function runTests() {
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const port = server.address().port;
  const httpBase = `http://127.0.0.1:${port}`;
  const wsUrl = `ws://127.0.0.1:${port}`;
  console.log(`Testing Multi-Device Matrix & Group Sync Server on ${httpBase}...`);

  // 1. Static Multi-Device Workbench UI routes
  const indexRes = await httpGet(`${httpBase}/`);
  assert.strictEqual(indexRes.statusCode, 200);
  assert(indexRes.body.includes('DroidRemote 多机同屏与群控工作台'));
  const jsRes = await httpGet(`${httpBase}/app.js`);
  assert.strictEqual(jsRes.statusCode, 200);
  const cssRes = await httpGet(`${httpBase}/style.css`);
  assert.strictEqual(cssRes.statusCode, 200);
  console.log('✓ Multi-Device Workbench static UI routes verified');

  // 2. Register 3 simultaneous Android Host phones with different resolutions
  const phoneSpecs = [
    { deviceId: '100001', pin: '8888', deviceName: 'Xiaomi 14 Pro', screenWidth: 1440, screenHeight: 3200 },
    { deviceId: '100002', pin: '8888', deviceName: 'Vivo X100', screenWidth: 1260, screenHeight: 2800 },
    { deviceId: '100003', pin: '8888', deviceName: 'Pixel 9', screenWidth: 1080, screenHeight: 2400 },
  ];

  const hostSockets = [];
  for (const spec of phoneSpecs) {
    const hWs = new WebSocket(wsUrl);
    await new Promise((r) => hWs.once('open', r));
    const regP = waitForMessage(hWs, (m, bin) => !bin && m.type === 'registered');
    hWs.send(JSON.stringify({ type: 'register_host', ...spec }));
    await regP;
    hostSockets.push(hWs);
  }
  console.log('✓ 3 concurrent Android Host phones registered');

  // 3. Verify /api/hosts lists all 3 phones without leaking PINs
  const hostsApi = await httpGet(`${httpBase}/api/hosts`);
  const hostsData = JSON.parse(hostsApi.body);
  assert.strictEqual(hostsData.hosts.length, 3);
  assert(hostsData.hosts.every((h) => h.pin === undefined));
  console.log('✓ /api/hosts lists all 3 online phones safely');

  // 4. Connect 3 simultaneous Web Workbench controller sessions
  const ctrlSockets = [];
  for (const spec of phoneSpecs) {
    const cWs = new WebSocket(wsUrl);
    await new Promise((r) => cWs.once('open', r));
    const joinP = waitForMessage(cWs, (m, bin) => !bin && m.type === 'session_joined');
    cWs.send(
      JSON.stringify({
        type: 'join_session',
        deviceId: spec.deviceId,
        pin: spec.pin,
        controllerName: 'Web 多机群控台',
      })
    );
    const joined = await joinP;
    assert.strictEqual(joined.data.deviceName, spec.deviceName);
    ctrlSockets.push(cWs);
  }
  console.log('✓ 3 simultaneous Web Workbench sessions paired');

  // 5. Simulate Group Sync broadcast (normalized tap + batch launch_app across all 3 phones)
  const tapPromises = hostSockets.map((hWs) =>
    waitForMessage(hWs, (m, bin) => !bin && m.type === 'touch_tap')
  );
  for (const cWs of ctrlSockets) {
    cWs.send(JSON.stringify({ type: 'touch_tap', x: 0.5, y: 0.82 }));
  }
  const tapResults = await Promise.all(tapPromises);
  assert(tapResults.every((r) => r.data.x === 0.5 && r.data.y === 0.82));

  const launchPromises = hostSockets.map((hWs) =>
    waitForMessage(hWs, (m, bin) => !bin && m.type === 'launch_app')
  );
  for (const cWs of ctrlSockets) {
    cWs.send(JSON.stringify({ type: 'launch_app', packageName: 'com.tencent.mm' }));
  }
  const launchResults = await Promise.all(launchPromises);
  assert(launchResults.every((r) => r.data.packageName === 'com.tencent.mm'));
  console.log('✓ Group Sync tap & batch launch_app across all 3 phones verified');

  // 6. Verify isolated binary frame streaming without room cross-talk
  for (let i = 0; i < phoneSpecs.length; i++) {
    const header = Buffer.alloc(9);
    header.writeUInt8(0x01, 0);
    header.writeUInt32BE(i + 10, 1); // unique seq per phone
    header.writeUInt16BE(phoneSpecs[i].screenWidth, 5);
    header.writeUInt16BE(phoneSpecs[i].screenHeight, 7);
    const pkt = Buffer.concat([header, Buffer.from([0xff, 0xd8, 0xff, 0xd9])]);

    const recvP = waitForMessage(ctrlSockets[i], (_, bin) => bin === true);
    hostSockets[i].send(pkt, { binary: true });
    const recv = await recvP;
    assert.strictEqual(recv.data.readUInt32BE(1), i + 10);
    assert.strictEqual(recv.data.readUInt16BE(5), phoneSpecs[i].screenWidth);
  }
  console.log('✓ Concurrent multi-phone binary frame isolation verified');

  for (const ws of [...hostSockets, ...ctrlSockets]) ws.close();
  wss.close();
  server.close();
  console.log('ALL MULTI-DEVICE MATRIX & GROUP SYNC TESTS PASSED!');
}

runTests().catch((err) => {
  console.error(err);
  process.exit(1);
});

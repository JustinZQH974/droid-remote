/**
 * DroidRemote Cross-Network Signaling, Binary Frame Relay & Web Console Server
 *
 * Responsibilities:
 * 1. Serve Web Remote Assistance Console static UI (/, /style.css, /app.js)
 * 2. Provide safe online host discovery (/api/hosts - without exposing PINs)
 * 3. Host registration with 6-digit deviceId + PIN code
 * 4. Controller (Android App or Web Browser) authentication & session pairing
 * 5. Low-latency JSON command forwarding & binary video frame relay
 */

const fs = require('fs');
const path = require('path');
const http = require('http');
const { WebSocketServer, WebSocket } = require('ws');

const PORT = parseInt(process.env.PORT || '8787', 10);
const MAX_BUFFER_BYTES = 1.5 * 1024 * 1024; // 1.5 MB backpressure threshold
const PUBLIC_DIR = path.join(__dirname, 'public');

// deviceId -> { hostWs, pin, deviceName, screenWidth, screenHeight, onlineAt, controllers: Set<WebSocket> }
const rooms = new Map();

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.ico': 'image/x-icon',
};

const server = http.createServer((req, res) => {
  const reqUrl = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
  const pathname = reqUrl.pathname;

  if (pathname === '/health') {
    res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(
      JSON.stringify({
        status: 'ok',
        onlineHosts: rooms.size,
        timestamp: new Date().toISOString(),
      })
    );
    return;
  }

  if (pathname === '/api/hosts') {
    const list = [];
    for (const [deviceId, room] of rooms.entries()) {
      if (room.hostWs && room.hostWs.readyState === WebSocket.OPEN) {
        list.push({
          deviceId,
          deviceName: room.deviceName,
          screenWidth: room.screenWidth,
          screenHeight: room.screenHeight,
          activeControllers: room.controllers.size,
          onlineAt: room.onlineAt,
        });
      }
    }
    res.writeHead(200, {
      'Content-Type': 'application/json; charset=utf-8',
      'Cache-Control': 'no-store',
    });
    res.end(JSON.stringify({ hosts: list }));
    return;
  }

  // Serve static files from ./public
  const relativePath = pathname === '/' ? 'index.html' : pathname.replace(/^\/+/, '');
  const safePath = path.normalize(path.join(PUBLIC_DIR, relativePath));
  if (!safePath.startsWith(PUBLIC_DIR)) {
    res.writeHead(403, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Forbidden');
    return;
  }

  fs.readFile(safePath, (err, content) => {
    if (err) {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Not Found');
      return;
    }
    const ext = path.extname(safePath).toLowerCase();
    res.writeHead(200, {
      'Content-Type': MIME_TYPES[ext] || 'application/octet-stream',
      'Cache-Control': 'no-cache',
    });
    res.end(content);
  });
});

const wss = new WebSocketServer({
  server,
  maxPayload: 8 * 1024 * 1024,
  perMessageDeflate: false,
});

function sendJson(ws, payload) {
  if (ws && ws.readyState === WebSocket.OPEN) {
    ws.send(JSON.stringify(payload));
  }
}

wss.on('connection', (ws) => {
  ws.isAlive = true;
  ws.role = null; // 'host' | 'controller'
  ws.deviceId = null;

  ws.on('pong', () => {
    ws.isAlive = true;
  });

  ws.on('message', (data, isBinary) => {
    // Fast path: Binary video frame from Host -> all connected Controllers (App or Web)
    if (isBinary) {
      if (ws.role !== 'host' || !ws.deviceId) return;
      const room = rooms.get(ws.deviceId);
      if (!room) return;

      for (const ctrlWs of room.controllers) {
        if (ctrlWs.readyState === WebSocket.OPEN) {
          if (ctrlWs.bufferedAmount < MAX_BUFFER_BYTES) {
            ctrlWs.send(data, { binary: true });
          }
        }
      }
      return;
    }

    // Control path: JSON messages
    let msg;
    try {
      msg = JSON.parse(data.toString('utf8'));
    } catch {
      sendJson(ws, { type: 'error', code: 'BAD_JSON', message: '无效的 JSON 消息' });
      return;
    }

    switch (msg.type) {
      case 'ping': {
        sendJson(ws, { type: 'pong', ts: msg.ts || Date.now() });
        break;
      }

      case 'register_host': {
        const deviceId = String(msg.deviceId || '').trim();
        const pin = String(msg.pin || '').trim();
        if (!deviceId || !pin) {
          sendJson(ws, {
            type: 'error',
            code: 'INVALID_PARAMS',
            message: '设备码和连接密码不能为空',
          });
          return;
        }

        const existing = rooms.get(deviceId);
        if (existing && existing.hostWs !== ws) {
          try {
            existing.hostWs.close(4001, 'Replaced by new host connection');
          } catch {}
        }

        ws.role = 'host';
        ws.deviceId = deviceId;

        const controllers = existing ? existing.controllers : new Set();
        rooms.set(deviceId, {
          hostWs: ws,
          pin,
          deviceName: msg.deviceName || 'Android 被控手机',
          screenWidth: msg.screenWidth || 1080,
          screenHeight: msg.screenHeight || 2400,
          onlineAt: new Date().toISOString(),
          controllers,
        });

        console.log(`[Host Online] deviceId=${deviceId} (${msg.deviceName || 'Android'})`);
        sendJson(ws, { type: 'registered', deviceId });
        break;
      }

      case 'join_session': {
        const deviceId = String(msg.deviceId || '').trim();
        const pin = String(msg.pin || '').trim();
        const room = rooms.get(deviceId);

        if (!room || !room.hostWs || room.hostWs.readyState !== WebSocket.OPEN) {
          sendJson(ws, {
            type: 'error',
            code: 'HOST_OFFLINE',
            message: '目标被控手机不在线，请确认设备码正确且对方已开启共享',
          });
          return;
        }

        if (room.pin !== pin) {
          sendJson(ws, {
            type: 'error',
            code: 'AUTH_FAILED',
            message: '连接密码错误',
          });
          return;
        }

        ws.role = 'controller';
        ws.deviceId = deviceId;
        ws.controllerName = msg.controllerName || '控制端';
        room.controllers.add(ws);

        console.log(`[Controller Joined] ${ws.controllerName} -> deviceId=${deviceId}`);

        sendJson(ws, {
          type: 'session_joined',
          deviceId,
          deviceName: room.deviceName,
          screenWidth: room.screenWidth,
          screenHeight: room.screenHeight,
        });

        sendJson(room.hostWs, {
          type: 'controller_connected',
          controllerName: ws.controllerName,
          activeControllers: room.controllers.size,
        });
        break;
      }

      default: {
        if (!ws.deviceId) return;
        const room = rooms.get(ws.deviceId);
        if (!room) return;

        if (ws.role === 'controller') {
          sendJson(room.hostWs, msg);
        } else if (ws.role === 'host') {
          if (msg.type === 'screen_info') {
            room.screenWidth = msg.screenWidth || room.screenWidth;
            room.screenHeight = msg.screenHeight || room.screenHeight;
          }
          for (const ctrlWs of room.controllers) {
            sendJson(ctrlWs, msg);
          }
        }
        break;
      }
    }
  });

  ws.on('close', () => {
    if (!ws.deviceId) return;
    const room = rooms.get(ws.deviceId);
    if (!room) return;

    if (ws.role === 'host' && room.hostWs === ws) {
      console.log(`[Host Offline] deviceId=${ws.deviceId}`);
      for (const ctrlWs of room.controllers) {
        sendJson(ctrlWs, {
          type: 'host_disconnected',
          message: '被控端已断开连接',
        });
      }
      rooms.delete(ws.deviceId);
    } else if (ws.role === 'controller') {
      room.controllers.delete(ws);
      console.log(`[Controller Left] deviceId=${ws.deviceId}, remaining=${room.controllers.size}`);
      sendJson(room.hostWs, {
        type: 'controller_disconnected',
        controllerName: ws.controllerName || '控制端',
        activeControllers: room.controllers.size,
      });
    }
  });
});

const heartbeatTimer = setInterval(() => {
  for (const ws of wss.clients) {
    if (ws.isAlive === false) {
      ws.terminate();
      continue;
    }
    ws.isAlive = false;
    ws.ping();
  }
}, 25000).unref();

wss.on('close', () => clearInterval(heartbeatTimer));

if (require.main === module) {
  server.listen(PORT, '0.0.0.0', () => {
    console.log(`DroidRemote Relay & Web Console listening on http://0.0.0.0:${PORT}`);
  });
}

module.exports = { server, wss };

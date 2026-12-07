'use strict';

const crypto = require('node:crypto');
const http = require('node:http');
const { WebSocket, WebSocketServer } = require('ws');

const DEFAULT_PORT = Number(process.env.PORT) || 8080;
const DEFAULT_HEARTBEAT_MS = 25_000;
const DEFAULT_ROOM_TTL_MS = 2 * 60 * 60 * 1000;
const MAX_PAYLOAD_BYTES = 64 * 1024;
const ROOM_CODE_REGEX = /^\d{6}$/;

function sendJson(ws, payload) {
  if (ws && ws.readyState === WebSocket.OPEN) {
    ws.send(JSON.stringify(payload));
  }
}

function sendError(ws, message) {
  sendJson(ws, { type: 'ERROR', message });
}

function generateUniqueRoomCode(rooms) {
  for (let attempt = 0; attempt < 100; attempt += 1) {
    const code = crypto.randomInt(100_000, 1_000_000).toString();
    if (!rooms.has(code)) {
      return code;
    }
  }
  throw new Error('Unable to allocate unique room code');
}

/**
 * Creates the SetuCare HTTP + WebSocket signaling server.
 * Compatible with Android `SignalingClient.kt` JSON protocol and Render `/health` checks.
 */
function createSignalingServer(options = {}) {
  const heartbeatIntervalMs =
    options.heartbeatIntervalMs !== undefined ? options.heartbeatIntervalMs : DEFAULT_HEARTBEAT_MS;
  const roomTtlMs = options.roomTtlMs !== undefined ? options.roomTtlMs : DEFAULT_ROOM_TTL_MS;

  /** @type {Map<string, { code: string, helper: WebSocket, parent: WebSocket | null, createdAt: number }>} */
  const rooms = new Map();
  /** @type {Map<WebSocket, { roomCode: string, role: 'helper' | 'parent' }>} */
  const clientMeta = new Map();

  const server = http.createServer((req, res) => {
    const urlPath = (req.url || '/').split('?')[0];
    if (req.method === 'GET' && (urlPath === '/health' || urlPath === '/')) {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(
        JSON.stringify({
          status: 'ok',
          rooms: rooms.size,
          uptimeSeconds: Math.floor(process.uptime())
        })
      );
      return;
    }

    res.writeHead(404, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ error: 'Not found' }));
  });

  const wss = new WebSocketServer({
    server,
    maxPayload: MAX_PAYLOAD_BYTES
  });

  function leaveCurrentRoom(ws) {
    const info = clientMeta.get(ws);
    if (!info) return;
    clientMeta.delete(ws);

    const room = rooms.get(info.roomCode);
    if (!room) return;
    rooms.delete(info.roomCode);

    const peer = info.role === 'helper' ? room.parent : room.helper;
    if (peer) {
      clientMeta.delete(peer);
      sendJson(peer, { type: 'PEER_DISCONNECTED' });
    }
  }

  function handleCreateRoom(ws) {
    leaveCurrentRoom(ws);
    const roomCode = generateUniqueRoomCode(rooms);
    rooms.set(roomCode, {
      code: roomCode,
      helper: ws,
      parent: null,
      createdAt: Date.now()
    });
    clientMeta.set(ws, { roomCode, role: 'helper' });
    sendJson(ws, { type: 'ROOM_CREATED', roomCode });
  }

  function handleJoinRoom(ws, msg) {
    const rawCode = typeof msg.roomCode === 'string' ? msg.roomCode.trim() : '';
    if (!ROOM_CODE_REGEX.test(rawCode)) {
      sendError(ws, 'Invalid room code. Please enter a 6-digit code.');
      return;
    }

    const room = rooms.get(rawCode);
    if (!room || room.helper.readyState !== WebSocket.OPEN) {
      if (room) rooms.delete(rawCode);
      sendError(ws, 'Room not found. Please check the 6-digit code and try again.');
      return;
    }

    if (room.helper === ws || (room.parent && room.parent.readyState === WebSocket.OPEN)) {
      sendError(ws, 'This help room is already full.');
      return;
    }

    leaveCurrentRoom(ws);
    room.parent = ws;
    clientMeta.set(ws, { roomCode: rawCode, role: 'parent' });

    sendJson(ws, { type: 'ROOM_JOINED', roomCode: rawCode });
    sendJson(room.helper, { type: 'PEER_JOINED', roomCode: rawCode });
  }

  function relayToPeer(ws, buildPayload) {
    const info = clientMeta.get(ws);
    if (!info) {
      sendError(ws, 'Join or create a room before sending signaling messages.');
      return;
    }

    const room = rooms.get(info.roomCode);
    if (!room) {
      clientMeta.delete(ws);
      sendError(ws, 'Help room is no longer active.');
      return;
    }

    const peer = info.role === 'helper' ? room.parent : room.helper;
    if (!peer || peer.readyState !== WebSocket.OPEN) {
      sendError(ws, 'The other participant is not connected.');
      return;
    }

    sendJson(peer, buildPayload());
  }

  function handleMessage(ws, rawData) {
    let msg;
    try {
      msg = JSON.parse(rawData.toString('utf8'));
    } catch {
      sendError(ws, 'Invalid JSON payload.');
      return;
    }

    if (!msg || typeof msg.type !== 'string') {
      sendError(ws, 'Missing signaling message type.');
      return;
    }

    switch (msg.type) {
      case 'CREATE_ROOM':
        handleCreateRoom(ws);
        break;

      case 'JOIN_ROOM':
        handleJoinRoom(ws, msg);
        break;

      case 'OFFER':
        if (typeof msg.sdp !== 'string' || msg.sdp.length === 0) {
          sendError(ws, 'Missing SDP offer.');
          return;
        }
        relayToPeer(ws, () => ({ type: 'OFFER', sdp: msg.sdp }));
        break;

      case 'ANSWER':
        if (typeof msg.sdp !== 'string' || msg.sdp.length === 0) {
          sendError(ws, 'Missing SDP answer.');
          return;
        }
        relayToPeer(ws, () => ({ type: 'ANSWER', sdp: msg.sdp }));
        break;

      case 'ICE_CANDIDATE':
        if (typeof msg.candidate !== 'string' || msg.candidate.length === 0) {
          sendError(ws, 'Missing ICE candidate.');
          return;
        }
        relayToPeer(ws, () => ({
          type: 'ICE_CANDIDATE',
          sdpMid: typeof msg.sdpMid === 'string' ? msg.sdpMid : '',
          sdpMLineIndex: Number.isInteger(msg.sdpMLineIndex) ? msg.sdpMLineIndex : 0,
          candidate: msg.candidate
        }));
        break;

      default:
        sendError(ws, `Unsupported signaling message type: ${msg.type}`);
        break;
    }
  }

  wss.on('connection', (ws) => {
    ws.isAlive = true;
    ws.on('pong', () => {
      ws.isAlive = true;
    });

    ws.on('message', (data, isBinary) => {
      if (isBinary) {
        sendError(ws, 'Binary signaling messages are not supported.');
        return;
      }
      handleMessage(ws, data);
    });

    ws.on('close', () => {
      leaveCurrentRoom(ws);
    });

    ws.on('error', (err) => {
      console.error('[Signaling] WebSocket error:', err.message);
      leaveCurrentRoom(ws);
    });
  });

  let heartbeatTimer = null;
  if (heartbeatIntervalMs > 0) {
    heartbeatTimer = setInterval(() => {
      const now = Date.now();
      for (const [code, room] of rooms.entries()) {
        if (now - room.createdAt > roomTtlMs && !room.parent) {
          rooms.delete(code);
          if (room.helper.readyState === WebSocket.OPEN) {
            clientMeta.delete(room.helper);
            sendError(room.helper, 'Room expired due to inactivity. Please create a new code.');
            room.helper.close(1000, 'Room expired');
          }
        }
      }

      for (const client of wss.clients) {
        if (client.isAlive === false) {
          client.terminate();
          continue;
        }
        client.isAlive = false;
        client.ping();
      }
    }, heartbeatIntervalMs);
    heartbeatTimer.unref();
  }

  async function close() {
    if (heartbeatTimer) {
      clearInterval(heartbeatTimer);
      heartbeatTimer = null;
    }
    for (const client of wss.clients) {
      client.terminate();
    }
    await new Promise((resolve) => wss.close(resolve));
    await new Promise((resolve) => server.close(resolve));
  }

  return { server, wss, rooms, close };
}

if (require.main === module) {
  const { server, close } = createSignalingServer();

  server.listen(DEFAULT_PORT, '0.0.0.0', () => {
    console.log(`[SetuCare Signaling] Listening on port ${DEFAULT_PORT}`);
  });

  const shutdown = () => {
    close().finally(() => process.exit(0));
  };
  process.on('SIGINT', shutdown);
  process.on('SIGTERM', shutdown);
}

module.exports = { createSignalingServer };

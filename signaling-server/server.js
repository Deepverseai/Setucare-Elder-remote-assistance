'use strict';

const crypto = require('node:crypto');
const http = require('node:http');
const { WebSocket, WebSocketServer } = require('ws');

const DEFAULT_PORT = Number(process.env.PORT) || 8080;
const DEFAULT_HEARTBEAT_MS = 25_000;
const DEFAULT_ROOM_TTL_MS = 2 * 60 * 60 * 1000;
const DEFAULT_DISCONNECT_GRACE_MS = 15_000;
const DEFAULT_MAX_PENDING_RELAYS = 32;
const MAX_PAYLOAD_BYTES = 64 * 1024;
const ROOM_CODE_REGEX = /^\d{6}$/;

function extractClientId(msg) {
  if (!msg || typeof msg.clientId !== 'string') return null;
  const trimmed = msg.clientId.trim();
  return trimmed.length > 0 && trimmed.length <= 128 ? trimmed : null;
}

function otherRole(role) {
  return role === 'helper' ? 'parent' : 'helper';
}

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
  const disconnectGraceMs =
    options.disconnectGraceMs !== undefined ? options.disconnectGraceMs : DEFAULT_DISCONNECT_GRACE_MS;
  const maxPendingRelays =
    options.maxPendingRelays !== undefined ? options.maxPendingRelays : DEFAULT_MAX_PENDING_RELAYS;

  /**
   * @type {Map<string, {
   *   code: string,
   *   helper: WebSocket | null,
   *   parent: WebSocket | null,
   *   clientIds: { helper: string | null, parent: string | null },
   *   graceTimers: { helper: NodeJS.Timeout | null, parent: NodeJS.Timeout | null },
   *   pending: { helper: object[], parent: object[] },
   *   createdAt: number
   * }>}
   */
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

  function clearRoomTimers(room) {
    for (const role of ['helper', 'parent']) {
      if (room.graceTimers[role]) {
        clearTimeout(room.graceTimers[role]);
        room.graceTimers[role] = null;
      }
    }
  }

  function destroyRoom(roomCode, notifyRemainingPeer = true) {
    const room = rooms.get(roomCode);
    if (!room) return;
    clearRoomTimers(room);
    rooms.delete(roomCode);

    for (const role of ['helper', 'parent']) {
      const peer = room[role];
      room[role] = null;
      if (peer) {
        clientMeta.delete(peer);
        if (notifyRemainingPeer) {
          sendJson(peer, { type: 'PEER_DISCONNECTED' });
        }
      }
    }
  }

  function forceLeaveRoom(ws) {
    const info = clientMeta.get(ws);
    if (!info) return;
    clientMeta.delete(ws);

    const room = rooms.get(info.roomCode);
    if (!room) return;
    if (room[info.role] === ws) {
      room[info.role] = null;
      destroyRoom(info.roomCode, true);
    }
  }

  function handleUnexpectedDisconnect(ws) {
    const info = clientMeta.get(ws);
    if (!info) return;
    clientMeta.delete(ws);

    const room = rooms.get(info.roomCode);
    if (!room || room[info.role] !== ws) return;

    room[info.role] = null;
    const clientId = room.clientIds[info.role];
    if (!clientId || disconnectGraceMs <= 0) {
      destroyRoom(info.roomCode, true);
      return;
    }

    const peerRole = otherRole(info.role);
    const peer = room[peerRole];
    if (peer && peer.readyState === WebSocket.OPEN) {
      sendJson(peer, { type: 'PEER_RECONNECTING' });
    }

    if (room.graceTimers[info.role]) {
      clearTimeout(room.graceTimers[info.role]);
    }
    room.graceTimers[info.role] = setTimeout(() => {
      room.graceTimers[info.role] = null;
      if (rooms.get(info.roomCode) === room && room[info.role] === null) {
        destroyRoom(info.roomCode, true);
      }
    }, disconnectGraceMs);
    room.graceTimers[info.role].unref();
  }

  function deliverOrQueue(room, targetRole, payload) {
    const target = room[targetRole];
    if (target && target.readyState === WebSocket.OPEN) {
      sendJson(target, payload);
      return true;
    }
    if (room.graceTimers[targetRole] !== null) {
      const queue = room.pending[targetRole];
      if (queue.length >= maxPendingRelays) {
        queue.shift();
      }
      queue.push(payload);
      return true;
    }
    return false;
  }

  function handleCreateRoom(ws, msg) {
    forceLeaveRoom(ws);
    const roomCode = generateUniqueRoomCode(rooms);
    const clientId = extractClientId(msg);
    rooms.set(roomCode, {
      code: roomCode,
      helper: ws,
      parent: null,
      clientIds: { helper: clientId, parent: null },
      graceTimers: { helper: null, parent: null },
      pending: { helper: [], parent: [] },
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
    const helperAlive = Boolean(
      room &&
        ((room.helper && room.helper.readyState === WebSocket.OPEN) ||
          room.graceTimers.helper !== null)
    );
    if (!room || !helperAlive) {
      if (room) destroyRoom(rawCode, false);
      sendError(ws, 'Room not found. Please check the 6-digit code and try again.');
      return;
    }

    const parentOccupied = Boolean(
      (room.parent && room.parent.readyState === WebSocket.OPEN) || room.graceTimers.parent !== null
    );
    if (room.helper === ws || parentOccupied) {
      sendError(ws, 'This help room is already full.');
      return;
    }

    forceLeaveRoom(ws);
    room.parent = ws;
    room.clientIds.parent = extractClientId(msg);
    clientMeta.set(ws, { roomCode: rawCode, role: 'parent' });

    sendJson(ws, { type: 'ROOM_JOINED', roomCode: rawCode });
    deliverOrQueue(room, 'helper', { type: 'PEER_JOINED', roomCode: rawCode });
  }

  function handleRejoinRoom(ws, msg) {
    const rawCode = typeof msg.roomCode === 'string' ? msg.roomCode.trim() : '';
    const role = msg.role === 'helper' || msg.role === 'parent' ? msg.role : null;
    const clientId = extractClientId(msg);
    if (!ROOM_CODE_REGEX.test(rawCode) || !role || !clientId) {
      sendError(ws, 'Invalid rejoin request.');
      return;
    }

    const room = rooms.get(rawCode);
    if (!room || room.clientIds[role] !== clientId) {
      sendError(ws, 'Help room expired or could not be rejoined.');
      return;
    }

    const existingInfo = clientMeta.get(ws);
    if (existingInfo && existingInfo.roomCode !== rawCode) {
      forceLeaveRoom(ws);
    }

    if (room.graceTimers[role]) {
      clearTimeout(room.graceTimers[role]);
      room.graceTimers[role] = null;
    }

    const previousSocket = room[role];
    room[role] = ws;
    clientMeta.set(ws, { roomCode: rawCode, role });
    if (previousSocket && previousSocket !== ws) {
      clientMeta.delete(previousSocket);
      try {
        previousSocket.close(1000, 'Replaced by rejoined connection');
      } catch {
        // Ignore stale close failures
      }
    }

    const peerRole = otherRole(role);
    const peer = room[peerRole];
    const peerConnected = Boolean(peer && peer.readyState === WebSocket.OPEN);

    sendJson(ws, { type: 'ROOM_REJOINED', roomCode: rawCode, peerConnected });
    const queued = room.pending[role].splice(0);
    for (const payload of queued) {
      sendJson(ws, payload);
    }
    if (peerConnected) {
      sendJson(peer, { type: 'PEER_RECONNECTED', roomCode: rawCode });
    }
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

    const peerRole = otherRole(info.role);
    const delivered = deliverOrQueue(room, peerRole, buildPayload());
    if (!delivered) {
      sendError(ws, 'The other participant is not connected.');
    }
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
        handleCreateRoom(ws, msg);
        break;

      case 'JOIN_ROOM':
        handleJoinRoom(ws, msg);
        break;

      case 'REJOIN_ROOM':
        handleRejoinRoom(ws, msg);
        break;

      case 'LEAVE_ROOM':
        forceLeaveRoom(ws);
        break;

      case 'ICE_RESTART_REQUEST':
        relayToPeer(ws, () => ({ type: 'ICE_RESTART_REQUEST' }));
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
      handleUnexpectedDisconnect(ws);
    });

    ws.on('error', (err) => {
      console.error('[Signaling] WebSocket error:', err.message);
      handleUnexpectedDisconnect(ws);
    });
  });

  let heartbeatTimer = null;
  if (heartbeatIntervalMs > 0) {
    heartbeatTimer = setInterval(() => {
      const now = Date.now();
      for (const [code, room] of rooms.entries()) {
        if (now - room.createdAt > roomTtlMs && !room.parent && !room.graceTimers.parent) {
          const helper = room.helper;
          destroyRoom(code, false);
          if (helper && helper.readyState === WebSocket.OPEN) {
            sendError(helper, 'Room expired due to inactivity. Please create a new code.');
            helper.close(1000, 'Room expired');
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
    for (const room of rooms.values()) {
      clearRoomTimers(room);
    }
    rooms.clear();
    clientMeta.clear();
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

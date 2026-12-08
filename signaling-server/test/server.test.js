'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const WebSocket = require('ws');

const { createSignalingServer } = require('../server');

async function startTestServer(options = {}) {
  const instance = createSignalingServer({ heartbeatIntervalMs: 0, ...options });
  await new Promise((resolve) => instance.server.listen(0, '127.0.0.1', resolve));
  const address = instance.server.address();
  const baseUrl = `http://127.0.0.1:${address.port}`;
  const wsUrl = `ws://127.0.0.1:${address.port}`;
  return { ...instance, baseUrl, wsUrl };
}

function httpGet(url) {
  return new Promise((resolve, reject) => {
    http.get(url, (res) => {
      let body = '';
      res.setEncoding('utf8');
      res.on('data', (chunk) => {
        body += chunk;
      });
      res.on('end', () => {
        resolve({ statusCode: res.statusCode, body });
      });
    }).on('error', reject);
  });
}

function connectClient(wsUrl) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(wsUrl);
    const queue = [];
    const waiters = [];

    ws.on('message', (raw) => {
      const parsed = JSON.parse(raw.toString('utf8'));
      if (waiters.length > 0) {
        const waiter = waiters.shift();
        waiter.resolve(parsed);
      } else {
        queue.push(parsed);
      }
    });

    ws.nextMessage = (timeoutMs = 2000) => {
      if (queue.length > 0) {
        return Promise.resolve(queue.shift());
      }
      return new Promise((res, rej) => {
        const timer = setTimeout(() => {
          const idx = waiters.indexOf(entry);
          if (idx !== -1) waiters.splice(idx, 1);
          rej(new Error('Timed out waiting for WebSocket message'));
        }, timeoutMs);
        const entry = {
          resolve: (msg) => {
            clearTimeout(timer);
            res(msg);
          }
        };
        waiters.push(entry);
      });
    };

    ws.sendJson = (payload) => ws.send(JSON.stringify(payload));

    ws.once('open', () => resolve(ws));
    ws.once('error', reject);
  });
}

async function closeClient(ws) {
  if (!ws || ws.readyState === WebSocket.CLOSED) return;
  await new Promise((resolve) => {
    ws.once('close', resolve);
    ws.close();
  });
}

test('GET /health returns 200 ok with active room count', async (t) => {
  const srv = await startTestServer();
  t.after(() => srv.close());

  const res = await httpGet(`${srv.baseUrl}/health`);
  assert.equal(res.statusCode, 200);
  const json = JSON.parse(res.body);
  assert.equal(json.status, 'ok');
  assert.equal(json.rooms, 0);
});

test('CREATE_ROOM returns ROOM_CREATED with 6-digit numeric roomCode', async (t) => {
  const srv = await startTestServer();
  t.after(() => srv.close());

  const helper = await connectClient(srv.wsUrl);
  t.after(() => closeClient(helper));

  helper.sendJson({ type: 'CREATE_ROOM' });
  const msg = await helper.nextMessage();

  assert.equal(msg.type, 'ROOM_CREATED');
  assert.match(msg.roomCode, /^\d{6}$/);
});

test('JOIN_ROOM pairs Parent and Helper and emits ROOM_JOINED and PEER_JOINED', async (t) => {
  const srv = await startTestServer();
  t.after(() => srv.close());

  const helper = await connectClient(srv.wsUrl);
  const parent = await connectClient(srv.wsUrl);
  t.after(async () => {
    await closeClient(helper);
    await closeClient(parent);
  });

  helper.sendJson({ type: 'CREATE_ROOM' });
  const created = await helper.nextMessage();

  parent.sendJson({ type: 'JOIN_ROOM', roomCode: created.roomCode });
  const parentMsg = await parent.nextMessage();
  const helperMsg = await helper.nextMessage();

  assert.deepEqual(parentMsg, { type: 'ROOM_JOINED', roomCode: created.roomCode });
  assert.deepEqual(helperMsg, { type: 'PEER_JOINED', roomCode: created.roomCode });
});

test('JOIN_ROOM rejects missing or invalid room codes with ERROR', async (t) => {
  const srv = await startTestServer();
  t.after(() => srv.close());

  const parent = await connectClient(srv.wsUrl);
  t.after(() => closeClient(parent));

  parent.sendJson({ type: 'JOIN_ROOM', roomCode: 'abc' });
  const invalidErr = await parent.nextMessage();
  assert.equal(invalidErr.type, 'ERROR');

  parent.sendJson({ type: 'JOIN_ROOM', roomCode: '999999' });
  const missingErr = await parent.nextMessage();
  assert.equal(missingErr.type, 'ERROR');
});

test('JOIN_ROOM rejects a third participant when room already has 2 peers', async (t) => {
  const srv = await startTestServer();
  t.after(() => srv.close());

  const helper = await connectClient(srv.wsUrl);
  const parent = await connectClient(srv.wsUrl);
  const intruder = await connectClient(srv.wsUrl);
  t.after(async () => {
    await closeClient(helper);
    await closeClient(parent);
    await closeClient(intruder);
  });

  helper.sendJson({ type: 'CREATE_ROOM' });
  const { roomCode } = await helper.nextMessage();

  parent.sendJson({ type: 'JOIN_ROOM', roomCode });
  await parent.nextMessage();
  await helper.nextMessage();

  intruder.sendJson({ type: 'JOIN_ROOM', roomCode });
  const err = await intruder.nextMessage();
  assert.equal(err.type, 'ERROR');
});

test('OFFER, ANSWER, and ICE_CANDIDATE relay only to the paired peer', async (t) => {
  const srv = await startTestServer();
  t.after(() => srv.close());

  const helper = await connectClient(srv.wsUrl);
  const parent = await connectClient(srv.wsUrl);
  t.after(async () => {
    await closeClient(helper);
    await closeClient(parent);
  });

  helper.sendJson({ type: 'CREATE_ROOM' });
  const { roomCode } = await helper.nextMessage();

  parent.sendJson({ type: 'JOIN_ROOM', roomCode });
  await parent.nextMessage();
  await helper.nextMessage();

  helper.sendJson({ type: 'OFFER', sdp: 'v=0 offer-sdp' });
  const forwardedOffer = await parent.nextMessage();
  assert.deepEqual(forwardedOffer, { type: 'OFFER', sdp: 'v=0 offer-sdp' });

  parent.sendJson({ type: 'ANSWER', sdp: 'v=0 answer-sdp' });
  const forwardedAnswer = await helper.nextMessage();
  assert.deepEqual(forwardedAnswer, { type: 'ANSWER', sdp: 'v=0 answer-sdp' });

  helper.sendJson({
    type: 'ICE_CANDIDATE',
    sdpMid: '0',
    sdpMLineIndex: 1,
    candidate: 'candidate:1 1 UDP 2122260223 192.0.2.1 54321 typ host'
  });
  const forwardedIce = await parent.nextMessage();
  assert.deepEqual(forwardedIce, {
    type: 'ICE_CANDIDATE',
    sdpMid: '0',
    sdpMLineIndex: 1,
    candidate: 'candidate:1 1 UDP 2122260223 192.0.2.1 54321 typ host'
  });
});

test('closing one peer notifies the other with PEER_DISCONNECTED and cleans up room', async (t) => {
  const srv = await startTestServer();
  t.after(() => srv.close());

  const helper = await connectClient(srv.wsUrl);
  const parent = await connectClient(srv.wsUrl);
  t.after(() => closeClient(helper));

  helper.sendJson({ type: 'CREATE_ROOM' });
  const { roomCode } = await helper.nextMessage();

  parent.sendJson({ type: 'JOIN_ROOM', roomCode });
  await parent.nextMessage();
  await helper.nextMessage();

  await closeClient(parent);
  const disconnectNotice = await helper.nextMessage();
  assert.deepEqual(disconnectNotice, { type: 'PEER_DISCONNECTED' });

  const health = await httpGet(`${srv.baseUrl}/health`);
  assert.equal(JSON.parse(health.body).rooms, 0);
});

test('malformed JSON and unknown message types return ERROR without crashing', async (t) => {
  const srv = await startTestServer();
  t.after(() => srv.close());

  const client = await connectClient(srv.wsUrl);
  t.after(() => closeClient(client));

  client.send('{not-valid-json');
  const parseErr = await client.nextMessage();
  assert.equal(parseErr.type, 'ERROR');

  client.sendJson({ type: 'UNKNOWN_EVENT' });
  const unknownErr = await client.nextMessage();
  assert.equal(unknownErr.type, 'ERROR');
});

test('LEAVE_ROOM notifies paired peer with PEER_DISCONNECTED immediately even with clientId', async (t) => {
  const srv = await startTestServer({ disconnectGraceMs: 5000 });
  t.after(() => srv.close());

  const helper = await connectClient(srv.wsUrl);
  const parent = await connectClient(srv.wsUrl);
  t.after(async () => {
    await closeClient(helper);
    await closeClient(parent);
  });

  helper.sendJson({ type: 'CREATE_ROOM', clientId: 'helper-1' });
  const { roomCode } = await helper.nextMessage();

  parent.sendJson({ type: 'JOIN_ROOM', roomCode, clientId: 'parent-1' });
  await parent.nextMessage();
  await helper.nextMessage();

  parent.sendJson({ type: 'LEAVE_ROOM' });
  const notice = await helper.nextMessage(500);
  assert.deepEqual(notice, { type: 'PEER_DISCONNECTED' });

  const health = await httpGet(`${srv.baseUrl}/health`);
  assert.equal(JSON.parse(health.body).rooms, 0);
});

test('unexpected disconnect with clientId holds room during grace period, buffers relays, and resumes on REJOIN_ROOM', async (t) => {
  const srv = await startTestServer({ disconnectGraceMs: 1000 });
  t.after(() => srv.close());

  const helper = await connectClient(srv.wsUrl);
  const parent = await connectClient(srv.wsUrl);
  let parentRejoined = null;
  t.after(async () => {
    await closeClient(helper);
    await closeClient(parent);
    await closeClient(parentRejoined);
  });

  helper.sendJson({ type: 'CREATE_ROOM', clientId: 'helper-1' });
  const { roomCode } = await helper.nextMessage();

  parent.sendJson({ type: 'JOIN_ROOM', roomCode, clientId: 'parent-1' });
  await parent.nextMessage();
  await helper.nextMessage();

  // Unexpected socket drop without LEAVE_ROOM
  await closeClient(parent);
  const reconnectingNotice = await helper.nextMessage();
  assert.deepEqual(reconnectingNotice, { type: 'PEER_RECONNECTING' });

  // Relays sent while parent is in grace period should buffer instead of returning ERROR
  helper.sendJson({ type: 'OFFER', sdp: 'v=0 buffered-offer' });
  helper.sendJson({
    type: 'ICE_CANDIDATE',
    sdpMid: '0',
    sdpMLineIndex: 0,
    candidate: 'candidate:1 1 UDP 1 192.0.2.2 1234 typ host'
  });

  parentRejoined = await connectClient(srv.wsUrl);
  parentRejoined.sendJson({
    type: 'REJOIN_ROOM',
    roomCode,
    role: 'parent',
    clientId: 'parent-1'
  });

  const rejoined = await parentRejoined.nextMessage();
  assert.deepEqual(rejoined, { type: 'ROOM_REJOINED', roomCode, peerConnected: true });

  const flushedOffer = await parentRejoined.nextMessage();
  assert.deepEqual(flushedOffer, { type: 'OFFER', sdp: 'v=0 buffered-offer' });

  const flushedIce = await parentRejoined.nextMessage();
  assert.deepEqual(flushedIce, {
    type: 'ICE_CANDIDATE',
    sdpMid: '0',
    sdpMLineIndex: 0,
    candidate: 'candidate:1 1 UDP 1 192.0.2.2 1234 typ host'
  });

  const peerReconnected = await helper.nextMessage();
  assert.deepEqual(peerReconnected, { type: 'PEER_RECONNECTED', roomCode });
});

test('lone helper with clientId retains 6-digit room across grace window and resumes on REJOIN_ROOM', async (t) => {
  const srv = await startTestServer({ disconnectGraceMs: 1000 });
  t.after(() => srv.close());

  const helper = await connectClient(srv.wsUrl);
  let helperRejoined = null;
  let parent = null;
  t.after(async () => {
    await closeClient(helper);
    await closeClient(helperRejoined);
    await closeClient(parent);
  });

  helper.sendJson({ type: 'CREATE_ROOM', clientId: 'helper-solo' });
  const { roomCode } = await helper.nextMessage();

  await closeClient(helper);

  helperRejoined = await connectClient(srv.wsUrl);
  helperRejoined.sendJson({
    type: 'REJOIN_ROOM',
    roomCode,
    role: 'helper',
    clientId: 'helper-solo'
  });
  const rejoined = await helperRejoined.nextMessage();
  assert.deepEqual(rejoined, { type: 'ROOM_REJOINED', roomCode, peerConnected: false });

  parent = await connectClient(srv.wsUrl);
  parent.sendJson({ type: 'JOIN_ROOM', roomCode, clientId: 'parent-new' });
  assert.deepEqual(await parent.nextMessage(), { type: 'ROOM_JOINED', roomCode });
  assert.deepEqual(await helperRejoined.nextMessage(), { type: 'PEER_JOINED', roomCode });
});

test('expired grace period emits PEER_DISCONNECTED and deletes room', async (t) => {
  const srv = await startTestServer({ disconnectGraceMs: 120 });
  t.after(() => srv.close());

  const helper = await connectClient(srv.wsUrl);
  const parent = await connectClient(srv.wsUrl);
  t.after(async () => {
    await closeClient(helper);
    await closeClient(parent);
  });

  helper.sendJson({ type: 'CREATE_ROOM', clientId: 'helper-exp' });
  const { roomCode } = await helper.nextMessage();

  parent.sendJson({ type: 'JOIN_ROOM', roomCode, clientId: 'parent-exp' });
  await parent.nextMessage();
  await helper.nextMessage();

  await closeClient(parent);
  assert.deepEqual(await helper.nextMessage(), { type: 'PEER_RECONNECTING' });
  assert.deepEqual(await helper.nextMessage(1000), { type: 'PEER_DISCONNECTED' });

  const health = await httpGet(`${srv.baseUrl}/health`);
  assert.equal(JSON.parse(health.body).rooms, 0);
});

test('REJOIN_ROOM rejects mismatched clientId without disturbing active room', async (t) => {
  const srv = await startTestServer({ disconnectGraceMs: 1000 });
  t.after(() => srv.close());

  const helper = await connectClient(srv.wsUrl);
  const parent = await connectClient(srv.wsUrl);
  const intruder = await connectClient(srv.wsUrl);
  t.after(async () => {
    await closeClient(helper);
    await closeClient(parent);
    await closeClient(intruder);
  });

  helper.sendJson({ type: 'CREATE_ROOM', clientId: 'helper-auth' });
  const { roomCode } = await helper.nextMessage();

  parent.sendJson({ type: 'JOIN_ROOM', roomCode, clientId: 'parent-auth' });
  await parent.nextMessage();
  await helper.nextMessage();

  await closeClient(parent);
  assert.deepEqual(await helper.nextMessage(), { type: 'PEER_RECONNECTING' });

  intruder.sendJson({
    type: 'REJOIN_ROOM',
    roomCode,
    role: 'parent',
    clientId: 'wrong-secret'
  });
  const err = await intruder.nextMessage();
  assert.equal(err.type, 'ERROR');
});

test('ICE_RESTART_REQUEST relays to paired peer and queues when peer is in grace period', async (t) => {
  const srv = await startTestServer({ disconnectGraceMs: 1000 });
  t.after(() => srv.close());

  const helper = await connectClient(srv.wsUrl);
  const parent = await connectClient(srv.wsUrl);
  let helperRejoined = null;
  t.after(async () => {
    await closeClient(helper);
    await closeClient(parent);
    await closeClient(helperRejoined);
  });

  helper.sendJson({ type: 'CREATE_ROOM', clientId: 'helper-ice' });
  const { roomCode } = await helper.nextMessage();

  parent.sendJson({ type: 'JOIN_ROOM', roomCode, clientId: 'parent-ice' });
  await parent.nextMessage();
  await helper.nextMessage();

  parent.sendJson({ type: 'ICE_RESTART_REQUEST' });
  assert.deepEqual(await helper.nextMessage(), { type: 'ICE_RESTART_REQUEST' });

  await closeClient(helper);
  assert.deepEqual(await parent.nextMessage(), { type: 'PEER_RECONNECTING' });

  parent.sendJson({ type: 'ICE_RESTART_REQUEST' });
  helperRejoined = await connectClient(srv.wsUrl);
  helperRejoined.sendJson({ type: 'REJOIN_ROOM', roomCode, role: 'helper', clientId: 'helper-ice' });
  assert.deepEqual(await helperRejoined.nextMessage(), {
    type: 'ROOM_REJOINED',
    roomCode,
    peerConnected: true
  });
  assert.deepEqual(await helperRejoined.nextMessage(), { type: 'ICE_RESTART_REQUEST' });
});

'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const WebSocket = require('ws');

const { createSignalingServer } = require('../server');

async function startTestServer() {
  const instance = createSignalingServer({ heartbeatIntervalMs: 0 });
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

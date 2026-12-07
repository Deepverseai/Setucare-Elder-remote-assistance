# SetuCare Signaling Server

Lightweight Node.js (`ws`) WebSocket signaling server for **SetuCare**.

## Endpoints
- `GET /health` (and `GET /`): Returns `200 OK` JSON `{ "status": "ok", "rooms": <count>, "uptimeSeconds": <n> }` for Render health checks.
- WebSocket (`ws://` / `wss://`): Handles `CREATE_ROOM`, `JOIN_ROOM`, `OFFER`, `ANSWER`, `ICE_CANDIDATE`, `PEER_DISCONNECTED`, and `ERROR` JSON events.

## Local Run & Test
```bash
npm install
npm test
npm start
```

## Render Deployment
- **Root Directory:** `signaling-server`
- **Build Command:** `npm install`
- **Start Command:** `npm start`
- **Health Check Path:** `/health`

# SetuCare Connection Reliability: Render Pre-Warm, Signaling Auto-Reconnect & WebRTC ICE Restart Design

## Overview
Improve SetuCare real-world connection reliability (`testing` branch) across Render free-tier cold starts, transient mobile/Wi-Fi WebSocket drops, and mid-call network switches (`Wi-Fi <-> 4G/5G`) without terminating active calls unnecessarily or breaking backward compatibility with existing signaling clients.

## Scope & Exclusions
- **In Scope (Priority 1A):**
  1. Render free-tier `/health` pre-warm on `HomeScreen` + `40s` WebSocket connect timeout.
  2. Node.js `signaling-server` `15s` unexpected-disconnect grace period, `REJOIN_ROOM` / `LEAVE_ROOM` / `ICE_RESTART_REQUEST` protocol, and message buffering during peer reconnect.
  3. Android `SignalingClient` exponential-backoff auto-reconnect (`500ms -> 1500ms -> 3000ms -> 4000ms`) and `HelperViewModel` / `ParentSessionCoordinator` fixes for silent `Disconnected` hangs.
  4. Debounced WebRTC ICE restart (`4s` threshold) across Helper (Offerer) and Parent (Answerer).
- **Out of Scope (Subsequent Steps):** TURN server configuration (`Priority 1B`), overlay orientation/swipe fixes, package/theme hygiene, automated Compose UI tests, branch merging, Hindi localization, tap haptics, and GitHub push.

---

## 1. Render Cold-Start Pre-Warm & Socket Timeout
- **`AppConfig.kt`:**
  - Add `const val SIGNALING_CONNECT_TIMEOUT_SECONDS: Long = 40L`.
  - Add `fun healthCheckUrl(signalingUrl: String = SIGNALING_URL): String?` converting `wss://...` -> `https://<authority>/health` and `ws://...` -> `http://<authority>/health` (returning `null` for blank, placeholder, or invalid URLs).
- **`SignalingPrewarmer.kt` (`com.example.signaling`):**
  - Exposes `enum class ServerWarmupState { IDLE, WAKING, READY, UNREACHABLE }` and `StateFlow<ServerWarmupState>`.
  - `warmUp(url: String? = AppConfig.healthCheckUrl())` sends a single non-blocking `GET /health` using `OkHttpClient` (`connectTimeout = 40s`, `callTimeout = 45s`) on `Dispatchers.IO`, deduplicating concurrent or already-ready calls.
- **`HomeScreen.kt`:**
  - Triggers `SignalingPrewarmer.warmUp()` via `LaunchedEffect(Unit)` when signaling is configured.
  - Updates the bottom chip text cleanly (`WAKING` -> `"Waking up help server…"`, `READY` -> `"Signaling server ready"`, `IDLE`/`UNREACHABLE` -> `"Signaling server configured"`). Never blocks navigation into Parent or Helper mode.

---

## 2. Signaling Server Grace Period & Rejoin Protocol (`signaling-server/server.js`)
- **Configuration (`createSignalingServer(options)`):**
  - Keep existing defaults (`heartbeatIntervalMs = 25_000`, `roomTtlMs = 2 * 60 * 60 * 1000`).
  - Add `disconnectGraceMs` (default `15_000`) and `maxPendingRelays` (default `32`).
- **Session Identity & Backward Compatibility:**
  - `CREATE_ROOM` and `JOIN_ROOM` accept an optional `clientId` string.
  - Response payloads `{ type: 'ROOM_CREATED', roomCode }`, `{ type: 'ROOM_JOINED', roomCode }`, and `{ type: 'PEER_JOINED', roomCode }` keep their exact JSON fields.
  - If a disconnecting socket did **not** provide a `clientId`, `ws.on('close')` performs immediate cleanup + `PEER_DISCONNECTED` (preserving 100% legacy behavior and all existing tests).
- **Explicit Exit (`LEAVE_ROOM`):**
  - Sent by `SignalingClient.disconnect()` when the user intentionally ends a session or navigates back.
  - Immediately cancels any room grace timers, clears `rooms` and `clientMeta`, and sends `{ type: 'PEER_DISCONNECTED' }` to the peer with zero delay.
- **Unexpected Socket Drop (`15s` Grace Period when `clientId` is present):**
  - Clears `room[role] = null` (guarding `room[role] === ws` so stale sockets cannot clobber rejoined sockets).
  - Keeps `room` alive (including when Helper is waiting alone in `WAITING_FOR_PARENT` so the shared 6-digit code stays valid across a brief blink).
  - Starts `room[`${role}GraceTimer`]` for `disconnectGraceMs` (`15_000ms`), and if the peer is connected, sends `{ type: 'PEER_RECONNECTING' }`.
  - While a peer is in grace state (`peer === null && peerGraceTimer !== null`), `relayToPeer` and `JOIN_ROOM` notifications (`PEER_JOINED`, `OFFER`, `ANSWER`, `ICE_CANDIDATE`, `ICE_RESTART_REQUEST`) buffer up to `maxPendingRelays` (`32`) entries in `pendingFor<Role>` instead of failing with an error.
  - On timer expiration: deletes room, cleans up `clientMeta`, and sends `{ type: 'PEER_DISCONNECTED' }` to any remaining connected peer.
- **Rejoin (`REJOIN_ROOM`):**
  - Payload: `{ type: 'REJOIN_ROOM', roomCode, role, clientId }` where `role` is `'helper' | 'parent'`.
  - Rejects with `ERROR` if room does not exist or `room[`${role}ClientId`] !== clientId` (prevents unauthorized room hijacking).
  - Cancels grace timer, binds new `ws` as `room[role]`, sends `{ type: 'ROOM_REJOINED', roomCode, peerConnected }`, flushes queued `pendingFor<Role>` messages in order, and sends `{ type: 'PEER_RECONNECTED', roomCode }` to the connected peer.
- **ICE Restart Relay (`ICE_RESTART_REQUEST`):**
  - Relays `{ type: 'ICE_RESTART_REQUEST' }` to the paired peer (or queues it if peer is in grace state).
- **Clean Shutdown:** `close()` clears all pending `helperGraceTimer` / `parentGraceTimer` handles so Node exits cleanly.

---

## 3. Android `SignalingClient` Auto-Reconnect & ViewModel/Coordinator Fixes
- **`SignalingClient.kt`:**
  - Uses `40s` connect timeout (`AppConfig.SIGNALING_CONNECT_TIMEOUT_SECONDS`), generates a per-session UUID `clientId`, and tracks `activeRole`, `currentRoomCode`, and `hasEnteredRoom`.
  - Adds `SignalingState.Reconnecting(val roomCode: String, val attempt: Int)` and messages `RoomRejoined(roomCode, peerConnected)`, `PeerReconnecting`, `PeerReconnected(roomCode)`, and `IceRestartRequested`.
  - Uses an injectable `OkHttpClient` factory, coroutine scope, and backoff schedule `listOf(500L, 1500L, 3000L, 4000L)` (~`9s` total across 4 retries, comfortably inside the `15s` server grace window).
  - On non-manual `onClosed`/`onFailure` (excluding terminal server rejections such as invalid/full/expired room errors): transitions to `SignalingState.Reconnecting` and schedules reconnect.
  - On `onOpen` after reconnect: if `hasEnteredRoom`, sends `REJOIN_ROOM` before flushing `pendingOutbound`; otherwise re-sends initial `CREATE_ROOM` / `JOIN_ROOM` without duplicating queued messages.
  - On retry exhaustion: transitions to `SignalingState.Error("Lost connection to help server. Please try again.")`.
  - On manual `disconnect()`: cancels pending reconnect job, sends `LEAVE_ROOM` if socket is open, and closes with `1000`.
- **`HelperViewModel.kt`:**
  - Adds `isSignalingReconnecting: Boolean` and `isPeerReconnecting: Boolean` to `HelperUiState`.
  - Handles `SignalingState.Reconnecting` without leaving `WAITING_FOR_PARENT` or `ACTIVE`, and handles terminal `SignalingState.Disconnected` by surfacing `HelperSessionPhase.ERROR` instead of hanging silently on a dead code screen.
  - Shows a subtle non-blocking reconnecting status banner in `HelperScreen.kt` when signaling/peer/ICE is reconnecting.
- **`ParentSessionCoordinator.kt`:**
  - Adds `isReconnecting: Boolean` to `ParentSessionSnapshot`.
  - Handles `SignalingState.Reconnecting` cleanly across all phases and treats unexpected terminal `SignalingState.Disconnected` in both `JOINING_ROOM` and `AWAITING_CAPTURE_CONSENT` as an actionable error (preventing `ScreenShareService` from attaching to a dead socket).

---

## 4. Debounced WebRTC ICE Restart (`WebRtcManager.kt` + `ScreenShareService.kt`)
- **Role Ownership:** Helper remains Offerer; Parent remains Answerer.
- **Trigger Conditions:**
  1. When `PeerConnectionObserver.onIceConnectionChange` emits `DISCONNECTED`, `WebRtcManager` emits `WebRtcSessionState.Reconnecting` and starts a `4000ms` coroutine timer (`iceRestartJob`).
  2. If ICE recovers to `CONNECTED`/`COMPLETED` within `4000ms`, `iceRestartJob` is cancelled (no unnecessary renegotiation on brief glitches).
  3. If ICE remains `DISCONNECTED` after `4000ms`:
     - **Helper** calls `restartIce()` directly (serialized under `negotiationMutex`, checking `signalingState() == PeerConnection.SignalingState.STABLE`), creating an SDP offer with `IceRestart = "true"` and sending it via `callbacks.onLocalOfferCreated`.
     - **Parent** invokes `callbacks.onIceRestartRequested()`, which `ScreenShareService` forwards via `signalingClient?.sendIceRestartRequest()`. Helper receives `SignalingMessage.IceRestartRequested` and calls `webRtcManager?.restartIce()`.
  4. When `RoomRejoined(peerConnected = true)` or `PeerReconnected` arrives while `WebRtcManager.sessionState` is `Reconnecting`, Helper triggers `restartIce()` immediately so network switches that broke both signaling and ICE recover without waiting.

---

## 5. Verification Plan
- **Node.js Signaling Server (`npm test` locally):**
  - Preserve all 8 existing tests unchanged.
  - Add real WebSocket tests covering: (a) `LEAVE_ROOM` immediate `PEER_DISCONNECTED`, (b) unexpected drop with `clientId` holds room during grace period + emits `PEER_RECONNECTING`, (c) `REJOIN_ROOM` restores peer + emits `ROOM_REJOINED`/`PEER_RECONNECTED` and flushes buffered `OFFER`/`ICE_CANDIDATE`, (d) grace period expiry emits `PEER_DISCONNECTED` and cleans up room, (e) `REJOIN_ROOM` rejects wrong `clientId` / unauthorized hijack, and (f) `ICE_RESTART_REQUEST` relay.
- **Android Unit & Robolectric Tests (verified statically locally; executed on GitHub Actions CI when pushed at the end):**
  - `AppConfig.healthCheckUrl` unit tests (`wss://`, `ws://`, port, invalid/placeholder).
  - `SignalingClient` local `MockWebServer` / WebSocket reconnect, `REJOIN_ROOM`, and `LEAVE_ROOM` tests.
  - `HelperViewModel` / `ParentSessionCoordinator` `SignalingState.Disconnected` & `Reconnecting` tests.

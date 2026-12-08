# SetuCare Connection Reliability Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Eliminate cold-start timeout failures, transient socket drop disconnections, silent `Disconnected` UI hangs, and Wi-Fi-to-4G call freezes across `signaling-server` and the Android app.

**Architecture:** `server.js` retains rooms for a `15s` grace window when a client registered a `clientId` and drops unexpectedly, buffering up to `32` relay messages for `REJOIN_ROOM` while honoring instant `LEAVE_ROOM` exits. On Android, `SignalingPrewarmer` warms Render `/health` from `HomeScreen`, `SignalingClient` reconnects with exponential backoff inside the `15s` window (`40s` initial connect timeout), ViewModels/Coordinator handle `Reconnecting` and terminal `Disconnected` cleanly, and `WebRtcManager` performs a `4s`-debounced ICE restart on network handover.

**Tech Stack:** Node.js (`node:test`, `ws`), Kotlin, OkHttp (`okhttp` + `mockwebserver`), Jetpack Compose Material 3, Stream WebRTC Android (`org.webrtc`), JUnit 4 + Robolectric.

**Spec:** [2026-12-08-signaling-reconnect-and-ice-restart-design.md](../../specs/2026-12-08-signaling-reconnect-and-ice-restart-design.md)

## Global Constraints
- Work ONLY on local `testing` branch; **do NOT push to GitHub** until explicitly instructed later.
- Keep `CREATE_ROOM` -> `ROOM_CREATED`, `JOIN_ROOM` -> `ROOM_JOINED` / `PEER_JOINED` response shapes 100% backward-compatible with legacy clients and all 8 existing server tests.
- No Java/Android SDK is installed locally: Node `npm test` must run and pass locally via TDD; Android Kotlin/Gradle/XML must be statically verified and kept clean for CI.

## Review Focus
1. Intentional user exit (`End` / `Back`) sends `LEAVE_ROOM` so peer sees `PEER_DISCONNECTED` immediately with zero 15s wait.
2. Stale socket `on('close')` after a client already rejoined with a new socket must not delete or clobber the rejoined slot (`room[role] === ws` guard).
3. Terminal server rejections (e.g., invalid room code, full room, expired room) must NOT trigger infinite Android reconnect retries.
4. `HelperViewModel` and `ParentSessionCoordinator` must never hang silently if `SignalingState.Disconnected` occurs unexpectedly during setup/consent.
5. `WebRtcManager.restartIce()` must serialize SDP negotiation under `negotiationMutex` and only run when `role == SessionRole.HELPER` and `signalingState() == STABLE`.

---

### Task 1: Signaling Server `15s` Grace Period, `REJOIN_ROOM`, `LEAVE_ROOM` & `ICE_RESTART_REQUEST`

**Files:**
- Modify: `signaling-server/server.js`
- Test: `signaling-server/test/server.test.js`

- [ ] **Step 1 (RED):** Add 6 real WebSocket integration tests in `signaling-server/test/server.test.js` covering:
  - `LEAVE_ROOM` notifies peer immediately with `PEER_DISCONNECTED` even when `clientId` is set.
  - Unexpected disconnect with `clientId` retains room during `disconnectGraceMs`, emits `PEER_RECONNECTING`, buffers relayed `OFFER`/`ICE_CANDIDATE`, and flushes them upon `REJOIN_ROOM` (`ROOM_REJOINED` + `PEER_RECONNECTED`).
  - Helper waiting alone with `clientId` retains 6-digit room across grace window and accepts `REJOIN_ROOM`.
  - Expired grace period deletes room and emits `PEER_DISCONNECTED`.
  - `REJOIN_ROOM` rejects mismatched `clientId` with `ERROR`.
  - `ICE_RESTART_REQUEST` relays to paired peer (and queues during grace).
- [ ] **Step 2 (Verify RED):** Run `npm --prefix /root/Setucare-Elder-remote-assistance/signaling-server test` -> confirm the 6 new tests fail while the 8 existing tests pass.
- [ ] **Step 3 (GREEN):** Implement `disconnectGraceMs = 15_000`, `maxPendingRelays = 32`, `clientId`, `LEAVE_ROOM`, `REJOIN_ROOM`, `ICE_RESTART_REQUEST`, grace timers, buffered relay flush, and timer cleanup in `signaling-server/server.js`.
- [ ] **Step 4 (Verify GREEN):** Run `npm --prefix /root/Setucare-Elder-remote-assistance/signaling-server test` -> confirm 14/14 pass.

---

### Task 2: Render Pre-Warm & `AppConfig` Health URL Derivation

**Files:**
- Modify: `app/src/main/java/com/setucare/app/config/AppConfig.kt`
- Create: `app/src/main/java/com/example/signaling/SignalingPrewarmer.kt`
- Modify: `app/src/main/java/com/example/ui/HomeScreen.kt`
- Modify: `app/src/main/res/values/strings.xml`
- Test: `app/src/test/java/com/example/ExampleUnitTest.kt`

- [ ] **Step 1:** Add `AppConfig.healthCheckUrl(...)` tests to `ExampleUnitTest.kt` (`wss://`, `ws://`, custom port, blank/placeholder).
- [ ] **Step 2:** Implement `SIGNALING_CONNECT_TIMEOUT_SECONDS = 40L` and `healthCheckUrl()` in `AppConfig.kt`.
- [ ] **Step 3:** Create `SignalingPrewarmer.kt` with `ServerWarmupState` (`IDLE`, `WAKING`, `READY`, `UNREACHABLE`) and deduplicated `GET /health` warm-up using OkHttp.
- [ ] **Step 4:** Add `home_signaling_waking` / `home_signaling_live_ready` strings in `strings.xml` and wire `SignalingPrewarmer.warmUp()` + non-blocking chip status in `HomeScreen.kt`.

---

### Task 3: Android `SignalingClient` Auto-Reconnect, `LEAVE_ROOM` & `REJOIN_ROOM`

**Files:**
- Modify: `gradle/libs.versions.toml`
- Modify: `app/build.gradle.kts`
- Modify: `app/src/main/java/com/example/signaling/SignalingClient.kt`
- Create: `app/src/test/java/com/example/SignalingClientTest.kt`

- [ ] **Step 1:** Add `mockwebserver` (`4.12.0` via `version.ref = "okhttp"`) to `libs.versions.toml` and `testImplementation(libs.mockwebserver)` to `app/build.gradle.kts`.
- [ ] **Step 2:** Write `SignalingClientTest.kt` covering: `CREATE_ROOM` includes `clientId`, `disconnect()` sends `LEAVE_ROOM`, unexpected close triggers exponential backoff + `REJOIN_ROOM` -> `ROOM_REJOINED`, terminal server `ERROR` stops retries, and `ICE_RESTART_REQUEST` message emission/sending.
- [ ] **Step 3:** Implement injectable `clientFactory`, `reconnectDelaysMs = listOf(500L, 1500L, 3000L, 4000L)`, `scope`, `40s` connect timeout, `SignalingState.Reconnecting`, `SignalingMessage` updates, `clientId` tracking, `REJOIN_ROOM` flush ordering, `LEAVE_ROOM`, and `sendIceRestartRequest()` in `SignalingClient.kt`.

---

### Task 4: WebRTC ICE Restart & ViewModel / Service / UI Wiring

**Files:**
- Modify: `app/src/main/java/com/example/webrtc/WebRtcManager.kt`
- Modify: `app/src/main/java/com/example/viewmodel/HelperViewModel.kt`
- Modify: `app/src/main/java/com/example/service/ParentSessionCoordinator.kt`
- Modify: `app/src/main/java/com/example/service/ScreenShareService.kt`
- Modify: `app/src/main/java/com/example/ui/HelperScreen.kt`
- Modify: `app/src/main/java/com/example/ui/ParentScreen.kt`
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/test/java/com/example/ExampleRobolectricTest.kt`

- [ ] **Step 1:** Update `WebRtcManager.kt` with `negotiationMutex`, `4000ms` debounced ICE restart on `DISCONNECTED` (`restartIce()` on Helper, `callbacks.onIceRestartRequested()` on Parent).
- [ ] **Step 2:** Update `ParentSessionCoordinator.kt` + `ScreenShareService.kt` + `ParentScreen.kt` for `isReconnecting`, `Disconnected` during `AWAITING_CAPTURE_CONSENT`, `ICE_RESTART_REQUEST`, and non-blocking reconnecting UI indicator.
- [ ] **Step 3:** Update `HelperViewModel.kt` + `HelperScreen.kt` for `isSignalingReconnecting`, `isPeerReconnecting`, `isWebRtcReconnecting`, unexpected `SignalingState.Disconnected` error handling, `RoomRejoined`/`PeerReconnected`/`IceRestartRequested` ICE restart trigger, and subtle non-blocking reconnecting banner.
- [ ] **Step 4:** Add Robolectric tests in `ExampleRobolectricTest.kt` verifying `ParentSessionCoordinator` `AWAITING_CAPTURE_CONSENT` disconnect handling and `HelperViewModel` `Disconnected` / `Reconnecting` state transitions.

---

### Task 5: Full Verification & Local Commit

- [ ] **Step 1:** Run `npm --prefix /root/Setucare-Elder-remote-assistance/signaling-server test` -> 14/14 pass.
- [ ] **Step 2:** Run Python static verification on all Kotlin, XML, and Gradle resource/dependency references.
- [ ] **Step 3:** Review `git diff` across all files, fix any issues, and commit locally on `testing` (NO `git push`).

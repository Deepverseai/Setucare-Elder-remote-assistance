# SetuCare — Remote Screen Guidance & Live Voice Assistance

**SetuCare** helps family members assist elderly relatives on Android in real time through live screen mirroring, two-way voice calls, non-blocking tap/swipe guidance overlays, and instant privacy pause controls.

## Features
- **Parent Mode (`I Need Help`):** One-tap 6-digit code join, guided 3-step permission setup (Notifications, Microphone, Overlay), Android 14–16 compliant `MediaProjection` + foreground service (`ScreenShareService`), and an auto-collapsing edge control tab (`Pause` / `End`).
- **Helper Mode (`Help Someone`):** Generates a 6-digit room code with WhatsApp share & copy actions, renders aspect-fitted remote screen frames (`VideoTextureViewRenderer`), and sends tap pointers + 4-way swipe gestures over WebRTC `DataChannel`.
- **Connection Reliability:** Background `/health` pre-warming (`SignalingPrewarmer`), `15s` signaling room grace period with automatic `REJOIN_ROOM` / `LEAVE_ROOM` (`signaling-server/server.js`), and debounced WebRTC ICE restart (`WebRtcManager`).
- **Privacy First:** Parent can pause video transmission anytime for UPI, passwords, or banking while keeping two-way voice active.

## Project Structure
```
.
├── app/                     # Native Android Kotlin + Jetpack Compose app (com.setucare.app)
│   └── src/main/java/com/setucare/app/
│       ├── config/          # AppConfig.kt (signaling URL, ICE/STUN/TURN, capture caps)
│       ├── overlay/         # WindowManager non-blocking cursor, swipe & edge bar overlays
│       ├── prefs/           # First-install onboarding SharedPreferences
│       ├── service/         # ScreenShareService + ParentSessionCoordinator
│       ├── signaling/       # OkHttp WebSocket SignalingClient & SignalingPrewarmer
│       ├── ui/              # Splash, Onboarding, Home, Parent & Helper Compose screens
│       ├── viewmodel/       # HelperViewModel & ParentViewModel
│       └── webrtc/          # WebRtcManager, AudioRoutingController & GestureProtocol
├── signaling-server/        # Lightweight Node.js `ws` signaling server & tests
└── .github/workflows/       # CI workflow (Node tests + JDK 21 Gradle unit tests & APK)
```

## Configuration
Edit [AppConfig.kt](app/src/main/java/com/setucare/app/config/AppConfig.kt):
- `SIGNALING_URL`: Deployed `wss://` endpoint for `signaling-server`.
- `ICE_SERVERS`: Public Google STUN servers by default, with a commented TURN block for restrictive carrier NAT traversal.

## Running Signaling Server & Tests
```bash
cd signaling-server
npm ci
npm test
npm start
```

## Building Android Debug APK
CI runs automatically on pushes to `main` and `testing` via `.github/workflows/build.yml`:
```bash
./gradlew testDebugUnitTest assembleDebug --stacktrace
```

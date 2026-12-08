# SetuCare Branding, Splash, First-Install Onboarding & Tap Alignment Design

## Overview
Update SetuCare (`testing` branch) with the uploaded SetuCare brand mark on a pure white background, enforce the single-line tagline `"Helping Loved Ones, From Anywhere."`, add a white branded launch splash screen plus first-install intro guiding cards (with a `?` replay trigger on Home), and fix the upward vertical offset bug when remote tap gestures render on Parent's screen overlay.

## 1. Visual Identity & Launcher Assets
- **Source Mark:** `/storage/emulated/0/Agent_Graph/Folder/file_00000000fba08208bff98fafdfe91969.png` (`1295×1215` RGBA emblem).
- **Launcher Adaptive Icons (`mipmap-anydpi-v26` + `drawable-*/`):**
  - Replace `res/drawable/ic_launcher_background.xml` gradient with solid pure white (`#FFFFFF`).
  - Remove the old bullseye vector `res/drawable/ic_launcher_foreground.xml` and replace with density-specific transparent-padded foreground PNGs (`drawable-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher_foreground.png`, sized to `108dp` canvas with emblem centered inside `66dp` safe zone so circular/squircle OEM masks never clip).
  - Add a dedicated crisp monochrome vector `res/drawable/ic_launcher_monochrome.xml` for Android 13+ themed icons and `res/drawable/ic_notification_setucare.xml` (`24dp`) for `ScreenShareService.buildNotification().setSmallIcon(...)` so status-bar notifications render a clean silhouette instead of a solid rectangle.
  - Regenerate legacy launcher PNGs (`mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png` & `ic_launcher_round.png`) composited on `#FFFFFF` rounded-square / circle backgrounds.
- **In-App Mark (`res/drawable-nodpi/ic_brand_logo.png`):** `512×512` crisp PNG used in `SplashScreen`, `HomeScreen` header (replacing `Icons.Filled.Handshake` inside a white `Surface`), and `OnboardingScreen`.
- **Single-Line Tagline:** Update `app_tagline` in `res/values/strings.xml` from `"Simple screen & voice help for family"` to `"Helping Loved Ones, From Anywhere."`. In `HomeScreen.kt` and `SplashScreen.kt`, render across full container width with `maxLines = 1`, `softWrap = false`, `14.sp` sizing so narrow `360dp` displays never wrap onto two lines.

## 2. Splash Screen & Navigation Architecture
- **Launch Theme (`values/themes.xml` & `values-v31/themes.xml`):**
  - Set `android:windowBackground` = `@color/white` (`#FFFFFF`) so cold launch never flashes black.
  - On API 31+ (`values-v31/themes.xml`), set `android:windowSplashScreenBackground` = `@color/white` and `android:windowSplashScreenAnimatedIcon` = `@drawable/ic_splash_icon` (centered white-safe inset).
- **Navigation Routes (`MainActivity.kt`):**
  - `splash` (`startDestination`) -> displays white branded splash (`SplashScreen`, ~1.05s) showing the white-framed SetuCare emblem, `"SetuCare"`, and single-line `"Helping Loved Ones, From Anywhere."`.
  - Routes cleanly after splash with `popUpTo(ROUTE_SPLASH) { inclusive = true }`:
    - If `!OnboardingPreferences(context).isOnboardingCompleted()` -> navigates to `onboarding?replay=false`.
    - Otherwise -> navigates directly to `home`.
  - From `HomeScreen` top-right `?` icon (`home_guide_button`) -> navigates to `onboarding?replay=true` (keeping `home` on back stack so finishing/skipping pops back cleanly).

## 3. First-Install Intro Guiding Cards (`OnboardingPreferences` + `OnboardingScreen`)
- **Persistence:** `com.example.prefs.OnboardingPreferences` backed by private `SharedPreferences` (`setucare_onboarding_prefs`, key `onboarding_completed`, default `false`). Persists only after completing or skipping first-time onboarding; uninstall clears prefs so a fresh install always sees the guide.
- **3 Swipeable Cards (`HorizontalPager`):**
  1. *Connect in One Tap:* Choose **I Need Help** (Parent) or **Help Someone** (Helper) using a private 6-digit code.
  2. *Point, Swipe & Guide Live:* Tap to show the precision pointer, swipe in 4 directions (`Up`, `Down`, `Left`, `Right`), and talk clearly.
  3. *Private When It Matters:* Pause screen sharing anytime for UPI, banking, or OTPs while voice continues.
- Includes `Skip` top action, pill page indicator dots, and `Next` -> `Get Started` primary CTA.

## 4. Physical-Pixel Tap Alignment Fix (`GestureOverlayController` + `HelperScreen`)
- **Root Cause:** `MediaProjection` captures `maximumWindowMetrics.bounds` (`0..realHeight` including system bars), whereas `GestureOverlayController.attachPointerWindow()` used `MATCH_PARENT` without `fitInsetsTypes = 0` (`Android 11+` defaults to `WindowInsets.Type.systemBars()`) and mapped `normY * overlaySize.height`, compressing the usable height by system bar insets and shifting the cursor slightly upward above the tapped target.
- **Fix:**
  - Use explicit `getRealScreenSizePx()` (`realW`, `realH`) for `WindowManager.LayoutParams` width/height on the pointer overlay window.
  - On API 30+, set `fitInsetsTypes = 0`, `isFitInsetsIgnoringVisibility = true`, and `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS`.
  - Convert normalized coordinates via pure helper `mapNormalizedDisplayPointToOverlayLocal(normX, normY, realDisplayWidth, realDisplayHeight, windowOriginX, windowOriginY, overlayWidth, overlayHeight)` subtracting `view.getLocationOnScreen` so even OEM-constrained overlays draw on the exact physical pixel.
  - Dispatch `VideoTextureViewRenderer`'s `onFrameResolutionChanged` onto the main thread (`post { ... }`) inside `HelperScreen.kt`.

## 5. Verification Plan
- **JVM Unit Tests (`ExampleUnitTest.kt`):** Verify `mapNormalizedDisplayPointToOverlayLocal` full-screen `[0, 0]`, OEM status-bar offset `[0, 96]`, and zero/out-of-bounds clamping.
- **Robolectric Tests (`ExampleRobolectricTest.kt`):** Verify `R.string.app_tagline` equals `"Helping Loved Ones, From Anywhere."`, and `OnboardingPreferences` default `false` / `markOnboardingCompleted()` / `resetOnboarding()`.
- **Local Verification & CI:** Run `signaling-server` `npm test`, validate generated PNG/XML resources via Python, push ONLY to `testing` branch (`main` remains unchanged), and build/test APK via GitHub Actions `build.yml`.

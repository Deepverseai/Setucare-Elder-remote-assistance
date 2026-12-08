# SetuCare Brand Logo, White Splash, First-Install Guiding Cards & Tap Alignment Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the app logo with the uploaded emerald `'S'` brand emblem on pure white, set the single-line tagline `"Helping Loved Ones, From Anywhere."`, add a white branded Splash + first-install Intro Guiding Cards (`Option A` with Home `?` replay), and fix the upward cursor tap offset bug on Parent's overlay.

**Architecture:** Clean pure-Android + Jetpack Compose Foundation implementation requiring zero new Maven dependencies. Launcher icons and in-app brand assets are generated into density-bucketed PNG/XML resources with a dedicated monochrome notification/themed-icon drawable; onboarding completion state lives in `OnboardingPreferences` (`SharedPreferences`); Navigation routes `splash -> onboarding?replay={replay} -> home`; and `GestureOverlayController` fixes overlay coordinate alignment using explicit full physical bounds, zero `fitInsetsTypes`, and `windowOrigin` offset compensation.

**Tech Stack:** Kotlin, Jetpack Compose Material 3 (`HorizontalPager`, Navigation Compose), Android `WindowManager.LayoutParams` (API 26–36), `SharedPreferences`, JUnit 4 + Robolectric.

**Spec:** [2026-12-08-brand-splash-onboarding-tap-fix-design.md](../../specs/2026-12-08-brand-splash-onboarding-tap-fix-design.md)

## Global Constraints
- Push ONLY to `testing` branch; keep `main` untouched.
- Exact single-line tagline string: `Helping Loved Ones, From Anywhere.` (remove old `"Simple screen & voice help for family"`).
- White (`#FFFFFF`) background on app logo / adaptive launcher / splash; remove old `ic_launcher_foreground.xml` vector and `Icons.Filled.Handshake` brand badge.
- Zero new external Gradle dependencies (`build.gradle.kts` / `libs.versions.toml` unchanged).

## Review Focus
1. System Back button after completing onboarding or splash must exit `HomeScreen`, never loop back into `SplashScreen` or first-install `OnboardingScreen`.
2. Re-opening guiding cards via Home's `?` button must pop cleanly back to `HomeScreen`.
3. Narrow `360dp` devices must fit `"Helping Loved Ones, From Anywhere."` on a single horizontal line (`maxLines = 1`).
4. Android 11–16 overlays with OEM cutout/nav-bar insets (`windowOriginY > 0`) must map normalized coordinates into exact physical display pixels (`mapNormalizedDisplayPointToOverlayLocal`) so the pointer never shifts above the tapped spot.
5. `ScreenShareService` status bar small icon must point to monochrome `R.drawable.ic_notification_setucare` instead of full-color `ic_launcher_foreground`.

---

### Task 1: Replace Launcher Icons, Pure-White Background, Notification Monochrome Vector & In-App Brand Logo

**Files:**
- Remove: `app/src/main/res/drawable/ic_launcher_foreground.xml`
- Modify: `app/src/main/res/drawable/ic_launcher_background.xml`
- Create: `app/src/main/res/drawable/ic_notification_setucare.xml`, `app/src/main/res/drawable/ic_launcher_monochrome.xml`, `app/src/main/res/drawable/ic_splash_icon.xml`
- Create: `app/src/main/res/drawable-nodpi/ic_brand_logo.png` (`512x512`)
- Create: `app/src/main/res/drawable-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher_foreground.png` (`108/162/216/324/432`)
- Modify: `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png` & `ic_launcher_round.png` (`48/72/96/144/192` white bg)
- Modify: `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` & `ic_launcher_round.xml` (point `<monochrome>` to `@drawable/ic_launcher_monochrome`)
- Modify: `app/src/main/java/com/example/service/ScreenShareService.kt:389` (use `R.drawable.ic_notification_setucare`)

- [ ] **Step 1:** Run pure-Python stdlib PNG area-average resizer reading `/storage/emulated/0/Agent_Graph/Folder/file_00000000fba08208bff98fafdfe91969.png`, stripping faint (`alpha < 12`) halo, squaring symmetrically, generating `ic_brand_logo.png` (`512x512` transparent), adaptive foreground layers (`62%` scale centered in `108/162/216/324/432`), and legacy rounded-square & circle pure-white (`#FFFFFF`) launcher PNGs across `mipmap-mdpi..xxxhdpi`.
- [ ] **Step 2:** Remove `ic_launcher_foreground.xml`, set `ic_launcher_background.xml` to solid `#FFFFFF`, create monochrome `24dp` (`ic_notification_setucare.xml`) and `108dp` (`ic_launcher_monochrome.xml`) SetuCare `'S'` silhouette vectors plus `ic_splash_icon.xml` (`24%` inset), update `mipmap-anydpi-v26/ic_launcher*.xml`, and update `ScreenShareService.kt` line 389 to `.setSmallIcon(R.drawable.ic_notification_setucare)`.
- [ ] **Step 3:** Validate every generated PNG signature, RGBA/RGB dimensions, and XML well-formedness via Python script.

---

### Task 2: Fix Physical-Pixel Tap & Swipe Coordinate Alignment (`GestureOverlayController` + `HelperScreen`)

**Files:**
- Modify: `app/src/main/java/com/example/overlay/GestureOverlayController.kt`
- Modify: `app/src/main/java/com/example/ui/HelperScreen.kt:1080-1102`
- Test: `app/src/test/java/com/example/ExampleUnitTest.kt`

**Interfaces:**
- Produces: `internal data class OverlayLocalPoint(val x: Float, val y: Float)` and `internal fun mapNormalizedDisplayPointToOverlayLocal(normX: Float, normY: Float, realDisplayWidth: Int, realDisplayHeight: Int, windowOriginX: Int, windowOriginY: Int, overlayWidth: Int, overlayHeight: Int): OverlayLocalPoint` in `com.example.overlay`.

- [ ] **Step 1:** Add failing JVM unit tests in `ExampleUnitTest.kt` asserting:
  - Full-screen `[0, 0]` origin maps `(0.5f, 0.75f)` on `1080x2400` to `(540f, 1800f)`.
  - OEM status-bar inset (`windowOriginY = 96`, `overlayHeight = 2304`) maps `0.5f` to `1200f - 96f = 1104f` instead of `1152f`.
  - Zero display size returns `(0f, 0f)` and out-of-range coordinates clamp cleanly.
- [ ] **Step 2:** Implement `OverlayLocalPoint` and `mapNormalizedDisplayPointToOverlayLocal` in `GestureOverlayController.kt`, update `attachPointerWindow()` to explicit `getRealScreenSizePx()` size + `fitInsetsTypes = 0` + `isFitInsetsIgnoringVisibility = true` + `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` (API 30+), track `LocalView.current.getLocationOnScreen` on layout inside `TapPointerOverlayLayer`, and use `mapNormalizedDisplayPointToOverlayLocal` for both tap pointer and swipe trail coordinates.
- [ ] **Step 3:** Update `HelperScreen.kt` `RemoteScreenVideoView` `onFrameResolutionChanged` callback to run inside `post { onFrameResolutionChanged(effectiveW, effectiveH) }` on the View's UI thread.

---

### Task 3: Onboarding Persistence (`OnboardingPreferences`) + Tagline Strings + Robolectric Tests

**Files:**
- Create: `app/src/main/java/com/example/prefs/OnboardingPreferences.kt`
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/res/values/themes.xml`
- Create: `app/src/main/res/values-v31/themes.xml`
- Test: `app/src/test/java/com/example/ExampleRobolectricTest.kt`

**Interfaces:**
- Produces: `OnboardingPreferences(context: Context)` with `isOnboardingCompleted(): Boolean`, `markOnboardingCompleted()`, `resetOnboarding()`.

- [ ] **Step 1:** Add Robolectric tests in `ExampleRobolectricTest.kt` verifying `context.getString(R.string.app_tagline) == "Helping Loved Ones, From Anywhere."` and `OnboardingPreferences` default (`false`), completion persistence (`true`), and `resetOnboarding()` (`false`).
- [ ] **Step 2:** Implement `OnboardingPreferences.kt`, update `strings.xml` (`app_tagline` + onboarding card copy + accessibility strings), and configure white `windowBackground` in `values/themes.xml` + `values-v31/themes.xml` (`windowSplashScreenBackground = @color/white`, `windowSplashScreenAnimatedIcon = @drawable/ic_splash_icon`).

---

### Task 4: White Splash Screen, Intro Guiding Cards & HomeScreen Brand/Tagline/Guide Update

**Files:**
- Create: `app/src/main/java/com/example/ui/SplashScreen.kt`
- Create: `app/src/main/java/com/example/ui/OnboardingScreen.kt`
- Modify: `app/src/main/java/com/example/ui/HomeScreen.kt`
- Modify: `app/src/main/java/com/example/MainActivity.kt`

**Interfaces:**
- Produces: `SplashScreen(onFinished: () -> Unit)` and `OnboardingScreen(isReplay: Boolean, onFinish: () -> Unit)` in `com.example.ui`.
- Consumes: `OnboardingPreferences`, `R.drawable.ic_brand_logo`, `R.string.app_tagline`, `ROUTE_HOME` in `MainActivity.kt`.

- [ ] **Step 1:** Implement `SplashScreen.kt` (white background, animated SetuCare white logo card, `"SetuCare"` title, single-line `"Helping Loved Ones, From Anywhere."`, `~1050ms` hold triggering `onFinished` once).
- [ ] **Step 2:** Implement `OnboardingScreen.kt` (`HorizontalPager` with 3 guiding cards: *Connect in One Tap*, *Point, Swipe & Guide Live*, *Private When It Matters*, top-right `Skip`, pill dots, `Next`/`Get Started`).
- [ ] **Step 3:** Update `HomeScreen.kt`: accept `onOpenGuide: () -> Unit = {}`, replace `Icons.Filled.Handshake` container with white `Surface` + `R.drawable.ic_brand_logo`, place single-line `app_tagline` (`maxLines = 1, softWrap = false`, `14.sp`) cleanly across full width under header lockup, and add subtle top-right `?` (`home_guide_button`) icon.
- [ ] **Step 4:** Wire `ROUTE_SPLASH`, `ROUTE_ONBOARDING = "onboarding?replay={replay}"`, `ROUTE_HOME`, `ROUTE_PARENT`, `ROUTE_HELPER` in `MainActivity.kt` with proper `popUpTo(..., inclusive = true)` back-stack hygiene for first install vs replay mode.

---

### Task 5: Full Verification, Docs Commit & Push to `testing`

- [ ] **Step 1:** Run `npm --prefix /root/Setucare-Elder-remote-assistance/signaling-server test` and verify 8/8 tests pass.
- [ ] **Step 2:** Run Python resource & Kotlin sanity check (`grep` unused old references, verify all `R.string.*`/`R.drawable.*` resolve to existing files/keys, verify valid XML and PNG headers across `res/`).
- [ ] **Step 3:** Stage all changes, commit on **`testing`**, push `git push origin testing`, and verify `main` stays untouched.

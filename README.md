# ULTRA AI TRADER

Native Android floating AI chart-analysis assistant (`com.ultravision.aitrader`) with a Cloudflare Worker vision backend and GitHub Actions CI APK build pipeline.

> **Safety & User Control Guarantee:** ULTRA AI TRADER performs read-only visual chart analysis on user-authorized screen captures. It **never** performs automated clicking, automated trading, automated order placement, or modifications to another application.

---

## Application ID & Architecture

- **Application ID:** `com.ultravision.aitrader` (debug builds use `com.ultravision.aitrader.debug`)
- **Min / Target / Compile SDK:** `26 / 35 / 35`
- **Gradle / AGP / Kotlin:** `8.11.1 / 8.7.3 / 2.0.21`

### Project Layout

- `app/src/main/java/com/ultravision/aitrader/`
  - `overlay/` — `FloatingBubbleView.kt`, `FloatingBubbleService.kt`, `AnalysisOverlayManager.kt`
  - `capture/` — `ProjectionPermissionActivity.kt`, `ScreenCaptureManager.kt`, `CaptureSessionState.kt`
  - `analysis/` — `ScreenAnalysisService.kt`, `ScreenAnalysisEngine.kt`, `AnalysisScheduler.kt`, `ChartDetectionManager.kt`
  - `network/` — `ApiClient.kt`, `AnalysisApi.kt`, `AnalysisRepository.kt`
  - `models/` — `AnalysisResult.kt`, `ChartObservation.kt`
  - `security/` & `settings/` — `SecureConfigStore.kt`, `AppSettings.kt`
  - `ui/` — Red 3D Jetpack Compose `DashboardScreen`, `AnalysisDetailScreen`, `SettingsScreen`
- `app/src/test/java/com/ultravision/aitrader/` — Unit tests for JSON parsing, 5s scheduler, duplicate-request guard, protected screens, permission denial, and projection revocation
- `cloudflare/` — Cloudflare Worker (`POST /api/analyze`, `GET /api/health`)
- `.github/workflows/android-build.yml` — Automated JDK 17 + Android SDK 35 + Gradle 8.11.1 unit tests + `assembleDebug` APK artifact

---

## 1. Cloudflare Worker Backend Deployment

All AI provider keys and app authentication tokens live strictly in Cloudflare Worker secrets—never in the Android APK.

1. Install dependencies inside `cloudflare/`:
   ```bash
   cd cloudflare
   npm install
   ```
2. Edit `cloudflare/wrangler.toml` and set your vision-capable provider endpoint and model ID:
   ```toml
   [vars]
   AI_PROVIDER_URL = "https://your-vision-provider-endpoint/v1/chat/completions"
   AI_MODEL_ID = "your-vision-model-id"
   ```
3. Store your secrets with Wrangler:
   ```bash
   npx wrangler secret put AI_API_KEY
   npx wrangler secret put APP_AUTH_TOKEN
   ```
4. Deploy the Worker:
   ```bash
   npm run deploy
   ```
5. Copy the resulting `https://<worker-name>.<subdomain>.workers.dev` URL into **Settings → Worker HTTPS URL** inside the Android app, enter your `APP_AUTH_TOKEN`, save, and tap **Test AI Connection**.

---

## 2. Android Permissions Setup (Mobile-Friendly)

When opening **ULTRA AI TRADER** on Android:

1. **Notifications (`POST_NOTIFICATIONS`)**: Allow notifications on Android 13+ so the foreground recording/overlay status indicator remains visible.
2. **Display Over Other Apps (`SYSTEM_ALERT_WINDOW`)**: Tap **Grant Overlay Permission** on the Dashboard, locate **ULTRA AI TRADER**, and enable *Allow display over other apps*.
3. **Screen Sharing Consent (`MediaProjection`)**: Tap **Start Screen Analysis (5s)** and approve Android's system screen-capture dialog. You can pause, resume, trigger manual analysis, or stop capture at any time from either the floating bubble panel or the persistent notification.

---

## 3. Building the APK via GitHub Actions

1. Push this repository to GitHub (`main` or `master` branch) or trigger **Actions → Android CI Build & Test → Run workflow**.
2. The workflow sets up JDK 17, Android SDK 35, and Gradle 8.11.1, runs `:app:testDebugUnitTest`, and runs `:app:assembleDebug`.
3. Download `ultra-ai-trader-debug-apk` from the completed workflow run's **Artifacts** section and install `app-debug.apk` on your Android device.

---

## 4. Remaining Limitations

- **Vision Provider Credentials Required:** Live AI chart analysis requires deploying `cloudflare/` with a valid vision-capable `AI_PROVIDER_URL`, `AI_MODEL_ID`, `AI_API_KEY`, and `APP_AUTH_TOKEN`.
- **Protected Screens (`FLAG_SECURE`):** Banking or trading apps that enforce Android `FLAG_SECURE` produce black frames; `ChartDetectionManager` detects this and reports `"Insufficient visual information."` rather than attempting any bypass.
- **CI Execution:** Because this workspace container runs Node.js 22 without JDK/Android SDK, APK compilation and Android unit tests must be run via GitHub Actions or local Android Studio.
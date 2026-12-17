# ULTRA AI TRADER

Native Android floating AI chart-analysis assistant (`com.ultravision.aitrader`) running on a **100% Free Cloudflare Workers + Cloudflare Workers AI** architecture (zero external paid AI APIs, zero Gemini/OpenAI keys, zero paid billing).

> **Safety & User Control Guarantee:** ULTRA AI TRADER performs read-only visual chart analysis on user-authorized screen captures. It **never** performs automated clicking, automated trading, automated order placement, or modifications to another application.

---

## Verified Free-Tier Cloudflare Workers AI Configuration

- **Hosting Plan:** Cloudflare Workers Free Plan
- **AI Runtime:** Native Cloudflare Workers AI binding (`[ai]` → `binding = "AI"`)
- **Verified Free-Tier Vision Model:** `@cf/meta/llama-3.2-11b-vision-instruct` (supports image + chat `messages` input on Cloudflare Workers AI Free tier; optional configurable alternative: `@cf/meta/llama-4-scout-17b-16e-instruct`)
- **Free Tier Allocation:** **10,000 Neurons/day** (resets daily at **00:00 UTC**; never auto-upgrades billing)
- **Quota Protection:** When the daily free quota is reached, the Worker returns HTTP `429` (`quotaExhausted: true`) and the Android app **automatically pauses** the 5-second analysis loop with a clear quota message—never returning fabricated analysis.

---

## Application ID & Architecture

- **Application ID:** `com.ultravision.aitrader` (debug builds use `com.ultravision.aitrader.debug`)
- **Min / Target / Compile SDK:** `26 / 35 / 35`
- **Gradle / AGP / Kotlin:** `8.11.1 / 8.7.3 / 2.0.21`

### Project Layout

- `app/src/main/java/com/ultravision/aitrader/`
  - `overlay/` — `FloatingBubbleView.kt`, `FloatingBubbleService.kt`, `AnalysisOverlayManager.kt`
  - `capture/` — `ProjectionPermissionActivity.kt`, `ScreenCaptureManager.kt`, `CaptureSessionState.kt`
  - `analysis/` — `ScreenAnalysisService.kt`, `ScreenAnalysisEngine.kt`, `AnalysisScheduler.kt` (default 5s interval, pause/resume, auto-pause on quota exhaustion), `ChartDetectionManager.kt`
  - `network/` — `ApiClient.kt`, `AnalysisApi.kt`, `AnalysisRepository.kt`
  - `models/` — `AnalysisResult.kt`, `ChartObservation.kt`
  - `security/` & `settings/` — `SecureConfigStore.kt`, `AppSettings.kt`
  - `ui/` — Red 3D Jetpack Compose `DashboardScreen`, `AnalysisDetailScreen`, `SettingsScreen`
- `app/src/test/java/com/ultravision/aitrader/` — Unit tests for JSON parsing, 5s scheduler, duplicate-request guard, quota exhaustion, protected screens, permission denial, and projection revocation
- `cloudflare/` — Cloudflare Worker (`POST /api/analyze`, `GET /api/health`) using native `env.AI.run(...)`
- `.github/workflows/android-build.yml` — Automated JDK 17 + Android SDK 35 + Gradle 8.11.1 unit tests + `assembleDebug` APK artifact

---

## 1. Free Cloudflare Worker Deployment Instructions

No external AI provider API keys (`AI_API_KEY`, `AI_PROVIDER_URL`, Gemini, or OpenAI) are needed or used. Only your shared app authentication secret `APP_AUTH_TOKEN` is stored.

### `cloudflare/wrangler.toml` Configuration

| Setting | Default Value | Purpose |
|---|---|---|
| `[ai]` `binding` | `"AI"` | Native Cloudflare Workers AI binding (no API key needed). |
| `AI_MODEL_ID` | `"@cf/meta/llama-3.2-11b-vision-instruct"` | Configurable free-tier vision model ID. |
| `RATE_LIMIT_MAX_PER_MINUTE` | `"12"` | Per-IP request throttling per minute. |
| `DAILY_FREE_REQUEST_CAP` | `"180"` | Daily free-tier request cap to help stay within 10,000 Neurons/day. |
| `MAX_IMAGE_BYTES` | `"480000"` | Max decoded image payload size (bytes). |
| `REQUEST_TIMEOUT_MS` | `"20000"` | Inference timeout budget (ms). |
| `MAX_PROVIDER_RETRIES` | `"1"` | Bounded retries on transient failures. |
| `DEDUP_TTL_MS` | `"4000"` | Short-lived SHA-256 frame deduplication window (ms). |

### Step-by-Step Free Deployment

1. **Install Wrangler & Typecheck:**
   ```bash
   cd cloudflare
   npm install
   npm run typecheck
   ```
2. **Log in to your Free Cloudflare account:**
   ```bash
   npx wrangler login
   ```
3. **Accept the Meta Llama 3.2 Vision license once on your Cloudflare account** (required by Cloudflare before the first run of `@cf/meta/llama-3.2-11b-vision-instruct`):
   ```bash
   curl "https://api.cloudflare.com/client/v4/accounts/$CLOUDFLARE_ACCOUNT_ID/ai/run/@cf/meta/llama-3.2-11b-vision-instruct" \
     -X POST \
     -H "Authorization: Bearer $CLOUDFLARE_API_TOKEN" \
     -d '{"prompt": "agree"}'
   ```
   *(Or run it once from the Cloudflare Dashboard → Workers AI → `llama-3.2-11b-vision-instruct`.)*
4. **Set the single required application auth secret:**
   ```bash
   npx wrangler secret put APP_AUTH_TOKEN
   ```
   *(Enter any strong random token you generate; you will paste this same token into the Android app's Settings.)*
5. **Deploy on the Free plan:**
   ```bash
   npm run deploy
   ```
6. **Connect the Android app:**
   - Open **Settings → Cloudflare Workers AI Backend (Free Tier)**.
   - Paste your `https://ultra-ai-trader-worker.<subdomain>.workers.dev` URL and `APP_AUTH_TOKEN`.
   - Tap **Save Config**, then **Test AI Connection** to verify `Workers AI (@cf/meta/llama-3.2-11b-vision-instruct)` and today's usage count.

---

## 2. Android Permissions Setup (Mobile-Friendly)

1. **Notifications (`POST_NOTIFICATIONS`)**: Allow notifications on Android 13+ so the foreground capture/overlay status indicator remains visible.
2. **Display Over Other Apps (`SYSTEM_ALERT_WINDOW`)**: Tap **Grant Overlay Permission** on the Dashboard, locate **ULTRA AI TRADER**, and enable *Allow display over other apps*.
3. **Screen Sharing Consent (`MediaProjection`)**: Tap **Start Screen Analysis (5s)** and approve Android's system screen-capture dialog. Pause, resume, trigger manual analysis, or stop capture anytime from the floating bubble panel or notification.

---

## 3. Building the APK via GitHub Actions

1. Push to GitHub (`main` or `master`) or trigger **Actions → Android CI Build & Test → Run workflow**.
2. The workflow runs `cloudflare` TypeScript checks, sets up JDK 17, Android SDK 35, and Gradle 8.11.1, runs `:app:testDebugUnitTest`, and runs `:app:assembleDebug`.
3. Download `ultra-ai-trader-debug-apk` from the workflow **Artifacts** section and install `app-debug.apk`.

---

## 4. Remaining Limitations

- **Free Daily Quota (10,000 Neurons/day):** Continuous 5-second analysis across unrelated/changing screens can consume the 10,000 Neurons/day free quota; duplicate-frame suppression reduces redundant calls, and the app automatically pauses analysis until `00:00 UTC` if exhausted.
- **Meta License Acceptance:** Cloudflare requires accepting the Meta Llama 3.2 license (`{"prompt": "agree"}`) once per Cloudflare account before `@cf/meta/llama-3.2-11b-vision-instruct` accepts requests.
- **Protected Screens (`FLAG_SECURE`):** Apps enforcing Android `FLAG_SECURE` produce black frames; `ChartDetectionManager` detects this and reports `"Insufficient visual information."` without attempting any bypass.
- **CI Execution:** Because this workspace container runs Node.js 22 without JDK/Android SDK, APK compilation and Android unit tests execute in GitHub Actions or local Android Studio.
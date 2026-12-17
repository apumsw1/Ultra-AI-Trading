# ULTRA AI TRADER

Native Android floating AI chart-analysis assistant (`com.ultravision.aitrader`) running on a **Hybrid Local + Free Cloudflare Workers AI** architecture (zero external paid AI APIs, zero Gemini/OpenAI keys, zero paid billing).

> **Safety & User Control Guarantee:** ULTRA AI TRADER performs read-only visual chart analysis on user-authorized screen captures. It **never** performs automated clicking, automated trading, automated order placement, or modifications to another application.

---

## Hybrid Local + Smart Free Cloudflare AI Architecture

### 1. Local 5-Second Screen Monitoring (Zero Neuron Cost)
- `AnalysisScheduler` runs a local observation cycle every **5 seconds** (configurable) independent of Cloud AI cooldowns.
- `ScreenCaptureManager` crops away top system/app bars and bottom navigation/buttons while keeping candlesticks and the right-side price axis crisp, resizing up to `960×1280` JPEG (`<= 340 KB`).
- `ChartDetectionManager` + `LocalChartComparator` evaluate each frame locally using:
  - Protected/black screen detection (`FLAG_SECURE`)
  - SHA-256 exact frame deduplication
  - 64-bit perceptual difference hash (`dHash64`) + `12×12` luma grid delta (ignores blinking cursors & minor UI shimmer)
  - Right-edge candlestick column signature (detects newly forming candles)
  - Right-side price-axis strip signature (detects price scale movement)

### 2. Smart Cloud AI Trigger (Minimizes Neuron Consumption)
Cloudflare Workers AI (`@cf/meta/llama-3.2-11b-vision-instruct`) is called **only** when:
1. A meaningful chart change, new candle formation, or price-axis movement is detected, **OR**
2. The configurable periodic refresh interval is reached (default **120s**), **OR**
3. The user manually taps **Analyze Now**

All automatic triggers respect a configurable minimum cloud cooldown (default **30 seconds**) and exponential error backoff when offline. When skipped, the UI reuses the last valid analysis and continues 5-second local monitoring.

---

## Verified Free-Tier Cloudflare Workers AI Configuration

- **Hosting Plan:** Cloudflare Workers Free Plan
- **AI Runtime:** Native Cloudflare Workers AI binding (`[ai]` → `binding = "AI"`)
- **Verified Free-Tier Vision Model:** `@cf/meta/llama-3.2-11b-vision-instruct` (supports image + chat `messages` input on Cloudflare Workers AI Free tier; optional configurable alternative: `@cf/meta/llama-4-scout-17b-16e-instruct`)
- **Free Tier Allocation:** **10,000 Neurons/day** (resets daily at **00:00 UTC**; never auto-upgrades billing)
- **Authentication:** `APP_AUTH_TOKEN` is **optional** (if unset on the Worker, requests are accepted without a Bearer token; if set, Bearer verification is enforced).

### Daily Budget & Global Atomic Enforcement (`USAGE_DB` D1 Binding)
- `cloudflare/wrangler.toml` (`name = "ultra-ai-trading"`) configures `[ai] binding = "AI"` and `[[d1_databases]]` (`binding = "USAGE_DB"`), keeping daily limits at **`9000` estimated Neurons** (`DAILY_FREE_NEURON_BUDGET = "9000"`) and **`180` requests** (`DAILY_FREE_REQUEST_CAP = "180"`).
- When `ai.run(...)` returns exact per-request Neuron counts, the Worker reconciles them; otherwise it records the conservative estimate (`250` Neurons/call) and marks `isEstimated: true`.
- **Atomic Enforcement & ULTRA LOADER Isolation:**
  - Before calling Workers AI, `usage-tracker.ts` executes an atomic `INSERT ... ON CONFLICT DO NOTHING` + `UPDATE ... WHERE requests_today < 180 AND (estimated_neurons_today + 250) <= 9000 RETURNING` batch in `USAGE_DB`.
  - Uses an isolated table (`ultra_ai_trader_daily_usage`) and isolated migration tracking table (`ultra_ai_trader_d1_migrations`), never modifying any pre-existing tables or data (such as ULTRA LOADER tables).

---

## Application ID & Project Layout

- **Application ID:** `com.ultravision.aitrader` (debug builds use `com.ultravision.aitrader.debug`)
- **Min / Target / Compile SDK:** `26 / 35 / 35`
- **Gradle / AGP / Kotlin:** `8.11.1 / 8.7.3 / 2.0.21`

- `app/src/main/java/com/ultravision/aitrader/`
  - `overlay/` — `FloatingBubbleView.kt`, `FloatingBubbleService.kt`, `AnalysisOverlayManager.kt`
  - `capture/` — `ProjectionPermissionActivity.kt`, `ScreenCaptureManager.kt` (chart ROI cropping & resizing), `CaptureSessionState.kt`
  - `analysis/` — `ScreenAnalysisService.kt`, `ScreenAnalysisEngine.kt`, `AnalysisScheduler.kt`, `ChartDetectionManager.kt`, `LocalChartComparator.kt`, `CloudBudgetTracker.kt`
  - `network/` — `ApiClient.kt`, `AnalysisApi.kt`, `AnalysisRepository.kt`
  - `models/` — `AnalysisResult.kt`, `ChartObservation.kt`
  - `security/` & `settings/` — `SecureConfigStore.kt`, `AppSettings.kt`
  - `ui/` — Red 3D Jetpack Compose `DashboardScreen`, `AnalysisDetailScreen` (compact Smart AI Pipeline Status card), `SettingsScreen`
- `app/src/test/java/com/ultravision/aitrader/` — Unit tests for JSON parsing, 5s scheduler, duplicate/noise suppression, 30s cooldown, daily budget + `00:00 UTC` reset, offline local monitoring, and URL validation
- `cloudflare/` — Cloudflare Worker (`POST /api/analyze`, `GET /api/health`), `migrations/0001_create_ultra_ai_trader_daily_usage.sql`, and `tests/worker.test.ts`
- `.github/workflows/android-build.yml` — Automated Cloudflare TypeScript/test checks + JDK 17 + Android SDK 35 + Gradle 8.11.1 unit tests + `assembleDebug` APK artifact

---

## Free Cloudflare Worker Deployment Instructions

1. **Install dependencies, typecheck, and run Worker tests:**
   ```bash
   cd cloudflare
   npm install
   npm run typecheck
   npm test
   ```
2. **Log in to your Free Cloudflare account:**
   ```bash
   npx wrangler login
   ```
3. **Create (or select) your D1 database and update `database_id` in `cloudflare/wrangler.toml`:**
   ```bash
   npx wrangler d1 create ultra-ai-trading-usage
   ```
   Copy the returned `database_id` into `[[d1_databases]]` (`binding = "USAGE_DB"`) in `cloudflare/wrangler.toml`. *(If reusing an existing D1 database such as ULTRA LOADER, put its `database_name` and `database_id` there—the migration only creates `ultra_ai_trader_daily_usage` and tracks migrations in `ultra_ai_trader_d1_migrations` without touching existing tables.)*
4. **Apply the D1 migration:**
   ```bash
   npx wrangler d1 migrations apply ultra-ai-trading-usage --remote
   ```
5. **Accept the Meta Llama 3.2 Vision license once on your Cloudflare account:**
   ```bash
   curl "https://api.cloudflare.com/client/v4/accounts/$CLOUDFLARE_ACCOUNT_ID/ai/run/@cf/meta/llama-3.2-11b-vision-instruct" \
     -X POST \
     -H "Authorization: Bearer $CLOUDFLARE_API_TOKEN" \
     -d '{"prompt": "agree"}'
   ```
6. **(Optional) Set `APP_AUTH_TOKEN`:** Leave unset for open mode, or run `npx wrangler secret put APP_AUTH_TOKEN`.
7. **Deploy on the Free plan:**
   ```bash
   npm run deploy
   ```
8. **Connect the Android app:**
   - Open **Settings → Cloudflare Workers AI Backend (Free Tier)**.
   - Enter your deployed `https://ultra-ai-trading.<subdomain>.workers.dev` URL (and optional `APP_AUTH_TOKEN` if set on the Worker).
   - Tap **Save Config**, then **Test AI Connection**.
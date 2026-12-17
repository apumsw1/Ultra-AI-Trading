import { useState } from 'react';
import { Activity, AlertTriangle, CheckCircle2, FileCode2, Pause, Play, ShieldCheck, Terminal } from 'lucide-react';

interface PreviewModule {
  category: string;
  files: string[];
  summary: string;
}

const MODULES: PreviewModule[] = [
  {
    category: 'Overlay & Red 3D Bubble',
    files: [
      'overlay/FloatingBubbleView.kt',
      'overlay/FloatingBubbleService.kt',
      'overlay/AnalysisOverlayManager.kt',
    ],
    summary: 'Movable glossy Red 3D bubble with pulsing outer ring, live status dot, edge-snap drag, and expandable glassmorphic analysis panel.',
  },
  {
    category: 'MediaProjection Screen Capture',
    files: [
      'capture/ProjectionPermissionActivity.kt',
      'capture/ScreenCaptureManager.kt',
      'capture/CaptureSessionState.kt',
    ],
    summary: 'System consent dialog flow, VirtualDisplay + ImageReader lifecycle management, JPEG size capping, and protected/black screen handling.',
  },
  {
    category: '5-Second AI Analysis Engine',
    files: [
      'analysis/ScreenAnalysisService.kt',
      'analysis/ScreenAnalysisEngine.kt',
      'analysis/AnalysisScheduler.kt',
      'analysis/ChartDetectionManager.kt',
    ],
    summary: 'Non-overlapping single-flight analysis loop (default 5s), SHA-256 duplicate-frame suppression, chart structure heuristics, and pause/resume.',
  },
  {
    category: 'Cloudflare Worker (Free Workers AI)',
    files: [
      'cloudflare/wrangler.toml',
      'cloudflare/src/index.ts',
      'cloudflare/src/routes/analyze.ts',
      'cloudflare/src/services/ai-provider.ts',
      'cloudflare/src/schemas/analysis-schema.ts',
    ],
    summary: 'Native [ai] binding running @cf/meta/llama-3.2-11b-vision-instruct on Cloudflare Free tier (10,000 Neurons/day), APP_AUTH_TOKEN only, rate limit, deduplication, and quota auto-pause.',
  },
  {
    category: 'Unit Tests & GitHub Actions CI',
    files: [
      '.github/workflows/android-build.yml',
      'app/src/test/java/com/ultravision/aitrader/AnalysisResponseParserTest.kt',
      'app/src/test/java/com/ultravision/aitrader/AnalysisSchedulerTest.kt',
      'app/src/test/java/com/ultravision/aitrader/ScreenAnalysisEngineTest.kt',
      'app/src/test/java/com/ultravision/aitrader/CaptureAndPermissionStateTest.kt',
    ],
    summary: 'JDK 17, Android SDK 35, Gradle 8.11.1 CI workflow running testDebugUnitTest, assembleDebug, APK artifact upload, and Cloudflare typecheck.',
  },
];

export function App() {
  const [panelOpen, setPanelOpen] = useState(true);
  const [paused, setPaused] = useState(false);

  return (
    <div className="min-h-screen bg-[#07070A] text-slate-100">
      <header className="border-b border-red-950/60 bg-[#0D0E14] px-6 py-4">
        <div className="mx-auto flex max-w-6xl items-center justify-between gap-8">
          <div className="text-lg font-bold tracking-tight text-white whitespace-nowrap shrink-0">
            ULTRA AI TRADER
          </div>
          <nav className="hidden md:flex items-center gap-6 text-sm text-slate-400">
            <a href="#modules" className="hover:text-white transition-colors whitespace-nowrap shrink-0">
              Android Modules
            </a>
            <a href="#preview" className="hover:text-white transition-colors whitespace-nowrap shrink-0">
              Overlay Preview
            </a>
            <a href="#ci" className="hover:text-white transition-colors whitespace-nowrap shrink-0">
              CI &amp; Backend
            </a>
          </nav>
          <a
            href="#ci"
            className="rounded-lg border border-red-400/60 bg-gradient-to-b from-red-500 to-red-700 px-4 py-2 text-xs font-semibold text-white shadow-lg shadow-red-950/60 whitespace-nowrap shrink-0"
          >
            Setup Guide
          </a>
        </div>
      </header>

      <main className="mx-auto max-w-6xl space-y-10 px-6 py-10">
        <section className="grid gap-8 lg:grid-cols-12 items-start">
          <div className="lg:col-span-7 space-y-5">
            <div className="text-xs font-mono text-red-400">
              com.ultravision.aitrader · Free Cloudflare Workers AI (@cf/meta/llama-3.2-11b-vision-instruct)
            </div>
            <h1 className="text-3xl font-bold tracking-tight text-white sm:text-4xl">
              Native Android Visual Chart Assistant &amp; Free Workers AI Proxy
            </h1>
            <p className="text-sm leading-relaxed text-slate-300 max-w-2xl">
              Complete Kotlin/Compose Android project with a movable Red 3D floating AI bubble,
              authorized MediaProjection screen capture, non-overlapping 5-second visual chart
              analysis on Cloudflare Workers AI Free tier, and automatic pause on daily quota exhaustion.
            </p>

            <div className="rounded-xl border border-amber-700/50 bg-amber-950/20 p-4 text-xs text-amber-200 flex items-start gap-3">
              <AlertTriangle className="h-4 w-4 shrink-0 text-amber-400 mt-0.5" />
              <div>
                This workspace runs in a Node.js 22 preview container without JDK or Android SDK.
                The native Android codebase and APK build run via{' '}
                <span className="font-mono text-white">.github/workflows/android-build.yml</span>.
              </div>
            </div>

            <div className="rounded-xl border border-red-900/50 bg-[#111218] p-4 flex items-start gap-3">
              <ShieldCheck className="h-5 w-5 shrink-0 text-emerald-400 mt-0.5" />
              <div className="text-xs text-slate-300 space-y-1">
                <div className="font-semibold text-white">No Automated Trading Guarantee</div>
                <div>
                  Strictly read-only visual assistance. Never clicks BUY, SELL, CLOSE, or CONFIRM,
                  and never modifies or automates another application.
                </div>
              </div>
            </div>
          </div>

          <div id="preview" className="lg:col-span-5">
            <div className="rounded-2xl border border-red-500/40 bg-gradient-to-b from-[#16161F] to-[#0B0B10] p-4 shadow-2xl shadow-red-950/40 space-y-4">
              <div className="flex items-center justify-between border-b border-red-950/60 pb-3">
                <div>
                  <div className="text-sm font-bold text-white">ULTRA AI TRADER</div>
                  <div className="font-mono text-[11px] font-semibold text-red-400">
                    OVERLAY PANEL PREVIEW
                  </div>
                </div>
                <button
                  onClick={() => setPanelOpen((v) => !v)}
                  className="h-12 w-12 rounded-full border-2 border-red-300/70 bg-gradient-to-b from-red-400 via-red-600 to-red-900 text-xs font-bold text-white shadow-lg shadow-red-600/40 transition-transform active:scale-95"
                  title="Toggle Overlay Preview"
                >
                  AI
                </button>
              </div>

              {panelOpen ? (
                <div className="space-y-3 text-xs">
                  <div className="rounded-lg border border-red-950/80 bg-[#171720] p-3">
                    <div className="font-mono text-[10px] text-red-400 mb-2">MARKET OVERVIEW</div>
                    <div className="grid grid-cols-4 gap-2 font-mono">
                      <div>
                        <div className="text-[10px] text-slate-400">ASSET</div>
                        <div className="text-white font-semibold">AWAITING</div>
                      </div>
                      <div>
                        <div className="text-[10px] text-slate-400">TF</div>
                        <div className="text-white font-semibold">—</div>
                      </div>
                      <div>
                        <div className="text-[10px] text-slate-400">PRICE</div>
                        <div className="text-white font-semibold">—</div>
                      </div>
                      <div>
                        <div className="text-[10px] text-slate-400">TREND</div>
                        <div className="text-amber-400 font-semibold">NEUTRAL</div>
                      </div>
                    </div>
                  </div>

                  <div className="rounded-lg border border-red-950/80 bg-[#171720] p-3 space-y-1.5">
                    <div className="font-mono text-[10px] text-red-400">AI ANALYSIS</div>
                    <div className="text-slate-300">
                      Connect your free Cloudflare Workers AI proxy URL and grant MediaProjection
                      consent on Android to stream live 5-second visual chart observations.
                    </div>
                  </div>

                  <div className="flex items-center justify-between gap-2 pt-1">
                    <span className="font-mono text-[11px] text-slate-400 tabular-nums">
                      Interval: 5s · {paused ? 'Paused' : 'Ready'}
                    </span>
                    <button
                      onClick={() => setPaused((p) => !p)}
                      className="inline-flex items-center gap-1.5 rounded-lg border border-red-400/60 bg-gradient-to-b from-red-500 to-red-700 px-3 py-1.5 text-xs font-semibold text-white"
                    >
                      {paused ? <Play className="h-3.5 w-3.5" /> : <Pause className="h-3.5 w-3.5" />}
                      {paused ? 'Resume' : 'Pause'}
                    </button>
                  </div>
                </div>
              ) : (
                <div className="py-8 text-center text-xs text-slate-400">
                  Panel minimized — tap the Red 3D <span className="text-white font-semibold">AI</span>{' '}
                  bubble above to expand.
                </div>
              )}
            </div>
          </div>
        </section>

        <section id="modules" className="space-y-4">
          <h2 className="text-lg font-semibold text-white flex items-center gap-2">
            <FileCode2 className="h-5 w-5 text-red-400" />
            Implemented Source Modules
          </h2>
          <div className="grid gap-4 md:grid-cols-2">
            {MODULES.map((mod) => (
              <div
                key={mod.category}
                className="rounded-xl border border-red-950/60 bg-[#111218] p-5 space-y-3"
              >
                <div className="flex items-center justify-between">
                  <h3 className="text-sm font-semibold text-white">{mod.category}</h3>
                  <CheckCircle2 className="h-4 w-4 text-emerald-400" />
                </div>
                <p className="text-xs text-slate-400 leading-relaxed">{mod.summary}</p>
                <ul className="space-y-1 font-mono text-[11px] text-slate-300">
                  {mod.files.map((f) => (
                    <li key={f}>{f}</li>
                  ))}
                </ul>
              </div>
            ))}
          </div>
        </section>

        <section id="ci" className="rounded-xl border border-red-950/60 bg-[#111218] p-6 space-y-4">
          <h2 className="text-lg font-semibold text-white flex items-center gap-2">
            <Terminal className="h-5 w-5 text-red-400" />
            Free Cloudflare Workers AI &amp; GitHub Actions Build
          </h2>
          <div className="grid gap-6 md:grid-cols-2 text-xs text-slate-300">
            <div className="space-y-2">
              <div className="font-semibold text-white flex items-center gap-1.5">
                <Activity className="h-4 w-4 text-red-400" />
                1. Deploy Free Cloudflare Worker ([ai] binding)
              </div>
              <pre className="rounded-lg bg-[#07070A] p-3 font-mono text-[11px] text-slate-200 overflow-x-auto">
{`cd cloudflare
npm install
npx wrangler login
# Accept Meta Llama 3.2 license once, then:
npx wrangler secret put APP_AUTH_TOKEN
npm run deploy`}
              </pre>
            </div>
            <div className="space-y-2">
              <div className="font-semibold text-white flex items-center gap-1.5">
                <Activity className="h-4 w-4 text-red-400" />
                2. Build Android APK in GitHub Actions
              </div>
              <pre className="rounded-lg bg-[#07070A] p-3 font-mono text-[11px] text-slate-200 overflow-x-auto">
{`# Workflow: .github/workflows/android-build.yml
# Runs automatically on push / workflow_dispatch:
gradle :app:testDebugUnitTest --no-daemon
gradle :app:assembleDebug --no-daemon
# Artifact: ultra-ai-trader-debug-apk`}
              </pre>
            </div>
          </div>
        </section>
      </main>
    </div>
  );
}

export default App;

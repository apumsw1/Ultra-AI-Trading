import {
  ChartAnalysisResponse,
  sanitizeAnalysisResponse,
} from "../schemas/analysis-schema";

export interface DailyUsageSnapshot {
  utcDay: string;
  resetAtUtc: string;
  requestsToday: number;
  dailyRequestCap: number;
  estimatedNeuronsToday: number;
  dailyNeuronBudget: number;
  isEstimated: boolean;
  globalEnforced: boolean;
  trackingMode: "kv-shared" | "isolate-memory-fallback";
}

export interface ChartAnalysisWithUsage extends ChartAnalysisResponse {
  usage: DailyUsageSnapshot;
  deduplicated?: boolean;
}

export interface ProviderEnv {
  AI?: Ai;
  USAGE_KV?: KVNamespace;
  AI_MODEL_ID?: string;
  REQUEST_TIMEOUT_MS?: string;
  MAX_PROVIDER_RETRIES?: string;
  DEDUP_TTL_MS?: string;
  DAILY_FREE_REQUEST_CAP?: string;
  DAILY_FREE_NEURON_BUDGET?: string;
  ESTIMATED_NEURONS_PER_CALL?: string;
  MAX_OUTPUT_TOKENS?: string;
}

export class ProviderError extends Error {
  constructor(
    message: string,
    public readonly httpStatus: number,
    public readonly retryable: boolean,
    public readonly quotaExhausted: boolean = false,
    public readonly usage?: DailyUsageSnapshot
  ) {
    super(message);
    this.name = "ProviderError";
  }
}

const DEFAULT_WORKERS_AI_VISION_MODEL = "@cf/meta/llama-3.2-11b-vision-instruct";

// Concise strict-JSON system prompt to minimize input/output token and Neuron consumption.
const CHART_ANALYSIS_SYSTEM_PROMPT = `Visual chart analyst for ULTRA AI TRADER. Read ONLY visible chart data.
Rules:
1. NEVER invent prices, tickers, timeframes, or indicators (MA/RSI/MACD). Only report what is legible.
2. If blurry/blank/non-chart, set "insufficientInformation":true, "confidence":0, "asset":"UNKNOWN", "timeframe":"UNKNOWN", "currentPrice":"UNREADABLE", and put "Insufficient visual information." in observations & reasoningSummary.
3. No certainty claims; include invalidatingConditions and concise riskWarning.
4. Reply ONLY with compact valid JSON (no markdown fences) with keys:
asset, timeframe, currentPrice, trend(BULLISH|BEARISH|NEUTRAL), trendStrength, confidence(0-100), support[], resistance[], observations[], breakoutPossibility, pullbackPossibility, candlestickPatterns[], momentum, volatility, movingAverages, rsiMacd, bullishScenario, bearishScenario, invalidatingConditions, riskWarning, reasoningSummary, insufficientInformation(boolean).`;

// Short-lived per-isolate deduplication & daily fallback tracking
const inFlightByHash = new Map<string, Promise<ChartAnalysisWithUsage>>();
const recentResultsByHash = new Map<string, { expiresAt: number; result: ChartAnalysisResponse }>();

let dailyUsageUtcDay = "";
let dailyRequestCount = 0;
let dailyEstimatedNeurons = 0;
let dailyUsageHasEstimate = true;

interface KvDailyRecord {
  utcDay: string;
  requestsToday: number;
  estimatedNeuronsToday: number;
  isEstimated: boolean;
}

export function getUtcDayKey(now: Date = new Date()): string {
  return now.toISOString().slice(0, 10);
}

export function getNextUtcResetIso(now: Date = new Date()): string {
  const nextUtcMidnight = Date.UTC(
    now.getUTCFullYear(),
    now.getUTCMonth(),
    now.getUTCDate() + 1,
    0,
    0,
    0,
    0
  );
  return new Date(nextUtcMidnight).toISOString();
}

function resetMemoryIfNewUtcDay(today: string): void {
  if (dailyUsageUtcDay !== today) {
    dailyUsageUtcDay = today;
    dailyRequestCount = 0;
    dailyEstimatedNeurons = 0;
    dailyUsageHasEstimate = false;
  }
}

export function resetDailyUsageStateForTests(): void {
  dailyUsageUtcDay = "";
  dailyRequestCount = 0;
  dailyEstimatedNeurons = 0;
  dailyUsageHasEstimate = false;
  inFlightByHash.clear();
  recentResultsByHash.clear();
}

export async function getDailyUsageSnapshot(
  env: ProviderEnv | string | undefined,
  now: Date = new Date()
): Promise<DailyUsageSnapshot> {
  const resolvedEnv: ProviderEnv =
    typeof env === "string" ? { DAILY_FREE_REQUEST_CAP: env } : env ?? {};

  const today = getUtcDayKey(now);
  const resetAtUtc = getNextUtcResetIso(now);
  const requestCap = clampInt(resolvedEnv.DAILY_FREE_REQUEST_CAP, 180, 1, 5000);
  const neuronBudget = clampInt(resolvedEnv.DAILY_FREE_NEURON_BUDGET, 9000, 100, 10000);

  resetMemoryIfNewUtcDay(today);

  if (resolvedEnv.USAGE_KV) {
    try {
      const stored = (await resolvedEnv.USAGE_KV.get(`usage:${today}`, "json")) as KvDailyRecord | null;
      if (stored && stored.utcDay === today) {
        return {
          utcDay: today,
          resetAtUtc,
          requestsToday: stored.requestsToday,
          dailyRequestCap: requestCap,
          estimatedNeuronsToday: stored.estimatedNeuronsToday,
          dailyNeuronBudget: neuronBudget,
          isEstimated: stored.isEstimated,
          globalEnforced: true,
          trackingMode: "kv-shared",
        };
      }
      return {
        utcDay: today,
        resetAtUtc,
        requestsToday: 0,
        dailyRequestCap: requestCap,
        estimatedNeuronsToday: 0,
        dailyNeuronBudget: neuronBudget,
        isEstimated: false,
        globalEnforced: true,
        trackingMode: "kv-shared",
      };
    } catch {
      // Fall back to isolate memory if KV is transiently unreadable
    }
  }

  return {
    utcDay: today,
    resetAtUtc,
    requestsToday: dailyRequestCount,
    dailyRequestCap: requestCap,
    estimatedNeuronsToday: dailyEstimatedNeurons,
    dailyNeuronBudget: neuronBudget,
    isEstimated: dailyUsageHasEstimate || dailyRequestCount === 0,
    globalEnforced: false,
    trackingMode: "isolate-memory-fallback",
  };
}

async function recordUsage(
  env: ProviderEnv,
  neuronsDelta: number,
  isExact: boolean,
  now: Date = new Date()
): Promise<DailyUsageSnapshot> {
  const today = getUtcDayKey(now);
  const resetAtUtc = getNextUtcResetIso(now);
  const requestCap = clampInt(env.DAILY_FREE_REQUEST_CAP, 180, 1, 5000);
  const neuronBudget = clampInt(env.DAILY_FREE_NEURON_BUDGET, 9000, 100, 10000);

  resetMemoryIfNewUtcDay(today);
  dailyRequestCount += 1;
  dailyEstimatedNeurons += neuronsDelta;
  if (!isExact) {
    dailyUsageHasEstimate = true;
  }

  if (env.USAGE_KV) {
    try {
      const current = (await env.USAGE_KV.get(`usage:${today}`, "json")) as KvDailyRecord | null;
      const baseRequests = current && current.utcDay === today ? current.requestsToday : 0;
      const baseNeurons = current && current.utcDay === today ? current.estimatedNeuronsToday : 0;
      const baseEstimated = current && current.utcDay === today ? current.isEstimated : false;

      const updated: KvDailyRecord = {
        utcDay: today,
        requestsToday: baseRequests + 1,
        estimatedNeuronsToday: baseNeurons + neuronsDelta,
        isEstimated: baseEstimated || !isExact,
      };
      await env.USAGE_KV.put(`usage:${today}`, JSON.stringify(updated), {
        expirationTtl: 172_800,
      });

      return {
        utcDay: today,
        resetAtUtc,
        requestsToday: updated.requestsToday,
        dailyRequestCap: requestCap,
        estimatedNeuronsToday: updated.estimatedNeuronsToday,
        dailyNeuronBudget: neuronBudget,
        isEstimated: updated.isEstimated,
        globalEnforced: true,
        trackingMode: "kv-shared",
      };
    } catch {
      // Fallback below
    }
  }

  return {
    utcDay: today,
    resetAtUtc,
    requestsToday: dailyRequestCount,
    dailyRequestCap: requestCap,
    estimatedNeuronsToday: dailyEstimatedNeurons,
    dailyNeuronBudget: neuronBudget,
    isEstimated: dailyUsageHasEstimate,
    globalEnforced: false,
    trackingMode: "isolate-memory-fallback",
  };
}

export async function analyzeChartWithWorkersAi(
  env: ProviderEnv,
  imageBase64: string,
  mimeType: string,
  capturedAt: string,
  clientFrameHash?: string,
  now: Date = new Date()
): Promise<ChartAnalysisWithUsage> {
  if (!env.AI) {
    throw new ProviderError(
      "Cloudflare Workers AI binding [ai] is not configured in wrangler.toml.",
      500,
      false,
      false
    );
  }

  const dedupKey = clientFrameHash || (await sha256Hex(imageBase64));
  const dedupTtlMs = clampInt(env.DEDUP_TTL_MS, 15_000, 0, 60_000);

  if (dedupTtlMs > 0) {
    const cached = recentResultsByHash.get(dedupKey);
    if (cached && cached.expiresAt > now.getTime()) {
      const usage = await getDailyUsageSnapshot(env, now);
      return {
        ...cached.result,
        timestamp: capturedAt,
        usage,
        deduplicated: true,
      };
    }
    if (cached) {
      recentResultsByHash.delete(dedupKey);
    }
  }

  const existingInFlight = inFlightByHash.get(dedupKey);
  if (existingInFlight) {
    return existingInFlight;
  }

  const usage = await getDailyUsageSnapshot(env, now);
  if (
    usage.estimatedNeuronsToday >= usage.dailyNeuronBudget ||
    usage.requestsToday >= usage.dailyRequestCap
  ) {
    const modeLabel = usage.globalEnforced ? "shared" : "worker-instance";
    throw new ProviderError(
      `Daily free Cloudflare AI budget reached (${usage.estimatedNeuronsToday}/${usage.dailyNeuronBudget} ${usage.isEstimated ? "est. " : ""}Neurons, ${modeLabel} tracking). Resets at 00:00 UTC.`,
      429,
      false,
      true,
      usage
    );
  }

  const executionPromise = runWorkersAiInference(env, imageBase64, mimeType, capturedAt).then(
    async ({ analysis, neuronsUsed, isExactUsage }) => {
      const updatedUsage = await recordUsage(env, neuronsUsed, isExactUsage, now);
      if (dedupTtlMs > 0) {
        if (recentResultsByHash.size > 64) {
          const oldestKey = recentResultsByHash.keys().next().value;
          if (oldestKey) recentResultsByHash.delete(oldestKey);
        }
        recentResultsByHash.set(dedupKey, {
          expiresAt: now.getTime() + dedupTtlMs,
          result: analysis,
        });
      }
      return {
        ...analysis,
        usage: updatedUsage,
        deduplicated: false,
      };
    }
  );

  inFlightByHash.set(dedupKey, executionPromise);
  try {
    return await executionPromise;
  } finally {
    inFlightByHash.delete(dedupKey);
  }
}

interface RawAiRunShape {
  response?: string;
  usage?: {
    neurons?: number;
    prompt_tokens?: number;
    completion_tokens?: number;
    total_tokens?: number;
  };
}

async function runWorkersAiInference(
  env: ProviderEnv,
  imageBase64: string,
  mimeType: string,
  capturedAt: string
): Promise<{ analysis: ChartAnalysisResponse; neuronsUsed: number; isExactUsage: boolean }> {
  const ai = env.AI!;
  const modelId = env.AI_MODEL_ID?.trim() || DEFAULT_WORKERS_AI_VISION_MODEL;
  const timeoutMs = clampInt(env.REQUEST_TIMEOUT_MS, 20_000, 5_000, 28_000);
  const maxRetries = clampInt(env.MAX_PROVIDER_RETRIES, 1, 0, 2);
  const maxTokens = clampInt(env.MAX_OUTPUT_TOKENS, 420, 200, 750);
  const fallbackNeuronsPerCall = clampInt(env.ESTIMATED_NEURONS_PER_CALL, 250, 25, 2000);

  const dataUrl = `data:${mimeType};base64,${imageBase64}`;
  const startedAt = Date.now();
  let lastError: ProviderError | null = null;

  for (let attempt = 0; attempt <= maxRetries; attempt++) {
    const remainingBudget = timeoutMs - (Date.now() - startedAt);
    if (remainingBudget <= 1_000) break;

    try {
      const result = (await withTimeout(
        ai.run(modelId as keyof AiModels, {
          messages: [
            { role: "system", content: CHART_ANALYSIS_SYSTEM_PROMPT },
            {
              role: "user",
              content: [
                {
                  type: "text",
                  text: `Chart captured ${capturedAt}. JSON only.`,
                },
                {
                  type: "image_url",
                  image_url: { url: dataUrl },
                },
              ],
            },
          ],
          max_tokens: maxTokens,
          temperature: 0.1,
          stream: false,
        } as BaseAiTextGeneration["inputs"]),
        remainingBudget
      )) as RawAiRunShape;

      const rawText = typeof result?.response === "string" ? result.response.trim() : "";
      if (!rawText) {
        throw new ProviderError("Workers AI model returned an empty response.", 502, true, false);
      }

      const jsonText = extractJsonObject(rawText);
      let parsed: unknown;
      try {
        parsed = JSON.parse(jsonText);
      } catch {
        throw new ProviderError("Workers AI returned non-JSON output.", 502, true, false);
      }

      const exactNeurons = result?.usage?.neurons;
      const hasExactNeurons = typeof exactNeurons === "number" && Number.isFinite(exactNeurons) && exactNeurons > 0;
      const neuronsUsed = hasExactNeurons ? Math.ceil(exactNeurons) : fallbackNeuronsPerCall;

      return {
        analysis: sanitizeAnalysisResponse(parsed, capturedAt),
        neuronsUsed,
        isExactUsage: hasExactNeurons,
      };
    } catch (err) {
      const mapped = classifyWorkersAiError(err);
      lastError = mapped;

      if (!mapped.retryable || attempt >= maxRetries) {
        throw mapped;
      }

      const backoffMs = 450 * (attempt + 1);
      if (Date.now() - startedAt + backoffMs >= timeoutMs) {
        throw mapped;
      }
      await sleep(backoffMs);
    }
  }

  throw lastError ?? new ProviderError("Cloudflare Workers AI request timed out.", 504, false, false);
}

function classifyWorkersAiError(err: unknown): ProviderError {
  if (err instanceof ProviderError) return err;

  const message = err instanceof Error ? err.message : String(err);

  if (message.includes("TIMEOUT_EXCEEDED")) {
    return new ProviderError("Workers AI inference timed out.", 504, true, false);
  }
  if (/license|agree|Model agreement/i.test(message)) {
    return new ProviderError(
      "Meta Llama 3.2 Vision license agreement required once on your Cloudflare account. Run the 'agree' command documented in README.md.",
      502,
      false,
      false
    );
  }
  if (/neuron|quota|429|daily limit|free tier|exceeded|3036|4006/i.test(message)) {
    return new ProviderError(
      "Cloudflare Workers AI daily free quota (10,000 Neurons/day) exhausted. Analysis paused until 00:00 UTC reset.",
      429,
      false,
      true
    );
  }
  if (/400|invalid/i.test(message)) {
    return new ProviderError(`Workers AI rejected image input: ${message.slice(0, 180)}`, 400, false, false);
  }
  return new ProviderError(`Workers AI error: ${message.slice(0, 180)}`, 502, true, false);
}

function extractJsonObject(raw: string): string {
  const stripped = raw
    .replace(/^```json\s*/i, "")
    .replace(/^```\s*/i, "")
    .replace(/\s*```$/i, "")
    .trim();
  const firstBrace = stripped.indexOf("{");
  const lastBrace = stripped.lastIndexOf("}");
  if (firstBrace >= 0 && lastBrace > firstBrace) {
    return stripped.slice(firstBrace, lastBrace + 1);
  }
  return stripped;
}

async function withTimeout<T>(promise: Promise<T>, timeoutMs: number): Promise<T> {
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    return await Promise.race([
      promise,
      new Promise<never>((_, reject) => {
        timer = setTimeout(() => reject(new Error("TIMEOUT_EXCEEDED")), timeoutMs);
      }),
    ]);
  } finally {
    if (timer !== undefined) clearTimeout(timer);
  }
}

async function sha256Hex(input: string): Promise<string> {
  const bytes = new TextEncoder().encode(input);
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function clampInt(raw: string | undefined, fallback: number, min: number, max: number): number {
  const num = Number(raw);
  if (!Number.isFinite(num)) return fallback;
  return Math.max(min, Math.min(max, Math.round(num)));
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

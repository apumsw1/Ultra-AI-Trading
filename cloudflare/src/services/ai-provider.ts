import {
  ChartAnalysisResponse,
  sanitizeAnalysisResponse,
} from "../schemas/analysis-schema";

export interface ProviderEnv {
  AI?: Ai;
  AI_MODEL_ID?: string;
  REQUEST_TIMEOUT_MS?: string;
  MAX_PROVIDER_RETRIES?: string;
  DEDUP_TTL_MS?: string;
  DAILY_FREE_REQUEST_CAP?: string;
}

export class ProviderError extends Error {
  constructor(
    message: string,
    public readonly httpStatus: number,
    public readonly retryable: boolean,
    public readonly quotaExhausted: boolean = false
  ) {
    super(message);
    this.name = "ProviderError";
  }
}

const DEFAULT_WORKERS_AI_VISION_MODEL = "@cf/meta/llama-3.2-11b-vision-instruct";

const CHART_ANALYSIS_SYSTEM_PROMPT = `You are a visual trading chart analyst for ULTRA AI TRADER.
Analyze ONLY what is clearly visible and readable in the provided trading chart screenshot.

STRICT RULES:
1. NEVER invent or guess prices, indicator values (RSI, MACD, moving averages), asset symbols, or timeframes.
2. Only report moving averages, RSI, or MACD values if they are actually visible and legible on the chart.
3. If the image is blurry, dark, protected, or does not clearly show a readable trading chart, set "insufficientInformation": true, set confidence to 0, set asset and timeframe to "UNKNOWN", currentPrice to "UNREADABLE", and include "Insufficient visual information." in observations and reasoningSummary.
4. Never present predictions as guaranteed outcomes. Always include invalidating conditions and a risk warning.
5. Respond with ONLY valid JSON matching this exact structure (no markdown fences):
{
  "asset": "string or UNKNOWN",
  "timeframe": "string or UNKNOWN",
  "currentPrice": "string or UNREADABLE",
  "trend": "BULLISH | BEARISH | NEUTRAL",
  "trendStrength": "string",
  "confidence": 0,
  "support": ["string"],
  "resistance": ["string"],
  "observations": ["string"],
  "breakoutPossibility": "string",
  "pullbackPossibility": "string",
  "candlestickPatterns": ["string"],
  "momentum": "string",
  "volatility": "string",
  "movingAverages": "string",
  "rsiMacd": "string",
  "bullishScenario": "string",
  "bearishScenario": "string",
  "invalidatingConditions": "string",
  "riskWarning": "string",
  "reasoningSummary": "string",
  "insufficientInformation": false
}`;

// Short-lived per-isolate deduplication & daily free-tier tracking
const inFlightByHash = new Map<string, Promise<ChartAnalysisResponse>>();
const recentResultsByHash = new Map<string, { expiresAt: number; result: ChartAnalysisResponse }>();

let dailyUsageUtcDay = "";
let dailyRequestCount = 0;

function getUtcDayKey(): string {
  return new Date().toISOString().slice(0, 10);
}

export function getDailyUsageSnapshot(dailyCapRaw?: string): {
  utcDay: string;
  requestsToday: number;
  dailyRequestCap: number;
} {
  const today = getUtcDayKey();
  if (dailyUsageUtcDay !== today) {
    dailyUsageUtcDay = today;
    dailyRequestCount = 0;
  }
  const cap = clampInt(dailyCapRaw, 180, 10, 2000);
  return {
    utcDay: today,
    requestsToday: dailyRequestCount,
    dailyRequestCap: cap,
  };
}

export async function analyzeChartWithWorkersAi(
  env: ProviderEnv,
  imageBase64: string,
  mimeType: string,
  capturedAt: string,
  clientFrameHash?: string
): Promise<ChartAnalysisResponse> {
  if (!env.AI) {
    throw new ProviderError(
      "Cloudflare Workers AI binding [ai] is not configured in wrangler.toml.",
      500,
      false,
      false
    );
  }

  const dedupKey = clientFrameHash || (await sha256Hex(imageBase64));
  const dedupTtlMs = clampInt(env.DEDUP_TTL_MS, 4_000, 0, 15_000);

  if (dedupTtlMs > 0) {
    const cached = recentResultsByHash.get(dedupKey);
    if (cached && cached.expiresAt > Date.now()) {
      return { ...cached.result, timestamp: capturedAt };
    }
    if (cached) {
      recentResultsByHash.delete(dedupKey);
    }
  }

  const existingInFlight = inFlightByHash.get(dedupKey);
  if (existingInFlight) {
    return existingInFlight;
  }

  const usage = getDailyUsageSnapshot(env.DAILY_FREE_REQUEST_CAP);
  if (usage.requestsToday >= usage.dailyRequestCap) {
    throw new ProviderError(
      "Daily free Cloudflare Workers AI request cap reached (10,000 Neurons/day limit protection). Analysis paused until 00:00 UTC reset.",
      429,
      false,
      true
    );
  }

  const executionPromise = runWorkersAiInference(env, imageBase64, mimeType, capturedAt).then(
    (result) => {
      dailyRequestCount += 1;
      if (dedupTtlMs > 0) {
        if (recentResultsByHash.size > 64) {
          const oldestKey = recentResultsByHash.keys().next().value;
          if (oldestKey) recentResultsByHash.delete(oldestKey);
        }
        recentResultsByHash.set(dedupKey, {
          expiresAt: Date.now() + dedupTtlMs,
          result,
        });
      }
      return result;
    }
  );

  inFlightByHash.set(dedupKey, executionPromise);
  try {
    return await executionPromise;
  } finally {
    inFlightByHash.delete(dedupKey);
  }
}

async function runWorkersAiInference(
  env: ProviderEnv,
  imageBase64: string,
  mimeType: string,
  capturedAt: string
): Promise<ChartAnalysisResponse> {
  const ai = env.AI!;
  const modelId = env.AI_MODEL_ID?.trim() || DEFAULT_WORKERS_AI_VISION_MODEL;
  const timeoutMs = clampInt(env.REQUEST_TIMEOUT_MS, 20_000, 5_000, 28_000);
  const maxRetries = clampInt(env.MAX_PROVIDER_RETRIES, 1, 0, 2);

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
                  text: `Analyze this trading chart screen captured at ${capturedAt}. Return strict JSON only.`,
                },
                {
                  type: "image_url",
                  image_url: { url: dataUrl },
                },
              ],
            },
          ],
          max_tokens: 750,
          temperature: 0.1,
          stream: false,
        } as BaseAiTextGeneration["inputs"]),
        remainingBudget
      )) as { response?: string };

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

      return sanitizeAnalysisResponse(parsed, capturedAt);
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

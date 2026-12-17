import assert from "node:assert/strict";
import { beforeEach, describe, it } from "node:test";
import worker, { resetRateLimitForTests } from "../src/index";
import {
  analyzeChartWithWorkersAi,
  getDailyUsageSnapshot,
  resetDailyUsageStateForTests,
} from "../src/services/ai-provider";

const SAMPLE_AI_JSON = JSON.stringify({
  asset: "BTCUSDT",
  timeframe: "15m",
  currentPrice: "101500",
  trend: "BULLISH",
  trendStrength: "Strong",
  confidence: 80,
  support: ["100200"],
  resistance: ["102500"],
  observations: ["Higher low on right edge"],
  breakoutPossibility: "Above 102500",
  pullbackPossibility: "100500 retest",
  candlestickPatterns: ["Bullish Engulfing"],
  momentum: "Positive",
  volatility: "Moderate",
  movingAverages: "EMA20 rising",
  rsiMacd: "RSI 58",
  bullishScenario: "Hold above 101500",
  bearishScenario: "Drop below 100200",
  invalidatingConditions: "Close under 100200",
  riskWarning: "Probabilistic only.",
  reasoningSummary: "Uptrend intact.",
  insufficientInformation: false,
});

function makeMockAi(
  callsCounter: { count: number },
  responseOverride?: (calls: number) => unknown
): Ai {
  return {
    async run(_model: string, _input: unknown) {
      callsCounter.count += 1;
      if (responseOverride) {
        return responseOverride(callsCounter.count);
      }
      return { response: SAMPLE_AI_JSON };
    },
  } as unknown as Ai;
}

function makeMockKv(): KVNamespace {
  const store = new Map<string, string>();
  return {
    async get(key: string, type?: string) {
      const val = store.get(key) ?? null;
      if (val === null) return null;
      return type === "json" ? JSON.parse(val) : val;
    },
    async put(key: string, value: string) {
      store.set(key, value);
    },
  } as unknown as KVNamespace;
}

function makeAnalyzeRequest(body: Record<string, unknown>, authToken?: string): Request {
  const headers: Record<string, string> = {
    "content-type": "application/json",
    "cf-connecting-ip": "203.0.113.10",
  };
  if (authToken) {
    headers.authorization = `Bearer ${authToken}`;
  }
  return new Request("https://example.workers.dev/api/analyze", {
    method: "POST",
    headers,
    body: JSON.stringify(body),
  });
}

describe("ULTRA AI TRADER Cloudflare Worker", () => {
  beforeEach(() => {
    resetDailyUsageStateForTests();
    resetRateLimitForTests();
  });

  it("allows unauthenticated requests when APP_AUTH_TOKEN is unset and enforces when set", async () => {
    const calls = { count: 0 };
    const envNoAuth = {
      AI: makeMockAi(calls),
      AI_MODEL_ID: "@cf/meta/llama-3.2-11b-vision-instruct",
    };

    const resOpen = await worker.fetch(
      makeAnalyzeRequest({ imageBase64: "AAAA", frameHash: "hash-open" }),
      envNoAuth
    );
    assert.equal(resOpen.status, 200);
    assert.equal(calls.count, 1);

    const envWithAuth = {
      ...envNoAuth,
      APP_AUTH_TOKEN: "secret-token-123",
    };

    const resRejected = await worker.fetch(
      makeAnalyzeRequest({ imageBase64: "AAAA", frameHash: "hash-auth-fail" }),
      envWithAuth
    );
    assert.equal(resRejected.status, 401);

    const resAccepted = await worker.fetch(
      makeAnalyzeRequest({ imageBase64: "AAAA", frameHash: "hash-auth-ok" }, "secret-token-123"),
      envWithAuth
    );
    assert.equal(resAccepted.status, 200);
    assert.equal(calls.count, 2);
  });

  it("suppresses duplicate frames within DEDUP_TTL_MS without double-charging budget", async () => {
    const calls = { count: 0 };
    const env = {
      AI: makeMockAi(calls),
      DEDUP_TTL_MS: "15000",
      ESTIMATED_NEURONS_PER_CALL: "250",
    };

    const first = await analyzeChartWithWorkersAi(
      env,
      "AAAA",
      "image/jpeg",
      "2026-12-16T10:00:00Z",
      "same-frame-hash",
      new Date("2026-12-16T10:00:00Z")
    );
    assert.equal(first.deduplicated, false);
    assert.equal(first.usage.requestsToday, 1);
    assert.equal(first.usage.estimatedNeuronsToday, 250);
    assert.equal(first.usage.isEstimated, true);
    assert.equal(first.usage.globalEnforced, false);

    const second = await analyzeChartWithWorkersAi(
      env,
      "AAAA",
      "image/jpeg",
      "2026-12-16T10:00:05Z",
      "same-frame-hash",
      new Date("2026-12-16T10:00:05Z")
    );
    assert.equal(second.deduplicated, true);
    assert.equal(calls.count, 1);
    assert.equal(second.usage.requestsToday, 1);
    assert.equal(second.usage.estimatedNeuronsToday, 250);
  });

  it("enforces daily Neuron budget and resets automatically at 00:00 UTC", async () => {
    const calls = { count: 0 };
    const kv = makeMockKv();
    const env = {
      AI: makeMockAi(calls),
      USAGE_KV: kv,
      DAILY_FREE_NEURON_BUDGET: "500",
      ESTIMATED_NEURONS_PER_CALL: "250",
      DEDUP_TTL_MS: "0",
    };

    const day1a = await analyzeChartWithWorkersAi(
      env,
      "AAAA",
      "image/jpeg",
      "2026-12-16T23:50:00Z",
      "h1",
      new Date("2026-12-16T23:50:00Z")
    );
    assert.equal(day1a.usage.globalEnforced, true);
    assert.equal(day1a.usage.estimatedNeuronsToday, 250);

    const day1b = await analyzeChartWithWorkersAi(
      env,
      "BBBB",
      "image/jpeg",
      "2026-12-16T23:55:00Z",
      "h2",
      new Date("2026-12-16T23:55:00Z")
    );
    assert.equal(day1b.usage.estimatedNeuronsToday, 500);

    await assert.rejects(
      () =>
        analyzeChartWithWorkersAi(
          env,
          "CCCC",
          "image/jpeg",
          "2026-12-16T23:59:00Z",
          "h3",
          new Date("2026-12-16T23:59:00Z")
        ),
      (err: unknown) => {
        const providerErr = err as { httpStatus: number; quotaExhausted: boolean };
        assert.equal(providerErr.httpStatus, 429);
        assert.equal(providerErr.quotaExhausted, true);
        return true;
      }
    );

    // Cross 00:00 UTC boundary -> budget resets cleanly
    const day2 = await analyzeChartWithWorkersAi(
      env,
      "DDDD",
      "image/jpeg",
      "2026-12-17T00:00:05Z",
      "h4",
      new Date("2026-12-17T00:00:05Z")
    );
    assert.equal(day2.usage.utcDay, "2026-12-17");
    assert.equal(day2.usage.requestsToday, 1);
    assert.equal(day2.usage.estimatedNeuronsToday, 250);
  });

  it("uses exact Neuron count if provided and avoids fake responses on non-JSON AI errors", async () => {
    const calls = { count: 0 };
    const envExact = {
      AI: makeMockAi(calls, () => ({
        response: SAMPLE_AI_JSON,
        usage: { neurons: 142 },
      })),
    };

    const res = await analyzeChartWithWorkersAi(
      envExact,
      "AAAA",
      "image/jpeg",
      "2026-12-16T12:00:00Z",
      "exact-1",
      new Date("2026-12-16T12:00:00Z")
    );
    assert.equal(res.usage.estimatedNeuronsToday, 142);
    assert.equal(res.usage.isEstimated, false);

    const healthSnapshot = await getDailyUsageSnapshot(envExact, new Date("2026-12-16T12:00:10Z"));
    assert.equal(healthSnapshot.requestsToday, 1);

    const badAiRes = await worker.fetch(
      makeAnalyzeRequest({ imageBase64: "AAAA", frameHash: "bad-json" }),
      {
        AI: makeMockAi(calls, () => ({ response: "not-valid-json" })),
        MAX_PROVIDER_RETRIES: "0",
      }
    );
    assert.equal(badAiRes.status, 502);
    const badBody = (await badAiRes.json()) as { success: boolean; asset?: string };
    assert.equal(badBody.success, false);
    assert.equal(badBody.asset, undefined);
  });
});

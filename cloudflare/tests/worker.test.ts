import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";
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
  responseOverride?: (calls: number) => unknown | Promise<unknown>
): Ai {
  return {
    async run(_model: string, _input: unknown) {
      callsCounter.count += 1;
      if (responseOverride) {
        return await responseOverride(callsCounter.count);
      }
      return { response: SAMPLE_AI_JSON };
    },
  } as unknown as Ai;
}

function makeSqliteD1(db: DatabaseSync): D1Database {
  const toPositionalSql = (sql: string): string => sql.replace(/\?(\d+)/g, "?$1");

  const makePrepared = (sql: string, boundValues: unknown[] = []): D1PreparedStatement => {
    const normalizedSql = toPositionalSql(sql);
    const executeQuery = () => {
      const stmt = db.prepare(normalizedSql);
      if (/\b(SELECT|RETURNING)\b/i.test(normalizedSql)) {
        const rows = stmt.all(...(boundValues as never[])) as Record<string, unknown>[];
        return {
          success: true,
          results: rows,
          meta: { changes: rows.length },
        };
      }
      const info = stmt.run(...(boundValues as never[]));
      return {
        success: true,
        results: [],
        meta: { changes: Number(info.changes ?? 0) },
      };
    };

    return {
      bind(...values: unknown[]) {
        return makePrepared(sql, values);
      },
      async first<T = unknown>(colName?: string): Promise<T | null> {
        const res = executeQuery();
        const row = res.results[0] as Record<string, unknown> | undefined;
        if (!row) return null;
        if (colName) return (row[colName] as T) ?? null;
        return row as unknown as T;
      },
      async all<T = unknown>(): Promise<D1Result<T>> {
        return executeQuery() as unknown as D1Result<T>;
      },
      async run<T = unknown>(): Promise<D1Result<T>> {
        return executeQuery() as unknown as D1Result<T>;
      },
      async raw<T = unknown[]>(): Promise<T[]> {
        const res = executeQuery();
        return res.results.map((r) => Object.values(r)) as unknown as T[];
      },
      // Internal helper for batch()
      _exec: executeQuery,
    } as unknown as D1PreparedStatement & { _exec: () => unknown };
  };

  return {
    prepare(sql: string) {
      return makePrepared(sql);
    },
    async batch<T = unknown>(statements: D1PreparedStatement[]): Promise<D1Result<T>[]> {
      db.exec("BEGIN IMMEDIATE");
      try {
        const results = statements.map(
          (s) => (s as unknown as { _exec: () => D1Result<T> })._exec()
        );
        db.exec("COMMIT");
        return results;
      } catch (err) {
        db.exec("ROLLBACK");
        throw err;
      }
    },
    async exec(sql: string): Promise<D1ExecResult> {
      db.exec(sql);
      return { count: 1, duration: 1 };
    },
    async dump(): Promise<ArrayBuffer> {
      return new ArrayBuffer(0);
    },
  } as unknown as D1Database;
}

function createMigratedUsageDb(): { sqlite: DatabaseSync; d1: D1Database } {
  const sqlite = new DatabaseSync(":memory:");
  // Pre-seed an unrelated ULTRA LOADER table & row to verify zero interference
  sqlite.exec(`
    CREATE TABLE ultra_loader_packages (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      package_name TEXT NOT NULL,
      version TEXT NOT NULL
    );
    INSERT INTO ultra_loader_packages (package_name, version) VALUES ('ultra-loader-core', '2.1.0');
  `);

  const migrationPath = path.resolve(
    process.cwd(),
    "migrations/0001_create_ultra_ai_trader_daily_usage.sql"
  );
  const migrationSql = fs.readFileSync(migrationPath, "utf8");
  sqlite.exec(migrationSql);

  return { sqlite, d1: makeSqliteD1(sqlite) };
}

function makeAnalyzeRequest(body: Record<string, unknown>, authToken?: string): Request {
  const headers: Record<string, string> = {
    "content-type": "application/json",
    "cf-connecting-ip": "203.0.113.10",
  };
  if (authToken) {
    headers.authorization = `Bearer ${authToken}`;
  }
  return new Request("https://ultra-ai-trading.workers.dev/api/analyze", {
    method: "POST",
    headers,
    body: JSON.stringify(body),
  });
}

describe("ULTRA AI TRADER Cloudflare Worker (D1 Global Atomic Quota)", () => {
  beforeEach(() => {
    resetDailyUsageStateForTests();
    resetRateLimitForTests();
  });

  it("preserves pre-existing ULTRA LOADER tables/data when running D1 migration", () => {
    const { sqlite } = createMigratedUsageDb();
    const row = sqlite
      .prepare("SELECT package_name, version FROM ultra_loader_packages WHERE id = 1")
      .get() as { package_name: string; version: string };
    assert.equal(row.package_name, "ultra-loader-core");
    assert.equal(row.version, "2.1.0");
  });

  it("enforces global atomic 9000 Neuron / 180 request limits in D1 across concurrent calls", async () => {
    const { d1 } = createMigratedUsageDb();
    const calls = { count: 0 };
    const env = {
      AI: makeMockAi(calls, async () => {
        await new Promise((r) => setTimeout(r, 10));
        return { response: SAMPLE_AI_JSON };
      }),
      USAGE_DB: d1,
      DAILY_FREE_NEURON_BUDGET: "9000",
      DAILY_FREE_REQUEST_CAP: "180",
      ESTIMATED_NEURONS_PER_CALL: "250",
      DEDUP_TTL_MS: "0",
    };

    // Pre-populate 34 calls (8500 Neurons) so only 2 slots remain before hitting 9000
    await d1
      .prepare(
        `INSERT INTO ultra_ai_trader_daily_usage (utc_day, requests_today, estimated_neurons_today, exact_calls_today, updated_at)
         VALUES ('2026-12-16', 34, 8500, 0, '2026-12-16T20:00:00Z')`
      )
      .run();

    const now = new Date("2026-12-16T21:00:00Z");
    // Launch 5 concurrent distinct requests -> ONLY 2 may pass atomic D1 reservation
    const settled = await Promise.allSettled([
      analyzeChartWithWorkersAi(env, "AAAA", "image/jpeg", "2026-12-16T21:00:00Z", "h1", now),
      analyzeChartWithWorkersAi(env, "BBBB", "image/jpeg", "2026-12-16T21:00:00Z", "h2", now),
      analyzeChartWithWorkersAi(env, "CCCC", "image/jpeg", "2026-12-16T21:00:00Z", "h3", now),
      analyzeChartWithWorkersAi(env, "DDDD", "image/jpeg", "2026-12-16T21:00:00Z", "h4", now),
      analyzeChartWithWorkersAi(env, "EEEE", "image/jpeg", "2026-12-16T21:00:00Z", "h5", now),
    ]);

    const fulfilled = settled.filter((r) => r.status === "fulfilled");
    const rejected = settled.filter((r) => r.status === "rejected");
    assert.equal(fulfilled.length, 2);
    assert.equal(rejected.length, 3);
    assert.equal(calls.count, 2);

    const snapshot = await getDailyUsageSnapshot(env, now);
    assert.equal(snapshot.globalEnforced, true);
    assert.equal(snapshot.trackingMode, "d1-atomic");
    assert.equal(snapshot.requestsToday, 36);
    assert.equal(snapshot.estimatedNeuronsToday, 9000);
    assert.equal(snapshot.dailyNeuronBudget, 9000);
    assert.equal(snapshot.dailyRequestCap, 180);

    // Cross 00:00 UTC -> new day resets atomically to 0 and allows calls again
    const nextDay = new Date("2026-12-17T00:00:05Z");
    const nextDayRes = await analyzeChartWithWorkersAi(
      env,
      "FFFF",
      "image/jpeg",
      "2026-12-17T00:00:05Z",
      "h6",
      nextDay
    );
    assert.equal(nextDayRes.usage.utcDay, "2026-12-17");
    assert.equal(nextDayRes.usage.requestsToday, 1);
    assert.equal(nextDayRes.usage.estimatedNeuronsToday, 250);
  });

  it("enforces 180 daily request cap even if Neurons remain below 9000", async () => {
    const { d1 } = createMigratedUsageDb();
    const calls = { count: 0 };
    const env = {
      AI: makeMockAi(calls),
      USAGE_DB: d1,
      DAILY_FREE_NEURON_BUDGET: "9000",
      DAILY_FREE_REQUEST_CAP: "180",
      ESTIMATED_NEURONS_PER_CALL: "25",
      DEDUP_TTL_MS: "0",
    };

    await d1
      .prepare(
        `INSERT INTO ultra_ai_trader_daily_usage (utc_day, requests_today, estimated_neurons_today, exact_calls_today, updated_at)
         VALUES ('2026-12-16', 180, 4500, 180, '2026-12-16T20:00:00Z')`
      )
      .run();

    await assert.rejects(
      () =>
        analyzeChartWithWorkersAi(
          env,
          "AAAA",
          "image/jpeg",
          "2026-12-16T21:00:00Z",
          "cap-hit",
          new Date("2026-12-16T21:00:00Z")
        ),
      (err: unknown) => {
        const providerErr = err as { httpStatus: number; quotaExhausted: boolean };
        assert.equal(providerErr.httpStatus, 429);
        assert.equal(providerErr.quotaExhausted, true);
        return true;
      }
    );
    assert.equal(calls.count, 0);
  });

  it("reconciles exact Neurons and releases D1 reservation on transient AI failures", async () => {
    const { d1 } = createMigratedUsageDb();
    const calls = { count: 0 };
    const env = {
      AI: makeMockAi(calls, (callNum) => {
        if (callNum === 1) {
          return { response: SAMPLE_AI_JSON, usage: { neurons: 142 } };
        }
        return { response: "invalid-non-json" };
      }),
      USAGE_DB: d1,
      ESTIMATED_NEURONS_PER_CALL: "250",
      MAX_PROVIDER_RETRIES: "0",
      DEDUP_TTL_MS: "0",
    };

    const now = new Date("2026-12-16T12:00:00Z");
    const okRes = await analyzeChartWithWorkersAi(
      env,
      "AAAA",
      "image/jpeg",
      "2026-12-16T12:00:00Z",
      "exact-d1",
      now
    );
    assert.equal(okRes.usage.estimatedNeuronsToday, 142);
    assert.equal(okRes.usage.isEstimated, false);

    // Second call fails with non-JSON 502 -> pre-reserved slot must be released
    const failedRes = await worker.fetch(
      makeAnalyzeRequest({ imageBase64: "BBBB", frameHash: "fail-release" }),
      env
    );
    assert.equal(failedRes.status, 502);

    const snapshotAfterFailure = await getDailyUsageSnapshot(env, new Date());
    // Wait: analyzeChartWithWorkersAi used `now` ("2026-12-16"), while worker.fetch uses new Date()
    // Let's verify 2026-12-16 still has 1 request and current day (from worker.fetch) released back to 0!
    const dec16Snapshot = await getDailyUsageSnapshot(env, now);
    assert.equal(dec16Snapshot.requestsToday, 1);
    assert.equal(dec16Snapshot.estimatedNeuronsToday, 142);
    assert.equal(snapshotAfterFailure.requestsToday, 0);
  });

  it("allows unauthenticated requests when APP_AUTH_TOKEN is unset, enforces when set, and reports /api/health", async () => {
    const { d1 } = createMigratedUsageDb();
    const calls = { count: 0 };
    const envOpen = {
      AI: makeMockAi(calls),
      USAGE_DB: d1,
      AI_MODEL_ID: "@cf/meta/llama-3.2-11b-vision-instruct",
    };

    const healthRes = await worker.fetch(
      new Request("https://ultra-ai-trading.workers.dev/api/health", { method: "GET" }),
      envOpen
    );
    assert.equal(healthRes.status, 200);
    const healthJson = (await healthRes.json()) as {
      service: string;
      d1Configured: boolean;
      dailyUsage: { trackingMode: string; globalEnforced: boolean; dailyNeuronBudget: number; dailyRequestCap: number };
    };
    assert.equal(healthJson.service, "ultra-ai-trading");
    assert.equal(healthJson.d1Configured, true);
    assert.equal(healthJson.dailyUsage.trackingMode, "d1-atomic");
    assert.equal(healthJson.dailyUsage.globalEnforced, true);
    assert.equal(healthJson.dailyUsage.dailyNeuronBudget, 9000);
    assert.equal(healthJson.dailyUsage.dailyRequestCap, 180);

    const openAnalyze = await worker.fetch(
      makeAnalyzeRequest({ imageBase64: "AAAA", frameHash: "open-1" }),
      envOpen
    );
    assert.equal(openAnalyze.status, 200);

    // Duplicate frame within DEDUP_TTL_MS hits cache without double-charging D1
    const dupAnalyze = await worker.fetch(
      makeAnalyzeRequest({ imageBase64: "AAAA", frameHash: "open-1" }),
      envOpen
    );
    assert.equal(dupAnalyze.status, 200);
    const dupJson = (await dupAnalyze.json()) as { deduplicated: boolean; usage: { requestsToday: number } };
    assert.equal(dupJson.deduplicated, true);
    assert.equal(dupJson.usage.requestsToday, 1);
    assert.equal(calls.count, 1);

    // Optional APP_AUTH_TOKEN enforcement
    const envAuth = { ...envOpen, APP_AUTH_TOKEN: "secret-123" };
    const unauth = await worker.fetch(
      makeAnalyzeRequest({ imageBase64: "BBBB", frameHash: "auth-1" }),
      envAuth
    );
    assert.equal(unauth.status, 401);

    const authed = await worker.fetch(
      makeAnalyzeRequest({ imageBase64: "BBBB", frameHash: "auth-1" }, "secret-123"),
      envAuth
    );
    assert.equal(authed.status, 200);
  });
});

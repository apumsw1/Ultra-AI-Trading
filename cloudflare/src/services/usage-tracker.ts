export interface DailyUsageSnapshot {
  utcDay: string;
  resetAtUtc: string;
  requestsToday: number;
  dailyRequestCap: number;
  estimatedNeuronsToday: number;
  dailyNeuronBudget: number;
  isEstimated: boolean;
  globalEnforced: boolean;
  trackingMode: "d1-atomic" | "kv-shared" | "isolate-memory-fallback";
}

export interface UsageTrackerEnv {
  USAGE_DB?: D1Database;
  USAGE_KV?: KVNamespace;
  DAILY_FREE_REQUEST_CAP?: string;
  DAILY_FREE_NEURON_BUDGET?: string;
  ESTIMATED_NEURONS_PER_CALL?: string;
}

export interface QuotaReservationResult {
  allowed: boolean;
  reservedNeurons: number;
  usage: DailyUsageSnapshot;
  mode: "d1-atomic" | "kv-shared" | "isolate-memory-fallback";
}

interface D1UsageRow {
  utc_day: string;
  requests_today: number;
  estimated_neurons_today: number;
  exact_calls_today: number;
}

interface KvDailyRecord {
  utcDay: string;
  requestsToday: number;
  estimatedNeuronsToday: number;
  isEstimated: boolean;
}

const DEFAULT_REQUEST_CAP = 180;
const DEFAULT_NEURON_BUDGET = 9000;
const DEFAULT_NEURONS_PER_CALL = 250;

let memoryUtcDay = "";
let memoryRequestsToday = 0;
let memoryNeuronsToday = 0;
let memoryExactCallsToday = 0;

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

export function resetUsageTrackerMemoryForTests(): void {
  memoryUtcDay = "";
  memoryRequestsToday = 0;
  memoryNeuronsToday = 0;
  memoryExactCallsToday = 0;
}

function resetMemoryIfNewUtcDay(today: string): void {
  if (memoryUtcDay !== today) {
    memoryUtcDay = today;
    memoryRequestsToday = 0;
    memoryNeuronsToday = 0;
    memoryExactCallsToday = 0;
  }
}

export function resolveBudgetLimits(env: UsageTrackerEnv): {
  requestCap: number;
  neuronBudget: number;
  fallbackNeuronsPerCall: number;
} {
  return {
    requestCap: clampInt(env.DAILY_FREE_REQUEST_CAP, DEFAULT_REQUEST_CAP, 1, 5000),
    neuronBudget: clampInt(env.DAILY_FREE_NEURON_BUDGET, DEFAULT_NEURON_BUDGET, 100, 10000),
    fallbackNeuronsPerCall: clampInt(env.ESTIMATED_NEURONS_PER_CALL, DEFAULT_NEURONS_PER_CALL, 25, 2000),
  };
}

function d1RowToSnapshot(
  row: D1UsageRow | null,
  today: string,
  resetAtUtc: string,
  requestCap: number,
  neuronBudget: number
): DailyUsageSnapshot {
  const requests = row ? Number(row.requests_today) || 0 : 0;
  const neurons = row ? Number(row.estimated_neurons_today) || 0 : 0;
  const exactCalls = row ? Number(row.exact_calls_today) || 0 : 0;
  return {
    utcDay: today,
    resetAtUtc,
    requestsToday: requests,
    dailyRequestCap: requestCap,
    estimatedNeuronsToday: neurons,
    dailyNeuronBudget: neuronBudget,
    isEstimated: requests === 0 ? false : requests > exactCalls,
    globalEnforced: true,
    trackingMode: "d1-atomic",
  };
}

export async function getDailyUsageSnapshot(
  env: UsageTrackerEnv | string | undefined,
  now: Date = new Date()
): Promise<DailyUsageSnapshot> {
  const resolvedEnv: UsageTrackerEnv =
    typeof env === "string" ? { DAILY_FREE_REQUEST_CAP: env } : env ?? {};

  const today = getUtcDayKey(now);
  const resetAtUtc = getNextUtcResetIso(now);
  const { requestCap, neuronBudget } = resolveBudgetLimits(resolvedEnv);

  if (resolvedEnv.USAGE_DB) {
    const row = await resolvedEnv.USAGE_DB.prepare(
      `SELECT utc_day, requests_today, estimated_neurons_today, exact_calls_today
       FROM ultra_ai_trader_daily_usage
       WHERE utc_day = ?1`
    )
      .bind(today)
      .first<D1UsageRow>();

    return d1RowToSnapshot(row, today, resetAtUtc, requestCap, neuronBudget);
  }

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
      // Fall through to isolate memory if KV read fails
    }
  }

  resetMemoryIfNewUtcDay(today);
  return {
    utcDay: today,
    resetAtUtc,
    requestsToday: memoryRequestsToday,
    dailyRequestCap: requestCap,
    estimatedNeuronsToday: memoryNeuronsToday,
    dailyNeuronBudget: neuronBudget,
    isEstimated: memoryRequestsToday === 0 ? true : memoryRequestsToday > memoryExactCallsToday,
    globalEnforced: false,
    trackingMode: "isolate-memory-fallback",
  };
}

/**
 * Atomically reserves 1 daily request slot and `fallbackNeuronsPerCall` Neurons
 * before calling Cloudflare Workers AI. Prevents concurrent race conditions when D1 is bound.
 */
export async function reserveDailyQuota(
  env: UsageTrackerEnv,
  now: Date = new Date()
): Promise<QuotaReservationResult> {
  const today = getUtcDayKey(now);
  const resetAtUtc = getNextUtcResetIso(now);
  const nowIso = now.toISOString();
  const { requestCap, neuronBudget, fallbackNeuronsPerCall } = resolveBudgetLimits(env);

  if (env.USAGE_DB) {
    const db = env.USAGE_DB;
    const batchResults = await db.batch<D1UsageRow>([
      db
        .prepare(
          `INSERT INTO ultra_ai_trader_daily_usage (
             utc_day, requests_today, estimated_neurons_today, exact_calls_today, updated_at
           ) VALUES (?1, 0, 0, 0, ?2)
           ON CONFLICT(utc_day) DO NOTHING`
        )
        .bind(today, nowIso),
      db
        .prepare(
          `UPDATE ultra_ai_trader_daily_usage
           SET
             requests_today = requests_today + 1,
             estimated_neurons_today = estimated_neurons_today + ?2,
             updated_at = ?3
           WHERE utc_day = ?1
             AND requests_today < ?4
             AND (estimated_neurons_today + ?2) <= ?5
           RETURNING utc_day, requests_today, estimated_neurons_today, exact_calls_today`
        )
        .bind(today, fallbackNeuronsPerCall, nowIso, requestCap, neuronBudget),
    ]);

    const reservedRow = batchResults[1]?.results?.[0] ?? null;
    if (reservedRow) {
      return {
        allowed: true,
        reservedNeurons: fallbackNeuronsPerCall,
        usage: d1RowToSnapshot(reservedRow, today, resetAtUtc, requestCap, neuronBudget),
        mode: "d1-atomic",
      };
    }

    const currentRow = await db
      .prepare(
        `SELECT utc_day, requests_today, estimated_neurons_today, exact_calls_today
         FROM ultra_ai_trader_daily_usage
         WHERE utc_day = ?1`
      )
      .bind(today)
      .first<D1UsageRow>();

    return {
      allowed: false,
      reservedNeurons: 0,
      usage: d1RowToSnapshot(currentRow, today, resetAtUtc, requestCap, neuronBudget),
      mode: "d1-atomic",
    };
  }

  if (env.USAGE_KV) {
    const current = (await env.USAGE_KV.get(`usage:${today}`, "json")) as KvDailyRecord | null;
    const baseRequests = current && current.utcDay === today ? current.requestsToday : 0;
    const baseNeurons = current && current.utcDay === today ? current.estimatedNeuronsToday : 0;
    const baseEstimated = current && current.utcDay === today ? current.isEstimated : false;

    if (baseRequests >= requestCap || baseNeurons + fallbackNeuronsPerCall > neuronBudget) {
      return {
        allowed: false,
        reservedNeurons: 0,
        usage: {
          utcDay: today,
          resetAtUtc,
          requestsToday: baseRequests,
          dailyRequestCap: requestCap,
          estimatedNeuronsToday: baseNeurons,
          dailyNeuronBudget: neuronBudget,
          isEstimated: baseEstimated,
          globalEnforced: true,
          trackingMode: "kv-shared",
        },
        mode: "kv-shared",
      };
    }

    const updated: KvDailyRecord = {
      utcDay: today,
      requestsToday: baseRequests + 1,
      estimatedNeuronsToday: baseNeurons + fallbackNeuronsPerCall,
      isEstimated: true,
    };
    await env.USAGE_KV.put(`usage:${today}`, JSON.stringify(updated), {
      expirationTtl: 172_800,
    });

    return {
      allowed: true,
      reservedNeurons: fallbackNeuronsPerCall,
      usage: {
        utcDay: today,
        resetAtUtc,
        requestsToday: updated.requestsToday,
        dailyRequestCap: requestCap,
        estimatedNeuronsToday: updated.estimatedNeuronsToday,
        dailyNeuronBudget: neuronBudget,
        isEstimated: updated.isEstimated,
        globalEnforced: true,
        trackingMode: "kv-shared",
      },
      mode: "kv-shared",
    };
  }

  resetMemoryIfNewUtcDay(today);
  if (
    memoryRequestsToday >= requestCap ||
    memoryNeuronsToday + fallbackNeuronsPerCall > neuronBudget
  ) {
    return {
      allowed: false,
      reservedNeurons: 0,
      usage: {
        utcDay: today,
        resetAtUtc,
        requestsToday: memoryRequestsToday,
        dailyRequestCap: requestCap,
        estimatedNeuronsToday: memoryNeuronsToday,
        dailyNeuronBudget: neuronBudget,
        isEstimated: memoryRequestsToday === 0 ? true : memoryRequestsToday > memoryExactCallsToday,
        globalEnforced: false,
        trackingMode: "isolate-memory-fallback",
      },
      mode: "isolate-memory-fallback",
    };
  }

  memoryRequestsToday += 1;
  memoryNeuronsToday += fallbackNeuronsPerCall;
  return {
    allowed: true,
    reservedNeurons: fallbackNeuronsPerCall,
    usage: {
      utcDay: today,
      resetAtUtc,
      requestsToday: memoryRequestsToday,
      dailyRequestCap: requestCap,
      estimatedNeuronsToday: memoryNeuronsToday,
      dailyNeuronBudget: neuronBudget,
      isEstimated: true,
      globalEnforced: false,
      trackingMode: "isolate-memory-fallback",
    },
    mode: "isolate-memory-fallback",
  };
}

/**
 * Reconciles a completed inference with exact Neuron counts when returned by Workers AI.
 */
export async function reconcileQuotaSuccess(
  env: UsageTrackerEnv,
  reservation: QuotaReservationResult,
  actualNeurons: number,
  isExact: boolean,
  now: Date = new Date()
): Promise<DailyUsageSnapshot> {
  const today = getUtcDayKey(now);
  const resetAtUtc = getNextUtcResetIso(now);
  const nowIso = now.toISOString();
  const { requestCap, neuronBudget } = resolveBudgetLimits(env);
  const neuronDelta = actualNeurons - reservation.reservedNeurons;

  if (env.USAGE_DB) {
    // Skip redundant write when fallback estimate matches reserved value and no exact count exists
    if (!isExact && neuronDelta === 0) {
      return reservation.usage;
    }

    const updatedRow = await env.USAGE_DB.prepare(
      `UPDATE ultra_ai_trader_daily_usage
       SET
         estimated_neurons_today = MAX(0, estimated_neurons_today + ?2),
         exact_calls_today = exact_calls_today + ?3,
         updated_at = ?4
       WHERE utc_day = ?1
       RETURNING utc_day, requests_today, estimated_neurons_today, exact_calls_today`
    )
      .bind(today, neuronDelta, isExact ? 1 : 0, nowIso)
      .first<D1UsageRow>();

    return d1RowToSnapshot(updatedRow, today, resetAtUtc, requestCap, neuronBudget);
  }

  if (env.USAGE_KV) {
    if (!isExact && neuronDelta === 0) {
      return reservation.usage;
    }
    const current = (await env.USAGE_KV.get(`usage:${today}`, "json")) as KvDailyRecord | null;
    const baseRequests = current && current.utcDay === today ? current.requestsToday : reservation.usage.requestsToday;
    const baseNeurons = current && current.utcDay === today ? current.estimatedNeuronsToday : reservation.usage.estimatedNeuronsToday;
    const reconciledNeurons = Math.max(0, baseNeurons + neuronDelta);
    const updated: KvDailyRecord = {
      utcDay: today,
      requestsToday: baseRequests,
      estimatedNeuronsToday: reconciledNeurons,
      isEstimated: !isExact,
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
  }

  resetMemoryIfNewUtcDay(today);
  memoryNeuronsToday = Math.max(0, memoryNeuronsToday + neuronDelta);
  if (isExact) {
    memoryExactCallsToday += 1;
  }
  return {
    utcDay: today,
    resetAtUtc,
    requestsToday: memoryRequestsToday,
    dailyRequestCap: requestCap,
    estimatedNeuronsToday: memoryNeuronsToday,
    dailyNeuronBudget: neuronBudget,
    isEstimated: memoryRequestsToday > memoryExactCallsToday,
    globalEnforced: false,
    trackingMode: "isolate-memory-fallback",
  };
}

/**
 * Releases the pre-reserved slot if Workers AI failed with a non-quota transient error
 * so failed requests do not permanently consume the user's free daily quota.
 */
export async function releaseQuotaReservation(
  env: UsageTrackerEnv,
  reservation: QuotaReservationResult,
  now: Date = new Date()
): Promise<void> {
  if (!reservation.allowed || reservation.reservedNeurons <= 0) return;

  const today = getUtcDayKey(now);
  const nowIso = now.toISOString();

  if (env.USAGE_DB) {
    await env.USAGE_DB.prepare(
      `UPDATE ultra_ai_trader_daily_usage
       SET
         requests_today = MAX(0, requests_today - 1),
         estimated_neurons_today = MAX(0, estimated_neurons_today - ?2),
         updated_at = ?3
       WHERE utc_day = ?1`
    )
      .bind(today, reservation.reservedNeurons, nowIso)
      .run();
    return;
  }

  if (env.USAGE_KV) {
    const current = (await env.USAGE_KV.get(`usage:${today}`, "json")) as KvDailyRecord | null;
    if (current && current.utcDay === today) {
      const updated: KvDailyRecord = {
        utcDay: today,
        requestsToday: Math.max(0, current.requestsToday - 1),
        estimatedNeuronsToday: Math.max(0, current.estimatedNeuronsToday - reservation.reservedNeurons),
        isEstimated: current.isEstimated,
      };
      await env.USAGE_KV.put(`usage:${today}`, JSON.stringify(updated), {
        expirationTtl: 172_800,
      });
    }
    return;
  }

  resetMemoryIfNewUtcDay(today);
  memoryRequestsToday = Math.max(0, memoryRequestsToday - 1);
  memoryNeuronsToday = Math.max(0, memoryNeuronsToday - reservation.reservedNeurons);
}

function clampInt(raw: string | undefined, fallback: number, min: number, max: number): number {
  const num = Number(raw);
  if (!Number.isFinite(num)) return fallback;
  return Math.max(min, Math.min(max, Math.round(num)));
}

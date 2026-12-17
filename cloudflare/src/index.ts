import { handleAnalyzeRoute, jsonResponse, AnalyzeEnv } from "./routes/analyze";
import { getDailyUsageSnapshot } from "./services/ai-provider";

export interface Env extends AnalyzeEnv {
  APP_AUTH_TOKEN?: string;
  RATE_LIMIT_MAX_PER_MINUTE?: string;
}

const rateWindowMap = new Map<string, { count: number; windowStartMs: number }>();

function checkRateLimit(clientKey: string, maxPerMinute: number): boolean {
  const now = Date.now();
  const entry = rateWindowMap.get(clientKey);
  if (!entry || now - entry.windowStartMs >= 60_000) {
    if (rateWindowMap.size > 1000) {
      rateWindowMap.clear();
    }
    rateWindowMap.set(clientKey, { count: 1, windowStartMs: now });
    return true;
  }
  if (entry.count >= maxPerMinute) {
    return false;
  }
  entry.count += 1;
  return true;
}

function constantTimeEquals(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

function isAuthorized(request: Request, env: Env): boolean {
  const expectedToken = env.APP_AUTH_TOKEN?.trim();
  // APP_AUTH_TOKEN is optional; allow requests when unset.
  if (!expectedToken) {
    return true;
  }
  const authHeader = request.headers.get("authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) {
    return false;
  }
  const provided = authHeader.slice("Bearer ".length).trim();
  return constantTimeEquals(provided, expectedToken);
}

export function resetRateLimitForTests(): void {
  rateWindowMap.clear();
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);

    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204 });
    }

    if (url.pathname === "/api/health" && request.method === "GET") {
      const modelId = env.AI_MODEL_ID?.trim() || "@cf/meta/llama-3.2-11b-vision-instruct";
      const usage = await getDailyUsageSnapshot(env);
      const authRequired = Boolean(env.APP_AUTH_TOKEN?.trim());

      return jsonResponse(
        {
          ok: true,
          service: "ultra-ai-trading",
          plan: "cloudflare-free",
          provider: "cloudflare-workers-ai",
          model: modelId,
          providerConfigured: Boolean(env.AI),
          d1Configured: Boolean(env.USAGE_DB),
          authRequired,
          authConfigured: authRequired,
          dailyUsage: usage,
          timestamp: new Date().toISOString(),
        },
        200
      );
    }

    if (url.pathname === "/api/analyze" && request.method === "POST") {
      if (!isAuthorized(request, env)) {
        return jsonResponse({ success: false, error: "Unauthorized request." }, 401);
      }

      const clientIp = request.headers.get("cf-connecting-ip") ?? "unknown";
      const limit = Number(env.RATE_LIMIT_MAX_PER_MINUTE ?? 12) || 12;
      if (!checkRateLimit(clientIp, limit)) {
        return jsonResponse(
          {
            success: false,
            quotaExhausted: false,
            error: "Per-minute request throttle reached. Waiting for next interval.",
          },
          429
        );
      }

      return handleAnalyzeRoute(request, env);
    }

    return jsonResponse({ success: false, error: "Route not found." }, 404);
  },
};

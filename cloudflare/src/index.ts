import { handleAnalyzeRoute, jsonResponse, AnalyzeEnv } from "./routes/analyze";

export interface Env extends AnalyzeEnv {
  APP_AUTH_TOKEN?: string;
  RATE_LIMIT_MAX_PER_MINUTE?: string;
}

const rateWindowMap = new Map<string, { count: number; windowStartMs: number }>();

function checkRateLimit(clientKey: string, maxPerMinute: number): boolean {
  const now = Date.now();
  const entry = rateWindowMap.get(clientKey);
  if (!entry || now - entry.windowStartMs >= 60_000) {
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
  if (!expectedToken) {
    // Reject unconfigured auth tokens in production until APP_AUTH_TOKEN secret is set
    return false;
  }
  const authHeader = request.headers.get("authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) {
    return false;
  }
  const provided = authHeader.slice("Bearer ".length).trim();
  return constantTimeEquals(provided, expectedToken);
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);

    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204 });
    }

    if (url.pathname === "/api/health" && request.method === "GET") {
      const configured = Boolean(
        env.AI_PROVIDER_URL?.trim() && env.AI_MODEL_ID?.trim() && env.AI_API_KEY?.trim()
      );
      return jsonResponse(
        {
          ok: true,
          service: "ultra-ai-trader-worker",
          providerConfigured: configured,
          authConfigured: Boolean(env.APP_AUTH_TOKEN?.trim()),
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
      const limit = Number(env.RATE_LIMIT_MAX_PER_MINUTE ?? 20) || 20;
      if (!checkRateLimit(clientIp, limit)) {
        return jsonResponse({ success: false, error: "Rate limit exceeded." }, 429);
      }

      return handleAnalyzeRoute(request, env);
    }

    return jsonResponse({ success: false, error: "Route not found." }, 404);
  },
};

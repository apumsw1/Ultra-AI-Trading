import { validateAnalyzeRequest } from "../schemas/analysis-schema";
import {
  analyzeChartWithWorkersAi,
  ProviderEnv,
  ProviderError,
} from "../services/ai-provider";

export interface AnalyzeEnv extends ProviderEnv {
  MAX_IMAGE_BYTES?: string;
}

export async function handleAnalyzeRoute(request: Request, env: AnalyzeEnv): Promise<Response> {
  const contentType = request.headers.get("content-type") ?? "";
  if (!contentType.toLowerCase().includes("application/json")) {
    return jsonResponse({ success: false, error: "Content-Type must be application/json." }, 415);
  }

  const maxBytes = Number(env.MAX_IMAGE_BYTES ?? 360_000) || 360_000;
  const contentLengthHeader = request.headers.get("content-length");
  if (contentLengthHeader && Number(contentLengthHeader) > maxBytes * 1.6) {
    return jsonResponse({ success: false, error: "Request payload too large." }, 413);
  }

  let parsedBody: unknown;
  try {
    parsedBody = await request.json();
  } catch {
    return jsonResponse({ success: false, error: "Malformed JSON request body." }, 400);
  }

  const validation = validateAnalyzeRequest(parsedBody, maxBytes);
  if (!validation.ok) {
    return jsonResponse({ success: false, error: validation.error }, validation.status);
  }

  const { imageBase64, mimeType, capturedAt, frameHash } = validation.data;
  const timestamp = capturedAt ?? new Date().toISOString();

  try {
    // Ephemeral in-memory inference; screenshots are never stored.
    const analysis = await analyzeChartWithWorkersAi(
      env,
      imageBase64,
      mimeType ?? "image/jpeg",
      timestamp,
      frameHash
    );
    return jsonResponse(analysis, 200);
  } catch (err) {
    if (err instanceof ProviderError) {
      return jsonResponse(
        {
          success: false,
          quotaExhausted: err.quotaExhausted,
          error: err.message,
          ...(err.usage ? { usage: err.usage } : {}),
        },
        err.httpStatus
      );
    }
    const message = err instanceof Error ? err.message : "Workers AI analysis failed.";
    return jsonResponse({ success: false, quotaExhausted: false, error: message }, 502);
  }
}

export function jsonResponse(body: unknown, status: number): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}

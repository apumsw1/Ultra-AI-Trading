import { validateAnalyzeRequest } from "../schemas/analysis-schema";
import { analyzeChartWithProvider, ProviderEnv } from "../services/ai-provider";

export interface AnalyzeEnv extends ProviderEnv {
  MAX_IMAGE_BYTES?: string;
}

export async function handleAnalyzeRoute(request: Request, env: AnalyzeEnv): Promise<Response> {
  const contentType = request.headers.get("content-type") ?? "";
  if (!contentType.toLowerCase().includes("application/json")) {
    return jsonResponse({ success: false, error: "Content-Type must be application/json." }, 415);
  }

  const maxBytes = Number(env.MAX_IMAGE_BYTES ?? 600_000) || 600_000;
  const contentLengthHeader = request.headers.get("content-length");
  if (contentLengthHeader && Number(contentLengthHeader) > maxBytes * 1.5) {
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

  const { imageBase64, mimeType, capturedAt } = validation.data;
  const timestamp = capturedAt ?? new Date().toISOString();

  try {
    // Screenshots are processed ephemerally in memory and never persisted.
    const analysis = await analyzeChartWithProvider(
      env,
      imageBase64,
      mimeType ?? "image/jpeg",
      timestamp
    );
    return jsonResponse(analysis, 200);
  } catch (err) {
    const message = err instanceof Error ? err.message : "AI analysis failed.";
    const isTimeout = err instanceof Error && err.name === "AbortError";
    return jsonResponse(
      {
        success: false,
        error: isTimeout ? "AI provider request timed out." : message,
      },
      isTimeout ? 504 : 502
    );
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

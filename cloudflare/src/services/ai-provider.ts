import {
  ChartAnalysisResponse,
  sanitizeAnalysisResponse,
} from "../schemas/analysis-schema";

export interface ProviderEnv {
  AI_PROVIDER_URL?: string;
  AI_MODEL_ID?: string;
  AI_API_KEY?: string;
}

const CHART_ANALYSIS_SYSTEM_PROMPT = `You are a visual trading chart analyst for ULTRA AI TRADER.
Analyze ONLY what is clearly visible and readable in the provided screenshot.
STRICT RULES:
1. NEVER invent prices, indicator values (RSI/MACD/MA), asset symbols, or timeframes.
2. If the screenshot is blurry, cropped, dark, non-chart, or lacks readable chart details, set "insufficientInformation": true and include "Insufficient visual information." in observations and reasoningSummary.
3. Never present predictions as guaranteed outcomes. Always include a risk warning and invalidating conditions.
4. Return ONLY valid JSON matching this exact schema:
{
  "success": true,
  "timestamp": "ISO-8601",
  "asset": "string or UNKNOWN",
  "timeframe": "string or UNKNOWN",
  "currentPrice": "string or UNREADABLE",
  "trend": "BULLISH | BEARISH | NEUTRAL",
  "trendStrength": "string",
  "confidence": 0-100,
  "support": ["string"],
  "resistance": ["string"],
  "observations": ["string"],
  "breakoutPossibility": "string",
  "pullbackPossibility": "string",
  "candlestickPatterns": ["string"],
  "momentum": "string",
  "volatility": "string",
  "movingAverages": "string (only if identifiable)",
  "rsiMacd": "string (only if visible and readable)",
  "bullishScenario": "string",
  "bearishScenario": "string",
  "invalidatingConditions": "string",
  "riskWarning": "string",
  "reasoningSummary": "string",
  "insufficientInformation": boolean
}`;

export async function analyzeChartWithProvider(
  env: ProviderEnv,
  imageBase64: string,
  mimeType: string,
  capturedAt: string
): Promise<ChartAnalysisResponse> {
  const providerUrl = env.AI_PROVIDER_URL?.trim();
  const modelId = env.AI_MODEL_ID?.trim();
  const apiKey = env.AI_API_KEY?.trim();

  if (!providerUrl || !modelId || !apiKey) {
    throw new Error(
      "AI provider is not configured. Set AI_PROVIDER_URL, AI_MODEL_ID, and secret AI_API_KEY in Cloudflare Worker settings."
    );
  }

  const controller = new AbortController();
  const timeoutId = setTimeout(() => controller.abort(), 20_000);

  try {
    // OpenAI-compatible multimodal chat-completions payload (adaptable to any configured vision gateway)
    const response = await fetch(providerUrl, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${apiKey}`,
      },
      signal: controller.signal,
      body: JSON.stringify({
        model: modelId,
        temperature: 0.1,
        max_tokens: 900,
        response_format: { type: "json_object" },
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
                image_url: {
                  url: `data:${mimeType};base64,${imageBase64}`,
                  detail: "high",
                },
              },
            ],
          },
        ],
      }),
    });

    if (!response.ok) {
      const errText = await response.text().catch(() => "");
      throw new Error(`Vision provider returned HTTP ${response.status}: ${errText.slice(0, 200)}`);
    }

    const providerJson = (await response.json()) as {
      choices?: Array<{ message?: { content?: string } }>;
    };

    const rawContent = providerJson?.choices?.[0]?.message?.content;
    if (!rawContent) {
      throw new Error("Vision provider returned empty content.");
    }

    const cleanedJson = rawContent
      .replace(/^```json\s*/i, "")
      .replace(/^```\s*/i, "")
      .replace(/\s*```$/i, "")
      .trim();

    const parsed = JSON.parse(cleanedJson) as unknown;
    return sanitizeAnalysisResponse(parsed, capturedAt);
  } finally {
    clearTimeout(timeoutId);
  }
}

export type TrendDirection = "BULLISH" | "BEARISH" | "NEUTRAL";

export interface AnalyzeRequestBody {
  imageBase64: string;
  mimeType?: string;
  capturedAt?: string;
  frameHash?: string;
  frameWidth?: number;
  frameHeight?: number;
  clientVersion?: string;
}

export interface ChartAnalysisResponse {
  success: boolean;
  timestamp: string;
  asset: string;
  timeframe: string;
  currentPrice: string;
  trend: TrendDirection;
  trendStrength: string;
  confidence: number;
  support: string[];
  resistance: string[];
  observations: string[];
  breakoutPossibility: string;
  pullbackPossibility: string;
  candlestickPatterns: string[];
  momentum: string;
  volatility: string;
  movingAverages: string;
  rsiMacd: string;
  bullishScenario: string;
  bearishScenario: string;
  invalidatingConditions: string;
  riskWarning: string;
  reasoningSummary: string;
  insufficientInformation: boolean;
}

export const CHART_ANALYSIS_JSON_SCHEMA = {
  type: "object",
  properties: {
    asset: { type: "string", description: "Visible ticker/pair symbol or UNKNOWN if unreadable." },
    timeframe: { type: "string", description: "Visible chart timeframe (e.g. 5m, 15m, 1H) or UNKNOWN." },
    currentPrice: { type: "string", description: "Visible current price or UNREADABLE." },
    trend: { type: "string", enum: ["BULLISH", "BEARISH", "NEUTRAL"] },
    trendStrength: { type: "string" },
    confidence: { type: "integer", minimum: 0, maximum: 100 },
    support: { type: "array", items: { type: "string" } },
    resistance: { type: "array", items: { type: "string" } },
    observations: { type: "array", items: { type: "string" } },
    breakoutPossibility: { type: "string" },
    pullbackPossibility: { type: "string" },
    candlestickPatterns: { type: "array", items: { type: "string" } },
    momentum: { type: "string" },
    volatility: { type: "string" },
    movingAverages: { type: "string" },
    rsiMacd: { type: "string" },
    bullishScenario: { type: "string" },
    bearishScenario: { type: "string" },
    invalidatingConditions: { type: "string" },
    riskWarning: { type: "string" },
    reasoningSummary: { type: "string" },
    insufficientInformation: { type: "boolean" },
  },
  required: [
    "asset",
    "timeframe",
    "currentPrice",
    "trend",
    "trendStrength",
    "confidence",
    "support",
    "resistance",
    "observations",
    "breakoutPossibility",
    "pullbackPossibility",
    "candlestickPatterns",
    "momentum",
    "volatility",
    "movingAverages",
    "rsiMacd",
    "bullishScenario",
    "bearishScenario",
    "invalidatingConditions",
    "riskWarning",
    "reasoningSummary",
    "insufficientInformation",
  ],
} as const;

const ALLOWED_MIME_TYPES = new Set(["image/jpeg", "image/png", "image/webp"]);

export function validateAnalyzeRequest(
  raw: unknown,
  maxImageBytes: number
): { ok: true; data: AnalyzeRequestBody } | { ok: false; error: string; status: number } {
  if (!raw || typeof raw !== "object") {
    return { ok: false, error: "Request body must be a JSON object.", status: 400 };
  }

  const body = raw as Record<string, unknown>;
  const rawBase64 = typeof body.imageBase64 === "string" ? body.imageBase64.trim() : "";
  // Strip optional data URL prefix if present
  const imageBase64 = rawBase64.replace(/^data:image\/[a-zA-Z+]+;base64,/, "");
  if (!imageBase64) {
    return { ok: false, error: "Missing 'imageBase64' payload.", status: 400 };
  }

  const mimeType = typeof body.mimeType === "string" ? body.mimeType.trim() : "image/jpeg";
  if (!ALLOWED_MIME_TYPES.has(mimeType)) {
    return { ok: false, error: "Unsupported image mimeType.", status: 415 };
  }

  // Approximate decoded byte length from Base64
  const estimatedBytes = Math.ceil((imageBase64.length * 3) / 4);
  if (estimatedBytes > maxImageBytes) {
    return {
      ok: false,
      error: `Image size (${estimatedBytes} bytes) exceeds max limit (${maxImageBytes} bytes).`,
      status: 413,
    };
  }

  return {
    ok: true,
    data: {
      imageBase64,
      mimeType,
      capturedAt: typeof body.capturedAt === "string" ? body.capturedAt : new Date().toISOString(),
      frameHash:
        typeof body.frameHash === "string" && body.frameHash.trim().length > 0
          ? body.frameHash.trim()
          : undefined,
      frameWidth: typeof body.frameWidth === "number" ? body.frameWidth : undefined,
      frameHeight: typeof body.frameHeight === "number" ? body.frameHeight : undefined,
      clientVersion: typeof body.clientVersion === "string" ? body.clientVersion : "1.0.0",
    },
  };
}

export function sanitizeAnalysisResponse(
  raw: unknown,
  fallbackTimestamp: string
): ChartAnalysisResponse {
  const obj = raw && typeof raw === "object" ? (raw as Record<string, unknown>) : {};

  const str = (key: string, fallback: string): string => {
    const val = obj[key];
    return typeof val === "string" && val.trim().length > 0 ? val.trim() : fallback;
  };

  const strList = (key: string): string[] => {
    const val = obj[key];
    if (!Array.isArray(val)) return [];
    return val
      .filter((item): item is string => typeof item === "string")
      .map((s) => s.trim())
      .filter((s) => s.length > 0);
  };

  const rawTrend = str("trend", "NEUTRAL").toUpperCase();
  const trend: TrendDirection =
    rawTrend === "BULLISH" || rawTrend === "BEARISH" ? rawTrend : "NEUTRAL";

  const rawConfidence = typeof obj.confidence === "number" ? obj.confidence : 0;
  const confidence = Math.max(0, Math.min(100, Math.round(rawConfidence)));
  const insufficientInformation = Boolean(obj.insufficientInformation);

  const observations = strList("observations");
  if (insufficientInformation && observations.length === 0) {
    observations.push("Insufficient visual information.");
  }

  return {
    success: true,
    timestamp: str("timestamp", fallbackTimestamp),
    asset: str("asset", "UNKNOWN"),
    timeframe: str("timeframe", "UNKNOWN"),
    currentPrice: str("currentPrice", "UNREADABLE"),
    trend,
    trendStrength: str("trendStrength", insufficientInformation ? "Uncertain" : "Moderate"),
    confidence,
    support: strList("support"),
    resistance: strList("resistance"),
    observations,
    breakoutPossibility: str("breakoutPossibility", "Uncertain"),
    pullbackPossibility: str("pullbackPossibility", "Uncertain"),
    candlestickPatterns: strList("candlestickPatterns"),
    momentum: str("momentum", "Unknown"),
    volatility: str("volatility", "Unknown"),
    movingAverages: str("movingAverages", "Not identifiable"),
    rsiMacd: str("rsiMacd", "Not visible"),
    bullishScenario: str(
      "bullishScenario",
      insufficientInformation ? "Insufficient visual information." : "No bullish scenario observed."
    ),
    bearishScenario: str(
      "bearishScenario",
      insufficientInformation ? "Insufficient visual information." : "No bearish scenario observed."
    ),
    invalidatingConditions: str(
      "invalidatingConditions",
      "A clear structural break invalidates the projected scenario."
    ),
    riskWarning: str(
      "riskWarning",
      "Visual analysis is informational only and never guarantees future market outcomes."
    ),
    reasoningSummary: str(
      "reasoningSummary",
      insufficientInformation
        ? "Insufficient visual information."
        : observations[0] ?? "Chart observation completed."
    ),
    insufficientInformation,
  };
}

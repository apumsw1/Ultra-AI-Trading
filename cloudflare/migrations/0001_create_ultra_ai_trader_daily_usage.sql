-- ULTRA AI TRADER: Daily Cloudflare Workers AI usage & atomic quota table.
-- Safe for existing D1 databases (such as ULTRA LOADER): uses an isolated
-- table name and never alters, drops, or reads any pre-existing tables.

CREATE TABLE IF NOT EXISTS ultra_ai_trader_daily_usage (
  utc_day TEXT PRIMARY KEY NOT NULL,
  requests_today INTEGER NOT NULL DEFAULT 0,
  estimated_neurons_today INTEGER NOT NULL DEFAULT 0,
  exact_calls_today INTEGER NOT NULL DEFAULT 0,
  updated_at TEXT NOT NULL
);

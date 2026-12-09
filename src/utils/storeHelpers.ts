import type { KharchaTransaction } from '../../modules/kharcha-engine';
import type { ThemeMode } from '../theme/tokens';
import { sanitizeMerchantCategoryMap, type MerchantCategoryMap } from './merchantCategory.ts';

const DAY_MS = 24 * 60 * 60 * 1000;

export function computeSmsDrainSinceMs(lastSmsSyncMs: number | null | undefined, nowMs = Date.now()): number {
  const floorMs = nowMs - 30 * DAY_MS;
  if (
    typeof lastSmsSyncMs !== 'number' ||
    !Number.isFinite(lastSmsSyncMs) ||
    lastSmsSyncMs <= 0 ||
    lastSmsSyncMs > nowMs
  ) {
    return floorMs;
  }
  return Math.max(lastSmsSyncMs - 60_000, floorMs);
}

export interface BackupSettingsSnapshot {
  monthlyLimitPaise: number;
  categoryLimitsPaise: Record<string, number>;
  themeMode: ThemeMode;
  stealth: boolean;
  hapticsEnabled: boolean;
  merchantCategories?: MerchantCategoryMap;
}

export function buildBackupPayload(
  snapshot: BackupSettingsSnapshot & { transactions: KharchaTransaction[] }
) {
  return {
    version: 1,
    exportedAt: new Date().toISOString(),
    monthlyLimitPaise: snapshot.monthlyLimitPaise,
    categoryLimitsPaise: snapshot.categoryLimitsPaise,
    themeMode: snapshot.themeMode,
    stealth: snapshot.stealth,
    hapticsEnabled: snapshot.hapticsEnabled,
    ...(snapshot.merchantCategories ? { merchantCategories: snapshot.merchantCategories } : {}),
    transactions: snapshot.transactions,
  };
}

export function sanitizeCategoryLimits(raw: unknown): Record<string, number> | null {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  const clean: Record<string, number> = {};
  for (const [k, v] of Object.entries(raw as Record<string, unknown>)) {
    if (typeof v === 'number' && Number.isFinite(v) && v > 0) {
      clean[k] = Math.round(v);
    }
  }
  return clean;
}

export function extractBackupSettingsPatch(
  parsed: {
    monthlyLimitPaise?: unknown;
    categoryLimitsPaise?: unknown;
    themeMode?: unknown;
    stealth?: unknown;
    hapticsEnabled?: unknown;
    merchantCategories?: unknown;
  },
  current: BackupSettingsSnapshot
): BackupSettingsSnapshot {
  const monthlyLimitPaise =
    typeof parsed.monthlyLimitPaise === 'number' && Number.isFinite(parsed.monthlyLimitPaise)
      ? Math.max(10_000, Math.round(parsed.monthlyLimitPaise))
      : current.monthlyLimitPaise;

  const cleanCategoryLimits = sanitizeCategoryLimits(parsed.categoryLimitsPaise);
  const categoryLimitsPaise = cleanCategoryLimits ?? current.categoryLimitsPaise;

  const themeMode: ThemeMode =
    parsed.themeMode === 'dark' || parsed.themeMode === 'light' ? parsed.themeMode : current.themeMode;

  const stealth = typeof parsed.stealth === 'boolean' ? parsed.stealth : current.stealth;

  const hapticsEnabled =
    typeof parsed.hapticsEnabled === 'boolean' ? parsed.hapticsEnabled : current.hapticsEnabled;

  const patch: BackupSettingsSnapshot = {
    monthlyLimitPaise,
    categoryLimitsPaise,
    themeMode,
    stealth,
    hapticsEnabled,
  };
  const cleanMap = sanitizeMerchantCategoryMap(parsed.merchantCategories);
  if (cleanMap) patch.merchantCategories = cleanMap;
  return patch;
}

/**
 * Allocates a monotonic fallback transaction ID guaranteed to be greater than
 * every existing safe integer ID and at least `nowMs`.
 */
export function nextFallbackIdBase(
  transactions: readonly { id: number }[],
  nowMs: number = Date.now(),
): number {
  let maxExistingId = 0;
  for (const tx of transactions) {
    if (Number.isSafeInteger(tx.id) && tx.id > maxExistingId) {
      maxExistingId = tx.id;
    }
  }
  return Math.max(nowMs, maxExistingId + 1);
}

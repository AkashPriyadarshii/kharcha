import test from 'node:test';
import assert from 'node:assert/strict';
import {
  computeSmsDrainSinceMs,
  buildBackupPayload,
  extractBackupSettingsPatch,
  sanitizeCategoryLimits,
  sanitizeHomeBannerDismissedForPeriod,
  nextFallbackIdBase,
} from './storeHelpers.ts';

const DAY_MS = 24 * 60 * 60 * 1000;

test('computeSmsDrainSinceMs: uses 30d window when lastSmsSyncMs is null or invalid', () => {
  const now = 1_700_000_000_000;
  assert.equal(computeSmsDrainSinceMs(null, now), now - 30 * DAY_MS);
  assert.equal(computeSmsDrainSinceMs(0, now), now - 30 * DAY_MS);
  assert.equal(computeSmsDrainSinceMs(-100, now), now - 30 * DAY_MS);
  assert.equal(computeSmsDrainSinceMs(Number.NaN, now), now - 30 * DAY_MS);
});

test('computeSmsDrainSinceMs: subtracts 60s overlap from lastSmsSyncMs and clamps to 30d floor', () => {
  const now = 1_700_000_000_000;
  const recent = now - 5 * 60 * 1000;
  assert.equal(computeSmsDrainSinceMs(recent, now), recent - 60_000);

  const stale = now - 45 * DAY_MS;
  assert.equal(computeSmsDrainSinceMs(stale, now), now - 30 * DAY_MS);

  const future = now + 10 * DAY_MS;
  assert.equal(computeSmsDrainSinceMs(future, now), now - 30 * DAY_MS);
});

test('buildBackupPayload: includes categoryLimitsPaise, themeMode, stealth, hapticsEnabled', () => {
  const payload = buildBackupPayload({
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: { Food: 100_000 },
    themeMode: 'light',
    stealth: true,
    hapticsEnabled: false,
    transactions: [],
  });
  assert.equal(payload.version, 1);
  assert.equal(payload.monthlyLimitPaise, 500_000);
  assert.deepEqual(payload.categoryLimitsPaise, { Food: 100_000 });
  assert.equal(payload.themeMode, 'light');
  assert.equal(payload.stealth, true);
  assert.equal(payload.hapticsEnabled, false);
  assert.deepEqual(payload.transactions, []);
  assert.equal(typeof payload.exportedAt, 'string');
});

test('extractBackupSettingsPatch: restores optional settings when present and valid, preserves current otherwise', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: { Travel: 50_000 },
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
  };

  const restored = extractBackupSettingsPatch(
    {
      monthlyLimitPaise: 1_200_000,
      categoryLimitsPaise: { Food: 80_000, Bad: -10, Zero: 0 },
      themeMode: 'light',
      stealth: true,
      hapticsEnabled: false,
    },
    current
  );
  assert.equal(restored.monthlyLimitPaise, 1_200_000);
  assert.deepEqual(restored.categoryLimitsPaise, { Food: 80_000 });
  assert.equal(restored.themeMode, 'light');
  assert.equal(restored.stealth, true);
  assert.equal(restored.hapticsEnabled, false);

  const fallback = extractBackupSettingsPatch({}, current);
  assert.deepEqual(fallback, current);
});

test('sanitizeCategoryLimits: handles null, arrays, NaN, and Infinity', () => {
  assert.equal(sanitizeCategoryLimits(null), null);
  assert.equal(sanitizeCategoryLimits([]), null);
  assert.deepEqual(
    sanitizeCategoryLimits({
      Food: 100_000,
      BadNaN: Number.NaN,
      BadInf: Number.POSITIVE_INFINITY,
      BadNegInf: Number.NEGATIVE_INFINITY,
    }),
    { Food: 100_000 }
  );
});

test('sanitizeHomeBannerDismissedForPeriod: trims strings, null for non-strings', () => {
  assert.equal(sanitizeHomeBannerDismissedForPeriod(' 2026-12 '), '2026-12');
  assert.equal(sanitizeHomeBannerDismissedForPeriod(''), '');
  assert.equal(sanitizeHomeBannerDismissedForPeriod(undefined), null);
  assert.equal(sanitizeHomeBannerDismissedForPeriod(202612), null);
  assert.equal(sanitizeHomeBannerDismissedForPeriod(null), null);
});

test('buildBackupPayload: home banner dismissal included only when non-empty', () => {
  const base = {
    monthlyLimitPaise: 500_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    transactions: [],
  };
  assert.equal('homeBannerDismissedForPeriod' in buildBackupPayload(base), false);
  assert.equal(
    buildBackupPayload({ ...base, homeBannerDismissedForPeriod: '' }).homeBannerDismissedForPeriod,
    undefined,
  );
  assert.equal(
    buildBackupPayload({ ...base, homeBannerDismissedForPeriod: '2026-12' }).homeBannerDismissedForPeriod,
    '2026-12',
  );
});

test('extractBackupSettingsPatch: home banner dismissal surfaces only when present and valid', () => {
  const current = {
    monthlyLimitPaise: 3_000_000,
    categoryLimitsPaise: {},
    themeMode: 'dark',
    stealth: false,
    hapticsEnabled: true,
    homeBannerDismissedForPeriod: '2026-11',
  };
  assert.equal(extractBackupSettingsPatch({}, current).homeBannerDismissedForPeriod, undefined);
  assert.equal(
    extractBackupSettingsPatch({ homeBannerDismissedForPeriod: 42 }, current).homeBannerDismissedForPeriod,
    undefined,
  );
  assert.equal(
    extractBackupSettingsPatch({ homeBannerDismissedForPeriod: '2026-12' }, current).homeBannerDismissedForPeriod,
    '2026-12',
  );
});

test('nextFallbackIdBase: allocates monotonically above maxExistingId and nowMs', () => {
  const nowMs = 1_700_000_000_000;
  assert.equal(nextFallbackIdBase([], nowMs), nowMs);
  assert.equal(nextFallbackIdBase([{ id: 10 }, { id: 500 }], nowMs), nowMs);
  assert.equal(nextFallbackIdBase([{ id: nowMs }, { id: nowMs + 5 }], nowMs), nowMs + 6);
});

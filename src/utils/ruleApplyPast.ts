/**
 * Pure apply-to-past + rules import/export helpers (Batch 7 H4a; store/UI
 * wiring is H4b).
 *
 * applyRulesToPast is a preview-grade transform: it reuses the live engine
 * (applyRules from ruleEngine.ts, same import) so semantics can never drift,
 * and it NEVER mutates its inputs. It returns a NEW array where untouched
 * rows keep their exact references and changed rows are shallow copies.
 * H4b can therefore commit the result as ONE replaceTransactions while
 * keeping the input array (the pre-image) as the single UndoToast snapshot.
 *
 * Semantics decisions:
 * - Deleted rows (isDeleted truthy) are skipped entirely: same ref out,
 *   never counted as matched/changed/blocked. A rename/category rule must
 *   never resurrect a deleted row. (The store's deletedStack holds the
 *   original live objects with isDeleted untouched, so the store passes
 *   that array separately — those rows carry no flag and DO transform,
 *   keeping undo from resurrecting a pre-rule category.)
 * - User-edited rows (userEdited truthy) are skipped entirely, same
 *   contract as deleted rows: apply-to-past must never overwrite a manual
 *   edit, on live or deletedStack rows alike.
 * - blockSave on EXISTING rows is report-only: the row stays unchanged
 *   (same ref) and blockedCount surfaces it for the UI. History is never
 *   deleted by a rule; blockSave is a save-time gate only.
 * - perRule has one entry per rule that was the FIRST match for >= 1 live
 *   row (blocked matches included; matched = first-match rows, changed =
 *   the subset actually rewritten). Entries are ordered by the engine's
 *   evaluation order (priority asc, createdAtMs desc, id asc) derived from
 *   the validated rules, regardless of row encounter order.
 * - Invalid/disabled rules are skipped by applyRules itself (it
 *   re-validates); this module adds no second validation semantics. The
 *   one tolerated extra key is the store-managed `usageCount`, stripped
 *   before handing rules to applyRules exactly as the live store path
 *   does — any other unknown key still fails validation inside the engine.
 * - Tx mapping to the engine's RuleTxLike: bank = bankName ?? '',
 *   mask = accountMask ?? ''.
 *
 * Import (parseRulesImport) accepts two roots: a bare array, or an object
 * with a `rules` array (the export envelope). Valid JSON with any other
 * shape is { errors: ['invalid-root'] }; unparseable text is
 * { errors: ['not-json'] } with skipped 0. Each entry goes through
 * validateRule: valid entries keep their ids AS-IS (this pure util never
 * generates ids), duplicates within the file are first-wins (later ones
 * skipped, `row <i>: duplicate-id`), at most 100 rules are accepted (the
 * rest skipped and counted). Invalid entries are skipped and counted —
 * never partially written — with errors as `row <i>: <first validation
 * error>` (or the duplicate/cap reason), errors capped at 20 strings.
 * Collision with ids ALREADY in the store is H4b's job: the store resolves
 * it on commit (re-id) before inserting; this parser only dedupes within
 * the file.
 *
 * Export (serializeRulesExport) writes
 * { app: 'kharcha-rules', version: 1, rules: [...] } pretty-printed with
 * 2 spaces. Every field validateRule round-trips is exported, including
 * `system` (system rules export too); the store-only `usageCount` is
 * stripped. Rules that fail validateRule after that strip are omitted, so
 * an export always re-imports cleanly via parseRulesImport.
 */

import { applyRules, validateRule, type RuleTxLike, type SmartRule } from './ruleEngine.ts';

export interface RulePastTx {
  amountPaise: number;
  isIncome: boolean;
  merchant: string;
  category: string;
  bankName?: string | null;
  accountMask?: string | null;
  isDeleted?: boolean;
  userEdited?: boolean;
}

export interface RulePerRuleCount {
  ruleId: string;
  matched: number;
  changed: number;
}

export interface ApplyRulesToPastResult<T extends RulePastTx> {
  txs: T[];
  changedCount: number;
  blockedCount: number;
  perRule: RulePerRuleCount[];
}

const MAX_ACCEPTED_RULES = 100;
const MAX_IMPORT_ERRORS = 20;
const MAX_ERROR_LENGTH = 120;

/** Strips only the store-managed usageCount key (see header). */
function stripUsageCount(rule: SmartRule): SmartRule {
  if (rule === null || typeof rule !== 'object') return rule;
  const rec = rule as unknown as Record<string, unknown>;
  if (!Object.prototype.hasOwnProperty.call(rec, 'usageCount')) return rule;
  const copy: Record<string, unknown> = { ...rec };
  delete copy.usageCount;
  return copy as unknown as SmartRule;
}

/** Engine evaluation order: priority asc, createdAtMs desc, id asc. */
function compareRuleOrder(
  a: { priority: number; createdAtMs: number; id: string },
  b: { priority: number; createdAtMs: number; id: string },
): number {
  if (a.priority !== b.priority) return a.priority - b.priority;
  if (a.createdAtMs !== b.createdAtMs) return b.createdAtMs - a.createdAtMs;
  return a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
}

/**
 * Ordering metadata (priority/createdAtMs) per rule id, taken from the
 * validated enabled rules in engine order (first per id wins). Used only
 * to sort perRule deterministically; applyRules still decides all matches.
 */
function orderMetaById(rules: readonly SmartRule[]): Map<string, { priority: number; createdAtMs: number }> {
  const candidates: SmartRule[] = [];
  for (const raw of rules) {
    const res = validateRule(raw);
    if (!res.ok || !res.rule.enabled) continue;
    candidates.push(res.rule);
  }
  candidates.sort(compareRuleOrder);
  const meta = new Map<string, { priority: number; createdAtMs: number }>();
  for (const c of candidates) {
    if (!meta.has(c.id)) meta.set(c.id, { priority: c.priority, createdAtMs: c.createdAtMs });
  }
  return meta;
}

export function applyRulesToPast<T extends RulePastTx>(
  rules: readonly SmartRule[],
  txs: readonly T[],
): ApplyRulesToPastResult<T> {
  const effectiveRules = rules.map(stripUsageCount);
  const meta = orderMetaById(effectiveRules);
  const perRuleMap = new Map<string, RulePerRuleCount>();
  let changedCount = 0;
  let blockedCount = 0;

  const out: T[] = txs.map((tx) => {
    if (tx.isDeleted || tx.userEdited) return tx;

    const mapped: RuleTxLike = {
      amountPaise: tx.amountPaise,
      isIncome: tx.isIncome,
      merchant: tx.merchant,
      category: tx.category,
      bank: tx.bankName ?? '',
      mask: tx.accountMask ?? '',
    };
    const outcome = applyRules(effectiveRules, mapped);
    if (outcome.matchedRuleId === null) return tx;

    let entry = perRuleMap.get(outcome.matchedRuleId);
    if (!entry) {
      entry = { ruleId: outcome.matchedRuleId, matched: 0, changed: 0 };
      perRuleMap.set(outcome.matchedRuleId, entry);
    }
    entry.matched += 1;

    if (outcome.blocked) {
      blockedCount += 1;
      return tx;
    }
    const nextCategory = outcome.category ?? tx.category;
    const nextMerchant = outcome.merchant ?? tx.merchant;
    if (nextCategory === tx.category && nextMerchant === tx.merchant) return tx;

    changedCount += 1;
    entry.changed += 1;
    return { ...tx, category: nextCategory, merchant: nextMerchant };
  });

  const perRule = Array.from(perRuleMap.values()).sort((a, b) => {
    const ma = meta.get(a.ruleId);
    const mb = meta.get(b.ruleId);
    if (ma && mb) {
      return compareRuleOrder(
        { ...ma, id: a.ruleId },
        { ...mb, id: b.ruleId },
      );
    }
    return a.ruleId < b.ruleId ? -1 : a.ruleId > b.ruleId ? 1 : 0;
  });

  return { txs: out, changedCount, blockedCount, perRule };
}

export interface ParseRulesImportResult {
  rules: SmartRule[];
  skipped: number;
  errors: string[];
}

function pushError(errors: string[], msg: string): void {
  if (errors.length >= MAX_IMPORT_ERRORS) return;
  errors.push(msg.length > MAX_ERROR_LENGTH ? msg.slice(0, MAX_ERROR_LENGTH) : msg);
}

export function parseRulesImport(text: string): ParseRulesImportResult {
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch {
    return { rules: [], skipped: 0, errors: ['not-json'] };
  }

  let rows: unknown[];
  if (Array.isArray(parsed)) {
    rows = parsed;
  } else if (
    parsed !== null &&
    typeof parsed === 'object' &&
    Array.isArray((parsed as Record<string, unknown>).rules)
  ) {
    rows = (parsed as Record<string, unknown>).rules as unknown[];
  } else {
    return { rules: [], skipped: 0, errors: ['invalid-root'] };
  }

  const rules: SmartRule[] = [];
  const seenIds = new Set<string>();
  const errors: string[] = [];
  let skipped = 0;

  rows.forEach((entry, i) => {
    const res = validateRule(entry);
    if (!res.ok) {
      skipped += 1;
      pushError(errors, `row ${i}: ${res.errors[0] ?? 'invalid-rule'}`);
      return;
    }
    if (seenIds.has(res.rule.id)) {
      skipped += 1;
      pushError(errors, `row ${i}: duplicate-id`);
      return;
    }
    if (rules.length >= MAX_ACCEPTED_RULES) {
      skipped += 1;
      pushError(errors, `row ${i}: cap-exceeded`);
      return;
    }
    seenIds.add(res.rule.id);
    rules.push(res.rule);
  });

  return { rules, skipped, errors };
}

export function serializeRulesExport(rules: readonly SmartRule[]): string {
  const exported: SmartRule[] = [];
  for (const raw of rules) {
    const res = validateRule(stripUsageCount(raw));
    if (res.ok) exported.push(res.rule);
  }
  return JSON.stringify({ app: 'kharcha-rules', version: 1, rules: exported }, null, 2);
}

/**
 * Smart Rules lite engine + the single shared validation table.
 *
 * FIELD_SPECS is the one spec consumed by the editor, this engine, and any
 * future importer, so a rule that cannot fire cannot be stored by any layer.
 * Category existence for setCategory actions is deliberately NOT checked
 * here: the category registry is a UI/store-layer concern.
 *
 * String matching (merchant/category/bank/mask) is case-insensitive on
 * trim+lowercase of both sides. Mask gets no digit stripping: it compares
 * the stored string as-is (case-insensitively).
 */

export type RuleField = 'amountPaise' | 'isIncome' | 'merchant' | 'category' | 'bank' | 'mask';

export interface RuleCondition {
  field: RuleField;
  op: string;
  value: unknown;
  connector?: 'AND' | 'OR';
}

export interface RuleAction {
  type: 'setCategory' | 'renameMerchant' | 'blockSave';
  value?: string;
}

export interface SmartRule {
  id: string;
  name: string;
  enabled: boolean;
  priority: number;
  system?: boolean;
  createdAtMs: number;
  conditions: RuleCondition[];
  actions: RuleAction[];
}

export interface RuleTxLike {
  amountPaise: number;
  isIncome: boolean;
  merchant: string;
  category: string;
  bank?: string;
  mask?: string;
}

export type RuleValueKind = 'paise' | 'boolean' | 'string';

export interface RuleFieldSpec {
  ops: readonly string[];
  valueKind: RuleValueKind;
}

export const FIELD_SPECS: Record<RuleField, RuleFieldSpec> = {
  amountPaise: { ops: ['eq', 'gt', 'gte', 'lt', 'lte', 'between'], valueKind: 'paise' },
  isIncome: { ops: ['eq'], valueKind: 'boolean' },
  merchant: { ops: ['contains', 'eq', 'startsWith'], valueKind: 'string' },
  category: { ops: ['eq', 'contains'], valueKind: 'string' },
  bank: { ops: ['eq', 'contains'], valueKind: 'string' },
  mask: { ops: ['eq', 'contains'], valueKind: 'string' },
};

const ACTION_TYPES = ['setCategory', 'renameMerchant', 'blockSave'] as const;

const RULE_KEYS = new Set([
  'id',
  'name',
  'enabled',
  'priority',
  'system',
  'createdAtMs',
  'conditions',
  'actions',
]);
const CONDITION_KEYS = new Set(['field', 'op', 'value', 'connector']);
const ACTION_KEYS = new Set(['type', 'value']);

const MAX_NAME = 60;
const MAX_STRING_VALUE = 120;
const MAX_ACTION_VALUE = 60;
const MAX_CONDITIONS = 10;
const MAX_ACTIONS = 5;
const MAX_ERRORS = 20;

export function normalizeRuleText(value: string): string {
  return value.trim().toLowerCase();
}

function isRecord(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v);
}

function isPaiseValue(v: unknown): v is number {
  return typeof v === 'number' && Number.isSafeInteger(v) && v >= 0;
}

export type ValidateRuleResult =
  | { ok: true; rule: SmartRule }
  | { ok: false; errors: string[] };

export function validateRule(input: unknown): ValidateRuleResult {
  const errors: string[] = [];
  const fail = (msg: string) => {
    errors.push(msg);
  };

  if (!isRecord(input)) {
    return { ok: false, errors: ['rule must be an object'] };
  }

  for (const key of Object.keys(input)) {
    if (!RULE_KEYS.has(key)) fail(`unknown rule field: ${key}`);
  }

  let id = '';
  if (typeof input.id !== 'string' || input.id.trim() === '') {
    fail('id must be a non-empty string');
  } else {
    id = input.id.trim();
  }

  let name = '';
  if (typeof input.name !== 'string' || input.name.trim() === '') {
    fail('name must be a non-empty string');
  } else if (input.name.trim().length > MAX_NAME) {
    fail(`name must be at most ${MAX_NAME} characters`);
  } else {
    name = input.name.trim();
  }

  let enabled = false;
  if (typeof input.enabled !== 'boolean') {
    fail('enabled must be a boolean');
  } else {
    enabled = input.enabled;
  }

  let priority = 0;
  if (typeof input.priority !== 'number' || !Number.isSafeInteger(input.priority)) {
    fail('priority must be a safe integer');
  } else {
    priority = input.priority;
  }

  let system: boolean | undefined;
  if (input.system !== undefined) {
    if (typeof input.system !== 'boolean') {
      fail('system must be a boolean when present');
    } else {
      system = input.system;
    }
  }

  let createdAtMs = 0;
  if (
    typeof input.createdAtMs !== 'number' ||
    !Number.isSafeInteger(input.createdAtMs) ||
    input.createdAtMs < 0
  ) {
    fail('createdAtMs must be a safe integer >= 0');
  } else {
    createdAtMs = input.createdAtMs;
  }

  const conditions: RuleCondition[] = [];
  if (!Array.isArray(input.conditions)) {
    fail('conditions must be an array');
  } else {
    if (input.conditions.length < 1 || input.conditions.length > MAX_CONDITIONS) {
      fail(`conditions must contain 1..${MAX_CONDITIONS} entries`);
    }
    const seen = new Set<string>();
    input.conditions.forEach((raw, i) => {
      const at = `conditions[${i}]`;
      if (!isRecord(raw)) {
        fail(`${at} must be an object`);
        return;
      }
      for (const key of Object.keys(raw)) {
        if (!CONDITION_KEYS.has(key)) fail(`${at} unknown field: ${key}`);
      }
      const field = raw.field;
      if (
        typeof field !== 'string' ||
        !Object.prototype.hasOwnProperty.call(raw, 'field') ||
        !Object.prototype.hasOwnProperty.call(FIELD_SPECS, field)
      ) {
        fail(`${at}.field is not a known rule field`);
        return;
      }
      const spec = FIELD_SPECS[field as RuleField];
      const op = raw.op;
      if (typeof op !== 'string' || !spec.ops.includes(op)) {
        fail(`${at}.op '${String(op)}' is not valid for field '${field}'`);
        return;
      }
      let connector: 'AND' | 'OR' | undefined;
      if (raw.connector !== undefined) {
        if (raw.connector !== 'AND' && raw.connector !== 'OR') {
          fail(`${at}.connector must be 'AND' or 'OR'`);
          return;
        }
        connector = raw.connector;
      }
      const value = raw.value;
      let normalizedValue: unknown;
      if (spec.valueKind === 'paise') {
        if (op === 'between') {
          if (
            !Array.isArray(value) ||
            value.length !== 2 ||
            !isPaiseValue(value[0]) ||
            !isPaiseValue(value[1])
          ) {
            fail(`${at}.value for between must be [min, max] safe integers >= 0`);
            return;
          }
          if (value[0] > value[1]) {
            fail(`${at}.value between min must be <= max (would never fire)`);
            return;
          }
          normalizedValue = [value[0], value[1]];
        } else {
          if (!isPaiseValue(value)) {
            fail(`${at}.value must be a safe integer >= 0`);
            return;
          }
          normalizedValue = value;
        }
      } else if (spec.valueKind === 'boolean') {
        if (typeof value !== 'boolean') {
          fail(`${at}.value must be a boolean`);
          return;
        }
        normalizedValue = value;
      } else {
        // bank eq '' is the sole empty-string exception: it matches txs with no bank.
        const allowEmpty = field === 'bank' && op === 'eq';
        if (typeof value !== 'string') {
          fail(`${at}.value must be a string`);
          return;
        }
        const trimmed = value.trim();
        if (!allowEmpty && trimmed === '') {
          fail(`${at}.value must be a non-empty string`);
          return;
        }
        if (trimmed.length > MAX_STRING_VALUE) {
          fail(`${at}.value must be at most ${MAX_STRING_VALUE} characters`);
          return;
        }
        normalizedValue = trimmed;
      }
      // First condition's connector is meaningless (nothing precedes it): drop it.
      // Duplicate key uses the effective connector (missing => AND; first => AND baseline).
      const effectiveConnector = i === 0 ? undefined : connector;
      const dupKey = `${field}|${op}|${JSON.stringify(normalizedValue)}|${effectiveConnector ?? 'AND'}`;
      if (seen.has(dupKey)) {
        fail(`${at} duplicates an earlier condition`);
        return;
      }
      seen.add(dupKey);
      const condition: RuleCondition = {
        field: field as RuleField,
        op,
        value: normalizedValue,
      };
      if (effectiveConnector !== undefined) condition.connector = effectiveConnector;
      conditions.push(condition);
    });
  }

  const actions: RuleAction[] = [];
  if (!Array.isArray(input.actions)) {
    fail('actions must be an array');
  } else {
    if (input.actions.length < 1 || input.actions.length > MAX_ACTIONS) {
      fail(`actions must contain 1..${MAX_ACTIONS} entries`);
    }
    input.actions.forEach((raw, i) => {
      const at = `actions[${i}]`;
      if (!isRecord(raw)) {
        fail(`${at} must be an object`);
        return;
      }
      for (const key of Object.keys(raw)) {
        if (!ACTION_KEYS.has(key)) fail(`${at} unknown field: ${key}`);
      }
      const type = raw.type;
      if (typeof type !== 'string' || !(ACTION_TYPES as readonly string[]).includes(type)) {
        fail(`${at}.type is not a known rule action`);
        return;
      }
      if (type === 'blockSave') {
        if (raw.value !== undefined) {
          fail(`${at}.value must be absent for blockSave`);
          return;
        }
        actions.push({ type: 'blockSave' });
        return;
      }
      if (typeof raw.value !== 'string' || raw.value.trim() === '') {
        fail(`${at}.value must be a non-empty string`);
        return;
      }
      if (raw.value.trim().length > MAX_ACTION_VALUE) {
        fail(`${at}.value must be at most ${MAX_ACTION_VALUE} characters`);
        return;
      }
      actions.push({ type, value: raw.value.trim() } as RuleAction);
    });
  }

  if (errors.length > 0) {
    return { ok: false, errors: errors.slice(0, MAX_ERRORS) };
  }

  const ruleObj: SmartRule = {
    id,
    name,
    enabled,
    priority,
    createdAtMs,
    conditions,
    actions,
  };
  if (system !== undefined) ruleObj.system = system;
  return { ok: true, rule: ruleObj };
}

function evalCondition(cond: RuleCondition, tx: RuleTxLike): boolean {
  switch (cond.field) {
    case 'amountPaise': {
      const amount = tx.amountPaise;
      const v = cond.value as number;
      switch (cond.op) {
        case 'eq':
          return amount === v;
        case 'gt':
          return amount > v;
        case 'gte':
          return amount >= v;
        case 'lt':
          return amount < v;
        case 'lte':
          return amount <= v;
        case 'between': {
          const [min, max] = cond.value as [number, number];
          return amount >= min && amount <= max;
        }
        default:
          return false;
      }
    }
    case 'isIncome':
      return tx.isIncome === (cond.value as boolean);
    case 'merchant':
      return evalStringOp(cond.op, normalizeRuleText(tx.merchant), cond.value as string);
    case 'category':
      return evalStringOp(cond.op, normalizeRuleText(tx.category), cond.value as string);
    case 'bank':
      return evalStringOp(cond.op, normalizeRuleText(tx.bank ?? ''), cond.value as string);
    case 'mask':
      return evalStringOp(cond.op, normalizeRuleText(tx.mask ?? ''), cond.value as string);
    default:
      return false;
  }
}

function evalStringOp(op: string, haystack: string, rawNeedle: string): boolean {
  const needle = normalizeRuleText(rawNeedle);
  switch (op) {
    case 'eq':
      return haystack === needle;
    case 'contains':
      return haystack.includes(needle);
    case 'startsWith':
      return haystack.startsWith(needle);
    default:
      return false;
  }
}

function ruleMatches(ruleObj: SmartRule, tx: RuleTxLike): boolean {
  let result = false;
  ruleObj.conditions.forEach((cond, i) => {
    const c = evalCondition(cond, tx);
    if (i === 0) {
      result = c;
    } else {
      result = cond.connector === 'OR' ? result || c : result && c;
    }
  });
  return result;
}

export interface ApplyRulesResult {
  matchedRuleId: string | null;
  blocked: boolean;
  category: string | null;
  merchant: string | null;
}

/**
 * Order: priority asc, then createdAtMs desc (newest wins), then id asc —
 * a deterministic total order. Invalid or disabled rules are skipped
 * (validation is the boundary; the store/importer must not let them in,
 * and this re-check is defense in depth). Inputs are never mutated.
 * A matching blockSave rule reports blocked with null category/merchant:
 * the block is checked pre-save, so no action fields are applied.
 * Within a non-blocking matching rule the last setCategory / last
 * renameMerchant action wins; null means "leave the tx value unchanged".
 */
export function applyRules(rules: readonly SmartRule[], tx: RuleTxLike): ApplyRulesResult {
  const none: ApplyRulesResult = {
    matchedRuleId: null,
    blocked: false,
    category: null,
    merchant: null,
  };

  const candidates: SmartRule[] = [];
  for (const raw of rules) {
    const res = validateRule(raw);
    if (!res.ok || !res.rule.enabled) continue;
    candidates.push(res.rule);
  }
  candidates.sort((a, b) => {
    if (a.priority !== b.priority) return a.priority - b.priority;
    if (a.createdAtMs !== b.createdAtMs) return b.createdAtMs - a.createdAtMs;
    return a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
  });

  for (const candidate of candidates) {
    if (!ruleMatches(candidate, tx)) continue;
    if (candidate.actions.some((a) => a.type === 'blockSave')) {
      return { matchedRuleId: candidate.id, blocked: true, category: null, merchant: null };
    }
    let category: string | null = null;
    let merchant: string | null = null;
    for (const action of candidate.actions) {
      if (action.type === 'setCategory') category = action.value ?? null;
      else if (action.type === 'renameMerchant') merchant = action.value ?? null;
    }
    return { matchedRuleId: candidate.id, blocked: false, category, merchant };
  }
  return none;
}

export function canDeleteRule(rule: SmartRule): boolean {
  return rule.system !== true;
}

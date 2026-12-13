import React, { useState } from 'react';
import { StyleSheet, Text, TextInput, View } from 'react-native';
import { Plus } from 'phosphor-react-native/src/icons/Plus';
import { Trash } from 'phosphor-react-native/src/icons/Trash';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space } from '../theme/tokens';
import {
  FIELD_SPECS,
  type RuleAction,
  type RuleCondition,
  type RuleField,
} from '../utils/ruleEngine';
import { formatPaise, parseRupeesToPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

/**
 * Structured condition editor generated from FIELD_SPECS — the same table
 * validateRule and the engine consume, so the controls offered here are
 * exactly the conditions that can be stored. Nothing is written to the
 * store from here: rows are edited through onChange and only reach the
 * store when the parent screen saves a validated draft.
 */
const FIELD_ORDER = Object.keys(FIELD_SPECS) as RuleField[];

const FIELD_LABELS: Record<RuleField, string> = {
  amountPaise: 'Amount',
  isIncome: 'Income',
  merchant: 'Merchant',
  category: 'Category',
  bank: 'Bank',
  mask: 'Account digits',
};

const OP_LABELS: Record<string, string> = {
  eq: '=',
  gt: '>',
  gte: '≥',
  lt: '<',
  lte: '≤',
  between: 'between',
  contains: 'contains',
  startsWith: 'starts with',
};

const STRING_PLACEHOLDERS: Partial<Record<RuleField, string>> = {
  merchant: 'e.g. Swiggy',
  category: 'e.g. Food',
  bank: 'Bank name',
  mask: 'Last digits',
};

const MAX_CONDITIONS = 10;
/** Emitted for unparsable ₹ text so validateRule rejects the draft and Save stays disabled. */
const INVALID_PAise = -1;

interface Props {
  conditions: RuleCondition[];
  onChange: (next: RuleCondition[]) => void;
  disabled?: boolean;
  /** Current draft actions, used only for the live plain-English preview sentence. */
  actions?: RuleAction[];
  /** Per-condition inline validation messages, aligned by index (null = no error). */
  fieldErrors?: (string | null)[];
}

function previewPaise(value: unknown, stealth = false): string {
  if (stealth) return typeof value === 'number' ? '••••' : '…';
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
    ? formatPaise(value)
    : '…';
}

function previewConditionValue(cond: RuleCondition, stealth = false): string {
  const kind = FIELD_SPECS[cond.field].valueKind;
  if (kind === 'paise') {
    if (cond.op === 'between') {
      const range = cond.value;
      const lo = Array.isArray(range) ? range[0] : undefined;
      const hi = Array.isArray(range) ? range[1] : undefined;
      return `${previewPaise(lo, stealth)} and ${previewPaise(hi, stealth)}`;
    }
    return previewPaise(cond.value, stealth);
  }
  if (kind === 'boolean') {
    return typeof cond.value === 'boolean' ? (cond.value ? 'Yes' : 'No') : '…';
  }
  if (typeof cond.value !== 'string') return '…';
  const trimmed = cond.value.trim();
  if (cond.field === 'bank' && cond.op === 'eq' && trimmed === '') return '(no bank)';
  return trimmed === '' ? '…' : `"${trimmed}"`;
}

function previewActionText(action: RuleAction): string {
  const value = typeof action.value === 'string' ? action.value.trim() : '';
  switch (action.type) {
    case 'setCategory':
      return value ? `set category to ${value}` : 'set category to …';
    case 'renameMerchant':
      return value ? `rename merchant to ${value}` : 'rename merchant to …';
    case 'blockSave':
      return 'block save';
    default:
      return action.type;
  }
}

/**
 * Live preview sentence derived from the draft chip values — display text
 * only, mirroring the list formatting in rules.tsx; no matching/evaluation
 * logic lives here. Incomplete values render as '…' so the sentence stays
 * readable while the draft is still invalid.
 */
function previewSentence(conditions: RuleCondition[], actions?: RuleAction[], stealth = false): string {
  if (conditions.length === 0) return 'Add a condition to preview this rule.';
  const conditionsText = conditions
    .map((cond, idx) => {
      const part = `${FIELD_LABELS[cond.field]} ${opLabel(cond.op)} ${previewConditionValue(cond, stealth)}`;
      if (idx === 0) return part;
      return `${cond.connector === 'OR' ? 'OR' : 'AND'} ${part}`;
    })
    .join(' ');
  if (!actions) return conditionsText;
  const actionsText =
    actions.length === 0 ? 'add an action' : actions.map(previewActionText).join(' · ');
  return `${conditionsText} → ${actionsText}`;
}

function opLabel(op: string): string {
  return OP_LABELS[op] ?? op;
}

function rupeesText(value: unknown): string {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 0) return '';
  const rupees = Math.floor(value / 100);
  const rem = value % 100;
  return rem === 0 ? String(rupees) : `${rupees}.${String(rem).padStart(2, '0')}`;
}

function paiseElement(value: unknown): number {
  return typeof value === 'number' ? value : INVALID_PAise;
}

/**
 * Default value for a field/op pair. When the previous condition's value is
 * reusable (same valueKind, or a paise amount moving to/from 'between') it
 * is kept; 'between' values are the [minPaise, maxPaise] tuple validateRule
 * requires (value[0] <= value[1], both safe integers >= 0).
 */
function defaultValueFor(field: RuleField, op: string, prev: RuleCondition): unknown {
  const kind = FIELD_SPECS[field].valueKind;
  if (kind === 'paise') {
    let prevPaise: number | null = null;
    if (typeof prev.value === 'number' && Number.isSafeInteger(prev.value) && prev.value >= 0) {
      prevPaise = prev.value;
    } else if (Array.isArray(prev.value) && typeof prev.value[0] === 'number') {
      prevPaise = prev.value[0];
    }
    if (op === 'between') {
      if (
        Array.isArray(prev.value) &&
        prev.field === 'amountPaise' &&
        prev.op === 'between' &&
        typeof prev.value[0] === 'number' &&
        typeof prev.value[1] === 'number'
      ) {
        return [prev.value[0], prev.value[1]];
      }
      const seed = prevPaise ?? 0;
      return [seed, seed];
    }
    return prevPaise ?? 0;
  }
  if (kind === 'boolean') {
    return typeof prev.value === 'boolean' ? prev.value : false;
  }
  return typeof prev.value === 'string' && FIELD_SPECS[prev.field].valueKind === 'string'
    ? prev.value
    : '';
}

interface ChipProps {
  label: string;
  selected: boolean;
  disabled?: boolean;
  accessibilityLabel: string;
  onPress: () => void;
}

function Chip({ label, selected, disabled, accessibilityLabel, onPress }: ChipProps) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];
  return (
    <PressableScale
      disabled={disabled}
      onPress={onPress}
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      accessibilityState={{ selected, disabled: disabled === true }}
      hitSlop={4}
      style={[
        styles.chip,
        {
          backgroundColor: selected ? theme.accent : theme.surface3,
          borderColor: selected ? theme.accent : theme.hairline,
        },
      ]}
    >
      <Text style={[styles.chipText, { color: selected ? theme.accentInk : theme.ink2 }]}>{label}</Text>
    </PressableScale>
  );
}

interface PaiseInputProps {
  value: unknown;
  onChange: (paise: number) => void;
  disabled?: boolean;
  accessibilityLabel: string;
  placeholder?: string;
}

/**
 * ₹ amount input with its own draft text. The text is local state synced
 * from props only when the prop changes to something this input did not
 * itself emit, so typing (including invalid intermediate text like '12.')
 * never jumps the caret or gets rewritten mid-keystroke. Unparsable text
 * emits INVALID_PAise, which validateRule rejects (Save stays disabled)
 * while the typed text stays on screen.
 */
function PaiseTextInput({ value, onChange, disabled, accessibilityLabel, placeholder }: PaiseInputProps) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];
  const [text, setText] = useState(() => rupeesText(value));
  const [prevValue, setPrevValue] = useState<unknown>(value);
  const [lastEmitted, setLastEmitted] = useState<{ emitted: boolean; value: unknown }>({
    emitted: false,
    value: undefined,
  });

  if (value !== prevValue) {
    setPrevValue(value);
    if (!(lastEmitted.emitted && Object.is(lastEmitted.value, value))) {
      setText(rupeesText(value));
    }
    // The emission marker is single-use: expire it on any prop change so a
    // later external reset back to the same amount still syncs the text
    // instead of being mistaken for this input's own echo.
    if (lastEmitted.emitted) {
      setLastEmitted({ emitted: false, value: undefined });
    }
  }

  const handleChange = (next: string) => {
    setText(next);
    const parsed = parseRupeesToPaise(next);
    const emitted = parsed ?? INVALID_PAise;
    setLastEmitted({ emitted: true, value: emitted });
    onChange(emitted);
  };

  return (
    <TextInput
      value={text}
      onChangeText={handleChange}
      editable={!disabled}
      placeholder={placeholder ?? '0'}
      placeholderTextColor={theme.ink3}
      keyboardType="decimal-pad"
      maxLength={12}
      returnKeyType="done"
      accessibilityLabel={accessibilityLabel}
      accessibilityState={{ disabled: disabled === true }}
      style={[
        styles.input,
        styles.flex,
        { backgroundColor: theme.surface2, borderColor: theme.hairlineStrong, color: theme.ink },
      ]}
    />
  );
}

interface RowProps {
  condition: RuleCondition;
  index: number;
  disabled?: boolean;
  canRemove: boolean;
  error?: string | null;
  onChange: (next: RuleCondition) => void;
  onRemove: () => void;
}

function ConditionRow({ condition, index, disabled, canRemove, error, onChange, onRemove }: RowProps) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];
  const spec = FIELD_SPECS[condition.field];
  const rowNo = index + 1;

  const update = (patch: Partial<RuleCondition>) => {
    const next: RuleCondition = { ...condition, ...patch };
    // The first condition has nothing before it, so its connector is meaningless.
    if (index === 0) delete next.connector;
    onChange(next);
  };

  const handleField = (field: RuleField) => {
    const op = FIELD_SPECS[field].ops[0];
    onChange({
      field,
      op,
      value: defaultValueFor(field, op, condition),
      ...(index > 0 ? { connector: condition.connector ?? 'AND' } : {}),
    });
  };

  const handleOp = (op: string) => {
    update({ op, value: defaultValueFor(condition.field, op, condition) });
  };

  const range: unknown[] = Array.isArray(condition.value) ? condition.value : [];
  const handleBetweenPart = (partIndex: 0 | 1) => (paise: number) => {
    const nextRange: [number, number] = [paiseElement(range[0]), paiseElement(range[1])];
    nextRange[partIndex] = paise;
    update({ value: nextRange });
  };

  return (
    <View style={[styles.rowCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
      {index > 0 ? (
        <>
          <Text style={[styles.label, { color: theme.ink2 }]}>Connector</Text>
          <View style={styles.chips}>
            {(['AND', 'OR'] as const).map((connector) => (
              <Chip
                key={connector}
                label={connector}
                selected={(condition.connector ?? 'AND') === connector}
                disabled={disabled}
                accessibilityLabel={`Condition ${rowNo} connector ${connector}`}
                onPress={() => update({ connector })}
              />
            ))}
          </View>
        </>
      ) : null}

      <Text style={[styles.label, { color: theme.ink2 }]}>Field</Text>
      <View style={styles.chips}>
        {FIELD_ORDER.map((field) => (
          <Chip
            key={field}
            label={FIELD_LABELS[field]}
            selected={condition.field === field}
            disabled={disabled}
            accessibilityLabel={`Condition ${rowNo} field ${FIELD_LABELS[field]}`}
            onPress={() => handleField(field)}
          />
        ))}
      </View>

      <Text style={[styles.label, { color: theme.ink2 }]}>Operator</Text>
      <View style={styles.chips}>
        {spec.ops.map((op) => (
          <Chip
            key={op}
            label={opLabel(op)}
            selected={condition.op === op}
            disabled={disabled}
            accessibilityLabel={`Condition ${rowNo} operator ${opLabel(op)}`}
            onPress={() => handleOp(op)}
          />
        ))}
      </View>

      <Text style={[styles.label, { color: theme.ink2 }]}>Value</Text>
      {spec.valueKind === 'paise' && condition.op === 'between' ? (
        <View style={styles.betweenRow}>
          <View style={styles.flex}>
            <Text style={[styles.subLabel, { color: theme.ink3 }]}>Min (₹)</Text>
            <PaiseTextInput
              value={range[0]}
              onChange={handleBetweenPart(0)}
              disabled={disabled}
              accessibilityLabel={`Condition ${rowNo} minimum amount in rupees`}
              placeholder="Min ₹"
            />
          </View>
          <View style={styles.flex}>
            <Text style={[styles.subLabel, { color: theme.ink3 }]}>Max (₹)</Text>
            <PaiseTextInput
              value={range[1]}
              onChange={handleBetweenPart(1)}
              disabled={disabled}
              accessibilityLabel={`Condition ${rowNo} maximum amount in rupees`}
              placeholder="Max ₹"
            />
          </View>
        </View>
      ) : spec.valueKind === 'paise' ? (
        <PaiseTextInput
          value={condition.value}
          onChange={(paise) => update({ value: paise })}
          disabled={disabled}
          accessibilityLabel={`Condition ${rowNo} amount in rupees`}
        />
      ) : spec.valueKind === 'boolean' ? (
        <View style={styles.chips}>
          {[
            { value: true, label: 'Yes' },
            { value: false, label: 'No' },
          ].map((option) => (
            <Chip
              key={option.label}
              label={option.label}
              selected={condition.value === option.value}
              disabled={disabled}
              accessibilityLabel={`Condition ${rowNo} is income ${option.label}`}
              onPress={() => update({ value: option.value })}
            />
          ))}
        </View>
      ) : (
        <>
          <TextInput
            value={typeof condition.value === 'string' ? condition.value : ''}
            onChangeText={(value) => update({ value })}
            editable={!disabled}
            placeholder={STRING_PLACEHOLDERS[condition.field] ?? 'Value'}
            placeholderTextColor={theme.ink3}
            maxLength={120}
            returnKeyType="done"
            accessibilityLabel={`Condition ${rowNo} ${FIELD_LABELS[condition.field]} value`}
            accessibilityState={{ disabled: disabled === true }}
            style={[
              styles.input,
              { backgroundColor: theme.surface2, borderColor: theme.hairlineStrong, color: theme.ink },
            ]}
          />
          {condition.field === 'bank' && condition.op === 'eq' ? (
            <Text style={[styles.helperText, { color: theme.ink3 }]}>
              Leave empty to match transactions with no bank.
            </Text>
          ) : null}
        </>
      )}

      {error ? (
        <Text accessibilityLiveRegion="polite" style={[styles.errorText, { color: theme.warn }]}>
          {error}
        </Text>
      ) : null}

      <PressableScale
        disabled={disabled || !canRemove}
        onPress={onRemove}
        accessibilityRole="button"
        accessibilityLabel={`Remove condition ${rowNo}`}
        accessibilityHint={canRemove ? undefined : 'A rule needs at least one condition'}
        accessibilityState={{ disabled: disabled === true || !canRemove }}
        hitSlop={8}
        style={[
          styles.removeBtn,
          { backgroundColor: theme.surface2, borderColor: theme.hairline },
        ]}
      >
        <Trash size={15} color={canRemove && !disabled ? theme.warn : theme.ink3} />
        <Text style={[styles.removeText, { color: canRemove && !disabled ? theme.warn : theme.ink3 }]}>
          Remove condition
        </Text>
      </PressableScale>
    </View>
  );
}

export function RuleConditionEditor({ conditions, onChange, disabled, actions, fieldErrors }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const theme = Palette[themeMode];
  const atMax = conditions.length >= MAX_CONDITIONS;

  const updateAt = (index: number, next: RuleCondition) => {
    const copy = [...conditions];
    copy[index] = next;
    onChange(copy);
  };

  const removeAt = (index: number) => {
    const next = conditions.filter((_, i) => i !== index);
    if (next.length === 0) {
      onChange(next);
      return;
    }
    // The new first condition's connector is meaningless: strip it.
    const { connector, ...first } = next[0];
    void connector;
    onChange([first, ...next.slice(1)]);
  };

  const addCondition = () => {
    if (atMax) return;
    onChange([
      ...conditions,
      { field: 'merchant', op: 'contains', value: '', connector: 'AND' },
    ]);
  };

  return (
    <View style={styles.container}>
      {conditions.map((condition, index) => (
        <ConditionRow
          key={index}
          condition={condition}
          index={index}
          disabled={disabled}
          canRemove={conditions.length > 1}
          error={fieldErrors?.[index] ?? null}
          onChange={(next) => updateAt(index, next)}
          onRemove={() => removeAt(index)}
        />
      ))}
      <View
        accessible
        accessibilityLabel={`Preview: ${previewSentence(conditions, actions, stealth)}`}
        style={[styles.previewCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
      >
        <Text style={[styles.label, { color: theme.ink2 }]}>Preview</Text>
        <Text accessibilityLiveRegion="polite" style={[styles.previewText, { color: theme.ink }]}>
          {previewSentence(conditions, actions, stealth)}
        </Text>
      </View>
      <PressableScale
        disabled={disabled || atMax}
        onPress={addCondition}
        accessibilityRole="button"
        accessibilityLabel="Add condition"
        accessibilityHint={atMax ? `A rule can have at most ${MAX_CONDITIONS} conditions` : undefined}
        accessibilityState={{ disabled: disabled === true || atMax }}
        hitSlop={8}
        style={[styles.addBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
      >
        <Plus size={16} color={theme.ink} />
        <Text style={[styles.addText, { color: theme.ink }]}>Add condition</Text>
      </PressableScale>
    </View>
  );
}

const styles = StyleSheet.create({
  container: { gap: Space[3] },
  rowCard: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    gap: Space[2],
  },
  label: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    marginBottom: 2,
  },
  subLabel: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    marginBottom: 4,
  },
  chips: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
    marginBottom: Space[2],
  },
  chip: {
    minHeight: 44,
    paddingHorizontal: 12,
    borderRadius: Radius.pill,
    borderWidth: 1,
    justifyContent: 'center',
  },
  chipText: {
    fontSize: 12,
    fontFamily: AlloFont.semiBold,
  },
  input: {
    minHeight: 48,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 14,
    fontSize: 16,
    fontFamily: AlloFont.semiBold,
    marginBottom: Space[2],
  },
  betweenRow: {
    flexDirection: 'row',
    gap: Space[2],
  },
  flex: { flex: 1 },
  helperText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginBottom: Space[2],
  },
  errorText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    lineHeight: 17,
    marginBottom: Space[2],
  },
  previewCard: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
  },
  previewText: {
    fontSize: 14,
    fontFamily: AlloFont.medium,
    lineHeight: 20,
  },
  removeBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    alignSelf: 'flex-end',
    gap: Space[2],
    minHeight: 44,
    paddingHorizontal: Space[3],
    borderRadius: Radius.pill,
    borderWidth: 1,
  },
  removeText: {
    fontSize: 13,
    fontFamily: AlloFont.bold,
    lineHeight: 17,
  },
  addBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    alignSelf: 'flex-start',
    gap: Space[2],
    minHeight: 44,
    paddingHorizontal: Space[3],
    borderRadius: Radius.pill,
    borderWidth: 1,
  },
  addText: {
    fontSize: 13,
    fontFamily: AlloFont.bold,
    lineHeight: 17,
  },
});

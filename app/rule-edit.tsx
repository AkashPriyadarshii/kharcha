import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Platform, Pressable, ScrollView, StyleSheet, Switch, Text, TextInput, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router, useLocalSearchParams, useNavigation } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { Copy } from 'phosphor-react-native/src/icons/Copy';
import { PressableScale } from '../src/components/PressableScale';
import { RuleActionEditor } from '../src/components/RuleActionEditor';
import { RuleConditionEditor } from '../src/components/RuleConditionEditor';
import { useKharchaStore, type StoredRule } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { visibleCategories } from '../src/utils/categoryRegistry';
import {
  validateRule,
  type RuleAction,
  type RuleCondition,
  type SmartRule,
} from '../src/utils/ruleEngine';

/**
 * Rule editor screen (create when id is absent/'new', edit otherwise).
 * All edits live in local draft state — the stored rule is never mutated
 * until Save. Leaving with unsaved edits (header back or hardware back via
 * the navigation beforeRemove guard) asks to confirm the discard; a clean
 * or untouched new draft leaves silently. The draft is validated live with
 * validateRule (the same table the engine and store use): name/priority
 * errors sit under their fields, condition errors under the offending
 * condition row, action errors under the action editor, and any remaining
 * errors stay in the summary above Save (inline is primary). Save stays
 * disabled while the draft is invalid, so this screen can never save what
 * the engine would reject; addRule / updateRule re-validate store-side
 * regardless. System rules are locked: every field is disabled, there is
 * no Save, and only the Enabled switch works (applied live through
 * toggleRule). The empty-state starter templates arrive as a `template`
 * route param and only prefill this draft — no new engine semantics.
 */

function cloneConditions(conditions: readonly RuleCondition[]): RuleCondition[] {
  return conditions.map((cond) => ({
    ...cond,
    value: Array.isArray(cond.value) ? [...cond.value] : cond.value,
  }));
}

function cloneActions(actions: readonly RuleAction[]): RuleAction[] {
  return actions.map((action) => ({ ...action }));
}

function parsePriorityText(text: string): number {
  const trimmed = text.trim();
  if (!/^-?\d+$/.test(trimmed)) return Number.NaN;
  const value = Number(trimmed);
  return Number.isSafeInteger(value) ? value : Number.NaN;
}

interface DraftSeed {
  name: string;
  priorityText: string;
  enabled: boolean;
  conditions: RuleCondition[];
  actions: RuleAction[];
}

function seedFromRule(rule: StoredRule): DraftSeed {
  return {
    name: rule.name,
    priorityText: String(rule.priority),
    enabled: rule.enabled,
    conditions: cloneConditions(rule.conditions),
    actions: cloneActions(rule.actions),
  };
}

/** Starter drafts for the empty-state template actions (prefill only). */
function draftForTemplate(key: string | undefined): DraftSeed {
  switch (key) {
    case 'merchant-category':
      return {
        name: 'Categorise by merchant',
        priorityText: '100',
        enabled: true,
        conditions: [{ field: 'merchant', op: 'contains', value: '' }],
        actions: [{ type: 'setCategory', value: '' }],
      };
    case 'large-amount':
      return {
        name: 'Large amounts',
        priorityText: '100',
        enabled: true,
        conditions: [{ field: 'amountPaise', op: 'gt', value: 0 }],
        actions: [{ type: 'setCategory', value: '' }],
      };
    default:
      return {
        name: '',
        priorityText: '100',
        enabled: true,
        conditions: [{ field: 'merchant', op: 'contains', value: '' }],
        actions: [{ type: 'setCategory', value: '' }],
      };
  }
}

function draftSnapshot(draft: DraftSeed): string {
  return JSON.stringify(draft);
}

/** Friendly inline copy for one condition-row validation reason. */
function conditionErrorText(rest: string, fallback: string): string {
  if (rest.startsWith('value must be a non-empty string')) return 'Enter a value for this condition.';
  if (rest.startsWith('value must be a string')) return 'Enter a value for this condition.';
  if (rest.startsWith('value must be a safe integer')) return 'Enter a valid amount.';
  if (rest.startsWith('value for between must be')) return 'Enter both min and max amounts.';
  if (rest.startsWith('value between min must be')) return 'Min must be less than or equal to max.';
  if (rest.startsWith('value must be a boolean')) return 'Choose Yes or No.';
  if (rest.includes('duplicates an earlier condition')) return 'This duplicates an earlier condition.';
  if (rest.startsWith('op ')) return 'Choose a valid operator for this field.';
  if (rest.startsWith('field is not a known')) return 'Choose a field for this condition.';
  if (rest.startsWith('connector must be')) return "Choose 'AND' or 'OR'.";
  if (rest.startsWith('value must be at most')) return 'Keep this value shorter.';
  if (rest === 'must be an object') return 'This condition is incomplete.';
  return fallback;
}

/** Friendly inline copy for one action validation reason. */
function actionErrorText(rest: string, fallback: string): string {
  if (rest.startsWith('value must be a non-empty string')) return 'Enter a value for this action.';
  if (rest.startsWith('value must be at most')) return 'Keep this value shorter.';
  if (rest.startsWith('value must be absent')) return "Block save doesn't take a value.";
  if (rest.startsWith('type is not a known')) return 'Choose a valid action.';
  if (rest === 'must be an object') return 'This action is incomplete.';
  return fallback;
}

interface FieldErrors {
  name: string | null;
  priority: string | null;
  conditionsCount: string | null;
  conditionByIndex: Record<number, string>;
  actionsCount: string | null;
  actionByIndex: Record<number, string>;
  /** Errors with no field home (kept in the summary above Save). */
  summary: string[];
}

/**
 * Maps validateRule's flat error strings onto fields: `name …`/`priority …`
 * to their inputs, `conditions[i].…`/`actions[i].…` to rows, count errors
 * to their section, everything else to the summary.
 */
function mapFieldErrors(errors: string[]): FieldErrors {
  const mapped: FieldErrors = {
    name: null,
    priority: null,
    conditionsCount: null,
    conditionByIndex: {},
    actionsCount: null,
    actionByIndex: {},
    summary: [],
  };
  for (const error of errors) {
    if (error.startsWith('name ')) {
      if (!mapped.name) {
        mapped.name = error.includes('non-empty')
          ? 'Give this rule a name.'
          : 'Name is too long.';
      }
      continue;
    }
    if (error.startsWith('priority ')) {
      if (!mapped.priority) mapped.priority = 'Enter a whole number for priority.';
      continue;
    }
    const conditionRow = /^conditions\[(\d+)\]\.(.+)$/.exec(error);
    if (conditionRow) {
      const index = Number(conditionRow[1]);
      if (!(index in mapped.conditionByIndex)) {
        mapped.conditionByIndex[index] = conditionErrorText(conditionRow[2], error);
      }
      continue;
    }
    const actionRow = /^actions\[(\d+)\]\.(.+)$/.exec(error);
    if (actionRow) {
      const index = Number(actionRow[1]);
      if (!(index in mapped.actionByIndex)) {
        mapped.actionByIndex[index] = actionErrorText(actionRow[2], error);
      }
      continue;
    }
    if (error.startsWith('conditions must contain')) {
      if (!mapped.conditionsCount) mapped.conditionsCount = 'A rule needs between 1 and 10 conditions.';
      continue;
    }
    if (error.startsWith('actions must contain')) {
      if (!mapped.actionsCount) mapped.actionsCount = 'A rule needs between 1 and 5 actions.';
      continue;
    }
    if (error.startsWith('conditions ') || error.startsWith('actions ')) {
      mapped.summary.push(error);
      continue;
    }
    mapped.summary.push(error);
  }
  return mapped;
}

export default function RuleEditScreen() {
  const params = useLocalSearchParams<{ id?: string; template?: string }>();
  const rawId = Array.isArray(params.id) ? params.id[0] : params.id;
  const ruleId = rawId && rawId !== 'new' ? rawId : null;
  const isCreate = ruleId === null;
  const templateKey = Array.isArray(params.template) ? params.template[0] : params.template;

  const rules = useKharchaStore((s) => s.rules);
  const categories = useKharchaStore((s) => s.categories);
  const addRule = useKharchaStore((s) => s.addRule);
  const updateRule = useKharchaStore((s) => s.updateRule);
  const toggleRule = useKharchaStore((s) => s.toggleRule);
  const duplicateRule = useKharchaStore((s) => s.duplicateRule);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];

  const storedRule = useMemo(
    () => (ruleId ? rules.find((r) => r.id === ruleId) : undefined),
    [rules, ruleId],
  );
  const isSystem = storedRule?.system === true;
  const isMissing = !isCreate && !storedRule;

  // Create drafts start from the blank draft or a starter template; the
  // baseline snapshot is what "clean" means for the discard confirm.
  const [initialSeed] = useState<DraftSeed>(() =>
    draftForTemplate(isCreate ? templateKey : undefined),
  );
  const [name, setName] = useState(initialSeed.name);
  const [priorityText, setPriorityText] = useState(initialSeed.priorityText);
  const [enabled, setEnabled] = useState(initialSeed.enabled);
  const [conditions, setConditions] = useState<RuleCondition[]>(initialSeed.conditions);
  const [actions, setActions] = useState<RuleAction[]>(initialSeed.actions);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [baseline, setBaseline] = useState<string | null>(() =>
    isCreate ? draftSnapshot(initialSeed) : null,
  );

  // Seed the draft once from the stored rule (GoalEditSheet pattern):
  // conditions/actions are cloned, so editing never touches the stored
  // rule's arrays; the seed also becomes the clean baseline.
  const [seededId, setSeededId] = useState<string | null>(null);
  if (!isCreate && storedRule && seededId !== storedRule.id) {
    const seed = seedFromRule(storedRule);
    setSeededId(storedRule.id);
    setBaseline(draftSnapshot(seed));
    setName(seed.name);
    setPriorityText(seed.priorityText);
    setEnabled(seed.enabled);
    setConditions(seed.conditions);
    setActions(seed.actions);
  }

  const isDirty =
    !isSystem &&
    baseline !== null &&
    draftSnapshot({ name, priorityText, enabled, conditions, actions }) !== baseline;

  // Dirty-back confirm: the header button and the navigation beforeRemove
  // guard (hardware back / gesture) share one in-app confirm card. Saving
  // or duplicating sets discardConfirmedRef so their router.back() passes.
  const navigation = useNavigation();
  const discardConfirmedRef = useRef(false);
  const isDirtyRef = useRef(isDirty);
  const pendingLeaveRef = useRef<(() => void) | null>(null);
  const [discardPromptVisible, setDiscardPromptVisible] = useState(false);

  useEffect(() => {
    isDirtyRef.current = isDirty;
  }, [isDirty]);

  const requestLeave = useCallback((leave: () => void) => {
    pendingLeaveRef.current = leave;
    setDiscardPromptVisible(true);
  }, []);

  const handleBack = useCallback(() => {
    if (!isDirtyRef.current) {
      router.back();
      return;
    }
    requestLeave(() => router.back());
  }, [requestLeave]);

  useEffect(() => {
    type NavigationAction = Parameters<typeof navigation.dispatch>[0];
    type BeforeRemoveEvent = {
      preventDefault: () => void;
      data: { action: NavigationAction };
    };
    const addBeforeRemoveListener = navigation.addListener as unknown as (
      eventName: 'beforeRemove',
      listener: (event: BeforeRemoveEvent) => void,
    ) => () => void;
    const unsubscribe = addBeforeRemoveListener('beforeRemove', (event) => {
      if (!isDirtyRef.current || discardConfirmedRef.current) return;
      event.preventDefault();
      requestLeave(() => navigation.dispatch(event.data.action));
    });
    return unsubscribe;
  }, [navigation, requestLeave]);

  const handleDiscardConfirm = () => {
    const leave = pendingLeaveRef.current;
    pendingLeaveRef.current = null;
    setDiscardPromptVisible(false);
    discardConfirmedRef.current = true;
    leave?.();
  };

  const handleDiscardCancel = () => {
    pendingLeaveRef.current = null;
    setDiscardPromptVisible(false);
  };

  const priority = useMemo(() => parsePriorityText(priorityText), [priorityText]);

  const validation = useMemo(() => {
    const draft: SmartRule = {
      id: ruleId ?? 'new-rule-draft',
      name,
      enabled,
      priority,
      ...(storedRule?.system !== undefined ? { system: storedRule.system } : {}),
      createdAtMs: storedRule?.createdAtMs ?? 0,
      conditions,
      actions,
    };
    return validateRule(draft);
  }, [ruleId, name, enabled, priority, storedRule, conditions, actions]);

  const fieldErrors = useMemo(
    () => mapFieldErrors(validation.ok ? [] : validation.errors),
    [validation],
  );
  const summaryErrors = fieldErrors.summary.slice(0, 5);
  const canSave = validation.ok && !isSystem;

  const categoryNames = useMemo(() => {
    const names = visibleCategories(categories).map((entry) => entry.name);
    for (const action of actions) {
      if (action.type === 'setCategory' && action.value && !names.includes(action.value)) {
        names.push(action.value);
      }
    }
    return names;
  }, [categories, actions]);

  const handleConditionsChange = (next: RuleCondition[]) => {
    setConditions(next);
    setSaveError(null);
  };

  const handleActionsChange = (next: RuleAction[]) => {
    setActions(next);
    setSaveError(null);
  };

  const handleEnabledChange = (value: boolean) => {
    setSaveError(null);
    if (isSystem) {
      // System rules: the switch is the only live control (toggleRule now,
      // no Save). The switch renders the stored value, not the draft.
      if (ruleId && hapticsEnabled) Haptics.selectionAsync();
      if (ruleId && !toggleRule(ruleId, value)) {
        setSaveError('Could not update this rule. Please try again.');
      }
      return;
    }
    setEnabled(value);
  };

  const handleSave = () => {
    if (isSystem || !validation.ok) return;
    setSaveError(null);
    const rule = validation.rule;
    if (isCreate) {
      const id = addRule({
        name: rule.name,
        enabled: rule.enabled,
        priority: rule.priority,
        conditions: rule.conditions,
        actions: rule.actions,
      });
      if (!id) {
        setSaveError('Could not save this rule. The store rejected it — please try again.');
        return;
      }
    } else if (ruleId) {
      const ok = updateRule(ruleId, {
        name: rule.name,
        enabled: rule.enabled,
        priority: rule.priority,
        conditions: rule.conditions,
        actions: rule.actions,
      });
      if (!ok) {
        setSaveError('Could not save changes. The store rejected them — please try again.');
        return;
      }
    }
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    }
    discardConfirmedRef.current = true;
    router.back();
  };

  const handleDuplicate = () => {
    if (!ruleId) return;
    setSaveError(null);
    if (hapticsEnabled) Haptics.selectionAsync();
    const newId = duplicateRule(ruleId);
    if (!newId) {
      setSaveError('Could not duplicate this rule. The store rejected it — please try again.');
      return;
    }
    discardConfirmedRef.current = true;
    router.back();
  };

  const header = (
    <View style={styles.header}>
      <PressableScale
        onPress={handleBack}
        accessibilityRole="button"
        accessibilityLabel="Go back"
        hitSlop={12}
        style={[styles.backBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
      >
        <ArrowLeft size={18} color={theme.ink} />
      </PressableScale>
      <Text accessibilityRole="header" style={[styles.title, { color: theme.ink }]}>
        {isCreate ? 'New rule' : 'Edit rule'}
      </Text>
    </View>
  );

  if (isMissing) {
    return (
      <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top', 'bottom']}>
        {header}
        <View style={styles.missingWrap}>
          <Text style={[Type.body, { color: theme.ink2 }]}>This rule no longer exists.</Text>
          <PressableScale
            onPress={() => router.back()}
            accessibilityRole="button"
            accessibilityLabel="Go back to smart rules"
            hitSlop={8}
            style={[styles.backToListBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
          >
            <Text style={[styles.backToListText, { color: theme.ink }]}>Back to smart rules</Text>
          </PressableScale>
        </View>
      </SafeAreaView>
    );
  }

  const switchThumbColor = themeMode === 'dark' ? theme.ink : theme.surface1;
  const switchValue = isSystem ? (storedRule?.enabled ?? false) : enabled;

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top', 'bottom']}>
      {header}
      <ScrollView
        automaticallyAdjustKeyboardInsets
        showsVerticalScrollIndicator={false}
        keyboardShouldPersistTaps="handled"
        contentContainerStyle={styles.content}
      >
        {isSystem ? (
          <View
            accessibilityLiveRegion="polite"
            style={[styles.systemBanner, { backgroundColor: theme.accentTint, borderColor: theme.accentBorder }]}
          >
            <Text style={[Type.body, { color: theme.accent }]}>System rule — only on/off can change</Text>
          </View>
        ) : null}

        <Text style={[styles.label, { color: theme.ink2 }]}>Name</Text>
        <TextInput
          value={name}
          onChangeText={(value) => {
            setName(value);
            setSaveError(null);
          }}
          editable={!isSystem}
          placeholder="e.g. Salary credits"
          placeholderTextColor={theme.ink3}
          maxLength={60}
          returnKeyType="done"
          accessibilityLabel="Rule name"
          accessibilityState={{ disabled: isSystem }}
          style={[
            styles.input,
            { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
          ]}
        />
        {!isSystem && fieldErrors.name ? (
          <Text accessibilityLiveRegion="polite" style={[styles.fieldError, { color: theme.warn }]}>
            {fieldErrors.name}
          </Text>
        ) : null}

        <Text style={[styles.label, { color: theme.ink2 }]}>Priority</Text>
        <TextInput
          value={priorityText}
          onChangeText={(value) => {
            setPriorityText(value);
            setSaveError(null);
          }}
          editable={!isSystem}
          placeholder="100"
          placeholderTextColor={theme.ink3}
          keyboardType="number-pad"
          maxLength={12}
          returnKeyType="done"
          accessibilityLabel="Rule priority"
          accessibilityState={{ disabled: isSystem }}
          style={[
            styles.input,
            { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
          ]}
        />
        <Text style={[styles.helperText, { color: theme.ink3 }]}>
          Lower runs first. Rules with the same priority use the newest first.
        </Text>
        {!isSystem && fieldErrors.priority ? (
          <Text accessibilityLiveRegion="polite" style={[styles.fieldError, { color: theme.warn }]}>
            {fieldErrors.priority}
          </Text>
        ) : null}

        <View style={styles.toggleRow}>
          <View style={styles.flex}>
            <Text style={[styles.label, styles.toggleLabel, { color: theme.ink2 }]}>Enabled</Text>
            <Text style={[styles.helperText, styles.noMargin, { color: theme.ink3 }]}>
              {isSystem ? 'Only on/off can change for a system rule.' : 'Only enabled rules run.'}
            </Text>
          </View>
          <PressableScale
            onPress={() => handleEnabledChange(!switchValue)}
            accessibilityRole="switch"
            accessibilityState={{ checked: switchValue }}
            accessibilityLabel={isCreate ? 'New rule enabled' : `${name || 'Rule'} enabled`}
            hitSlop={8}
          >
            <View pointerEvents="none">
              <Switch
                value={switchValue}
                pointerEvents="none"
                importantForAccessibility="no-hide-descendants"
                accessibilityLabel={isCreate ? 'New rule enabled' : `${name || 'Rule'} enabled`}
                trackColor={{ false: theme.surface3, true: theme.accent }}
                thumbColor={switchThumbColor}
              />
            </View>
          </PressableScale>
        </View>

        <Text style={[styles.sectionLabel, { color: theme.ink2 }]}>When a transaction matches</Text>
        {!isSystem && fieldErrors.conditionsCount ? (
          <Text accessibilityLiveRegion="polite" style={[styles.fieldError, { color: theme.warn }]}>
            {fieldErrors.conditionsCount}
          </Text>
        ) : null}
        <RuleConditionEditor
          conditions={conditions}
          onChange={handleConditionsChange}
          disabled={isSystem}
          actions={actions}
          fieldErrors={conditions.map((_, index) => fieldErrors.conditionByIndex[index] ?? null)}
        />

        <Text style={[styles.sectionLabel, { color: theme.ink2 }]}>Then</Text>
        <RuleActionEditor
          actions={actions}
          onChange={handleActionsChange}
          disabled={isSystem}
          categories={categoryNames}
        />
        {!isSystem && fieldErrors.actionsCount ? (
          <Text accessibilityLiveRegion="polite" style={[styles.fieldError, { color: theme.warn }]}>
            {fieldErrors.actionsCount}
          </Text>
        ) : null}
        {!isSystem &&
          actions.map((_, index) => fieldErrors.actionByIndex[index] ?? null).map((error, index) =>
            error ? (
              <Text
                key={index}
                accessibilityLiveRegion="polite"
                style={[styles.fieldError, { color: theme.warn }]}
              >
                {`Action ${index + 1}: ${error}`}
              </Text>
            ) : null,
          )}

        {!isSystem && summaryErrors.length > 0 ? (
          <View style={styles.errorsWrap} accessibilityLiveRegion="polite">
            {summaryErrors.map((error) => (
              <Text key={error} style={[styles.errorText, { color: theme.warn }]}>
                {`• ${error}`}
              </Text>
            ))}
          </View>
        ) : null}

        {saveError ? (
          <Text accessibilityLiveRegion="polite" style={[styles.errorText, styles.saveError, { color: theme.warn }]}>
            {saveError}
          </Text>
        ) : null}

        {!isSystem ? (
          <PressableScale
            disabled={!canSave}
            onPress={handleSave}
            accessibilityRole="button"
            accessibilityLabel={isCreate ? 'Save rule' : 'Save changes'}
            accessibilityHint={!canSave ? 'Fix the highlighted errors to save this rule' : undefined}
            accessibilityState={{ disabled: !canSave }}
            style={[styles.saveBtn, { backgroundColor: canSave ? theme.accent : theme.surface3 }]}
          >
            <Text style={[styles.saveText, { color: canSave ? theme.accentInk : theme.ink2 }]}>
              {isCreate ? 'Save rule' : 'Save changes'}
            </Text>
          </PressableScale>
        ) : null}

        {!isCreate ? (
          <PressableScale
            onPress={handleDuplicate}
            accessibilityRole="button"
            accessibilityLabel={`Duplicate ${name || 'rule'}`}
            hitSlop={8}
            style={[styles.duplicateBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
          >
            <Copy size={15} color={theme.ink} />
            <Text style={[styles.duplicateText, { color: theme.ink }]}>Duplicate rule</Text>
          </PressableScale>
        ) : null}
      </ScrollView>

      {discardPromptVisible ? (
        <View style={styles.confirmWrap} accessibilityViewIsModal>
          <Pressable
            style={[styles.confirmBackdrop, { backgroundColor: theme.backdrop }]}
            onPress={handleDiscardCancel}
            accessibilityRole="button"
            accessibilityLabel="Dismiss discard confirmation"
          />
          <View
            style={[
              styles.confirmCard,
              {
                backgroundColor: theme.surface2,
                borderColor: theme.hairlineStrong,
                borderTopColor: theme.specularTop,
              },
            ]}
          >
            <Text accessibilityRole="header" style={[styles.confirmTitle, { color: theme.ink }]}>
              Discard changes?
            </Text>
            <Text style={[styles.confirmBody, { color: theme.ink2 }]}>
              Your edits to this rule have not been saved.
            </Text>
            <View style={styles.confirmActions}>
              <PressableScale
                onPress={handleDiscardCancel}
                accessibilityRole="button"
                accessibilityLabel="Keep editing"
                style={[styles.confirmBtn, { backgroundColor: theme.surface3 }]}
              >
                <Text style={[styles.confirmBtnText, { color: theme.ink }]}>Keep editing</Text>
              </PressableScale>
              <PressableScale
                onPress={handleDiscardConfirm}
                accessibilityRole="button"
                accessibilityLabel="Discard changes"
                style={[styles.confirmBtn, { backgroundColor: theme.warn }]}
              >
                <Text style={[styles.confirmBtnText, { color: theme.warnInk }]}>Discard</Text>
              </PressableScale>
            </View>
          </View>
        </View>
      ) : null}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
    paddingHorizontal: Space[5],
    paddingTop: Space[3],
    paddingBottom: Space[4],
  },
  backBtn: {
    width: 44,
    height: 44,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: { flex: 1, ...Type.screenTitle },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8], gap: Space[2] },
  missingWrap: { paddingHorizontal: Space[5], gap: Space[4], alignItems: 'flex-start' },
  backToListBtn: {
    minHeight: 44,
    paddingHorizontal: Space[4],
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  backToListText: { fontSize: 14, fontFamily: AlloFont.bold },
  systemBanner: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    marginBottom: Space[3],
  },
  label: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    marginBottom: 6,
  },
  sectionLabel: {
    fontSize: 13,
    fontFamily: AlloFont.bold,
    marginTop: Space[4],
    marginBottom: Space[2],
  },
  input: {
    minHeight: 54,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 14,
    fontSize: 16,
    fontFamily: AlloFont.semiBold,
    marginBottom: 14,
  },
  helperText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginTop: -8,
    marginBottom: 14,
  },
  noMargin: { marginBottom: 0, marginTop: 0 },
  toggleRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
    marginBottom: Space[4],
  },
  toggleLabel: { marginBottom: 2 },
  flex: { flex: 1 },
  errorsWrap: { gap: Space[1], marginTop: Space[3] },
  errorText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    lineHeight: 17,
  },
  fieldError: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    lineHeight: 17,
    marginTop: -8,
    marginBottom: Space[2],
  },
  confirmWrap: {
    ...StyleSheet.absoluteFill,
    justifyContent: 'center',
    alignItems: 'center',
    padding: Space[5],
  },
  confirmBackdrop: { ...StyleSheet.absoluteFill },
  confirmCard: {
    width: '100%',
    maxWidth: 360,
    borderRadius: Radius.xl,
    borderWidth: 1,
    padding: Space[5],
    gap: Space[3],
  },
  confirmTitle: { fontSize: 17, fontFamily: AlloFont.bold },
  confirmBody: { fontSize: 14, lineHeight: 20 },
  confirmActions: { flexDirection: 'row', gap: Space[3] },
  confirmBtn: {
    flex: 1,
    minHeight: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: Space[4],
  },
  confirmBtnText: { fontSize: 14, fontFamily: AlloFont.bold, lineHeight: 18 },
  saveError: { marginTop: Space[3] },
  saveBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: Space[4],
  },
  saveText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
  duplicateBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: Space[2],
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    borderWidth: 1,
    marginTop: Space[3],
  },
  duplicateText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});

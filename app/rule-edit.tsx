import React, { useMemo, useState } from 'react';
import { Platform, ScrollView, StyleSheet, Switch, Text, TextInput, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router, useLocalSearchParams } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { ArrowLeft, Copy } from 'phosphor-react-native';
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
 * until Save, and Back discards silently. The draft is validated live with
 * validateRule (the same table the engine and store use), its errors are
 * shown verbatim, and Save stays disabled while the draft is invalid, so
 * this screen can never save what the engine would reject; addRule /
 * updateRule re-validate store-side regardless. System rules are locked:
 * every field is disabled, there is no Save, and only the Enabled switch
 * works (applied live through toggleRule).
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

function seedFromRule(rule: StoredRule) {
  return {
    name: rule.name,
    priorityText: String(rule.priority),
    enabled: rule.enabled,
    conditions: cloneConditions(rule.conditions),
    actions: cloneActions(rule.actions),
  };
}

export default function RuleEditScreen() {
  const params = useLocalSearchParams<{ id?: string }>();
  const rawId = Array.isArray(params.id) ? params.id[0] : params.id;
  const ruleId = rawId && rawId !== 'new' ? rawId : null;
  const isCreate = ruleId === null;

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

  const [name, setName] = useState('');
  const [priorityText, setPriorityText] = useState('100');
  const [enabled, setEnabled] = useState(true);
  const [conditions, setConditions] = useState<RuleCondition[]>([
    { field: 'merchant', op: 'contains', value: '' },
  ]);
  const [actions, setActions] = useState<RuleAction[]>([{ type: 'setCategory', value: '' }]);
  const [saveError, setSaveError] = useState<string | null>(null);

  // Seed the draft once from the stored rule (GoalEditSheet pattern):
  // conditions/actions are cloned, so editing never touches the stored
  // rule's arrays and Back discards without a trace.
  const [seededId, setSeededId] = useState<string | null>(null);
  if (!isCreate && storedRule && seededId !== storedRule.id) {
    const seed = seedFromRule(storedRule);
    setSeededId(storedRule.id);
    setName(seed.name);
    setPriorityText(seed.priorityText);
    setEnabled(seed.enabled);
    setConditions(seed.conditions);
    setActions(seed.actions);
  }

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

  const errors = validation.ok ? [] : validation.errors.slice(0, 5);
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
    router.back();
  };

  const header = (
    <View style={styles.header}>
      <PressableScale
        onPress={() => router.back()}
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
            <Switch
              value={switchValue}
              onValueChange={handleEnabledChange}
              pointerEvents="none"
              importantForAccessibility="no-hide-descendants"
              accessibilityLabel={isCreate ? 'New rule enabled' : `${name || 'Rule'} enabled`}
              trackColor={{ false: theme.surface3, true: theme.accent }}
              thumbColor={switchThumbColor}
            />
          </PressableScale>
        </View>

        <Text style={[styles.sectionLabel, { color: theme.ink2 }]}>When a transaction matches</Text>
        <RuleConditionEditor conditions={conditions} onChange={handleConditionsChange} disabled={isSystem} />

        <Text style={[styles.sectionLabel, { color: theme.ink2 }]}>Then</Text>
        <RuleActionEditor
          actions={actions}
          onChange={handleActionsChange}
          disabled={isSystem}
          categories={categoryNames}
        />

        {!isSystem && errors.length > 0 ? (
          <View style={styles.errorsWrap} accessibilityLiveRegion="polite">
            {errors.map((error) => (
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
            accessibilityHint={!canSave ? 'Fix the errors above to save this rule' : undefined}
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
    width: 38,
    height: 38,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: { flex: 1, fontSize: 28, fontFamily: AlloFont.bold, letterSpacing: -0.6 },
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

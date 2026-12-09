import React, { useMemo, useState } from 'react';
import { Platform, ScrollView, StyleSheet, Switch, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { ArrowLeft, Copy, FunnelSimple, Plus, Trash } from 'phosphor-react-native';
import { ExpressiveEmptyState } from '../src/components/ExpressiveEmptyState';
import { PressableScale } from '../src/components/PressableScale';
import { useKharchaStore, type StoredRule } from '../src/store/useKharchaStore';
import { useResolvedThemeMode } from '../src/theme/resolution';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { FIELD_SPECS, type RuleCondition, type RuleField } from '../src/utils/ruleEngine';
import { formatPaise } from '../src/utils/money';

/**
 * Human labels for the FIELD_SPECS keys — the same table validation and
 * the engine match against, so what reads here is literally what fires.
 */
const FIELD_LABELS: Record<RuleField, string> = {
  amountPaise: 'Amount',
  isIncome: 'Income',
  merchant: 'Merchant',
  category: 'Category',
  bank: 'Bank',
  mask: 'Account digits',
};

/** Every op in FIELD_SPECS: eq/gt/gte/lt/lte/between (amount), contains/startsWith (strings). */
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

function opLabel(op: string): string {
  return OP_LABELS[op] ?? op;
}

function paiseOf(value: unknown): number | null {
  return typeof value === 'number' && Number.isSafeInteger(value) ? value : null;
}

/**
 * Rule thresholds are the user's own money amounts, so stealth masks them
 * exactly like balances elsewhere: '•••••' instead of the formatted value.
 */
function formatRulePaise(paise: number, stealth: boolean): string {
  return stealth ? '•••••' : formatPaise(paise);
}

function formatConditionValue(cond: RuleCondition, stealth: boolean): string {
  const kind = FIELD_SPECS[cond.field].valueKind;
  if (kind === 'paise') {
    if (cond.op === 'between') {
      const range = cond.value;
      const lo = Array.isArray(range) ? paiseOf(range[0]) : null;
      const hi = Array.isArray(range) ? paiseOf(range[1]) : null;
      if (lo === null || hi === null) return '—';
      return `${formatRulePaise(lo, stealth)} and ${formatRulePaise(hi, stealth)}`;
    }
    const paise = paiseOf(cond.value);
    return paise === null ? '—' : formatRulePaise(paise, stealth);
  }
  if (kind === 'boolean') {
    return typeof cond.value === 'boolean' ? (cond.value ? 'Yes' : 'No') : '—';
  }
  if (typeof cond.value !== 'string') return '—';
  // bank eq '' is the sole empty-string exception in validation: it matches
  // transactions that carry no bank, so say that instead of showing nothing.
  if (cond.field === 'bank' && cond.op === 'eq' && cond.value === '') return '(no bank)';
  return `"${cond.value}"`;
}

function conditionSummary(cond: RuleCondition, stealth: boolean): string {
  return `${FIELD_LABELS[cond.field]} ${opLabel(cond.op)} ${formatConditionValue(cond, stealth)}`;
}

/**
 * Conditions joined by their stored connector (missing = AND, matching the
 * engine); the first condition's connector is ignored there too, so it is
 * not shown here either.
 */
function conditionsSummary(rule: StoredRule, stealth: boolean): string {
  if (rule.conditions.length === 0) return 'No conditions set';
  return rule.conditions
    .map((cond, idx) => {
      const part = conditionSummary(cond, stealth);
      if (idx === 0) return part;
      return `${cond.connector === 'OR' ? 'OR' : 'AND'} ${part}`;
    })
    .join(' ');
}

function actionsSummary(rule: StoredRule): string {
  if (rule.actions.length === 0) return 'No actions set';
  return rule.actions
    .map((action) => {
      switch (action.type) {
        case 'setCategory':
          return action.value ? `Set category to ${action.value}` : 'Set category';
        case 'renameMerchant':
          return action.value ? `Rename merchant to ${action.value}` : 'Rename merchant';
        case 'blockSave':
          return 'Block save';
        default:
          return action.type;
      }
    })
    .join(' · ');
}

/** Usage is always shown (audit-lite): zero renders 'Not used yet' so dead rules stay discoverable. */
function usageLabel(usageCount: number): string {
  if (usageCount <= 0) return 'Not used yet';
  return usageCount === 1 ? 'Used 1 time' : `Used ${usageCount} times`;
}

export default function RulesScreen() {
  const rules = useKharchaStore((s) => s.rules);
  const toggleRule = useKharchaStore((s) => s.toggleRule);
  const duplicateRule = useKharchaStore((s) => s.duplicateRule);
  const deleteRule = useKharchaStore((s) => s.deleteRule);
  const stealth = useKharchaStore((s) => s.stealth);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const themePreference = useKharchaStore((s) => s.themePreference);
  const resolvedThemeMode = useResolvedThemeMode(themePreference);
  const theme = Palette[resolvedThemeMode];

  // Two-tap delete arms exactly one row (GoalEditSheet pattern): the first
  // tap turns that row's button into 'Tap again to delete', the second deletes.
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);

  // Engine order, mirrored exactly from applyRules in ruleEngine.ts:
  // priority asc, then createdAtMs desc (newest wins), then id asc.
  // The list shows disabled rules too (a switched-off system template must
  // stay reachable to re-enable), but the ordering key is the engine's.
  const sortedRules = useMemo(() => {
    const sorted = [...rules];
    sorted.sort((a, b) => {
      if (a.priority !== b.priority) return a.priority - b.priority;
      if (a.createdAtMs !== b.createdAtMs) return b.createdAtMs - a.createdAtMs;
      return a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
    });
    return sorted;
  }, [rules]);

  const switchThumbColor = resolvedThemeMode === 'dark' ? theme.ink : theme.surface1;

  // Row tap opens the editor for that rule; the header '+' opens it blank.
  // '/rule-edit' is not in the generated typed routes yet (registration is
  // owned elsewhere), so both pushes use the cast pattern from accounts.tsx.
  const openRuleEditor = (id?: string) => {
    if (id) {
      router.push({ pathname: '/rule-edit', params: { id } } as Parameters<typeof router.push>[0]);
      return;
    }
    router.push('/rule-edit' as Parameters<typeof router.push>[0]);
  };

  const handleToggle = (rule: StoredRule, enabled: boolean) => {
    if (hapticsEnabled) Haptics.selectionAsync();
    setConfirmDeleteId((armed) => (armed === rule.id ? null : armed));
    toggleRule(rule.id, enabled);
  };

  const handleDuplicate = (rule: StoredRule) => {
    if (hapticsEnabled) Haptics.selectionAsync();
    setConfirmDeleteId((armed) => (armed === rule.id ? null : armed));
    duplicateRule(rule.id);
  };

  const handleDelete = (rule: StoredRule) => {
    if (confirmDeleteId !== rule.id) {
      setConfirmDeleteId(rule.id);
      return;
    }
    deleteRule(rule.id);
    setConfirmDeleteId(null);
    if (hapticsEnabled && Platform.OS !== 'web') {
      void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
    }
  };

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top', 'bottom']}>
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
          Smart rules
        </Text>
        <PressableScale
          onPress={() => openRuleEditor()}
          accessibilityRole="button"
          accessibilityLabel="New rule"
          hitSlop={12}
          style={[styles.backBtn, { backgroundColor: theme.accent, borderColor: theme.accent }]}
        >
          <Plus size={18} color={theme.accentInk} />
        </PressableScale>
      </View>

      {sortedRules.length === 0 ? (
        <View style={styles.emptyWrap}>
          <ExpressiveEmptyState
            theme={theme}
            icon={<FunnelSimple size={36} color={theme.ink3} weight="duotone" />}
            title="No smart rules yet"
            subtitle="Rules you create will automatically categorise, rename or block matching transactions."
          />
        </View>
      ) : (
        <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
          {sortedRules.map((rule) => {
            const isSystem = rule.system === true;
            const armed = confirmDeleteId === rule.id;
            return (
              <PressableScale
                key={rule.id}
                onPress={() => openRuleEditor(rule.id)}
                accessibilityRole="button"
                accessibilityLabel={`Edit ${rule.name} rule`}
                hitSlop={0}
                style={[
                  styles.ruleCard,
                  { backgroundColor: theme.surface1, borderColor: theme.hairline },
                  !rule.enabled ? styles.ruleCardInactive : null,
                ]}
              >
                <View style={styles.ruleHead}>
                  <View style={styles.flex}>
                    <Text numberOfLines={2} style={[Type.rowTitle, { color: theme.ink }]}>
                      {rule.name}
                    </Text>
                  </View>
                  {isSystem ? (
                    <View
                      style={[
                        styles.chip,
                        { backgroundColor: theme.accentTint, borderColor: theme.accentBorder },
                      ]}
                    >
                      <Text style={[Type.badge, { color: theme.accent }]}>System</Text>
                    </View>
                  ) : null}
                  <PressableScale
                    onPress={() => handleToggle(rule, !rule.enabled)}
                    accessibilityRole="switch"
                    accessibilityState={{ checked: rule.enabled }}
                    accessibilityLabel={`${rule.name} rule`}
                    hitSlop={8}
                  >
                    <Switch
                      value={rule.enabled}
                      onValueChange={(value) => handleToggle(rule, value)}
                      pointerEvents="none"
                      importantForAccessibility="no-hide-descendants"
                      accessibilityLabel={`${rule.name} rule`}
                      trackColor={{ false: theme.surface3, true: theme.accent }}
                      thumbColor={switchThumbColor}
                    />
                  </PressableScale>
                </View>

                <Text style={[Type.body, styles.summaryLine, { color: theme.ink2 }]}>
                  When {conditionsSummary(rule, stealth)}
                </Text>
                <Text style={[Type.body, styles.summaryLine, { color: theme.ink2 }]}>
                  Then {actionsSummary(rule)}
                </Text>

                <Text style={[Type.meta, styles.metaLine, { color: theme.ink3 }]}>
                  Priority {rule.priority} · {usageLabel(rule.usageCount)}
                </Text>

                <View style={styles.actionRow}>
                  <PressableScale
                    onPress={() => handleDuplicate(rule)}
                    accessibilityRole="button"
                    accessibilityLabel={`Duplicate ${rule.name}`}
                    hitSlop={8}
                    style={[
                      styles.actionBtn,
                      { backgroundColor: theme.surface2, borderColor: theme.hairline },
                    ]}
                  >
                    <Copy size={15} color={theme.ink} />
                    <Text style={[styles.actionText, { color: theme.ink }]}>Duplicate</Text>
                  </PressableScale>
                  {/* System rules get no delete button at all — the element is
                      structurally absent for them, not a disabled tap target.
                      The store refuses deletion either way (canDeleteRule). */}
                  {isSystem ? null : (
                    <PressableScale
                      onPress={() => handleDelete(rule)}
                      accessibilityRole="button"
                      accessibilityLabel={
                        armed ? `Confirm delete ${rule.name} rule` : `Delete ${rule.name} rule`
                      }
                      accessibilityHint={armed ? undefined : 'Tap once to arm, tap again to delete'}
                      accessibilityState={{ selected: armed }}
                      hitSlop={8}
                      style={[
                        styles.actionBtn,
                        {
                          backgroundColor: armed ? theme.warn : theme.surface2,
                          borderColor: armed ? theme.warn : theme.hairline,
                        },
                      ]}
                    >
                      <Trash size={15} color={armed ? theme.warnInk : theme.warn} />
                      <Text style={[styles.actionText, { color: armed ? theme.warnInk : theme.warn }]}>
                        {armed ? 'Tap again to delete' : 'Delete'}
                      </Text>
                    </PressableScale>
                  )}
                </View>
              </PressableScale>
            );
          })}
        </ScrollView>
      )}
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
  emptyWrap: { paddingHorizontal: Space[5], gap: Space[4] },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8], gap: Space[3] },
  flex: { flex: 1 },
  ruleCard: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    gap: Space[2],
  },
  ruleCardInactive: { opacity: 0.55 },
  ruleHead: { flexDirection: 'row', alignItems: 'center', gap: Space[3] },
  chip: {
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[2],
    paddingVertical: 2,
  },
  summaryLine: { marginTop: Space[1] },
  metaLine: { marginTop: Space[1] },
  actionRow: { flexDirection: 'row', flexWrap: 'wrap', gap: Space[2], marginTop: Space[2] },
  actionBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[2],
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[3],
    paddingVertical: Space[2],
  },
  actionText: { fontSize: 13, fontFamily: AlloFont.bold, lineHeight: 17 },
});

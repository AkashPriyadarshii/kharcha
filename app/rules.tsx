import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Platform, ScrollView, StyleSheet, Switch, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router, useFocusEffect } from 'expo-router';
import * as Haptics from 'expo-haptics';
import * as Clipboard from 'expo-clipboard';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { Copy } from 'phosphor-react-native/src/icons/Copy';
import { DownloadSimple } from 'phosphor-react-native/src/icons/DownloadSimple';
import { FunnelSimple } from 'phosphor-react-native/src/icons/FunnelSimple';
import { Play } from 'phosphor-react-native/src/icons/Play';
import { Plus } from 'phosphor-react-native/src/icons/Plus';
import { Trash } from 'phosphor-react-native/src/icons/Trash';
import { UploadSimple } from 'phosphor-react-native/src/icons/UploadSimple';
import { X } from 'phosphor-react-native/src/icons/X';
import { ExpressiveEmptyState } from '../src/components/ExpressiveEmptyState';
import { PressableScale } from '../src/components/PressableScale';
import { RuleImportSheet } from '../src/components/RuleImportSheet';
import { useKharchaStore, type LastRuleApplyUndo, type StoredRule } from '../src/store/useKharchaStore';
import { useResolvedThemeMode } from '../src/theme/resolution';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { FIELD_SPECS, type RuleCondition, type RuleField } from '../src/utils/ruleEngine';
import { serializeRulesExport } from '../src/utils/ruleApplyPast';
import { applyRulesToPastTwoPass } from '../src/utils/storeHelpers';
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

/**
 * Empty-state starter templates: each key prefills the rule editor draft
 * (see draftForTemplate in rule-edit.tsx) — structure only, the user fills
 * in their own merchant/amount/category values.
 */
const STARTER_TEMPLATES: { key: string; label: string }[] = [
  { key: 'merchant-category', label: 'Try: merchant contains → category' },
  { key: 'large-amount', label: 'Try: amount over a value → category' },
];

/** Delete-arm lifetime, matching the UndoToast auto-clear window. */
const DELETE_ARM_TIMEOUT_MS = 4000;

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
  const transactions = useKharchaStore((s) => s.transactions);
  const applyRulesToAll = useKharchaStore((s) => s.applyRulesToAll);
  const undoRuleApply = useKharchaStore((s) => s.undoRuleApply);
  const lastRuleApplyUndo = useKharchaStore((s) => s.lastRuleApplyUndo);
  const stealth = useKharchaStore((s) => s.stealth);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const themePreference = useKharchaStore((s) => s.themePreference);
  const resolvedThemeMode = useResolvedThemeMode(themePreference);
  const theme = Palette[resolvedThemeMode];

  // Two-tap delete arms exactly one row (GoalEditSheet pattern): the first
  // tap turns that row's button into 'Tap again to delete', the second deletes.
  // The arm auto-disarms after DELETE_ARM_TIMEOUT_MS (UndoToast window),
  // and leaving the screen disarms it too.
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);

  useEffect(() => {
    if (!confirmDeleteId) return;
    const timer = setTimeout(() => setConfirmDeleteId(null), DELETE_ARM_TIMEOUT_MS);
    return () => clearTimeout(timer);
  }, [confirmDeleteId]);

  useFocusEffect(
    useCallback(() => {
      return () => setConfirmDeleteId(null);
    }, []),
  );

  // Apply-to-past (H4b): two-tap arm like delete — the first tap reveals
  // the exact preview counts, the confirm tap commits through the store.
  // The preview is the same pure transform the store commits, recomputed
  // live whenever rules or transactions move, so the counts shown can
  // never lag the data behind the confirm button.
  const [applyArmed, setApplyArmed] = useState(false);
  const [applyBusy, setApplyBusy] = useState(false);
  // Synchronous mutex shared by Apply and Undo: state alone lags a tick,
  // so a double-tap (or Undo during an in-flight Apply) could otherwise
  // run both store operations concurrently.
  const applyUndoInFlight = useRef(false);
  const [applyError, setApplyError] = useState<string | null>(null);
  const [statusText, setStatusText] = useState<string | null>(null);
  const [importVisible, setImportVisible] = useState(false);
  const [dismissedUndo, setDismissedUndo] = useState<LastRuleApplyUndo | null>(null);
  const [undoBusy, setUndoBusy] = useState(false);
  const [undoError, setUndoError] = useState<string | null>(null);

  // Same transform the store commits (applyRulesToAll): the shared
  // two-pass helper (system enrich, then user rules; a row blocked by
  // either pass keeps its original object), followed by the identical
  // structural Transfer guard and field-based changed count — so the
  // counts below can never diverge from the commit.
  const preview = useMemo(() => {
    const transformed = applyRulesToPastTwoPass(rules, transactions);
    const guarded = transformed.txs.map((tx, i) => {
      const pre = transactions[i];
      const isTransfer =
        pre.category === 'Transfer' || pre.paymentMethod?.trim().toUpperCase() === 'TRANSFER';
      return isTransfer && tx.category !== 'Transfer' ? { ...tx, category: 'Transfer' } : tx;
    });
    const changedCount = guarded.filter(
      (tx, i) => tx.category !== transactions[i].category || tx.merchant !== transactions[i].merchant,
    ).length;
    return { changedCount, blockedCount: transformed.blockedCount };
  }, [rules, transactions]);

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

  // Row tap opens the editor for that rule; the header '+' opens it blank;
  // a starter template opens it prefilled via the template route param.
  // '/rule-edit' is not in the generated typed routes yet (registration is
  // owned elsewhere), so pushes use the cast pattern from accounts.tsx.
  const openRuleEditor = (id?: string, templateKey?: string) => {
    if (id) {
      router.push({ pathname: '/rule-edit', params: { id } } as Parameters<typeof router.push>[0]);
      return;
    }
    if (templateKey) {
      router.push({
        pathname: '/rule-edit',
        params: { template: templateKey },
      } as Parameters<typeof router.push>[0]);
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

  const handleArmApply = () => {
    if (applyBusy || undoBusy || applyUndoInFlight.current) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    setApplyError(null);
    setStatusText(null);
    setApplyArmed(true);
  };

  const handleApplyRules = async () => {
    if (applyBusy || undoBusy || applyUndoInFlight.current) return;
    applyUndoInFlight.current = true;
    setApplyBusy(true);
    setApplyError(null);
    setStatusText(null);
    try {
      const result = await applyRulesToAll();
      setApplyArmed(false);
      if (result.changedCount === 0) {
        setStatusText(
          `Nothing to change · ${result.blockedCount} blocked by rules (kept as-is)`,
        );
      } else {
        // The store now holds the undo payload; clear any dismissal so
        // the success banner (driven by lastRuleApplyUndo) shows fresh.
        setDismissedUndo(null);
        if (hapticsEnabled && Platform.OS !== 'web') {
          void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success).catch(() => {});
        }
      }
    } catch {
      setApplyArmed(false);
      setApplyError('Apply failed. Nothing was changed. Try again.');
    } finally {
      setApplyBusy(false);
      applyUndoInFlight.current = false;
    }
  };

  const handleUndoRuleApply = async () => {
    if (!lastRuleApplyUndo || undoBusy || applyBusy || applyUndoInFlight.current) return;
    applyUndoInFlight.current = true;
    setUndoBusy(true);
    setUndoError(null);
    try {
      // The store keeps the payload on failure (rollback), so the banner
      // stays up for a retry; on success it clears lastRuleApplyUndo and
      // the banner disappears.
      const ok = await undoRuleApply();
      if (!ok) setUndoError('Undo failed. Try again.');
    } catch {
      setUndoError('Undo failed. Try again.');
    } finally {
      setUndoBusy(false);
      applyUndoInFlight.current = false;
    }
  };

  const handleExport = async () => {
    setApplyError(null);
    try {
      await Clipboard.setStringAsync(serializeRulesExport(rules));
      if (hapticsEnabled) Haptics.selectionAsync();
      // serializeRulesExport includes every validated rule field: names,
      // conditions (merchant patterns, amounts, bank, account digits) and
      // actions — say so plainly instead of a bare 'Copied'.
      setStatusText(
        'Copied — includes rule names and conditions (merchant patterns, amounts, account digits). Keep it private.',
      );
    } catch {
      setApplyError('Copy failed. Try again.');
    }
  };

  // Session-only apply undo, mirroring the accounts merge banner: driven
  // purely by the store payload, dismissible for this session view only.
  const showRuleUndo = lastRuleApplyUndo !== null && lastRuleApplyUndo !== dismissedUndo;
  const ruleUndoBanner =
    showRuleUndo && lastRuleApplyUndo ? (
      <View
        accessible
        accessibilityLabel={`Rules applied to ${lastRuleApplyUndo.changedCount} transactions. Undo available this session only.`}
        style={[styles.ruleUndoCard, { backgroundColor: theme.surface2, borderColor: theme.hairlineStrong }]}
      >
        <View style={styles.flex}>
          <Text style={[Type.rowTitle, { color: theme.ink }]}>Rules applied</Text>
          <Text style={[Type.rowSub, { color: theme.ink2 }]}>
            {lastRuleApplyUndo.changedCount} changed · {lastRuleApplyUndo.blockedCount} blocked
            (kept as-is) · Undo available this session only
          </Text>
          {undoError ? (
            <Text accessibilityLiveRegion="polite" style={[Type.rowSub, styles.undoError, { color: theme.warn }]}>
              {undoError}
            </Text>
          ) : null}
        </View>
        <PressableScale
          disabled={undoBusy || applyBusy}
          onPress={() => void handleUndoRuleApply()}
          accessibilityRole="button"
          accessibilityLabel="Undo rule apply"
          accessibilityState={{ disabled: undoBusy || applyBusy }}
          hitSlop={12}
          style={styles.ruleUndoBtn}
        >
          <Text style={[styles.undoText, { color: theme.accent }]}>{undoBusy ? 'Undoing…' : 'Undo'}</Text>
        </PressableScale>
        <PressableScale
          disabled={undoBusy || applyBusy}
          onPress={() => {
            setDismissedUndo(lastRuleApplyUndo);
            setUndoError(null);
          }}
          accessibilityRole="button"
          accessibilityLabel="Dismiss undo"
          accessibilityState={{ disabled: undoBusy }}
          hitSlop={8}
          style={styles.ruleUndoDismiss}
        >
          <X size={16} color={theme.ink2} />
        </PressableScale>
      </View>
    ) : null;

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

      <View style={styles.actionsWrap}>
        <View style={styles.actionRow}>
          <PressableScale
            disabled={applyBusy || undoBusy}
            onPress={handleArmApply}
            accessibilityRole="button"
            accessibilityLabel="Apply rules to existing transactions"
            accessibilityHint="Shows how many transactions will change before applying"
            accessibilityState={{ disabled: applyBusy || undoBusy }}
            hitSlop={0}
            style={[styles.actionBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
          >
            <Play size={15} color={theme.ink} />
            <Text style={[styles.actionText, { color: theme.ink }]}>Apply to existing</Text>
          </PressableScale>
          <PressableScale
            onPress={() => void handleExport()}
            accessibilityRole="button"
            accessibilityLabel="Export rules"
            accessibilityHint="Copies all rules as JSON to the clipboard"
            hitSlop={0}
            style={[styles.actionBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
          >
            <DownloadSimple size={15} color={theme.ink} />
            <Text style={[styles.actionText, { color: theme.ink }]}>Export</Text>
          </PressableScale>
          <PressableScale
            onPress={() => {
              setStatusText(null);
              setImportVisible(true);
            }}
            accessibilityRole="button"
            accessibilityLabel="Import rules"
            accessibilityHint="Paste rules JSON to add rules"
            hitSlop={0}
            style={[styles.actionBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
          >
            <UploadSimple size={15} color={theme.ink} />
            <Text style={[styles.actionText, { color: theme.ink }]}>Import</Text>
          </PressableScale>
        </View>

        {applyArmed ? (
          <View style={styles.confirmRow}>
            <Text accessibilityLiveRegion="polite" style={[Type.body, styles.flex, { color: theme.ink2 }]}>
              {preview.changedCount} transactions will change · {preview.blockedCount} blocked by
              rules (kept as-is)
            </Text>
            <PressableScale
              disabled={applyBusy || undoBusy || preview.changedCount === 0}
              onPress={() => void handleApplyRules()}
              accessibilityRole="button"
              accessibilityLabel="Confirm apply rules to existing transactions"
              accessibilityState={{ disabled: applyBusy || undoBusy || preview.changedCount === 0 }}
              hitSlop={8}
              style={[
                styles.confirmBtn,
                {
                  backgroundColor:
                    applyBusy || preview.changedCount === 0 ? theme.surface3 : theme.accent,
                  borderColor:
                    applyBusy || preview.changedCount === 0 ? theme.surface3 : theme.accent,
                },
              ]}
            >
              <Text
                style={[
                  styles.confirmText,
                  { color: applyBusy || preview.changedCount === 0 ? theme.ink2 : theme.accentInk },
                ]}
              >
                {applyBusy ? 'Applying…' : 'Apply'}
              </Text>
            </PressableScale>
            <PressableScale
              disabled={applyBusy}
              onPress={() => setApplyArmed(false)}
              accessibilityRole="button"
              accessibilityLabel="Cancel apply"
              accessibilityState={{ disabled: applyBusy }}
              hitSlop={8}
              style={[styles.confirmBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
            >
              <Text style={[styles.confirmText, { color: theme.ink }]}>Cancel</Text>
            </PressableScale>
          </View>
        ) : null}

        {applyError ? (
          <Text accessibilityLiveRegion="polite" style={[Type.meta, styles.errorText, { color: theme.warn }]}>
            {applyError}
          </Text>
        ) : null}

        {statusText ? (
          <Text accessibilityLiveRegion="polite" style={[Type.meta, styles.statusText, { color: theme.ink2 }]}>
            {statusText}
          </Text>
        ) : null}

        {ruleUndoBanner}
      </View>

      {sortedRules.length === 0 ? (
        <View style={styles.emptyWrap}>
          <ExpressiveEmptyState
            theme={theme}
            icon={<FunnelSimple size={36} color={theme.ink3} weight="duotone" />}
            title="No smart rules yet"
            subtitle="Rules you create will automatically categorise, rename or block matching transactions."
          />
          <View style={styles.templateWrap}>
            <Text style={[Type.body, { color: theme.ink2 }]}>Start from a template:</Text>
            {STARTER_TEMPLATES.map((template) => (
              <PressableScale
                key={template.key}
                onPress={() => openRuleEditor(undefined, template.key)}
                accessibilityRole="button"
                accessibilityLabel={template.label}
                hitSlop={8}
                style={[
                  styles.templateBtn,
                  { backgroundColor: theme.surface2, borderColor: theme.hairline },
                ]}
              >
                <Plus size={15} color={theme.ink} />
                <Text style={[styles.actionText, { color: theme.ink }]}>{template.label}</Text>
              </PressableScale>
            ))}
          </View>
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
                    <View pointerEvents="none">
                      <Switch
                        value={rule.enabled}
                        pointerEvents="none"
                        importantForAccessibility="no-hide-descendants"
                        accessibilityLabel={`${rule.name} rule`}
                        trackColor={{ false: theme.surface3, true: theme.accent }}
                        thumbColor={switchThumbColor}
                      />
                    </View>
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

      <RuleImportSheet
        visible={importVisible}
        onClose={() => setImportVisible(false)}
        onImported={(added, skipped) => {
          setStatusText(`Imported ${added} rule${added === 1 ? '' : 's'} (${skipped} skipped)`);
        }}
      />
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
  actionsWrap: { paddingHorizontal: Space[5], paddingBottom: Space[3], gap: Space[2] },
  confirmRow: { flexDirection: 'row', alignItems: 'center', gap: Space[2] },
  confirmBtn: {
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[3],
    paddingVertical: Space[2],
  },
  confirmText: { fontSize: 13, fontFamily: AlloFont.bold, lineHeight: 17 },
  statusText: { marginTop: Space[1] },
  errorText: { marginTop: Space[1] },
  ruleUndoCard: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[3],
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    marginTop: Space[2],
  },
  ruleUndoBtn: { paddingHorizontal: Space[2], paddingVertical: Space[2] },
  ruleUndoDismiss: {
    width: 36,
    height: 36,
    alignItems: 'center',
    justifyContent: 'center',
  },
  undoText: { fontSize: 14, fontFamily: AlloFont.bold, lineHeight: 18 },
  undoError: { marginTop: Space[1] },
  emptyWrap: { paddingHorizontal: Space[5], gap: Space[4] },
  templateWrap: { gap: Space[2] },
  templateBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[2],
    alignSelf: 'flex-start',
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[3],
    paddingVertical: Space[2],
  },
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

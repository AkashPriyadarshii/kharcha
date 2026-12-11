import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  AccessibilityInfo,
  findNodeHandle,
  Keyboard,
  KeyboardAvoidingView,
  Platform,
  ScrollView,
  StyleSheet,
  Switch,
  Text,
  TextInput,
  View,
} from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router, useLocalSearchParams } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { ArrowLeft, CaretRight, MagnifyingGlass, Trophy, X } from 'phosphor-react-native';
import { AppearancePicker, OptionRadioGroup } from '../src/components/AppearancePicker';
import { BudgetLimitModal } from '../src/components/BudgetLimitModal';
import { PressableScale } from '../src/components/PressableScale';
import { ProfileSettingsSections } from '../src/components/ProfileSettingsSections';
import { formatLastBackup } from '../src/components/ProfileAboutSection';
import { useKharchaStore, type ConsciencePrefs } from '../src/store/useKharchaStore';
import { useResolvedThemeMode } from '../src/theme/resolution';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { searchSettings, SETTINGS_REGISTRY, type SettingsEntry } from '../src/utils/settingsSearch';
import { formatPaiseWithGrouping, type NumberGrouping } from '../src/utils/money';
import { formatDateDefault, type DateFormatPref } from '../src/utils/dateFormat';
import { resolveAnchorOffset } from '../src/utils/anchorScroll';
import { useReducedMotion } from 'react-native-reanimated';

const SECTION_ORDER = [...new Set(SETTINGS_REGISTRY.map((entry) => entry.section))];

// Deep-link anchors for ?sectionId=... on this merged screen, measured from
// real layout (never guessed offsets). Direct anchors register their y
// relative to the ScrollView content: identity (card), capture /
// preferences / data / about (labels in ProfileSettingsSections), alerts /
// formats / progress (titles below), accounts-categories / planning (link
// groups). 'appearance' is nested inside the Preferences card: the picker
// wrapper registers 'appearance-relative' (y within the card) and the card
// registers 'preferences-card' (its y within the content); the absolute
// offset is their sum. Scrolls use a pending-anchor pattern: the target id
// is parked in pendingSectionRef and registerSectionOffset scrolls as soon
// as the offset becomes computable — so a sectionId that arrives before
// layout (cold start, or right after clearing a search) still lands.
const toSectionAnchorId = (value: string): string =>
  value
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '');

// Breathing room above the landed section; offsets already include each
// section title's own top margin inside its wrapper.
const DEEP_LINK_SCROLL_MARGIN = Space[3];

// Formats pickers (Appearance-row pattern): each option's description is a
// live sample rendered through the same util the surface will use after
// the tap — ₹1,00,000 vs ₹100,000 for number grouping, today in each order
// for dates.
const NUMBER_FORMAT_OPTIONS: { value: NumberGrouping; label: string }[] = [
  { value: 'in', label: 'Indian' },
  { value: 'intl', label: 'International' },
];

const DATE_FORMAT_OPTIONS: { value: DateFormatPref; label: string }[] = [
  { value: 'DMY', label: 'Day/Month/Year' },
  { value: 'MDY', label: 'Month/Day/Year' },
  { value: 'ISO', label: 'ISO' },
];

const LOCK_TIMEOUT_PRESETS: { label: string; ms: number }[] = [
  { label: '5 sec', ms: 0 },
  { label: '1 min', ms: 60_000 },
  { label: '5 min', ms: 300_000 },
  { label: '15 min', ms: 900_000 },
  { label: '30 min', ms: 1_800_000 },
];

// Alerts section rows, wired to setConsciencePref. Weekly-spike ships
// OFF by default behind this explicit opt-in (see DEFAULT_CONSCIENCE_PREFS
// in storeHelpers); burst and late-night ship on.
const CONSCIENCE_TOGGLE_ROWS: {
  key: keyof ConsciencePrefs;
  title: string;
  helper: string;
  rowId: string;
}[] = [
  { key: 'burst', title: 'Burst alerts', helper: 'Several purchases in a short burst', rowId: 'burst-alerts' },
  { key: 'lateNight', title: 'Late-night alerts', helper: 'Spending between 11pm and 5am', rowId: 'late-night-alerts' },
  { key: 'weeklySpike', title: 'Weekly spike alerts', helper: 'Off by default — only for unusual weeks', rowId: 'weekly-spike-alerts' },
];

function nearestLockPresetIndex(ms: number): number {
  let best = 0;
  for (let i = 1; i < LOCK_TIMEOUT_PRESETS.length; i += 1) {
    if (Math.abs(LOCK_TIMEOUT_PRESETS[i].ms - ms) < Math.abs(LOCK_TIMEOUT_PRESETS[best].ms - ms)) {
      best = i;
    }
  }
  return best;
}

export default function ProfileScreen() {
  const themePreference = useKharchaStore((s) => s.themePreference);
  const resolvedThemeMode = useResolvedThemeMode(themePreference);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const biometricEnabled = useKharchaStore((s) => s.biometricEnabled);
  const profileName = useKharchaStore((s) => s.profileName);
  const lastBackupAtMs = useKharchaStore((s) => s.lastBackupAtMs);
  const lockTimeoutMs = useKharchaStore((s) => s.lockTimeoutMs);
  const setProfileName = useKharchaStore((s) => s.setProfileName);
  const setLockTimeoutMs = useKharchaStore((s) => s.setLockTimeoutMs);
  const consciencePrefs = useKharchaStore((s) => s.consciencePrefs);
  const setConsciencePref = useKharchaStore((s) => s.setConsciencePref);
  const numberFormat = useKharchaStore((s) => s.numberFormat);
  const setNumberFormat = useKharchaStore((s) => s.setNumberFormat);
  const dateFormat = useKharchaStore((s) => s.dateFormat);
  const setDateFormat = useKharchaStore((s) => s.setDateFormat);
  const theme = Palette[resolvedThemeMode];
  const [query, setQuery] = useState('');
  const [budgetVisible, setBudgetVisible] = useState(false);
  const [editingName, setEditingName] = useState(false);
  const [draftName, setDraftName] = useState('');
  // Captured once per mount for the date-format samples (render-pure).
  const [todayMs] = useState(() => Date.now());
  const [highlightedRowId, setHighlightedRowId] = useState<string | null>(null);
  const reducedMotion = useReducedMotion();
  const [listenerStatus, setListenerStatus] = useState({ active: false, bound: false });
  const [exportSheetNonce, setExportSheetNonce] = useState(0);

  const params = useLocalSearchParams<{ sectionId?: string }>();
  // Route params are untrusted boundary input: only a real string
  // normalizes to an anchor id; anything else (absent, array at runtime)
  // degrades to the ordinary no-param open at the top.
  const requestedSectionId =
    typeof params.sectionId === 'string' ? toSectionAnchorId(params.sectionId) : '';
  const scrollViewRef = useRef<React.ComponentRef<typeof ScrollView>>(null);
  const searchInputRef = useRef<React.ComponentRef<typeof TextInput>>(null);
  const contentRef = useRef<React.ElementRef<typeof View>>(null);
  const rowNodeRefs = useRef<Map<string, unknown>>(new Map());
  const highlightTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const pendingFallbackRef = useRef('');
  const pendingTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  const registerRowRef = useCallback((rowId: string, node: unknown) => {
    if (node) rowNodeRefs.current.set(rowId, node);
    else rowNodeRefs.current.delete(rowId);
  }, []);

  const handleListenerStatusChange = useCallback((active: boolean, bound: boolean) => {
    setListenerStatus((prev) =>
      prev.active === active && prev.bound === bound ? prev : { active, bound },
    );
  }, []);

  const clearPendingFallback = () => {
    if (pendingTimerRef.current) {
      clearTimeout(pendingTimerRef.current);
      pendingTimerRef.current = null;
    }
    pendingFallbackRef.current = '';
  };

  const activateHighlight = (rowId: string) => {
    // Instant tint only — no animated transition is used anywhere. With
    // reduced motion the static tint simply stays (no timed removal flash)
    // until the next landing; otherwise it clears after ~600ms.
    setHighlightedRowId(rowId);
    if (highlightTimerRef.current) clearTimeout(highlightTimerRef.current);
    if (!reducedMotion) {
      highlightTimerRef.current = setTimeout(() => setHighlightedRowId(null), 600);
    }
  };

  useEffect(
    () => () => {
      if (highlightTimerRef.current) clearTimeout(highlightTimerRef.current);
      if (pendingTimerRef.current) clearTimeout(pendingTimerRef.current);
    },
    [],
  );

  // Best-effort accessibility focus move after a search landing: only rows
  // whose host node was registered (native Pressable/View wrappers) can be
  // focused; PressableScale does not forward refs, so those rows rely on
  // the visual highlight alone.
  useEffect(() => {
    if (!highlightedRowId) return;
    const node = rowNodeRefs.current.get(highlightedRowId);
    if (!node) return;
    try {
      const tag = findNodeHandle(node as React.ComponentRef<typeof View>);
      if (tag != null) AccessibilityInfo.setAccessibilityFocus(tag);
    } catch {
      return;
    }
  }, [highlightedRowId]);

  // Absolute content offset for a node: layout.y is parent-relative, and
  // browse content now sits inside wrapper Views, so measure against the
  // ScrollView content ancestor. Falls back to layout.y when unavailable.
  const measureContentY = (node: unknown, fallbackY: number, cb: (y: number) => void) => {
    const ancestor = contentRef.current;
    const target = node as {
      measureLayout?: (
        relativeTo: unknown,
        onSuccess: (x: number, y: number) => void,
        onFail: () => void,
      ) => void;
    } | null;
    if (target && typeof target.measureLayout === 'function' && ancestor) {
      target.measureLayout(ancestor, (_x, y) => cb(y), () => cb(fallbackY));
    } else {
      cb(fallbackY);
    }
  };
  const sectionOffsetsRef = useRef<Map<string, number>>(new Map());
  const pendingSectionRef = useRef('');
  const attemptedSectionRef = useRef('');

  const computeSectionOffset = (id: string): number | undefined =>
    resolveAnchorOffset(sectionOffsetsRef.current, id) ?? undefined;

  const scrollToSectionId = (id: string): boolean => {
    const offset = computeSectionOffset(id);
    if (offset === undefined) return false;
    scrollViewRef.current?.scrollTo({
      y: Math.max(0, offset - DEEP_LINK_SCROLL_MARGIN),
      animated: false,
    });
    return true;
  };

  // Every layout registration doubles as the pending-anchor trigger: if a
  // deep link or search tap is waiting on this section, scroll now that its
  // offset (or its nesting base) has landed. No double-rAF-and-give-up.
  const registerSectionOffset = (id: string, y: number) => {
    sectionOffsetsRef.current.set(id, y);
    const pending = pendingSectionRef.current;
    if (pending && scrollToSectionId(pending)) {
      const landed = pending;
      pendingSectionRef.current = '';
      clearPendingFallback();
      activateHighlight(landed);
    }
  };

  const results = useMemo(() => searchSettings(SETTINGS_REGISTRY, query), [query]);
  const isSearching = query.trim().length > 0;

  // Deep-link scroll, once per distinct sectionId. The target is parked as
  // pending; if its offset is already measured it scrolls immediately,
  // otherwise registerSectionOffset scrolls when measurement arrives.
  // Precedence: an active search wins — the scroll is forfeited for that
  // param value (marked attempted, so clearing the search never yanks the
  // scroll). Unknown ids simply stay at the top. No-param opens never reach
  // this effect.
  useEffect(() => {
    if (!requestedSectionId) return;
    if (attemptedSectionRef.current === requestedSectionId) return;
    if (isSearching) {
      attemptedSectionRef.current = requestedSectionId;
      return;
    }
    attemptedSectionRef.current = requestedSectionId;
    pendingSectionRef.current = requestedSectionId;
    if (scrollToSectionId(requestedSectionId)) {
      pendingSectionRef.current = '';
      // Defer one frame so the highlight lands after this effect's render.
      const target = requestedSectionId;
      requestAnimationFrame(() => activateHighlight(target));
    }
    // scrollToSectionId reads refs only; requestedSectionId/isSearching drive.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [requestedSectionId, isSearching]);

  const grouped = useMemo(
    () =>
      SECTION_ORDER.flatMap((section) => {
        const entries = results.filter((entry) => entry.section === section);
        return entries.length > 0 ? [{ section, entries }] : [];
      }),
    [results],
  );

  const handlePress = (entry: SettingsEntry) => {
    if (entry.action.type === 'none') return;
    if (hapticsEnabled) Haptics.selectionAsync();
    if (entry.action.type === 'route') {
      Keyboard.dismiss();
      searchInputRef.current?.blur();
      router.push(entry.action.route as Parameters<typeof router.push>[0]);
    } else if (entry.action.type === 'open-settings-section') {
      Keyboard.dismiss();
      searchInputRef.current?.blur();
      // Same-screen anchor: clear the search (browse was hidden, not
      // unmounted) and park the ROW target as pending — registration
      // scrolls + highlights once layout lands. If the row never registers
      // (e.g. App lock timeout while biometric lock is off), fall back to
      // the section anchor after a grace window. No navigation.
      const rowId = toSectionAnchorId(entry.rowId ?? entry.id);
      const fallbackId = toSectionAnchorId(entry.action.sectionId);
      setQuery('');
      pendingSectionRef.current = rowId;
      pendingFallbackRef.current = fallbackId !== rowId ? fallbackId : '';
      if (pendingTimerRef.current) clearTimeout(pendingTimerRef.current);
      pendingTimerRef.current = setTimeout(() => {
        if (pendingSectionRef.current !== rowId) return;
        let landed = '';
        if (scrollToSectionId(rowId)) landed = rowId;
        else if (pendingFallbackRef.current && scrollToSectionId(pendingFallbackRef.current)) {
          landed = pendingFallbackRef.current;
        }
        pendingSectionRef.current = '';
        pendingFallbackRef.current = '';
        pendingTimerRef.current = null;
        if (landed) activateHighlight(landed);
      }, 800);
    }
  };

  const switchThumbColor = resolvedThemeMode === 'dark' ? theme.ink : theme.surface1;
  const avatarInitial = profileName.trim().charAt(0).toUpperCase() || 'K';
  const lockPresetIndex = nearestLockPresetIndex(lockTimeoutMs);

  const openNameEdit = () => {
    if (hapticsEnabled) Haptics.selectionAsync();
    setDraftName(profileName);
    setEditingName(true);
  };
  const saveNameEdit = () => {
    if (hapticsEnabled) Haptics.selectionAsync();
    setProfileName(draftName);
    setEditingName(false);
  };
  const cancelNameEdit = () => {
    setDraftName(profileName);
    setEditingName(false);
  };
  const alertsSection = (
    <>
      <Text
        accessibilityRole="header"
        onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('alerts', y))}
        style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}
      >
        Alerts
      </Text>
      <View style={[styles.groupCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
        {CONSCIENCE_TOGGLE_ROWS.map((row, index) => {
          const checked = consciencePrefs[row.key];
          return (
            <View key={row.key}>
              {index > 0 ? <View style={[styles.divider, { backgroundColor: theme.hairline }]} /> : null}
              <PressableScale
                onLayout={(e) =>
                  measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => {
                    if (row.key === 'burst') registerSectionOffset('burst-alerts', y);
                    else if (row.key === 'lateNight') registerSectionOffset('late-night-alerts', y);
                    else registerSectionOffset('weekly-spike-alerts', y);
                  })
                }
                onPress={() => {
                  if (hapticsEnabled) Haptics.selectionAsync();
                  setConsciencePref(row.key, !checked);
                }}
                accessibilityRole="switch"
                accessibilityState={{ checked }}
                accessibilityLabel={row.title}
                hitSlop={0}
                style={[
                  styles.row,
                  highlightedRowId === row.rowId
                    ? { backgroundColor: theme.accentTint }
                    : undefined,
                ]}
              >
                <View style={styles.toggleTextWrap}>
                  <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                    {row.title}
                  </Text>
                  <Text numberOfLines={2} style={[Type.rowSub, { color: theme.ink3 }]}>
                    {row.helper}
                  </Text>
                </View>
                <Switch
                  value={checked}
                  onValueChange={(value) => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setConsciencePref(row.key, value);
                  }}
                  pointerEvents="none"
                  importantForAccessibility="no-hide-descendants"
                  accessibilityLabel={row.title}
                  trackColor={{ false: theme.surface3, true: theme.accent }}
                  thumbColor={switchThumbColor}
                />
              </PressableScale>
            </View>
          );
        })}
      </View>
    </>
  );

  const formatsSection = (
    <>
      <Text
        accessibilityRole="header"
        onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('formats', y))}
        style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}
      >
        Formats
      </Text>
      <View style={[styles.groupCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
        <View
          ref={(node) => registerRowRef('number-format', node)}
          onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('number-format', y))}
          style={[
            styles.themeWrap,
            highlightedRowId === 'number-format' ? { backgroundColor: theme.accentTint } : undefined,
          ]}
        >
          <Text accessibilityRole="header" style={[Type.rowTitle, { color: theme.ink }]}>
            Number format
          </Text>
          <View accessibilityRole="radiogroup" accessibilityLabel="Number format" style={styles.themeOptions}>
            {NUMBER_FORMAT_OPTIONS.map((option) => {
              const selected = numberFormat === option.value;
              const sample = formatPaiseWithGrouping(10_000_000, option.value);
              return (
                <PressableScale
                  key={option.value}
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setNumberFormat(option.value);
                  }}
                  accessibilityRole="radio"
                  accessibilityState={{ selected, checked: selected }}
                  accessibilityLabel={`${option.label}. ${sample}`}
                  accessibilityHint={selected ? 'Selected' : undefined}
                  hitSlop={0}
                  containerStyle={styles.themeOptionWrap}
                  style={[
                    styles.themeOption,
                    {
                      borderColor: selected ? theme.accent : theme.hairline,
                      backgroundColor: selected ? theme.accentTint : theme.surface2,
                    },
                  ]}
                >
                  <Text style={[Type.rowTitle, { color: theme.ink }]}>{option.label}</Text>
                  <Text style={[Type.rowSub, styles.themeOptionDesc, { color: theme.ink2 }]}>
                    {sample}
                  </Text>
                </PressableScale>
              );
            })}
          </View>
        </View>
        <View style={[styles.divider, { backgroundColor: theme.hairline }]} />
        <View
          ref={(node) => registerRowRef('date-format', node)}
          onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('date-format', y))}
          style={[
            styles.themeWrap,
            highlightedRowId === 'date-format' ? { backgroundColor: theme.accentTint } : undefined,
          ]}
        >
          <Text accessibilityRole="header" style={[Type.rowTitle, { color: theme.ink }]}>
            Date format
          </Text>
          <View accessibilityRole="radiogroup" accessibilityLabel="Date format" style={styles.themeOptions}>
            {DATE_FORMAT_OPTIONS.map((option) => {
              const selected = dateFormat === option.value;
              const sample = formatDateDefault(todayMs, option.value);
              return (
                <PressableScale
                  key={option.value}
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setDateFormat(option.value);
                  }}
                  accessibilityRole="radio"
                  accessibilityState={{ selected, checked: selected }}
                  accessibilityLabel={`${option.label}. ${sample}`}
                  accessibilityHint={selected ? 'Selected' : undefined}
                  hitSlop={0}
                  containerStyle={styles.themeOptionWrap}
                  style={[
                    styles.themeOption,
                    {
                      borderColor: selected ? theme.accent : theme.hairline,
                      backgroundColor: selected ? theme.accentTint : theme.surface2,
                    },
                  ]}
                >
                  <Text style={[Type.rowTitle, { color: theme.ink }]}>{option.label}</Text>
                  <Text style={[Type.rowSub, styles.themeOptionDesc, { color: theme.ink2 }]}>
                    {sample}
                  </Text>
                </PressableScale>
              );
            })}
          </View>
        </View>
      </View>
    </>
  );

  const progressSection = (
    <>
      <Text
        accessibilityRole="header"
        onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('progress', y))}
        style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}
      >
        Progress
      </Text>
      <View style={[styles.groupCard, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
        <PressableScale
          onPress={() => {
            if (hapticsEnabled) Haptics.selectionAsync();
            router.push('/achievements');
          }}
          accessibilityRole="button"
          accessibilityLabel="Achievements"
          hitSlop={0}
          style={styles.row}
        >
          <View style={styles.rowLeft}>
            <Trophy size={18} color={theme.ink2} weight="regular" />
            <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
              Achievements
            </Text>
          </View>
          <CaretRight size={15} color={theme.ink3} weight="bold" />
        </PressableScale>
      </View>
    </>
  );

  // App lock timeout radio sits directly under the Biometric App Lock
  // toggle in Preferences (rendered by ProfileSettingsSections), shown
  // only while the toggle is on — the two halves of app lock reunited.
  const lockTimeoutRow = biometricEnabled ? (
    <>
      <View style={[styles.divider, { backgroundColor: theme.hairline }]} />
      <View
        ref={(node) => registerRowRef('app-lock-timeout', node)}
        onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('app-lock-timeout', y))}
        style={[
          styles.themeWrap,
          highlightedRowId === 'app-lock-timeout'
            ? { backgroundColor: theme.accentTint }
            : undefined,
        ]}
      >
        <Text accessibilityRole="header" style={[Type.rowTitle, { color: theme.ink }]}>
          App lock timeout
        </Text>
        <OptionRadioGroup
          options={LOCK_TIMEOUT_PRESETS.map((preset) => ({ value: preset.ms, label: preset.label }))}
          value={LOCK_TIMEOUT_PRESETS[lockPresetIndex].ms}
          onChange={(ms) => setLockTimeoutMs(ms)}
          accessibilityLabel="App lock timeout"
          hapticsEnabled={hapticsEnabled}
        />
      </View>
    </>
  ) : undefined;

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
          Profile
        </Text>
      </View>

      <View style={styles.stickySearch}>
        <View style={styles.searchWrap}>
          <View pointerEvents="none" style={styles.searchIcon}>
            <MagnifyingGlass size={18} color={theme.ink3} />
          </View>
          <TextInput
            ref={searchInputRef}
            value={query}
            onChangeText={setQuery}
            placeholder="Search settings"
            placeholderTextColor={theme.ink3}
            accessibilityLabel="Search settings"
            returnKeyType="search"
            style={[
              styles.searchInput,
              { backgroundColor: theme.surface1, borderColor: theme.hairline, color: theme.ink },
            ]}
          />
          {query.length > 0 ? (
            <PressableScale
              onPress={() => {
                if (hapticsEnabled) Haptics.selectionAsync();
                setQuery('');
              }}
              accessibilityRole="button"
              accessibilityLabel="Clear search"
              hitSlop={6}
              style={styles.searchClearBtn}
            >
              <X size={16} color={theme.ink3} weight="bold" />
            </PressableScale>
          ) : null}
        </View>

        {isSearching ? (
          <Text
            accessibilityLiveRegion="polite"
            style={[styles.resultCount, { color: theme.ink3 }]}
          >
            {results.length} result{results.length === 1 ? '' : 's'}
          </Text>
        ) : null}
      </View>

      <KeyboardAvoidingView
        style={styles.keyboard}
        behavior={Platform.OS === 'ios' ? 'padding' : 'height'}
      >
      <ScrollView
        ref={scrollViewRef}
        showsVerticalScrollIndicator={false}
        keyboardShouldPersistTaps="handled"
        contentContainerStyle={styles.content}
      >
      <View ref={contentRef}>

        {isSearching ? (
          results.length === 0 ? (
          <View style={styles.emptyWrap}>
            <Text style={[Type.body, { color: theme.ink2 }]}>No settings match</Text>
          </View>
        ) : (
          grouped.map((group) => (
            <View key={group.section}>
              <Text
                accessibilityRole="header"
                style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}
              >
                {group.section}
              </Text>
              <View
                style={[
                  styles.groupCard,
                  { backgroundColor: theme.surface1, borderColor: theme.hairline },
                ]}
              >
                {group.entries.map((entry, index) => {
                  const isActionable = entry.action.type !== 'none';
                  const rowContent = (
                    <>
                      <Text
                        numberOfLines={1}
                        style={[Type.rowTitle, styles.rowTitle, { color: theme.ink }]}
                      >
                        {entry.title}
                      </Text>
                      {isActionable ? (
                        <CaretRight size={15} color={theme.ink3} weight="bold" />
                      ) : null}
                    </>
                  );
                  return (
                    <View key={entry.id}>
                      {index > 0 ? (
                        <View
                          style={[
                            styles.divider,
                            { backgroundColor: theme.hairline },
                          ]}
                        />
                      ) : null}
                      {isActionable ? (
                        <PressableScale
                          onPress={() => handlePress(entry)}
                          accessibilityRole="button"
                          accessibilityLabel={entry.title}
                          hitSlop={0}
                          style={styles.row}
                        >
                          {rowContent}
                        </PressableScale>
                      ) : (
                        <View accessible style={styles.row}>
                          {rowContent}
                        </View>
                      )}
                    </View>
                  );
                })}
              </View>
            </View>
          ))
)
        ) : null}

            <View
              style={isSearching ? styles.browseHidden : undefined}
            >
            <View
              onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('identity', y))}
              style={[
                styles.groupCard,
                styles.identityCard,
                { backgroundColor: theme.surface1, borderColor: theme.hairline },
              ]}
            >
              <View style={styles.identityHeader}>
                <View style={[styles.avatarTile, { backgroundColor: theme.accentTint }]}>
                  <Text style={[styles.avatarText, { color: theme.accent }]}>{avatarInitial}</Text>
                </View>
                <View style={styles.identityTextWrap}>
                  <Text numberOfLines={1} style={[styles.identityName, { color: theme.ink }]}>
                    {profileName || 'Your profile'}
                  </Text>
                </View>
                <PressableScale
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setExportSheetNonce((n) => n + 1);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel="Back up"
                  hitSlop={4}
                  style={[styles.backupPill, { backgroundColor: theme.accent }]}
                >
                  <Text style={[styles.backupPillText, { color: theme.accentInk }]}>Back up</Text>
                </PressableScale>
              </View>
              <Text
                accessibilityLabel={`Last backup ${formatLastBackup(lastBackupAtMs, dateFormat)}. Listener ${
                  listenerStatus.active
                    ? listenerStatus.bound
                      ? 'Active'
                      : 'Reconnecting'
                    : 'Off'
                }`}
                style={[Type.rowSub, styles.identityStatus, { color: theme.ink3 }]}
              >
                {`Last backup ${formatLastBackup(lastBackupAtMs, dateFormat)} · Listener ${
                  listenerStatus.active
                    ? listenerStatus.bound
                      ? 'Active'
                      : 'Reconnecting'
                    : 'Off'
                }`}
              </Text>

              {editingName ? (
                <View style={styles.nameEditRow}>
                  <TextInput
                    value={draftName}
                    onChangeText={setDraftName}
                    placeholder="Your name"
                    placeholderTextColor={theme.ink3}
                    accessibilityLabel="Profile name"
                    returnKeyType="done"
                    autoFocus
                    maxLength={40}
                    onSubmitEditing={saveNameEdit}
                    style={[
                      styles.nameInput,
                      { backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink },
                    ]}
                  />
                  <PressableScale
                    onPress={saveNameEdit}
                    accessibilityRole="button"
                    accessibilityLabel="Save name"
                    hitSlop={4}
                    style={[styles.nameEditBtn, { backgroundColor: theme.accent }]}
                  >
                    <Text style={[styles.nameEditBtnText, { color: theme.accentInk }]}>Save</Text>
                  </PressableScale>
                  <PressableScale
                    onPress={cancelNameEdit}
                    accessibilityRole="button"
                    accessibilityLabel="Cancel editing name"
                    hitSlop={4}
                    style={[styles.nameEditBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
                  >
                    <Text style={[styles.nameEditBtnText, { color: theme.ink }]}>Cancel</Text>
                  </PressableScale>
                </View>
              ) : (
                <PressableScale
                  onPress={openNameEdit}
                  accessibilityRole="button"
                  accessibilityLabel="Edit name"
                  hitSlop={0}
                  onLayout={(e) => measureContentY(e.currentTarget, e.nativeEvent.layout.y, (y) => registerSectionOffset('edit-name', y))}
                  style={[
                    styles.row,
                    highlightedRowId === 'edit-name'
                      ? { backgroundColor: theme.accentTint }
                      : undefined,
                  ]}
                >
                  <Text numberOfLines={1} style={[Type.rowTitle, styles.rowTitle, { color: theme.ink }]}>
                    Edit name
                  </Text>
                  <CaretRight size={15} color={theme.ink3} weight="bold" />
                </PressableScale>
              )}
            </View>
            </View>

            <ProfileSettingsSections
              onOpenBudget={() => setBudgetVisible(true)}
              onClose={() => router.back()}
              onRegisterSectionOffset={registerSectionOffset}
              renderAppearance={
                <View
                  onLayout={(e) => registerSectionOffset('appearance-relative', e.nativeEvent.layout.y)}
                  style={
                    highlightedRowId === 'appearance'
                      ? { backgroundColor: theme.accentTint }
                      : undefined
                  }
                >
                  <AppearancePicker />
                </View>
              }
              renderAfterBiometric={lockTimeoutRow}
              renderAfterPreferences={
                <>
                  {alertsSection}
                  {formatsSection}
                </>
              }
              renderAfterData={progressSection}
              highlightedRowId={highlightedRowId ?? undefined}
              browseHidden={isSearching}
              scrollContentRef={contentRef}
              onRegisterRowRef={registerRowRef}
              openExportSheetNonce={exportSheetNonce}
              onListenerStatusChange={handleListenerStatusChange}
            />
      </View>
      </ScrollView>
      </KeyboardAvoidingView>

      <BudgetLimitModal visible={budgetVisible} onClose={() => setBudgetVisible(false)} />
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  keyboard: { flex: 1 },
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
  title: { ...Type.screenTitle },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8] },
  stickySearch: { paddingHorizontal: Space[5], paddingTop: Space[1] },
  browseHidden: { display: 'none' },
  identityTextWrap: { flex: 1, gap: 2 },
  identityStatus: { paddingHorizontal: Space[4], paddingBottom: Space[2] },
  backupPill: { minHeight: 44, paddingHorizontal: Space[3], borderRadius: Radius.pill, borderWidth: 1, alignItems: 'center', justifyContent: 'center' },
  backupPillText: { fontSize: 13, fontFamily: AlloFont.bold },
  searchWrap: { position: 'relative', justifyContent: 'center', marginBottom: Space[2] },
  searchIcon: { position: 'absolute', left: 14, zIndex: 1 },
  searchInput: {
    minHeight: 48,
    borderRadius: Radius.md,
    borderWidth: 1,
    paddingLeft: 42,
    paddingRight: 40,
    fontSize: 14,
  },
  searchClearBtn: {
    position: 'absolute',
    right: 6,
    width: 36,
    height: 36,
    alignItems: 'center',
    justifyContent: 'center',
  },
  resultCount: { fontSize: 11, fontFamily: AlloFont.semiBold, marginBottom: Space[2] },
  emptyWrap: { alignItems: 'center', justifyContent: 'center', paddingVertical: Space[8] },
  sectionTitle: { marginTop: Space[4], marginBottom: Space[2], marginLeft: 4, textTransform: 'uppercase' },
  groupCard: { borderRadius: Radius.lg, borderWidth: 1, overflow: 'hidden' },
  row: {
    minHeight: 48,
    paddingHorizontal: Space[4],
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  rowTitle: { flex: 1, paddingRight: Space[2] },
  divider: { height: StyleSheet.hairlineWidth, marginLeft: Space[4] },
  identityCard: { marginTop: Space[4] },
  identityHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[3],
    paddingHorizontal: Space[4],
    paddingTop: Space[4],
    paddingBottom: Space[2],
  },
  avatarTile: {
    width: 52,
    height: 52,
    borderRadius: Radius.md,
    alignItems: 'center',
    justifyContent: 'center',
  },
  avatarText: { fontSize: 22, fontFamily: AlloFont.bold },
  identityName: { flex: 1, fontSize: 18, fontFamily: AlloFont.bold, letterSpacing: -0.3 },
  themeWrap: { paddingHorizontal: Space[4], paddingVertical: Space[3], gap: Space[2] },
  themeOptions: { flexDirection: 'row', gap: Space[2] },
  themeOptionWrap: { flex: 1 },
  themeOption: {
    flex: 1,
    borderRadius: Radius.md,
    borderWidth: 1,
    minHeight: 56,
    paddingVertical: Space[2],
    paddingHorizontal: Space[2],
    alignItems: 'center',
    justifyContent: 'center',
  },
  themeOptionDesc: { textAlign: 'center' },
  nameEditRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[2],
    paddingHorizontal: Space[4],
    paddingVertical: Space[2],
  },
  nameInput: {
    flex: 1,
    minHeight: 44,
    borderRadius: Radius.md,
    borderWidth: 1,
    paddingHorizontal: Space[3],
    fontSize: 16,
  },
  nameEditBtn: {
    minHeight: 40,
    borderRadius: Radius.pill,
    borderWidth: 1,
    paddingHorizontal: Space[3],
    alignItems: 'center',
    justifyContent: 'center',
  },
  nameEditBtnText: { fontSize: 14, fontFamily: AlloFont.semiBold },
  toggleTextWrap: { flex: 1, paddingRight: Space[2], gap: 2 },
  rowLeft: { flexDirection: 'row', alignItems: 'center', gap: Space[3], flex: 1 },
});

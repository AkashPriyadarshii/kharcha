import React, { useMemo, useState } from 'react';
import { ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { ArrowLeft, CaretRight, MagnifyingGlass, X } from 'phosphor-react-native';
import { BudgetLimitModal } from '../src/components/BudgetLimitModal';
import { PressableScale } from '../src/components/PressableScale';
import { ProfileSettingsModal } from '../src/components/ProfileSettingsModal';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { searchSettings, SETTINGS_REGISTRY, type SettingsEntry } from '../src/utils/settingsSearch';

const SECTION_ORDER = [...new Set(SETTINGS_REGISTRY.map((entry) => entry.section))];

export default function ProfileScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];
  const [query, setQuery] = useState('');
  const [settingsVisible, setSettingsVisible] = useState(false);
  const [budgetVisible, setBudgetVisible] = useState(false);

  const results = useMemo(() => searchSettings(SETTINGS_REGISTRY, query), [query]);
  const isSearching = query.trim().length > 0;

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
      router.push(entry.action.route as Parameters<typeof router.push>[0]);
    } else {
      setSettingsVisible(true);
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
          Profile
        </Text>
      </View>

      <ScrollView
        showsVerticalScrollIndicator={false}
        keyboardShouldPersistTaps="handled"
        contentContainerStyle={styles.content}
      >
        <View style={styles.searchWrap}>
          <View pointerEvents="none" style={styles.searchIcon}>
            <MagnifyingGlass size={18} color={theme.ink3} />
          </View>
          <TextInput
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

        {results.length === 0 ? (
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
        )}
      </ScrollView>

      <ProfileSettingsModal
        visible={settingsVisible}
        onClose={() => setSettingsVisible(false)}
        onOpenBudget={() => setBudgetVisible(true)}
      />
      <BudgetLimitModal visible={budgetVisible} onClose={() => setBudgetVisible(false)} />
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
  title: { fontSize: 28, fontFamily: AlloFont.bold, letterSpacing: -0.6 },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8] },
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
});

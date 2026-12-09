import React, { useMemo, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import { ArrowLeft, Eye, EyeSlash, Plus } from 'phosphor-react-native';
import { CategoryEditSheet } from '../src/components/CategoryEditSheet';
import { PressableScale } from '../src/components/PressableScale';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import type { CategoryEntry } from '../src/utils/categoryRegistry';

function initialOf(name: string): string {
  return name.trim().charAt(0).toUpperCase() || '?';
}

function bySortOrder(a: CategoryEntry, b: CategoryEntry): number {
  return a.sortOrder - b.sortOrder || a.name.localeCompare(b.name);
}

export default function CategoriesScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const categories = useKharchaStore((s) => s.categories);
  const transactions = useKharchaStore((s) => s.transactions);
  const setCategoryHidden = useKharchaStore((s) => s.setCategoryHidden);
  const theme = Palette[themeMode];
  const [createVisible, setCreateVisible] = useState(false);
  const [editingId, setEditingId] = useState<string | null>(null);
  const editingEntry = editingId
    ? (categories.find((e) => e.id === editingId && !e.system) ?? null)
    : null;
  const closeSheet = () => {
    setCreateVisible(false);
    setEditingId(null);
  };

  const { systemCategories, customCategories, countThisMonth } = useMemo(() => {
    const now = new Date();
    const counts = new Map<string, number>();
    for (const tx of transactions) {
      if (tx.isDeleted) continue;
      const d = new Date(tx.timestampMs);
      if (d.getFullYear() !== now.getFullYear() || d.getMonth() !== now.getMonth()) continue;
      const key = tx.category.trim().toLowerCase();
      counts.set(key, (counts.get(key) ?? 0) + 1);
    }
    const sorted = [...categories].sort(bySortOrder);
    return {
      systemCategories: sorted.filter((e) => e.system),
      customCategories: sorted.filter((e) => !e.system),
      countThisMonth: (entry: CategoryEntry) => counts.get(entry.name.trim().toLowerCase()) ?? 0,
    };
  }, [categories, transactions]);

  const renderRow = (entry: CategoryEntry, idx: number) => {
    const count = countThisMonth(entry);
    const parentEntry = entry.parentId
      ? (categories.find((e) => e.id === entry.parentId) ?? null)
      : null;
    const rowContent = (
      <>
        <View style={[styles.tile, { backgroundColor: theme.surface2 }]}>
          <Text style={[styles.tileText, { color: theme.accent }]}>{initialOf(entry.name)}</Text>
        </View>
        <View style={styles.flex}>
          <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
            {entry.name}
          </Text>
          <Text style={[Type.rowSub, { color: theme.ink2 }]}>
            {count === 1 ? '1 this month' : `${count} this month`}
            {entry.hidden ? ' · Hidden' : ''}
            {parentEntry ? ` · under ${parentEntry.name}` : ''}
          </Text>
        </View>
      </>
    );
    return (
      <View
        key={entry.id}
        accessible
        accessibilityLabel={`${entry.name}, ${count} this month, ${entry.hidden ? 'hidden' : 'visible'}${parentEntry ? `, under ${parentEntry.name}` : ''}${entry.system ? '' : ', tap to edit'}`}
        style={[
          styles.row,
          { backgroundColor: theme.surface1, borderColor: theme.hairline },
          idx > 0 ? styles.rowSpaced : null,
          entry.hidden ? styles.rowHidden : null,
        ]}
      >
        {entry.system ? (
          rowContent
        ) : (
          <PressableScale
            onPress={() => setEditingId(entry.id)}
            accessibilityRole="button"
            accessibilityLabel={`Edit ${entry.name}`}
            hitSlop={4}
            containerStyle={styles.flex}
            style={styles.rowTap}
          >
            {rowContent}
          </PressableScale>
        )}
        <PressableScale
          onPress={() => setCategoryHidden(entry.id, !entry.hidden)}
          accessibilityRole="button"
          accessibilityLabel={`${entry.hidden ? 'Show' : 'Hide'} ${entry.name}`}
          accessibilityState={{ selected: entry.hidden }}
          hitSlop={8}
          style={[styles.eyeBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
        >
          {entry.hidden ? (
            <EyeSlash size={18} color={theme.ink3} />
          ) : (
            <Eye size={18} color={theme.ink2} />
          )}
        </PressableScale>
      </View>
    );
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
          Categories
        </Text>
        <PressableScale
          onPress={() => setCreateVisible(true)}
          accessibilityRole="button"
          accessibilityLabel="Add category"
          hitSlop={12}
          style={[styles.backBtn, { backgroundColor: theme.accent, borderColor: theme.accent }]}
        >
          <Plus size={18} color={theme.accentInk} />
        </PressableScale>
      </View>

      <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
        <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}>
          System
        </Text>
        <View>{systemCategories.map(renderRow)}</View>

        <Text accessibilityRole="header" style={[Type.sectionTitle, styles.sectionTitle, { color: theme.ink2 }]}>
          Custom
        </Text>
        {customCategories.length === 0 ? (
          <Text style={[Type.rowSub, { color: theme.ink2 }]}>
            No custom categories yet. Tap + to add one.
          </Text>
        ) : (
          <View>{customCategories.map(renderRow)}</View>
        )}
      </ScrollView>

      <CategoryEditSheet
        visible={createVisible || editingEntry !== null}
        onClose={closeSheet}
        mode={editingEntry ? 'edit' : 'create'}
        entry={editingEntry}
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
    width: 38,
    height: 38,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: { flex: 1, fontSize: 28, fontFamily: AlloFont.bold, letterSpacing: -0.6 },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8], gap: Space[4] },
  sectionTitle: { marginTop: Space[2], textTransform: 'uppercase' },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
  },
  rowSpaced: { marginTop: Space[3] },
  rowHidden: { opacity: 0.55 },
  tile: {
    width: 44,
    height: 44,
    borderRadius: Radius.md,
    alignItems: 'center',
    justifyContent: 'center',
  },
  tileText: { fontSize: 18, fontFamily: AlloFont.bold },
  flex: { flex: 1 },
  rowTap: { flexDirection: 'row', alignItems: 'center', gap: Space[4] },
  eyeBtn: {
    width: 38,
    height: 38,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
});

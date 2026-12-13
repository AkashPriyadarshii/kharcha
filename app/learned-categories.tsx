import React, { useMemo } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { Tag } from 'phosphor-react-native/src/icons/Tag';
import { ExpressiveEmptyState } from '../src/components/ExpressiveEmptyState';
import { PressableScale } from '../src/components/PressableScale';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';

function initialOf(name: string): string {
  return name.trim().charAt(0).toUpperCase() || '?';
}

function merchantOf(key: string): string {
  const idx = key.indexOf(':');
  return (idx >= 0 ? key.slice(idx + 1) : key).trim() || key;
}

function directionOf(key: string): string {
  return key.startsWith('i:') ? 'Income' : 'Expense';
}

export default function LearnedCategoriesScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const merchantCategories = useKharchaStore((s) => s.merchantCategories);
  const forgetMerchantCategory = useKharchaStore((s) => s.forgetMerchantCategory);
  const theme = Palette[themeMode];

  const entries = useMemo(
    () =>
      Object.entries(merchantCategories)
        .map(([key, category]) => ({ key, category }))
        .sort(
          (a, b) =>
            merchantOf(a.key).localeCompare(merchantOf(b.key)) ||
            directionOf(a.key).localeCompare(directionOf(b.key)),
        ),
    [merchantCategories],
  );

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
          Learned categories
        </Text>
      </View>

      {entries.length === 0 ? (
        <ExpressiveEmptyState
          theme={theme}
          icon={<Tag size={36} color={theme.ink3} weight="duotone" />}
          title="No learned categories yet"
          subtitle="When you recategorize a merchant, it is remembered here."
        />
      ) : (
        <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
          <View>
            {entries.map(({ key, category }, idx) => {
              const merchant = merchantOf(key);
              const direction = directionOf(key);
              return (
                <View
                  key={key}
                  accessible
                  accessibilityLabel={`${merchant}, ${direction}, learned as ${category}`}
                  style={[
                    styles.row,
                    { backgroundColor: theme.surface1, borderColor: theme.hairline },
                    idx > 0 ? styles.rowSpaced : null,
                  ]}
                >
                  <View style={[styles.tile, { backgroundColor: theme.surface2 }]}>
                    <Text style={[styles.tileText, { color: theme.accent }]}>{initialOf(merchant)}</Text>
                  </View>
                  <View style={styles.flex}>
                    <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                      {merchant}
                    </Text>
                    <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                      {direction} · {category}
                    </Text>
                  </View>
                  <PressableScale
                    onPress={() => forgetMerchantCategory(key)}
                    accessibilityRole="button"
                    accessibilityLabel={`Forget ${merchant}`}
                    hitSlop={8}
                    style={[styles.forgetBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
                  >
                    <Text style={[styles.forgetText, { color: theme.ink2 }]}>Forget</Text>
                  </PressableScale>
                </View>
              );
            })}
          </View>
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
    width: 44,
    height: 44,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: { flex: 1, ...Type.screenTitle },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8], gap: Space[4] },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[4],
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
  },
  rowSpaced: { marginTop: Space[3] },
  tile: {
    width: 44,
    height: 44,
    borderRadius: Radius.md,
    alignItems: 'center',
    justifyContent: 'center',
  },
  tileText: { fontSize: 18, fontFamily: AlloFont.bold },
  flex: { flex: 1 },
  forgetBtn: {
    minHeight: 38,
    paddingHorizontal: Space[3],
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  forgetText: { fontSize: 13, fontFamily: AlloFont.semiBold },
});

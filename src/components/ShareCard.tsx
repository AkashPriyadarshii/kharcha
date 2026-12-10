import React from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { formatShareMoney, type ShareCardModel } from '../utils/shareCard';

export interface ShareCardProps {
  model: ShareCardModel;
}

/**
 * Pure rendered period-summary card. It reads only the shareCard model; no
 * transaction-level PII exists in the model. Every money figure goes through
 * formatShareMoney, so stealth masks the captured card as well as the screen.
 */
export function ShareCard({ model }: ShareCardProps) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const theme = Palette[themeMode];
  const money = (paise: number): string => formatShareMoney(paise, stealth);

  return (
    <View
      collapsable={false}
      style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
    >
      <View style={styles.header}>
        <Text style={[styles.appName, { color: theme.accent }]}>{model.appName}</Text>
        <Text style={[styles.periodLabel, { color: theme.ink }]}>{model.periodLabel}</Text>
        <Text style={[styles.rangeLabel, { color: theme.ink3 }]}>{model.rangeLabel}</Text>
      </View>

      <View style={[styles.hero, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}>
        <Text style={[styles.heroLabel, { color: theme.ink2 }]}>Spent</Text>
        <Text style={[styles.heroAmount, { color: theme.ink }]}>{money(model.spentPaise)}</Text>
        <View style={styles.statsRow}>
          <View style={styles.stat}>
            <Text style={[styles.statValue, { color: theme.ink }]}>{money(model.incomePaise)}</Text>
            <Text style={[styles.statLabel, { color: theme.ink3 }]}>Income recorded</Text>
          </View>
          <View style={[styles.statDivider, { backgroundColor: theme.hairline }]} />
          <View style={styles.stat}>
            <Text style={[styles.statValue, { color: theme.ink }]}>{model.txCount}</Text>
            <Text style={[styles.statLabel, { color: theme.ink3 }]}>Transactions</Text>
          </View>
        </View>
      </View>

      <View style={styles.categories}>
        <Text style={[styles.sectionTitle, { color: theme.ink2 }]}>Top categories</Text>
        {model.topCategories.map((row) => (
          <View key={row.category} style={styles.categoryRow}>
            <View style={styles.categoryNameWrap}>
              <Text numberOfLines={1} style={[styles.categoryName, { color: theme.ink }]}>
                {row.category}
              </Text>
            </View>
            <Text style={[styles.categoryShare, { color: theme.ink3 }]}>{row.sharePctFloored}%</Text>
            <Text style={[styles.categoryAmount, { color: theme.ink }]}>{money(row.spentPaise)}</Text>
          </View>
        ))}
      </View>

      <View style={[styles.notes, { borderColor: theme.hairline }]}>
        <Text style={[styles.note, { color: theme.ink2 }]}>{model.amountsNote}</Text>
        <Text style={[styles.note, { color: theme.ink3 }]}>{model.privacyNote}</Text>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  card: {
    width: '100%',
    borderWidth: 1,
    borderRadius: Radius.xl,
    padding: Space[6],
    gap: Space[5],
    overflow: 'hidden',
  },
  header: { gap: Space[1] },
  appName: {
    fontFamily: AlloFont.bold,
    fontSize: 15,
    letterSpacing: -0.2,
  },
  periodLabel: {
    ...Type.heroPaise,
    fontSize: 26,
    letterSpacing: -0.5,
  },
  rangeLabel: { ...Type.meta },
  hero: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    padding: Space[4],
    gap: Space[2],
  },
  heroLabel: { ...Type.sectionTitle, textTransform: 'uppercase' },
  heroAmount: {
    ...Type.heroRupees,
    fontSize: 40,
  },
  statsRow: {
    flexDirection: 'row',
    alignItems: 'center',
    marginTop: Space[1],
  },
  stat: { flex: 1, gap: Space[1] },
  statValue: { ...Type.rowTitle, fontSize: 15 },
  statLabel: { ...Type.meta, lineHeight: 16 },
  statDivider: { width: 1, height: 30, marginHorizontal: Space[3] },
  categories: { gap: Space[2] },
  sectionTitle: { ...Type.sectionTitle, textTransform: 'uppercase' },
  categoryRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[3],
    paddingVertical: Space[2],
  },
  categoryNameWrap: { flex: 1, minWidth: 0 },
  categoryName: { ...Type.rowTitle, fontSize: 14 },
  categoryShare: { ...Type.meta, width: 36, textAlign: 'right' },
  categoryAmount: { ...Type.amount, minWidth: 72, textAlign: 'right' },
  notes: {
    borderTopWidth: 1,
    paddingTop: Space[3],
    gap: Space[2],
  },
  note: { ...Type.meta, lineHeight: 16 },
});

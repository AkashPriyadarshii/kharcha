import React from 'react';
import { Modal, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { X } from 'phosphor-react-native/src/icons/X';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import type { SafeToSpendBreakdown } from '../utils/safeToSpend';
import { formatPaise } from '../utils/money';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  breakdown: SafeToSpendBreakdown | null;
  onClose: () => void;
  onViewBills: () => void;
}

const CAPPED_BY_TEXT: Record<SafeToSpendBreakdown['cappedBy'], string> = {
  balance: 'Limited by your balance',
  bills: 'After bills due this month',
  limit: 'Limited by your monthly limit',
};

/**
 * Itemised explanation of the home pill's safe-to-spend figure. Every
 * line comes from the same breakdown object the pill's oracle produced,
 * so the sheet can never disagree with the number that opened it.
 * Stealth masks every amount. Renders null without a breakdown: the
 * caller only opens this when the pill (and its breakdown) exists.
 */
export function SafeToSpendSheet({ visible, breakdown, onClose, onViewBills }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();

  if (!breakdown) return null;

  const money = (paise: number | null) =>
    paise === null ? '—' : stealth ? '•••••' : formatPaise(paise);
  const billMoney = (paise: number | null) =>
    paise === null ? '—' : stealth ? '•••••' : formatPaise(-paise);

  const accountLines = breakdown.lines.filter((l) => l.kind === 'account');
  const billLines = breakdown.lines.filter((l) => l.kind === 'bill');
  const capLine = breakdown.lines.find((l) => l.kind === 'cap');

  return (
    <Modal
      visible={visible}
      transparent
      statusBarTranslucent={true}
      animationType="slide"
      onRequestClose={onClose}
    >
      <View style={styles.backdropWrap}>
        <Pressable
          style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
          onPress={onClose}
          accessibilityRole="button"
          accessibilityLabel="Dismiss"
        />
        <View
          accessibilityViewIsModal
          style={[
            styles.sheet,
            {
              backgroundColor: theme.surface2,
              borderColor: theme.hairlineStrong,
              borderTopColor: theme.specularTop,
              paddingBottom: Math.max(insets.bottom, 16) + Space[4],
            },
          ]}
        >
          <View style={[styles.grabber, { backgroundColor: theme.hairlineStrong }]} />
          <View style={styles.header}>
            <Text
              accessibilityRole="header"
              style={[Type.sectionTitle, { color: theme.ink, fontSize: 16, lineHeight: 22 }]}
            >
              Safe to spend
            </Text>
            <PressableScale
              onPress={onClose}
              accessibilityRole="button"
              accessibilityLabel="Close safe to spend breakdown"
              style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
            >
              <X size={18} color={theme.ink2} />
            </PressableScale>
          </View>

          <ScrollView
            overScrollMode="never"
            bounces={false}
            showsVerticalScrollIndicator={false}
          >
            <View
              accessible
              accessibilityLabel={
                stealth
                  ? `Safe to spend hidden in stealth mode${breakdown.partial ? ', estimate' : ''}`
                  : `Safe to spend ${formatPaise(breakdown.amountPaise)}${breakdown.partial ? ' estimate' : ''}`
              }
              style={styles.totalBlock}
            >
              <Text style={[styles.totalAmount, { color: theme.ink }]}>
                {money(breakdown.amountPaise)}
                {breakdown.partial ? (
                  <Text style={[styles.totalEst, { color: theme.ink3 }]}> est.</Text>
                ) : null}
              </Text>
              <Text style={[styles.cappedBy, { color: theme.ink2 }]}>
                {CAPPED_BY_TEXT[breakdown.cappedBy]}
              </Text>
            </View>

            <Text accessibilityRole="header" style={[styles.section, { color: theme.ink2 }]}>
              Accounts
            </Text>
            {accountLines.length === 0 ? (
              <Text style={[styles.emptyNote, { color: theme.ink3 }]}>
                No account balances reported
              </Text>
            ) : (
              accountLines.map((line, idx) => (
                <View
                  key={`account-${idx}`}
                  accessible
                  accessibilityLabel={`${line.label}, balance ${
                    line.amountPaise === null
                      ? 'not reported'
                      : stealth
                        ? 'hidden'
                        : formatPaise(line.amountPaise)
                  }${line.note ? `, ${line.note}` : ''}`}
                  style={[styles.lineRow, idx > 0 ? styles.lineSpaced : null]}
                >
                  <View style={styles.flex}>
                    <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                      {line.label}
                    </Text>
                    {line.note ? (
                      <Text style={[Type.rowSub, { color: theme.ink3 }]}>{line.note}</Text>
                    ) : null}
                  </View>
                  <Text
                    style={[
                      Type.amount,
                      {
                        color:
                          line.amountPaise !== null && line.amountPaise < 0
                            ? theme.spendOver
                            : theme.ink,
                      },
                    ]}
                  >
                    {money(line.amountPaise)}
                  </Text>
                </View>
              ))
            )}

            <Text accessibilityRole="header" style={[styles.section, { color: theme.ink2 }]}>
              Bills due
            </Text>
            {billLines.length === 0 ? (
              <Text style={[styles.emptyNote, { color: theme.ink3 }]}>No bills due this month</Text>
            ) : (
              billLines.map((line, idx) => (
                <View
                  key={`bill-${idx}`}
                  accessible
                  accessibilityLabel={`${line.label}${line.note ? ` due ${line.note}` : ''}, ${
                    stealth
                      ? 'amount hidden'
                      : `amount ${formatPaise(line.amountPaise ?? 0)}`
                  }`}
                  style={[styles.lineRow, idx > 0 ? styles.lineSpaced : null]}
                >
                  <View style={styles.flex}>
                    <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                      {line.label}
                    </Text>
                    {line.note ? (
                      <Text style={[Type.rowSub, { color: theme.ink2 }]}>{line.note}</Text>
                    ) : null}
                  </View>
                  <Text style={[Type.amount, { color: theme.ink }]}>{billMoney(line.amountPaise)}</Text>
                </View>
              ))
            )}

            {capLine ? (
              <>
                <Text accessibilityRole="header" style={[styles.section, { color: theme.ink2 }]}>
                  Monthly limit
                </Text>
                <View
                  accessible
                  accessibilityLabel={`${capLine.label}, ${
                    stealth
                      ? 'amount hidden'
                      : `amount ${formatPaise(capLine.amountPaise ?? 0)}`
                  }${capLine.note ? `, ${capLine.note}` : ''}`}
                  style={styles.lineRow}
                >
                  <View style={styles.flex}>
                    <Text numberOfLines={1} style={[Type.rowTitle, { color: theme.ink }]}>
                      {capLine.label}
                    </Text>
                    {capLine.note ? (
                      <Text style={[Type.rowSub, { color: theme.ink2 }]}>{capLine.note}</Text>
                    ) : null}
                  </View>
                  <Text style={[Type.amount, { color: theme.ink }]}>{money(capLine.amountPaise)}</Text>
                </View>
              </>
            ) : null}
          </ScrollView>

          <PressableScale
            onPress={onViewBills}
            accessibilityRole="button"
            accessibilityLabel="View bills in Plan"
            style={[styles.footerBtn, { backgroundColor: theme.accent }]}
          >
            <Text style={[styles.footerBtnText, { color: theme.accentInk }]}>View bills in Plan</Text>
          </PressableScale>
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdropWrap: { flex: 1, justifyContent: 'flex-end' },
  backdrop: { ...StyleSheet.absoluteFill },
  sheet: {
    maxHeight: '90%',
    borderTopLeftRadius: Radius.xl,
    borderTopRightRadius: Radius.xl,
    borderTopWidth: 1,
    borderLeftWidth: 1,
    borderRightWidth: 1,
    paddingHorizontal: Space[5],
    paddingTop: 10,
  },
  grabber: {
    alignSelf: 'center',
    width: 36,
    height: 4,
    borderRadius: 2,
    marginBottom: 14,
  },
  header: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: 16,
  },
  closeBtn: {
    width: 44,
    height: 44,
    borderRadius: 22,
    alignItems: 'center',
    justifyContent: 'center',
  },
  totalBlock: { marginBottom: Space[2] },
  totalAmount: {
    fontSize: 34,
    fontFamily: AlloFont.bold,
    letterSpacing: -0.8,
    fontVariant: ['tabular-nums'],
  },
  totalEst: {
    fontSize: 16,
    fontFamily: AlloFont.semiBold,
    fontVariant: ['tabular-nums'],
  },
  cappedBy: {
    fontSize: 13,
    fontFamily: AlloFont.medium,
    marginTop: 4,
  },
  section: {
    fontSize: 11,
    fontFamily: AlloFont.semiBold,
    textTransform: 'uppercase',
    marginTop: Space[4],
    marginBottom: Space[2],
  },
  emptyNote: {
    fontSize: 13,
    fontFamily: AlloFont.medium,
    marginBottom: Space[2],
  },
  lineRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: Space[3],
    paddingVertical: Space[2],
  },
  lineSpaced: { marginTop: Space[1] },
  flex: { flex: 1 },
  footerBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: Space[4],
  },
  footerBtnText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});

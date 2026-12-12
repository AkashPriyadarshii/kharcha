import React, { useEffect, useMemo, useRef, useState } from 'react';
import { ActivityIndicator, Modal, Pressable, StyleSheet, Text, View } from 'react-native';
import * as Haptics from 'expo-haptics';
import { File, Paths } from 'expo-file-system';
import * as Sharing from 'expo-sharing';
import { X } from 'phosphor-react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { Palette, Radius, Space, Type } from '../theme/tokens';
import {
  buildExportCsv,
  buildExportJson,
  filterExportRange,
  type ExportRange,
  type ExportTxLike,
} from '../utils/exportData';
import { PressableScale } from './PressableScale';

type ExportFormat = 'csv' | 'json';

interface Props {
  visible: boolean;
  transactions: readonly ExportTxLike[];
  onClose: () => void;
  onDone?: (msg: string) => void;
}

const FORMAT_OPTIONS: { value: ExportFormat; label: string; hint: string }[] = [
  { value: 'csv', label: 'CSV', hint: 'Spreadsheet' },
  { value: 'json', label: 'JSON', hint: 'For apps & tools' },
];

const RANGE_OPTIONS: { value: ExportRange; label: string }[] = [
  { value: 'this-month', label: 'This month' },
  { value: 'last-3-months', label: 'Last 3 months' },
  { value: 'all', label: 'All' },
];

export function ExportDialog({ visible, transactions, onClose, onDone }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const theme = Palette[themeMode];

  const [format, setFormat] = useState<ExportFormat>('csv');
  const [range, setRange] = useState<ExportRange>('this-month');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [anchorMs, setAnchorMs] = useState(() => Date.now());

  // Re-anchor ranges and clear stale state on the rising edge of `visible`.
  const prevVisibleRef = useRef(visible);
  useEffect(() => {
    const wasVisible = prevVisibleRef.current;
    prevVisibleRef.current = visible;
    if (visible && !wasVisible) {
      setAnchorMs(Date.now());
      setError(null);
      setBusy(false);
    }
  }, [visible]);

  const count = useMemo(
    () => filterExportRange(transactions, range, anchorMs).length,
    [transactions, range, anchorMs],
  );

  const handleExport = async () => {
    if (busy || count === 0) return;
    if (hapticsEnabled) Haptics.selectionAsync();
    setBusy(true);
    setError(null);
    try {
      const nowMs = Date.now();
      let content: string;
      let rowCount: number;
      if (format === 'csv') {
        const built = buildExportCsv(transactions, range, nowMs);
        content = built.csv;
        rowCount = built.rowCount;
      } else {
        const built = buildExportJson(transactions, range, nowMs);
        content = built.json;
        rowCount = built.rowCount;
      }
      const filename = format === 'csv' ? 'kharcha-export.csv' : 'kharcha-export.json';
      const mimeType = format === 'csv' ? 'text/csv' : 'application/json';
      const file = new File(Paths.cache, filename);
      if (!file.exists) file.create();
      await file.write(content);
      if (!(await Sharing.isAvailableAsync())) {
        throw new Error('Sharing is not available on this device.');
      }
      await Sharing.shareAsync(file.uri, { mimeType, dialogTitle: filename });
      onDone?.(`Exported ${rowCount} transaction${rowCount === 1 ? '' : 's'}`);
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not export transactions.');
    } finally {
      setBusy(false);
    }
  };

  const countLabel =
    count === 0
      ? 'No transactions in this range'
      : `${count} transaction${count === 1 ? '' : 's'}`;

  return (
    <Modal
      visible={visible}
      transparent
      animationType="fade"
      statusBarTranslucent
      onRequestClose={onClose}
    >
      <Pressable
        style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
        accessibilityRole="button"
        accessibilityLabel="Close export dialog"
        onPress={busy ? undefined : onClose}
      >
        <Pressable
          style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
          accessibilityRole="none"
          onPress={() => undefined}
        >
          <View style={styles.header}>
            <Text style={[Type.rowTitle, styles.title, { color: theme.ink }]}>
              Export transactions
            </Text>
            <PressableScale
              onPress={onClose}
              disabled={busy}
              accessibilityRole="button"
              accessibilityLabel="Close"
              style={styles.closeBtn}
            >
              <X size={18} color={theme.ink2} weight="regular" />
            </PressableScale>
          </View>

          <Text style={[Type.body, styles.copy, { color: theme.ink2 }]}>
            The file contains full details — dates, merchants, categories, amounts, notes and
            accounts — just like your ledger. Deleted transactions are not included.
          </Text>

          <Text style={[Type.meta, styles.sectionLabel, { color: theme.ink3 }]}>FORMAT</Text>
          <View style={styles.chipRow}>
            {FORMAT_OPTIONS.map((option) => {
              const selected = format === option.value;
              return (
                <PressableScale
                  key={option.value}
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setFormat(option.value);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel={`${option.label}, ${option.hint}`}
                  accessibilityState={{ selected }}
                  style={[
                    styles.chip,
                    {
                      backgroundColor: selected ? theme.accentTint : theme.surface2,
                      borderColor: selected ? theme.accentBorder : theme.hairline,
                    },
                  ]}
                >
                  <Text
                    style={[
                      Type.rowTitle,
                      { color: selected ? theme.accent : theme.ink },
                    ]}
                  >
                    {option.label}
                  </Text>
                  <Text style={[Type.meta, { color: theme.ink3 }]}>{option.hint}</Text>
                </PressableScale>
              );
            })}
          </View>

          <Text style={[Type.meta, styles.sectionLabel, { color: theme.ink3 }]}>RANGE</Text>
          <View style={styles.chipRow}>
            {RANGE_OPTIONS.map((option) => {
              const selected = range === option.value;
              return (
                <PressableScale
                  key={option.value}
                  onPress={() => {
                    if (hapticsEnabled) Haptics.selectionAsync();
                    setRange(option.value);
                  }}
                  accessibilityRole="button"
                  accessibilityLabel={option.label}
                  accessibilityState={{ selected }}
                  style={[
                    styles.rangeChip,
                    {
                      backgroundColor: selected ? theme.accentTint : theme.surface2,
                      borderColor: selected ? theme.accentBorder : theme.hairline,
                    },
                  ]}
                >
                  <Text
                    style={[
                      Type.meta,
                      { color: selected ? theme.accent : theme.ink },
                    ]}
                  >
                    {option.label}
                  </Text>
                </PressableScale>
              );
            })}
          </View>

          <Text
            style={[Type.meta, styles.countLine, { color: theme.ink2 }]}
            accessibilityLiveRegion="polite"
          >
            {countLabel}
          </Text>

          {error ? (
            <Text style={[Type.meta, styles.error, { color: theme.spendOver }]} accessibilityRole="alert">
              {error}
            </Text>
          ) : null}

          <View style={styles.actions}>
            <PressableScale
              onPress={onClose}
              disabled={busy}
              accessibilityRole="button"
              accessibilityLabel="Cancel export"
              containerStyle={styles.actionSlot}
              style={[
                styles.actionBtn,
                { backgroundColor: theme.surface2, borderColor: theme.hairline },
              ]}
            >
              <Text style={[Type.rowTitle, { color: theme.ink }]} numberOfLines={1}>
                Cancel
              </Text>
            </PressableScale>
            <PressableScale
              onPress={() => void handleExport()}
              disabled={busy || count === 0}
              accessibilityRole="button"
              accessibilityLabel={`Export ${countLabel.toLowerCase()} as ${format.toUpperCase()}`}
              accessibilityState={{ disabled: busy || count === 0, busy }}
              containerStyle={styles.actionSlot}
              style={[
                styles.actionBtn,
                styles.exportBtn,
                {
                  backgroundColor: busy || count === 0 ? theme.surface3 : theme.accent,
                },
              ]}
            >
              {busy ? (
                <ActivityIndicator color={busy || count === 0 ? theme.ink3 : theme.accentInk} />
              ) : (
                <Text style={[Type.rowTitle, { color: busy || count === 0 ? theme.ink3 : theme.accentInk }]} numberOfLines={1}>
                  Export
                </Text>
              )}
            </PressableScale>
          </View>
        </Pressable>
      </Pressable>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdrop: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    padding: Space[5],
  },
  card: {
    width: '100%',
    maxWidth: 400,
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: Radius.lg,
    padding: Space[5],
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  title: {
    flexShrink: 1,
  },
  closeBtn: {
    padding: Space[1],
  },
  copy: {
    marginTop: Space[2],
  },
  sectionLabel: {
    marginTop: Space[4],
    marginBottom: Space[2],
  },
  chipRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: Space[2],
  },
  chip: {
    flexGrow: 1,
    flexBasis: 120,
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: Radius.md,
    paddingVertical: Space[3],
    paddingHorizontal: Space[4],
    gap: Space[1],
  },
  rangeChip: {
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: Radius.pill,
    paddingVertical: Space[2],
    paddingHorizontal: Space[4],
  },
  countLine: {
    marginTop: Space[4],
  },
  error: {
    marginTop: Space[2],
  },
  actions: {
    flexDirection: 'row',
    gap: Space[3],
    marginTop: Space[5],
  },
  actionSlot: {
    flex: 1,
  },
  actionBtn: {
    flex: 1,
    minHeight: 44,
    alignItems: 'center',
    justifyContent: 'center',
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: Radius.md,
    paddingVertical: Space[3],
  },
  exportBtn: {
    borderColor: 'transparent',
  },
});

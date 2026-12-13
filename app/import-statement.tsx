import React, { useCallback, useMemo, useState } from 'react';
import { ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import * as DocumentPicker from 'expo-document-picker';
import { File } from 'expo-file-system';
import * as Haptics from 'expo-haptics';
import { ArrowLeft } from 'phosphor-react-native/src/icons/ArrowLeft';
import { CheckCircle } from 'phosphor-react-native/src/icons/CheckCircle';
import { Warning } from 'phosphor-react-native/src/icons/Warning';
import { PressableScale } from '../src/components/PressableScale';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { formatPaise } from '../src/utils/money';
import {
  MAX_CSV_ROWS,
  parseStatementCsv,
  type ParseStatementResult,
  type StatementHeaderMapping,
  type StatementRow,
} from '../src/utils/statementTable';
import {
  buildStatementPreview,
  type DraftTx,
  type PreviewExistingTx,
  type StatementPreviewEntry,
} from '../src/utils/statementPreview';
import {
  COLUMN_ROLES,
  assignColumnToRole,
  defaultSheetCandidate,
  initialColumnDraft,
  isSheetManuallyMappable,
  listXlsxSheetCandidates,
  parseStatementCsvWithMapping,
  validateColumnMapping,
  type ColumnMappingDraft,
  type ColumnRole,
  type SheetCandidate,
} from '../src/utils/statementSheetPick';
import { KharchaEngine, type ManualTransactionInput } from '../modules/kharcha-engine';

const STEALTH_MASK = '••••';
const MAX_RENDERED_ROWS = 200;
const DATE_FMT = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric' });

const DUPLICATE_LABELS: Record<string, string> = {
  'duplicate-hash': 'Duplicate',
  'duplicate-reference': 'Duplicate',
  'duplicate-amount-date': 'Duplicate',
};

const REJECTED_LABELS: Record<string, string> = {
  'bad-date': 'Bad date',
  'bad-date-format': 'Bad date',
  'no-description': 'No description',
  'bad-amount': 'Bad amount',
  'no-amount': 'No amount',
  'zero-amount': 'Zero amount',
};

function verdictLabel(entry: StatementPreviewEntry): string {
  if (entry.verdict === 'new') return 'New';
  if (entry.verdict === 'rejected') return REJECTED_LABELS[entry.reason ?? ''] ?? 'Rejected';
  return DUPLICATE_LABELS[entry.verdict] ?? 'Duplicate';
}

const PDF_GUIDANCE =
  "PDF statements aren't supported yet — export a CSV from your bank app instead, then import it here.";

const COLUMN_ROLE_LABELS: Record<ColumnRole, string> = {
  dateCol: 'Date',
  descriptionCol: 'Description',
  debitCol: 'Debit',
  creditCol: 'Credit',
  signedAmountCol: 'Signed amount',
  balanceCol: 'Balance (optional)',
};

const COLUMN_ERROR_LABELS: Record<string, string> = {
  'missing-date': 'Pick a Date column.',
  'missing-description': 'Pick a Description column.',
  'missing-amount': 'Pick a Debit, Credit, or Signed amount column.',
  'conflicting-amount': 'Use either Debit/Credit columns or a Signed amount column, not both.',
  'duplicate-column': 'Each column can be used only once.',
  'out-of-range': 'That column is no longer in this sheet — pick another.',
};

function pickedFileKind(asset: { name: string; mimeType?: string }): 'pdf' | 'spreadsheet' | 'csv' {
  const mime = (asset.mimeType ?? '').toLowerCase();
  const name = asset.name.toLowerCase();
  if (mime === 'application/pdf' || name.endsWith('.pdf')) return 'pdf';
  if (
    mime === 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' ||
    mime === 'application/vnd.ms-excel' ||
    name.endsWith('.xlsx') ||
    name.endsWith('.xls')
  ) {
    return 'spreadsheet';
  }
  return 'csv';
}

interface DisplayRow {
  entry: StatementPreviewEntry;
  sourceRow: StatementRow | null;
}

export default function ImportStatementScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const transactions = useKharchaStore((s) => s.transactions);
  const addManualBatch = useKharchaStore((s) => s.addManualBatch);
  const theme = Palette[themeMode];

  const [parsed, setParsed] = useState<ParseStatementResult | null>(null);
  const [fileName, setFileName] = useState('');
  const [picking, setPicking] = useState(false);
  const [pickError, setPickError] = useState<string | null>(null);
  const [showPdfGuidance, setShowPdfGuidance] = useState(false);
  const [bankNameInput, setBankNameInput] = useState('');
  const [accountMaskInput, setAccountMaskInput] = useState('');
  const [unticked, setUnticked] = useState<number[]>([]);
  const [committing, setCommitting] = useState(false);
  const [commitError, setCommitError] = useState<string | null>(null);
  const [commitNotice, setCommitNotice] = useState<string | null>(null);
  const [done, setDone] = useState<{ imported: number; skippedDuplicates: number } | null>(null);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const [sheetCandidates, setSheetCandidates] = useState<SheetCandidate[] | null>(null);
  const [selectedSheetName, setSelectedSheetName] = useState<string | null>(null);
  const [columnDraft, setColumnDraft] = useState<ColumnMappingDraft | null>(null);
  const [activeColumnRole, setActiveColumnRole] = useState<ColumnRole>('dateCol');
  const [appliedMapping, setAppliedMapping] = useState<StatementHeaderMapping | null>(null);

  const bankName = bankNameInput.trim() || null;
  const accountMask = accountMaskInput.replace(/\D/g, '').slice(0, 4) || null;

  const onPick = useCallback(async () => {
    if (picking) return;
    setPicking(true);
    setPickError(null);
    setShowPdfGuidance(false);
    try {
      const result = await DocumentPicker.getDocumentAsync({
        type: [
          'text/csv',
          'text/comma-separated-values',
          'text/plain',
          'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
          'application/vnd.ms-excel',
          'application/pdf',
        ],
        copyToCacheDirectory: true,
        multiple: false,
      });
      if (result.canceled) return;
      const asset = result.assets[0];
      if (!asset) return;
      const kind = pickedFileKind(asset);
      if (kind === 'pdf') {
        // Honest unsupported: never read or fake-parse a PDF.
        setParsed(null);
        setFileName(asset.name);
        setUnticked([]);
        setDone(null);
        setCommitError(null);
        setCommitNotice(null);
        setSheetCandidates(null);
        setSelectedSheetName(null);
        setColumnDraft(null);
        setAppliedMapping(null);
        setShowPdfGuidance(true);
        return;
      }
      let text: string;
      if (kind === 'spreadsheet') {
        // SDK 58 File.arrayBuffer() (Blob API): binary read for XLSX.read.
        const buf = await new File(asset.uri).arrayBuffer();
        const listed = await listXlsxSheetCandidates(buf);
        if ('error' in listed) {
          setParsed(null);
          setFileName('');
          setSheetCandidates(null);
          setSelectedSheetName(null);
          setColumnDraft(null);
          setAppliedMapping(null);
          setPickError(
            listed.error === 'no-sheet'
              ? 'That spreadsheet has no readable sheet. Try the sheet with your statement rows, or export a CSV instead.'
              : 'That spreadsheet could not be read. It may be corrupt or password-protected — export a CSV instead.',
          );
          return;
        }
        const defaultSheet = defaultSheetCandidate(listed.candidates);
        if (!defaultSheet) {
          setParsed(null);
          setFileName('');
          setSheetCandidates(null);
          setSelectedSheetName(null);
          setColumnDraft(null);
          setAppliedMapping(null);
          setPickError(
            'That spreadsheet has no readable sheet. Try the sheet with your statement rows, or export a CSV instead.',
          );
          return;
        }
        // Multi-mappable workbooks get the sheet picker (default = first
        // mappable sheet); an unmappable sheet gets the column picker.
        // A single mappable sheet flows through exactly as before.
        setSheetCandidates(listed.candidates);
        setSelectedSheetName(defaultSheet.name);
        setColumnDraft(initialColumnDraft(defaultSheet.headerRow));
        setActiveColumnRole('dateCol');
        setAppliedMapping(null);
        text = defaultSheet.csvText;
      } else {
        setSheetCandidates(null);
        setSelectedSheetName(null);
        setColumnDraft(null);
        setAppliedMapping(null);
        text = await new File(asset.uri).text();
      }
      const next = parseStatementCsv(text);
      setParsed(next);
      setNowMs(Date.now());
      setFileName(asset.name);
      setUnticked([]);
      setDone(null);
      setCommitError(null);
      setCommitNotice(null);
    } catch (e) {
      setParsed(null);
      setFileName('');
      setSheetCandidates(null);
      setSelectedSheetName(null);
      setColumnDraft(null);
      setAppliedMapping(null);
      setPickError(e instanceof Error ? e.message : 'Could not read that file.');
    } finally {
      setPicking(false);
    }
  }, [picking]);

  const selectedCandidate = useMemo(
    () => sheetCandidates?.find((c) => c.name === selectedSheetName) ?? null,
    [sheetCandidates, selectedSheetName],
  );

  const onSelectSheet = useCallback(
    (candidate: SheetCandidate) => {
      if (!isSheetManuallyMappable(candidate)) return;
      if (candidate.name === selectedSheetName) return;
      setSelectedSheetName(candidate.name);
      setColumnDraft(initialColumnDraft(candidate.headerRow));
      setActiveColumnRole('dateCol');
      setAppliedMapping(null);
      setParsed(parseStatementCsv(candidate.csvText));
      setUnticked([]);
      setDone(null);
      setCommitError(null);
      setCommitNotice(null);
      setNowMs(Date.now());
    },
    [selectedSheetName],
  );

  const onAssignColumn = useCallback(
    (col: number) => {
      if (!columnDraft) return;
      const current = columnDraft[activeColumnRole];
      setColumnDraft(assignColumnToRole(columnDraft, activeColumnRole, current === col ? null : col));
    },
    [columnDraft, activeColumnRole],
  );

  const onApplyColumnMapping = useCallback(() => {
    if (!selectedCandidate || !columnDraft) return;
    const validated = validateColumnMapping(selectedCandidate.headerRow, columnDraft);
    if (!validated.ok) return;
    const next = parseStatementCsvWithMapping(selectedCandidate.csvText, columnDraft);
    if (!next) return;
    if (hapticsEnabled) void Haptics.selectionAsync();
    setAppliedMapping(validated.mapping);
    setParsed(next);
    setUnticked([]);
    setDone(null);
    setCommitError(null);
    setCommitNotice(null);
    setNowMs(Date.now());
  }, [selectedCandidate, columnDraft, hapticsEnabled]);

  const preview = useMemo(() => {
    if (!parsed || parsed.header === null) return null;
    return buildStatementPreview(parsed, transactions, {
      bankName,
      accountMask,
      nowMs,
    });
  }, [parsed, transactions, bankName, accountMask, nowMs]);

  const displayRows = useMemo<DisplayRow[]>(() => {
    if (!parsed || !preview) return [];
    const sourceByIndex = new Map(parsed.rows.map((r) => [r.rowIndex, r]));
    const merged: DisplayRow[] = preview.entries.map((entry) => ({
      entry,
      sourceRow: sourceByIndex.get(entry.rowIndex) ?? null,
    }));
    for (const rejected of parsed.rejected) {
      merged.push({
        entry: {
          rowIndex: rejected.rowIndex,
          dateMs: null,
          draft: null,
          verdict: 'rejected',
          reason: rejected.reason,
        },
        sourceRow: null,
      });
    }
    merged.sort((a, b) => a.entry.rowIndex - b.entry.rowIndex);
    return merged;
  }, [parsed, preview]);

  const rejectedSummary = useMemo(() => {
    if (!preview || !parsed) return '';
    const counts = new Map<string, number>();
    for (const entry of preview.entries) {
      if (entry.verdict === 'rejected') {
        const label = REJECTED_LABELS[entry.reason ?? ''] ?? 'Rejected';
        counts.set(label, (counts.get(label) ?? 0) + 1);
      }
    }
    for (const rejected of parsed.rejected) {
      const label = REJECTED_LABELS[rejected.reason] ?? 'Rejected';
      counts.set(label, (counts.get(label) ?? 0) + 1);
    }
    return [...counts.entries()].map(([label, n]) => `${label} ×${n}`).join(' · ');
  }, [parsed, preview]);

  const tickedNewCount = useMemo(() => {
    if (!preview) return 0;
    const untickedSet = new Set(unticked);
    return preview.entries.filter(
      (e) => e.verdict === 'new' && e.draft !== null && !untickedSet.has(e.rowIndex),
    ).length;
  }, [preview, unticked]);

  const toggleRow = useCallback((rowIndex: number) => {
    setUnticked((prev) => (prev.includes(rowIndex) ? prev.filter((i) => i !== rowIndex) : [...prev, rowIndex]));
  }, []);

  const onCommit = useCallback(async () => {
    if (!parsed || committing) return;
    if (hapticsEnabled) void Haptics.selectionAsync();
    setCommitting(true);
    setCommitError(null);
    setCommitNotice(null);
    try {
      // Recompute dedupe against live transactions at tap-time: rows booked
      // (e.g. by an SMS) while the preview sat open become duplicates here
      // and drop out of the ticked set instead of double-booking. The
      // check runs against the NATIVE ledger merged over the JS snapshot
      // (keyed by id): native capture can insert a row while this screen
      // is open without updating `transactions`. Reading native here
      // narrows the race to the insert itself — fully serializing
      // check+insert against capture writes lives in native code. When
      // native is unavailable getTransactions returns [] and the store
      // snapshot stands; a native read failure falls back the same way.
      const existingById = new Map<string, PreviewExistingTx>();
      for (const t of useKharchaStore.getState().transactions) existingById.set(String(t.id), t);
      try {
        for (const t of await KharchaEngine.getTransactions()) existingById.set(String(t.id), t);
      } catch {
        // Native ledger unreadable: the store snapshot above still stands.
      }
      const recomputed = buildStatementPreview(parsed, [...existingById.values()], {
        bankName,
        accountMask,
        nowMs: Date.now(),
      });
      const untickedSet = new Set(unticked);
      const items: ManualTransactionInput[] = [];
      for (const entry of recomputed.entries) {
        if (entry.verdict !== 'new' || entry.draft === null) continue;
        if (untickedSet.has(entry.rowIndex)) continue;
        const draft: DraftTx = entry.draft;
        items.push({
          amountPaise: draft.amountPaise,
          merchant: draft.merchant,
          category: draft.category,
          isIncome: draft.isIncome,
          timestampMs: draft.timestampMs,
          note: draft.note,
          // draft.note IS the extracted statement reference (see
          // statementPreview): also populate the structured upiRef so
          // later native capture matching can see this imported row
          // instead of booking it again. note is retained as-is.
          upiRef: draft.note,
          sender: 'STATEMENT_IMPORT',
          bankName: draft.bankName,
          accountMask: draft.accountMask,
        });
      }
      if (items.length === 0) {
        setCommitNotice('All ticked rows are already in your ledger — nothing to import.');
        return;
      }
      await addManualBatch(items);
      if (hapticsEnabled) void Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
      setDone({ imported: items.length, skippedDuplicates: recomputed.duplicateCount });
    } catch (e) {
      setCommitError(e instanceof Error ? e.message : 'Import failed. Nothing was added.');
    } finally {
      setCommitting(false);
    }
  }, [parsed, committing, bankName, accountMask, unticked, addManualBatch, hapticsEnabled]);

  const amountText = (row: DisplayRow): string => {
    const draft = row.entry.draft;
    if (draft) {
      if (stealth) return STEALTH_MASK;
      return formatPaise(draft.isIncome ? draft.amountPaise : -draft.amountPaise, true);
    }
    const signed = row.sourceRow?.signedPaise ?? null;
    if (signed === null || signed === 0) return '—';
    if (stealth) return STEALTH_MASK;
    return formatPaise(signed, true);
  };

  const merchantText = (row: DisplayRow): string => {
    if (row.entry.draft) return row.entry.draft.merchant;
    if (row.sourceRow) return row.sourceRow.description;
    return `Row ${row.entry.rowIndex + 1}`;
  };

  const dateText = (row: DisplayRow): string => {
    if (row.entry.dateMs !== null) return DATE_FMT.format(new Date(row.entry.dateMs));
    if (row.sourceRow) return row.sourceRow.dateRaw;
    return '—';
  };

  // Picker when more than one sheet is SELECTABLE: recognized (mappable)
  // sheets plus manually mappable ones (>=3 header cells). Unusable cover
  // sheets are excluded from the count (rendered locked in the picker).
  // A single selectable sheet keeps the picker-free flow.
  const showSheetPicker =
    sheetCandidates !== null &&
    sheetCandidates.filter((c) => c.mappable || isSheetManuallyMappable(c)).length > 1;
  const showColumnPicker =
    selectedCandidate !== null && columnDraft !== null && !selectedCandidate.mappable;
  const columnValidation =
    selectedCandidate && columnDraft
      ? validateColumnMapping(selectedCandidate.headerRow, columnDraft)
      : null;
  const unrecognized = parsed !== null && parsed.header === null && !showColumnPicker;
  const rejectedTotal = preview && parsed ? preview.rejectedCount + parsed.rejected.length : 0;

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
          Import statement
        </Text>
      </View>

      <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.content}>
        {done ? (
          <View
            accessible
            accessibilityLabel={`Imported ${done.imported}. Skipped ${done.skippedDuplicates} duplicates.`}
            style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
          >
            <CheckCircle size={28} color={theme.accent} weight="fill" />
            <Text style={[Type.rowTitle, { color: theme.ink }]}>
              Imported {done.imported} · skipped {done.skippedDuplicates} duplicates
            </Text>
            <PressableScale
              onPress={() => router.back()}
              accessibilityRole="button"
              accessibilityLabel="Done"
              hitSlop={8}
              style={[styles.primaryBtn, { backgroundColor: theme.accent }]}
            >
              <Text style={[styles.primaryBtnText, { color: theme.accentInk }]}>Done</Text>
            </PressableScale>
            <PressableScale
              onPress={() => router.push('/(tabs)/ledger')}
              accessibilityRole="button"
              accessibilityLabel="View imported transactions in the ledger"
              hitSlop={8}
              style={[
                styles.primaryBtn,
                { backgroundColor: theme.surface2, borderWidth: 1, borderColor: theme.hairline },
              ]}
            >
              <Text style={[styles.primaryBtnText, { color: theme.ink }]}>View in Ledger</Text>
            </PressableScale>
          </View>
        ) : (
          <>
            <PressableScale
              onPress={() => void onPick()}
              disabled={picking}
              accessibilityRole="button"
              accessibilityLabel={parsed ? 'Choose a different file' : 'Choose statement file'}
              accessibilityState={{ disabled: picking }}
              hitSlop={8}
              style={[styles.primaryBtn, { backgroundColor: picking ? theme.surface3 : theme.accent }]}
            >
              <Text style={[styles.primaryBtnText, { color: picking ? theme.ink : theme.accentInk }]}>
                {picking ? 'Reading file…' : parsed ? 'Choose a different file' : 'Choose statement file'}
              </Text>
            </PressableScale>
            {fileName ? <Text style={[Type.rowSub, { color: theme.ink2 }]}>{fileName}</Text> : null}

            {pickError ? (
              <View
                accessible
                accessibilityLabel={`Could not read that file. ${pickError}`}
                style={[styles.errorCard, { backgroundColor: theme.warnTint, borderColor: theme.warn }]}
              >
                <View style={styles.errorHeader}>
                  <Warning size={18} color={theme.warn} weight="bold" />
                  <Text style={[Type.rowTitle, { color: theme.ink }]}>Couldn&apos;t read that file</Text>
                </View>
                <Text style={[Type.rowSub, { color: theme.ink2 }]}>{pickError}</Text>
              </View>
            ) : null}

            {showPdfGuidance ? (
              <View
                accessible
                accessibilityLabel={PDF_GUIDANCE}
                style={[styles.errorCard, { backgroundColor: theme.warnTint, borderColor: theme.warn }]}
              >
                <View style={styles.errorHeader}>
                  <Warning size={18} color={theme.warn} weight="bold" />
                  <Text style={[Type.rowTitle, { color: theme.ink }]}>PDF not supported yet</Text>
                </View>
                <Text style={[Type.rowSub, { color: theme.ink2 }]}>{PDF_GUIDANCE}</Text>
              </View>
            ) : null}

            {showSheetPicker && sheetCandidates ? (
              <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                <Text style={[Type.sectionTitle, { color: theme.ink2 }]}>SHEET</Text>
                {sheetCandidates.map((candidate) => {
                  const selected = candidate.name === selectedSheetName;
                  const manuallyMappable = isSheetManuallyMappable(candidate);
                  return (
                    <PressableScale
                      key={candidate.name}
                      onPress={() => onSelectSheet(candidate)}
                      disabled={!manuallyMappable}
                      accessibilityRole="button"
                      accessibilityLabel={`Sheet ${candidate.name}${selected ? ', selected' : ''}${manuallyMappable ? '' : ', not enough columns'}`}
                      accessibilityState={{ selected, disabled: !manuallyMappable }}
                      hitSlop={8}
                      style={styles.row}
                    >
                      {selected ? (
                        <CheckCircle size={20} color={!manuallyMappable ? theme.ink3 : theme.accent} weight="fill" />
                      ) : (
                        <View
                          style={[
                            styles.checkboxEmpty,
                            { borderColor: theme.ink3, backgroundColor: theme.surface2 },
                          ]}
                        />
                      )}
                      <View style={styles.flex}>
                        <Text numberOfLines={1} style={[Type.rowTitle, { color: !manuallyMappable ? theme.ink3 : theme.ink }]}>
                          {candidate.name}
                        </Text>
                        <Text style={[Type.rowSub, { color: !manuallyMappable ? theme.ink3 : theme.ink2 }]}>
                          {candidate.mappable
                            ? `${candidate.dataRows} rows`
                            : manuallyMappable
                              ? 'Columns not recognised — map them below'
                              : 'Not enough columns'}
                        </Text>
                      </View>
                    </PressableScale>
                  );
                })}
              </View>
            ) : null}

            {showColumnPicker && selectedCandidate && columnDraft ? (
              <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                <Text style={[Type.sectionTitle, { color: theme.ink2 }]}>
                  MAP COLUMNS — {selectedCandidate.name.toUpperCase()}
                </Text>
                <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                  This sheet&apos;s headers weren&apos;t recognised. Tap a field, then tap its column.
                </Text>
                <View style={styles.chipRow}>
                  {COLUMN_ROLES.map((role) => {
                    const col = columnDraft[role];
                    const active = role === activeColumnRole;
                    const assignedHeader =
                      col !== null ? selectedCandidate.headerRow[col]?.trim() || `Column ${col + 1}` : null;
                    return (
                      <PressableScale
                        key={role}
                        onPress={() => setActiveColumnRole(role)}
                        accessibilityRole="button"
                        accessibilityLabel={`${COLUMN_ROLE_LABELS[role]} field${assignedHeader ? `, column ${assignedHeader}` : ', not assigned'}`}
                        accessibilityState={{ selected: active }}
                        hitSlop={8}
                        style={[
                          styles.chip,
                          {
                            backgroundColor: active ? theme.accent : theme.surface2,
                            borderColor: active ? theme.accent : theme.hairline,
                          },
                        ]}
                      >
                        <Text
                          style={[
                            styles.chipText,
                            { color: active ? theme.accentInk : theme.ink },
                          ]}
                        >
                          {assignedHeader ? `${COLUMN_ROLE_LABELS[role]}: ${assignedHeader}` : COLUMN_ROLE_LABELS[role]}
                        </Text>
                      </PressableScale>
                    );
                  })}
                </View>
                <View style={styles.chipRow}>
                  {selectedCandidate.headerRow.map((header, idx) => {
                    const assignedRole = COLUMN_ROLES.find((role) => columnDraft[role] === idx);
                    const active = assignedRole === activeColumnRole;
                    return (
                      <PressableScale
                        key={`${header}-${idx}`}
                        onPress={() => onAssignColumn(idx)}
                        accessibilityRole="button"
                        accessibilityLabel={`Column ${header.trim() || idx + 1}${assignedRole ? `, assigned to ${COLUMN_ROLE_LABELS[assignedRole]}` : ''}`}
                        accessibilityState={{ selected: active }}
                        hitSlop={8}
                        style={[
                          styles.chip,
                          {
                            backgroundColor: active ? theme.accent : theme.surface2,
                            borderColor: active ? theme.accent : theme.hairline,
                          },
                        ]}
                      >
                        <Text
                          style={[
                            styles.chipText,
                            { color: active ? theme.accentInk : theme.ink },
                          ]}
                        >
                          {header.trim() || `Column ${idx + 1}`}
                          {assignedRole ? ` · ${COLUMN_ROLE_LABELS[assignedRole]}` : ''}
                        </Text>
                      </PressableScale>
                    );
                  })}
                </View>
                {columnValidation && !columnValidation.ok ? (
                  <Text
                    accessible
                    accessibilityLabel={COLUMN_ERROR_LABELS[columnValidation.error] ?? 'Mapping incomplete.'}
                    style={[Type.rowSub, { color: theme.warn }]}
                  >
                    {COLUMN_ERROR_LABELS[columnValidation.error] ?? 'Mapping incomplete.'}
                  </Text>
                ) : null}
                <PressableScale
                  onPress={onApplyColumnMapping}
                  disabled={!columnValidation?.ok}
                  accessibilityRole="button"
                  accessibilityLabel={appliedMapping ? 'Update preview with these columns' : 'Preview with these columns'}
                  accessibilityState={{ disabled: !columnValidation?.ok }}
                  hitSlop={8}
                  style={[
                    styles.primaryBtn,
                    { backgroundColor: columnValidation?.ok ? theme.accent : theme.surface3 },
                  ]}
                >
                  <Text style={[styles.primaryBtnText, { color: columnValidation?.ok ? theme.accentInk : theme.ink }]}>
                    {appliedMapping ? 'Update preview' : 'Preview with these columns'}
                  </Text>
                </PressableScale>
              </View>
            ) : null}

            {unrecognized ? (
              <View
                accessible
                accessibilityLabel="Couldn't recognise this file's columns"
                style={[styles.errorCard, { backgroundColor: theme.warnTint, borderColor: theme.warn }]}
              >
                <View style={styles.errorHeader}>
                  <Warning size={18} color={theme.warn} weight="bold" />
                  <Text style={[Type.rowTitle, { color: theme.ink }]}>
                    Couldn&apos;t recognise this file&apos;s columns
                  </Text>
                </View>
                <Text style={[Type.rowSub, { color: theme.ink2 }]}>
                  Expected a header row with Date, Description and Debit/Credit or Amount columns. Try
                  exporting the statement as CSV from your bank again.
                </Text>
              </View>
            ) : null}

            {preview ? (
              <>
                <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                  <Text style={[Type.sectionTitle, { color: theme.ink2 }]}>ACCOUNT (OPTIONAL)</Text>
                  <TextInput
                    value={bankNameInput}
                    onChangeText={setBankNameInput}
                    placeholder="Optional — e.g. HDFC"
                    placeholderTextColor={theme.ink3}
                    autoCapitalize="words"
                    autoCorrect={false}
                    accessibilityLabel="Bank name"
                    style={[styles.input, { backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink }]}
                  />
                  <TextInput
                    value={accountMaskInput}
                    onChangeText={(v) => setAccountMaskInput(v.replace(/\D/g, '').slice(0, 4))}
                    placeholder="1234"
                    placeholderTextColor={theme.ink3}
                    keyboardType="number-pad"
                    maxLength={4}
                    accessibilityLabel="Last digits of account"
                    style={[styles.input, { backgroundColor: theme.surface2, borderColor: theme.hairline, color: theme.ink }]}
                  />
                </View>

                <View
                  accessible
                  accessibilityLabel={`${preview.newCount} new, ${preview.duplicateCount} duplicates, ${rejectedTotal} rejected`}
                  style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}
                >
                  <Text style={[Type.rowTitle, { color: theme.ink }]}>
                    {preview.newCount} new · {preview.duplicateCount} duplicates · {rejectedTotal} rejected
                  </Text>
                  {rejectedSummary ? (
                    <Text style={[Type.rowSub, { color: theme.ink2 }]}>{rejectedSummary}</Text>
                  ) : null}
                  {parsed?.truncated ? (
                    <Text
                      accessible
                      accessibilityLabel={`This file has more than ${MAX_CSV_ROWS.toLocaleString('en-IN')} rows. Only the first ${(MAX_CSV_ROWS - 1).toLocaleString('en-IN')} data rows were read; the rest were not imported.`}
                      style={[Type.rowSub, { color: theme.warn }]}
                    >
                      This file has more than {MAX_CSV_ROWS.toLocaleString('en-IN')} rows — only the first{' '}
                      {(MAX_CSV_ROWS - 1).toLocaleString('en-IN')} data rows were read. The rest were not imported.
                    </Text>
                  ) : null}
                  <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                    Duplicates and rejected rows are locked off. Dedupe re-runs when you tap Import.
                  </Text>
                </View>

                <View style={[styles.card, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
                  {displayRows.slice(0, MAX_RENDERED_ROWS).map((row, idx) => {
                    const entry = row.entry;
                    const isNew = entry.verdict === 'new' && entry.draft !== null;
                    const ticked = isNew && !unticked.includes(entry.rowIndex);
                    const locked = !isNew;
                    const label = verdictLabel(entry);
                    const rowLabel = `${merchantText(row)}, ${dateText(row)}, ${amountText(row)}, ${label}${
                      isNew ? (ticked ? ', included' : ', excluded') : ''
                    }`;
                    return (
                      <PressableScale
                        key={entry.rowIndex}
                        onPress={isNew ? () => toggleRow(entry.rowIndex) : undefined}
                        disabled={!isNew}
                        accessibilityRole="button"
                        accessibilityLabel={rowLabel}
                        accessibilityState={{ disabled: locked, selected: ticked }}
                        style={[styles.row, idx > 0 ? styles.rowSpaced : null]}
                      >
                        {isNew ? (
                          ticked ? (
                            <CheckCircle size={20} color={theme.accent} weight="fill" />
                          ) : (
                            <View
                              style={[
                                styles.checkboxEmpty,
                                { borderColor: theme.ink3, backgroundColor: theme.surface2 },
                              ]}
                            />
                          )
                        ) : (
                          <View style={styles.rowSpacer} />
                        )}
                        <View style={styles.flex}>
                          <Text
                            numberOfLines={1}
                            style={[Type.rowTitle, { color: locked ? theme.ink3 : theme.ink }]}
                          >
                            {merchantText(row)}
                          </Text>
                          <Text style={[Type.rowSub, { color: locked ? theme.ink3 : theme.ink2 }]}>
                            {dateText(row)} · {label}
                          </Text>
                        </View>
                        <Text style={[Type.amount, { color: locked ? theme.ink3 : theme.ink }]}>
                          {amountText(row)}
                        </Text>
                      </PressableScale>
                    );
                  })}
                  {displayRows.length > MAX_RENDERED_ROWS ? (
                    <Text style={[Type.rowSub, { color: theme.ink3 }]}>
                      Showing first {MAX_RENDERED_ROWS} of {displayRows.length} rows. Counts and import include
                      every row.
                    </Text>
                  ) : null}
                  {displayRows.length === 0 ? (
                    <Text style={[Type.rowSub, { color: theme.ink2 }]}>No rows found in this file.</Text>
                  ) : null}
                </View>

                <PressableScale
                  onPress={() => void onCommit()}
                  disabled={tickedNewCount === 0 || committing}
                  accessibilityRole="button"
                  accessibilityLabel={`Import ${tickedNewCount} transactions`}
                  accessibilityState={{ disabled: tickedNewCount === 0 || committing }}
                  hitSlop={8}
                  style={[
                    styles.primaryBtn,
                    { backgroundColor: tickedNewCount === 0 || committing ? theme.surface3 : theme.accent },
                  ]}
                >
                  <Text style={[styles.primaryBtnText, { color: tickedNewCount === 0 || committing ? theme.ink : theme.accentInk }]}>
                    {committing
                      ? 'Importing…'
                      : `Import ${tickedNewCount} transaction${tickedNewCount === 1 ? '' : 's'}`}
                  </Text>
                </PressableScale>
                {commitNotice ? (
                  <Text accessible accessibilityLabel={commitNotice} style={[Type.rowSub, { color: theme.warn }]}>
                    {commitNotice}
                  </Text>
                ) : null}
                {commitError ? (
                  <Text accessible accessibilityLabel={`Import failed. ${commitError}`} style={[Type.rowSub, { color: theme.spendOver }]}>
                    {commitError}
                  </Text>
                ) : null}
              </>
            ) : null}
          </>
        )}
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
    width: 44,
    height: 44,
    borderRadius: Radius.pill,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: { ...Type.screenTitle },
  content: { paddingHorizontal: Space[5], paddingBottom: Space[8], gap: Space[4] },
  card: { borderWidth: 1, borderRadius: Radius.lg, padding: Space[4], gap: Space[2] },
  errorCard: { borderWidth: 1, borderRadius: Radius.lg, padding: Space[4], gap: Space[2] },
  errorHeader: { flexDirection: 'row', alignItems: 'center', gap: Space[2] },
  primaryBtn: {
    borderRadius: Radius.pill,
    paddingVertical: Space[3],
    alignItems: 'center',
    justifyContent: 'center',
  },
  primaryBtnText: { fontSize: 15, fontFamily: AlloFont.bold, letterSpacing: -0.2 },
  input: {
    borderWidth: 1,
    borderRadius: Radius.lg,
    paddingHorizontal: Space[3],
    paddingVertical: Space[2],
    fontSize: 16,
  },
  row: { flexDirection: 'row', alignItems: 'center', gap: Space[3], paddingVertical: Space[1] },
  rowSpaced: { marginTop: Space[3] },
  rowSpacer: { width: 20 },
  checkboxEmpty: { width: 20, height: 20, borderRadius: 6, borderWidth: 1.5 },
  flex: { flex: 1 },
  chipRow: { flexDirection: 'row', flexWrap: 'wrap', gap: Space[2] },
  chip: {
    borderWidth: 1,
    borderRadius: Radius.pill,
    paddingHorizontal: Space[3],
    paddingVertical: Space[2],
  },
  chipText: { fontSize: 13, fontFamily: AlloFont.bold, letterSpacing: -0.2 },
});
